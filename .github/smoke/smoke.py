"""Drives the installed debug APK on an emulator and fails on any crash or missing screen."""
import re, subprocess, sys, time
import xml.etree.ElementTree as ET

PKG = None
failures = []

def adb(*args):
    return subprocess.run(["adb", *args], capture_output=True, text=True, timeout=120).stdout

def nodes():
    for _ in range(5):
        adb("shell", "rm", "-f", "/sdcard/ui.xml")
        adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
        xml = adb("shell", "cat", "/sdcard/ui.xml")
        if "<hierarchy" in xml:
            out = []
            for n in ET.fromstring(xml[xml.index("<hierarchy"):]).iter("node"):
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds"))[:4])
                label = n.get("text") or n.get("content-desc") or ""
                out.append((label, (x1 + x2) // 2, (y1 + y2) // 2))
            return out
        time.sleep(2)
    return []

def find(text, exact=True):
    for label, x, y in nodes():
        if (label == text) if exact else (text in label):
            return x, y
    return None

def wait(text, seconds=40, exact=False):
    end = time.time() + seconds
    while time.time() < end:
        hit = find(text, exact)
        if hit:
            return hit
        time.sleep(1)
    return None

def show(step):
    texts = [l.replace("\n", " / ")[:80] for l, _, _ in nodes() if l]
    print(f"--- {step}: {texts[:45]}", flush=True)

def check(step):
    crash = adb("logcat", "-d", "-b", "crash")
    if "FATAL EXCEPTION" in crash or "Fatal signal" in crash:
        print(crash[-6000:])
        failures.append(f"crash after {step}")
        finish()
    if "ANR in " + PKG in adb("logcat", "-d"):
        failures.append(f"ANR after {step}")
        finish()

def tap(text, exact=True, seconds=20, required=True):
    hit = wait(text, seconds, exact)
    if not hit:
        if required:
            failures.append(f"not found: {text}")
            show("missing " + text)
            if len(failures) >= 4:
                finish()
        return False
    adb("shell", "input", "tap", str(hit[0]), str(hit[1]))
    time.sleep(1.5)
    check("tap " + text)
    return True

def nav(name):
    """Bottom navigation: other texts can carry the same label, so take the lowest match."""
    hits = [(y, x) for label, x, y in nodes() if label == name]
    if not hits:
        failures.append(f"not found: nav {name}")
        return
    y, x = max(hits)
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(1.5)
    check("nav " + name)

def tab(name):
    """Tabs scroll horizontally: swipe the tab row until the wanted one is visible."""
    for direction in (0, 1):
        for _ in range(6):
            if find(name):
                return tap(name)
            row = find("概览") or find("发现") or find("代码") or find("网络") or find("结构") or find("搜索") or find("清单") or find("证据") or find("导出")
            if not row:
                break
            a, b = (900, 200) if direction == 0 else (200, 900)
            adb("shell", "input", "swipe", str(a), str(row[1]), str(b), str(row[1]), "300")
            time.sleep(1)
    failures.append(f"tab not found: {name}")
    return False

def scroll_to(text, swipes=14):
    for _ in range(swipes):
        hit = find(text)
        if hit and hit[1] < 2150:
            return hit
        adb("shell", "input", "swipe", "540", "1800", "540", "900", "250")
        time.sleep(0.8)
    return None

def use_other_tools():
    """The tools must actually do their job, not just open."""
    adb("shell", "appops", "set", PKG, "GET_USAGE_STATS", "allow")
    nav("取证")
    hit = scroll_to("开始采集")
    if not hit:
        failures.append("capture button unreachable")
    else:
        adb("shell", "input", "tap", str(hit[0]), str(hit[1]))
        time.sleep(4)
        check("start capture")
        for _ in range(2):
            adb("shell", "am", "start", "-a", "android.settings.SETTINGS")
            time.sleep(4)
            adb("shell", "am", "start", "-n", f"{PKG}/dev.apkworkbench.hub.HubActivity")
            time.sleep(5)
        check("capturing")
        show("capture running")
        tap("收进项目")
        time.sleep(4)
        show("capture collected")
        if find("证据 0", False):
            failures.append("capture recorded no events")
        stop = scroll_to("停止采集")
        if stop:
            adb("shell", "input", "tap", str(stop[0]), str(stop[1]))
            time.sleep(2)
        else:
            failures.append("stop capture unreachable")
        check("stop capture")

    nav("工具")
    # The dictionary card sits above the toolbox card, so look for it first.
    if not scroll_to("翻译"):
        failures.append("dictionary unreachable by scrolling")
    hit = scroll_to("执行本地操作")
    if not hit:
        failures.append("toolbox operations unreachable by scrolling")
    else:
        adb("shell", "input", "tap", str(hit[0]), str(hit[1]))
        time.sleep(8)
        check("toolbox operation")
        # A result file opens the system save dialog.
        if find("SAVE") or find("Save"):
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            time.sleep(2)
        adb("shell", "input", "swipe", "540", "1800", "540", "900", "250")
        time.sleep(1)
        show("toolbox result")
        if find("操作失败", False):
            failures.append("toolbox operation failed")
    show("toolbox bottom")
    nav("项目")

def finish():
    print("FAILURES:", failures if failures else "none")
    sys.exit(1 if failures else 0)

def main():
    global PKG
    apk = sys.argv[1]
    print(adb("install", "-g", apk))
    listed = adb("shell", "pm", "list", "packages", "-3")
    PKG = next(l.split(":", 1)[1] for l in listed.split() if "workbench" in l)
    # A slow emulator can show "Pixel Launcher isn't responding" over everything.
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    adb("shell", "am", "broadcast", "-a", "android.intent.action.CLOSE_SYSTEM_DIALOGS")
    time.sleep(20)
    adb("logcat", "-c")
    print(adb("shell", "am", "start", "-W", "-n", f"{PKG}/dev.apkworkbench.hub.HubActivity"))
    time.sleep(5)
    check("launch")
    show("launch")

    # Without a project the other tools say what is missing.
    nav("取证")
    if not wait("缺少目标数据", 10):
        failures.append("context bar missing")
    nav("项目")

    # "Open with" on a renamed package (x.apk.1), as file managers send it.
    adb("push", apk, "/sdcard/Download/renamed-demo.apk.1")
    adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file:///sdcard/Download/renamed-demo.apk.1")
    uri = None
    for _ in range(15):
        rows = adb("shell", "content", "query", "--uri", "content://media/external/file", "--projection", "_id:_display_name")
        found = re.search(r"_id=(\d+), _display_name=renamed-demo\.apk\.1", rows)
        if found:
            uri = "content://media/external/file/" + found.group(1)
            break
        time.sleep(2)
    if uri:
        print(adb("shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", uri, "-t", "application/octet-stream",
                  "--grant-read-uri-permission", "-n", f"{PKG}/dev.apkworkbench.hub.HubActivity"))
        if not wait("已保存到项目：renamed-demo.apk", 240):
            failures.append("renamed apk.1 was not imported")
        check("open apk.1")
        show("opened apk.1")
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(1.5)
    else:
        failures.append("could not register the test file")

    # Analyze an installed app: this one.
    tap("导入")
    tap("从已安装的应用")
    tap("APK Workbench", seconds=30)
    started = time.time()
    if not wait("已保存到项目", 240):
        failures.append("import did not finish")
    print(f"--- import took about {time.time() - started:.0f}s on {adb('shell', 'nproc').strip()} cores", flush=True)
    check("import")
    show("overview")
    use_other_tools()

    tap("复制全部报告")
    hit = wait("Markdown", 20, True)
    if not hit:
        failures.append("copy menu did not open")
    else:
        adb("shell", "input", "tap", str(hit[0]), str(hit[1]))
        seen = [l for l, _, _ in nodes() if "已复制" in l or "段复制" in l]
        print("--- copy confirmation:", seen, flush=True)
        if not seen:
            failures.append("copy report gave no confirmation")
        check("copy report")
    show("copied report")
    if find("关闭"):
        tap("关闭")
    tap("数据")
    show("data sheet")
    tap("拉取各工具最新数据")
    time.sleep(4)
    check("collect from sheet")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(1.5)

    for name in ["发现", "代码", "网络", "结构", "搜索", "清单", "证据"]:
        if tab(name):
            show(name)
    if tab("证据"):
        tap("同步各工具数据")
        show("synced")

    if tab("搜索"):
        tap("类名、方法、字符串、文件名", exact=False)
        adb("shell", "input", "text", "getPackageManager")
        buttons = [(x, y) for l, x, y in nodes() if l == "搜索"]
        if buttons:
            x, y = max(buttons)
            adb("shell", "input", "tap", str(x), str(y))
            if not wait("条结果", 120):
                failures.append("search returned nothing")
        check("search")
        show("search results")
        if "mInputShown=true" in adb("shell", "dumpsys", "input_method"):
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            time.sleep(1)

    if tab("导出"):
        show("export")
        tap("预览")
        show("preview")
        tap("书签")
        show("bookmarks")
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(1)
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(1.5)
        check("back from preview")
        if tab("导出") and tap("全部格式打包"):
            if tap("SAVE", seconds=20, required=False) or tap("Save", seconds=5):
                if not wait("导出完成", 90):
                    failures.append("zip export did not finish")
        check("export")
        show("after export")

    for section in ["取证", "网页", "工具", "项目"]:
        nav(section)
        time.sleep(3)
        check(section)
        show(section)

    # Cross-tool flow: open one of the project's hosts in the browser and pull its requests back.
    nav("网页")
    if tap("项目网址"):
        show("host menu")
        tap("example.com", required=False) or tap("github.com")
        time.sleep(8)
        tap("收进项目")
        time.sleep(3)
        show("collected web")
        if find("证据 0", False):
            failures.append("browsing added no evidence to the project")
    nav("工具")
    tap("收进项目")
    show("toolbox collect")
    nav("项目")

    # Dark mode and rotation must not lose the session or crash.
    adb("shell", "cmd", "uimode", "night", "yes")
    time.sleep(3)
    check("dark mode")
    adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
    adb("shell", "settings", "put", "system", "user_rotation", "1")
    time.sleep(3)
    check("rotation")
    show("dark landscape")
    adb("shell", "settings", "put", "system", "user_rotation", "0")
    time.sleep(2)

    # Transitions off and back on, then the fault monitor: trigger a crash on purpose.
    # Feature check: the ability list and a search across both saved projects.
    nav("项目")
    tap("返回", required=False)
    time.sleep(1.5)
    if tap("在所有项目里查", exact=False, required=False):
        adb("shell", "input", "text", "github")
        time.sleep(3)
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(1)
        show("library search")
        if not wait("联网 github.com", 10):
            failures.append("search across projects found nothing")
    else:
        failures.append("search across projects missing")
    tap("APK Workbench", exact=False)
    time.sleep(2)
    show("abilities")
    if not wait("它能做什么", 15):
        failures.append("ability list missing")
    nav("项目")
    tap("更多")
    tap("动画：快", exact=False)
    nav("取证")
    nav("项目")
    tap("更多")
    tap("运行日志与故障")
    show("journal")
    if not wait("运行日志与故障", 10):
        failures.append("journal screen missing")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(1.5)
    tap("更多")
    hit = wait("测试闪退提示", 10, True)
    if not hit:
        failures.append("test crash entry missing")
    else:
        adb("shell", "input", "tap", str(hit[0]), str(hit[1]))
        tap("让它闪退")
        if not wait("应用遇到问题", 20):
            failures.append("crash screen did not appear")
        show("crash screen")
        if not wait("IllegalStateException", 5):
            failures.append("crash report lacks the exception")
        adb("logcat", "-b", "all", "-c")
        tap("重新启动应用")
        if not wait("证据", 30):
            failures.append("restart after crash failed")
        check("restart after crash")

    # Relaunch: the project must still be there.
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "am", "start", "-W", "-n", f"{PKG}/dev.apkworkbench.hub.HubActivity")
    if not wait("证据", 30):
        failures.append("project missing after relaunch")
    check("relaunch")
    show("relaunch")
    finish()

main()

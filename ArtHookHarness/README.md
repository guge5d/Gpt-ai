# ART Hook 独立验证工程（Stage 4）

目的：回答一个问题——LSPlant + Dobby + xDL 能否真实编译，并在 Android 上完成进程内 Java 方法 Hook。
这不是 Guest 沙箱，也不是 APK-Workbench 全仓库。

## 运行

1. 把本目录内容放到一个 GitHub 仓库根目录（必须包含隐藏目录 `.github`）。
2. Actions 页面运行 `ART Hook build and device test`（push 时也会自动运行）。
3. `build` 任务产出 arm64-v8a / x86_64 的 APK（artifact: arthook-apks）。
4. `emulator` 任务在 API 30 / 34 / 36 的 x86_64 模拟器上跑设备测试。
5. 真机：安装 app-debug.apk（每次 CI 的调试签名不同，装新版前先卸载旧版），点“运行 ART Hook 自检”，再点“复制结果”。
   若应用闪退，重新打开，末行 STEP 即崩溃位置。

本地构建：`bash scripts/fetch-deps.sh && gradle :app:assembleDebug`（Gradle 8.11.1、JDK 17、NDK 30.0.16248370、CMake 3.31.6）。

## 相对 Stage 3 的改动

| 改动 | 原因 |
|---|---|
| 增加线程级递归防护 | Hook 到记录器自身使用的方法时会无限递归直至栈溢出 |
| 拒绝 Hook ThreadLocal / Method / CountDownLatch | 分发器自身依赖它们 |
| `import lsplant;` 改为 `#include <lsplant.hpp>` | 该模块只是转导出此头文件；避开跨目标模块编译的不确定性 |
| 显式设置 `ANDROID_STL=c++_shared` | 与 LSPlant 上游配置一致；原配置未设置 |
| Dobby 加 `EXCLUDE_FROM_ALL` | 不构建用不到的动态库 |
| Dobby 换为 `c82d31d` | 原提交 `5dfc854` 的 `ProcessRuntime.cc` 引用不存在的字段,无法编译 |
| `scripts/dobby-android.patch` | Dobby 在 Android 下头文件循环包含，`OSMemory` 未声明（首次 CI 发现） |
| 链接加 `-Wl,-Bsymbolic`，Gradle 只构建 `arttrace` | Dobby arm64 汇编的重定位否则链接失败 |
| x86_64 增加汇编预处理参数 | 否则 arm64 汇编文件被原样汇编而失败 |
| 移除 armeabi-v7a | 新旧两个 Dobby 提交的 32 位 ARM 均不能编译 |
| 依赖改为脚本按固定 commit 拉取 | 原 `.gitmodules` 路径绑定完整仓库 |
| 宿主类型用占位实现（`*Stubs.kt`） | 源码包未包含它们，无法独立编译 |

`*Stubs.kt` / `*Stub.kt` 不要合并回正式项目。`SystemApiTracingCollector` 及其单测已纳入（代码同 Stage 3）。

合并回主项目见 `docs/INTEGRATE.md`。

## 行为追踪（实验性）

`BehaviorCatalog.kt` 列出少量 Java 入口：文件打开/删除/改名/建目录、Socket 连接、URL.openConnection、DNS 解析、进程启动、三种 DexClassLoader。
后端为此支持构造函数 Hook，以及 `bestEffort` 安装（装不上的列在 `skipped`）。记录时 URL 去掉查询串和账号信息。
界面上单独一个按钮，设备测试单独一个用例。

看不到的：native 调用、SO 加载、NIO/`android.system.Os` 直接调用、被 AOT 内联的调用点、其他进程。没有记录不代表没有发生。

## 验证状态

CI 运行 52960730031（提交 d536ecf，2026-12-31）：
- arm64-v8a 与 x86_64 编译链接通过
- API 30 / 34 / 36 x86_64 模拟器上两个设备测试均通过
- API 34、36 日志：静态/实例方法、异常透传、4 线程 800 次调用、20 次装卸循环、框架方法 File.exists、13/13 个行为入口安装并卸载（API 30 的部分日志行缺失，以 JUnit 结果为准）
- 行为演示只触发了文件写/读/删、DNS、进程启动；Socket、URL、DexClassLoader 等入口只验证了能安装
- 采集器单测通过

首次 CI 之后修掉的问题：Dobby 头文件循环包含、arm64 汇编链接重定位、`RecordingHooker` 为 private 导致调用时 `IllegalAccessError`。

真机（2026-12-31，HONOR ROD2-W09，Android 17 / API 37，arm64-v8a，4KB 页）：
自检全部通过；行为演示 13/13 安装成功，记录 7 个事件（含演示自身写 selftest.log 的噪声），卸载成功。

CI 运行 53011558083（stage4.1，2027-01-01）：API 30 / 34 / 36 模拟器上 13/13 行为入口均被实际记录（14 个事件），URL 查询串已去除；
arm64-v8a 与 x86_64 的 `libarttrace.so`、`libc++_shared.so` LOAD 段均按 16KB 对齐（CI 自动检查）。

未验证：stage4.1 在 Android 17 真机上的运行；16KB 内存页真机；32 位进程。

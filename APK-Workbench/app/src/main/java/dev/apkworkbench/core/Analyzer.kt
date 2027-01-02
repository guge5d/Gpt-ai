package dev.apkworkbench.core

import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Knowledge files shipped as assets (taken from APKForge). */
class Knowledge(permissionsJson: String, adsJson: String) {
    private val permissions = Json.obj(permissionsJson)["permissions"] as? Map<*, *> ?: emptyMap<Any, Any>()
    internal val networks = Json.obj(adsJson).maps("networks")

    fun permission(name: String): Permission {
        val p = permissions[name] as? Map<*, *>
        fun zh(k: String) = (p?.get(k) as? Map<*, *>)?.str("zh").orEmpty()
        val fallback = if (name.startsWith("android.permission.")) "Android 权限（知识库未收录）" else "厂商或第三方自定义权限"
        return Permission(name, zh("label").ifEmpty { fallback }, p?.str("risk")?.ifEmpty { null } ?: "unknown", zh("explain"))
    }
}

private class ApiRule(val category: String, val severity: String, val apis: List<String>)

/** Static analysis only: nothing from the input is ever loaded or executed. */
class Analyzer(private val knowledge: Knowledge) {
    private val rules = listOf(
        ApiRule("动态加载代码", "high", listOf("dalvik.system.DexClassLoader.<init>", "dalvik.system.InMemoryDexClassLoader.<init>", "dalvik.system.PathClassLoader.<init>")),
        ApiRule("执行系统命令", "high", listOf("java.lang.Runtime.exec", "java.lang.ProcessBuilder.<init>")),
        ApiRule("发送短信", "high", listOf("android.telephony.SmsManager.sendTextMessage", "android.telephony.SmsManager.sendMultipartTextMessage", "android.telephony.SmsManager.sendDataMessage")),
        ApiRule("屏幕录制 / 手势控制", "high", listOf("android.media.projection.MediaProjection.createVirtualDisplay", "android.accessibilityservice.AccessibilityService.performGlobalAction", "android.accessibilityservice.AccessibilityService.dispatchGesture")),
        ApiRule("读取设备标识", "medium", listOf("android.telephony.TelephonyManager.getDeviceId", "android.telephony.TelephonyManager.getImei", "android.telephony.TelephonyManager.getSubscriberId", "android.telephony.TelephonyManager.getLine1Number", "android.telephony.TelephonyManager.getSimSerialNumber", "android.net.wifi.WifiInfo.getMacAddress", "android.os.Build.getSerial")),
        ApiRule("读取位置", "medium", listOf("android.location.LocationManager.requestLocationUpdates", "android.location.LocationManager.getLastKnownLocation", "com.google.android.gms.location.FusedLocationProviderClient.requestLocationUpdates", "com.google.android.gms.location.FusedLocationProviderClient.getLastLocation")),
        ApiRule("读取剪贴板", "medium", listOf("android.content.ClipboardManager.getPrimaryClip")),
        ApiRule("枚举已安装应用", "medium", listOf("android.content.pm.PackageManager.getInstalledPackages", "android.content.pm.PackageManager.getInstalledApplications")),
        ApiRule("录音 / 相机", "medium", listOf("android.media.AudioRecord.<init>", "android.media.MediaRecorder.start", "android.hardware.Camera.open", "android.hardware.camera2.CameraManager.openCamera")),
        ApiRule("TLS 校验定制", "medium", listOf("javax.net.ssl.SSLContext.init", "javax.net.ssl.HttpsURLConnection.setHostnameVerifier", "javax.net.ssl.HttpsURLConnection.setDefaultHostnameVerifier")),
        ApiRule("WebView 桥接", "medium", listOf("android.webkit.WebView.addJavascriptInterface", "android.webkit.WebSettings.setJavaScriptEnabled")),
        ApiRule("加解密", "info", listOf("javax.crypto.Cipher.getInstance", "javax.crypto.spec.SecretKeySpec.<init>")),
        ApiRule("反射调用", "info", listOf("java.lang.reflect.Method.invoke", "java.lang.Class.forName")),
        ApiRule("加载本地库", "info", listOf("java.lang.System.loadLibrary", "java.lang.System.load"))
    )
    private val apiIndex = rules.flatMap { r -> r.apis.map { it to r } }.toMap()

    private val packers = linkedMapOf(
        "libjiagu" to "360 加固", "libshell" to "腾讯乐固", "libshella" to "腾讯乐固", "libsecexe" to "梆梆加固",
        "libsecshell" to "梆梆加固", "libexec.so" to "爱加密", "libexecmain" to "爱加密", "libnesec" to "网易易盾",
        "libbaiduprotect" to "百度加固", "libapkprotect" to "APKProtect", "libDexHelper" to "梆梆企业版"
    )
    private val urlRegex = Regex("(?i)\\b(?:https?|wss?|ftp)://[a-z0-9._-]+(?::\\d{1,5})?(?:/[^\\s\"'<>\\\\\\x00-\\x1f\\x7f-\\uffff]*)?")
    /** SDK package prefix (with trailing dot) to network ids, so each class needs only one pass. */
    private val sdkPrefixes: Map<String, List<String>> = knowledge.networks
        .flatMap { n -> n.strs("sdkPackages").map { it.replace('/', '.').trimEnd('.') + "." to n.str("id") } }
        .groupBy({ it.first }, { it.second })
    private val sdkAssetNames = knowledge.networks.flatMap { n -> n.strs("assets").map { it.lowercase() to n.str("id") } }
    private val ignoredHosts = setOf("schemas.android.com", "www.w3.org", "ns.adobe.com", "xmlpull.org", "java.sun.com", "localhost")

    private class Collect {
        val urls = LinkedHashMap<String, LinkedHashSet<String>>()
        val sources = HashMap<String, LinkedHashSet<String>>()
        val calls = LinkedHashMap<String, LinkedHashSet<String>>()
        val callCount = HashMap<String, Int>()
        val secrets = LinkedHashMap<String, LinkedHashSet<String>>()
        val ips = LinkedHashMap<String, LinkedHashSet<String>>()
        val packages = HashMap<String, Int>()
        val sizes = HashMap<String, Long>()
        var shortNames = 0
        val deepLinks = LinkedHashSet<String>()
        val sdk = LinkedHashMap<String, LinkedHashSet<String>>()

        /** Folds a worker's result in; merging in submission order keeps output deterministic. */
        fun add(o: Collect) {
            o.urls.forEach { (h, set) ->
                if (urls.size < MAX_HOSTS || h in urls) urls.getOrPut(h) { LinkedHashSet() }.let { t -> set.forEach { if (t.size < 20) t.add(it) } }
            }
            o.sources.forEach { (k, v) -> sources.getOrPut(k) { LinkedHashSet() }.addAll(v) }
            o.calls.forEach { (k, v) -> calls.getOrPut(k) { LinkedHashSet() }.addAll(v) }
            o.callCount.forEach { (k, v) -> callCount.merge(k, v, Int::plus) }
            o.secrets.forEach { (k, v) -> secrets.getOrPut(k) { LinkedHashSet() }.addAll(v) }
            o.ips.forEach { (k, v) -> ips.getOrPut(k) { LinkedHashSet() }.addAll(v) }
            o.packages.forEach { (k, v) -> packages.merge(k, v, Int::plus) }
            shortNames += o.shortNames
            o.sdk.forEach { (k, v) -> sdk.getOrPut(k) { LinkedHashSet() }.addAll(v) }
        }
    }

    private class Scanned(val found: Collect, val classes: Int, val dex: Boolean, val warnings: List<String>)

    fun analyze(result: ImportResult, source: File, displayName: String, progress: (String) -> Unit = {}): Analysis {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
        try {
            return analyze(pool, result, source, displayName, progress)
        } finally {
            pool.shutdownNow()
        }
    }

    private fun analyze(pool: java.util.concurrent.ExecutorService, result: ImportResult, source: File, displayName: String, progress: (String) -> Unit): Analysis {
        val c = Collect()
        val warnings = ArrayList(result.warnings)
        val entries = LinkedHashSet<String>()
        val natives = LinkedHashSet<String>()
        val signers = LinkedHashSet<Signer>()
        val permissions = LinkedHashSet<String>()
        val components = LinkedHashMap<String, Component>()
        var manifest: XmlNode? = null
        var dexCount = 0
        var classCount = 0
        var scannedBytes = 0L

        for (part in result.parts) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            progress("分析 ${part.label}")
            if (result.format == PackageFormat.DEX) {
                require(part.file.length() <= MAX_DEX) { "DEX 超过大小上限" }
                classCount += scanDex(part.file.readBytes(), part.label, c, warnings)
                dexCount++
                continue
            }
            ZipFile(part.file).use { zip ->
                val isAab = result.format == PackageFormat.AAB
                val manifestEntries = zip.entries().asSequence().filter {
                    if (isAab) it.name.endsWith("manifest/AndroidManifest.xml") else it.name == "AndroidManifest.xml"
                }.toList()
                for (e in manifestEntries) {
                    val root = runCatching {
                        val bytes = read(zip, e, MAX_XML)
                        when {
                            isAab -> ProtoXml.parse(bytes)
                            BinaryXml.isBinary(bytes) -> BinaryXml.parse(bytes)
                            result.format == PackageFormat.SINGLE -> { warnings.add("文本 XML：只做网址扫描。"); null }
                            else -> null
                        }
                    }.getOrElse { warnings.add("${part.label}: 清单解析失败（${it.message}）"); null }
                    if (root != null) {
                        val main = if (isAab) e.name.startsWith("base/") else part.isBase
                        if (main) manifest = root
                        collectManifest(root, permissions, components)
                        deepLinks(root, c)
                    }
                }
                val tasks = ArrayList<Pair<String, java.util.concurrent.Callable<Scanned>>>()
                for (e in zip.entries()) {
                    if (e.isDirectory) continue
                    val name = e.name
                    if (entries.size < MAX_LISTED) entries.add(if (result.parts.size > 1) "${part.label}!/$name" else name)
                    val low = name.lowercase()
                    val kind = when {
                        low.endsWith(".dex") -> "DEX 代码"; low.endsWith(".so") -> "本地库"; low.startsWith("res/") || low.endsWith(".arsc") -> "资源"
                        low.startsWith("assets/") -> "assets"; else -> "其他"
                    }
                    c.sizes.merge(kind, maxOf(e.size, 0L), Long::plus)
                    if (low.endsWith(".so")) natives.add(name.removePrefix("base/"))
                    sdkAssets(low, name, c)
                    val isDex = low.endsWith(".dex") && (name.matches(Regex("classes\\d*\\.dex")) || (isAab && "/dex/" in name))
                    if (isDex) {
                        if (e.size > MAX_DEX) { warnings.add("$name 超过 DEX 大小上限，已跳过"); continue }
                        tasks.add("${part.label} $name" to java.util.concurrent.Callable {
                            val found = Collect()
                            val notes = ArrayList<String>()
                            var classes = 0
                            var ok = false
                            try { classes = scanDex(read(zip, e, MAX_DEX), name, found, notes); ok = true }
                            catch (x: Exception) { notes.add("$name 解析失败：${x.message}") }
                            Scanned(found, classes, ok, notes)
                        })
                    } else if (TEXT.any { low.endsWith(it) } || low.endsWith(".so") || low.endsWith("resources.arsc") || low.endsWith(".class")) {
                        if (e.size > MAX_SCAN_ENTRY || scannedBytes > MAX_SCAN_TOTAL) { warnings.add("$name 过大，未做网址扫描"); continue }
                        scannedBytes += maxOf(e.size, 0L)
                        tasks.add(name to java.util.concurrent.Callable {
                            val found = Collect()
                            runCatching { scanText(String(read(zip, e, MAX_SCAN_ENTRY), Charsets.ISO_8859_1), name, found) }
                            Scanned(found, 0, false, emptyList())
                        })
                    }
                }
                val running = tasks.map { (label, task) -> Triple(label, task, pool.submit(task)) }
                running.forEachIndexed { i, (label, task, future) ->
                    if (i % 16 == 0 || label.endsWith(".dex")) progress("解析中 ${i + 1}/${running.size}（$threads 线程）")
                    val scanned = try {
                        future.get()
                    } catch (x: java.util.concurrent.ExecutionException) {
                        // Too many large files at once: wait for the others, then redo this one alone.
                        if (x.cause !is OutOfMemoryError) throw x.cause ?: x
                        running.drop(i + 1).forEach { it.third.get() }
                        task.call()
                    }
                    c.add(scanned.found)
                    classCount += scanned.classes
                    if (scanned.dex) dexCount++
                    warnings.addAll(scanned.warnings)
                }
                if (!isAab) signers.addAll(runCatching { signers(part.file, zip) }.getOrElse { warnings.add("签名信息读取失败：${it.message}"); emptyList() })
            }
        }

        val m = manifest
        if (m == null && result.format !in listOf(PackageFormat.DEX, PackageFormat.SINGLE, PackageFormat.ARCHIVE)) warnings.add("未取得主清单，包名、权限和组件可能缺失。")
        val app = m?.children?.firstOrNull { it.name == "application" }
        val usesSdk = m?.children?.firstOrNull { it.name == "uses-sdk" }
        val pkg = m?.attrs?.get("package").orEmpty()
        val comps = components.values.map { it.copy(name = fullName(pkg, it.name)) }
        val perms = permissions.map(knowledge::permission).sortedBy { riskOrder(it.risk) }

        val apiUses = c.calls.map { (api, callers) ->
            val ordered = callers.sortedBy { if (pkg.isNotEmpty() && it.startsWith("$pkg.")) 0 else 1 }
            ApiUse(apiIndex.getValue(api).category, api, c.callCount[api] ?: 0, ordered.take(200))
        }.sortedBy { use -> rules.indexOfFirst { it.category == use.category } }

        val sdks = knowledge.networks.mapNotNull { n ->
            val id = n.str("id")
            c.sdk[id]?.let { ev ->
                val nm = (n["name"] as? Map<*, *>)?.str("zh") ?: id
                Sdk(nm, n.str("company"), ev.take(6))
            }
        }

        val findings = ArrayList<Finding>()
        app?.let {
            if (it.attrs["debuggable"] == "true") findings.add(Finding("high", "应用可调试", "android:debuggable=true，发布包不应开启。", listOf("AndroidManifest.xml")))
            if (it.attrs["usesCleartextTraffic"] == "true") findings.add(Finding("medium", "允许明文流量", "android:usesCleartextTraffic=true。", listOf("AndroidManifest.xml")))
            if (it.attrs["allowBackup"] != "false") findings.add(Finding("low", "允许备份", "allowBackup 未显式关闭。", listOf("AndroidManifest.xml")))
        }
        val open = comps.filter { it.exported && it.permission.isEmpty() && "android.intent.action.MAIN" !in it.actions }
        if (open.isNotEmpty()) findings.add(Finding("medium", "导出组件未加权限保护（${open.size}）", "其他应用可以直接调用，需确认是否有意如此。", open.map { "${it.type} ${it.name}" }.take(50)))
        val protectedBy = packers.entries.filter { (lib, _) -> natives.any { it.substringAfterLast('/').startsWith(lib) } }.map { it.value }.distinct()
        if (protectedBy.isNotEmpty()) findings.add(Finding("high", "疑似加固：${protectedBy.joinToString()}", "按本地库文件名识别。加固后 DEX 里的代码引用和网址可能严重缺失。", natives.take(20).toList()))
        apiUses.groupBy { it.category }.forEach { (category, uses) ->
            val severity = apiIndex.getValue(uses.first().api).severity
            if (severity == "info") return@forEach
            val callers = uses.flatMap { it.callers }.distinct()
            val own = callers.filterNot { isLibrary(it, pkg) }
            if (own.isNotEmpty()) findings.add(Finding(severity, "代码引用：$category", "库以外的代码里存在调用点；静态结果不代表运行时一定执行。", own.take(20)))
            else findings.add(Finding("info", "仅库代码引用：$category", "调用点都在常见公共库里，应用可能从未走到。", callers.take(10)))
        }
        c.secrets.forEach { (kind, places) -> findings.add(Finding("high", "疑似硬编码密钥：$kind", "只记录位置，不保存密钥内容。", places.take(20))) }
        findings.sortBy { riskOrder(it.severity) }

        return Analysis(
            displayName, Importer.sha256(source), result.format.label, source.length(), System.currentTimeMillis(),
            pkg, m?.attrs?.get("versionName").orEmpty(), m?.attrs?.get("versionCode").orEmpty(),
            usesSdk?.attrs?.get("minSdkVersion").orEmpty(), usesSdk?.attrs?.get("targetSdkVersion").orEmpty(),
            result.parts.map { it.label }, perms, comps, findings,
            c.urls.map { (host, urls) -> Endpoint(host, urls.take(20), c.sources[host].orEmpty().take(20)) }.sortedBy { it.host },
            apiUses, sdks, natives.toList(), signers.toList(), dexCount, classCount,
            entries.toList(), warnings.distinct(), m?.render().orEmpty(),
            insights(c, perms, apiUses, natives, classCount)
        )
    }

    private fun isLibrary(caller: String, pkg: String) =
        !(pkg.isNotEmpty() && caller.startsWith("$pkg.")) && LIBRARIES.any { caller.startsWith(it) }

    private fun riskOrder(r: String) = when (r) { "critical" -> 0; "high" -> 1; "medium" -> 2; "low" -> 3; "info" -> 4; else -> 5 }

    private fun fullName(pkg: String, n: String) = when {
        n.startsWith(".") -> pkg + n
        '.' !in n && pkg.isNotEmpty() -> "$pkg.$n"
        else -> n
    }

    private fun collectManifest(root: XmlNode, permissions: MutableSet<String>, components: MutableMap<String, Component>) {
        root.walk().forEach { node ->
            if (node.name.startsWith("uses-permission")) node.attrs["name"]?.let { permissions.add(it) }
            val type = if (node.name == "activity-alias") "activity" else node.name
            if (type in setOf("activity", "service", "receiver", "provider")) {
                val name = node.attrs["name"] ?: return@forEach
                if (name.startsWith("@")) return@forEach
                val filters = node.children.filter { it.name == "intent-filter" }
                val actions = filters.flatMap { f -> f.children.filter { it.name == "action" }.mapNotNull { it.attrs["name"] } }
                val exported = node.attrs["exported"]?.let { it == "true" } ?: filters.isNotEmpty()
                components.putIfAbsent("$type:$name", Component(name, type, exported, node.attrs["permission"].orEmpty(), actions, node.attrs["authorities"].orEmpty()))
            }
        }
    }

    private fun scanDex(bytes: ByteArray, label: String, c: Collect, warnings: MutableList<String>): Int {
        val dex = Dex(bytes)
        val sdkHits = HashMap<String, Int>()
        for (cls in dex.classNames) {
            var dot = cls.indexOf('.')
            var counted: MutableSet<String>? = null
            while (dot >= 0) {
                sdkPrefixes[cls.substring(0, dot + 1)]?.forEach { id ->
                    // Up to three example classes per network and DEX.
                    if ((counted ?: HashSet<String>().also { counted = it }).add(id) && (sdkHits[id] ?: 0) < 3) {
                        sdkHits.merge(id, 1, Int::plus)
                        c.sdk.getOrPut(id) { LinkedHashSet() }.add(cls)
                    }
                }
                dot = cls.indexOf('.', dot + 1)
            }
        }
        val interesting = HashMap<String, List<Pair<String, String>>>()
        for (s in dex.strings) {
            if (s.length !in 8..4000) continue
            val urls = if ("://" !in s) emptyList() else urlRegex.findAll(s).mapNotNull { m -> host(m.value)?.let { it to m.value.take(300) } }.toList()
            if (urls.isNotEmpty()) {
                interesting[s] = urls
                urls.forEach { (h, u) -> addUrl(c, h, u, label) }
            }
            Secrets.find(s) { c.secrets.getOrPut(it) { LinkedHashSet() }.add(label) }
        }
        for (cls in dex.classNames) {
            val parts = cls.split('.')
            c.packages.merge(if (parts.size > 1) parts.dropLast(1).take(3).joinToString(".") else "(默认包)", 1, Int::plus)
            if (parts.last().substringBefore('$').length <= 2) c.shortNames++
        }
        for (s in dex.strings) if (s.length in 7..21) ipRegex.matchEntire(s)?.let { match ->
            if (match.groupValues.drop(1).take(4).all { it.toInt() <= 255 } && !s.startsWith("0.")) c.ips.getOrPut(s) { LinkedHashSet() }.add(label)
        }
        dex.scan(
            wantMethod = { it in apiIndex },
            wantString = { it in interesting },
            onCall = {
                c.calls.getOrPut(it.target) { LinkedHashSet() }.add(it.caller)
                c.callCount.merge(it.target, 1, Int::plus)
            },
            onString = { x -> interesting[x.target]?.forEach { (h, _) -> c.sources.getOrPut(h) { LinkedHashSet() }.add(x.caller) } }
        )
        if (dex.skippedMethods > 0) warnings.add("$label 有 ${dex.skippedMethods} 个方法无法解析（可能被混淆或加固处理过）。")
        return dex.classNames.size
    }

    private fun deepLinks(root: XmlNode, c: Collect) {
        root.walk().filter { it.name == "activity" || it.name == "activity-alias" }.forEach { a ->
            a.children.filter { it.name == "intent-filter" }.forEach { f ->
                val data = f.children.filter { it.name == "data" }
                val schemes = data.mapNotNull { it.attrs["scheme"] }
                val hosts = data.mapNotNull { it.attrs["host"] }.ifEmpty { listOf("") }
                for (s in schemes) for (h in hosts) if (c.deepLinks.size < 500) c.deepLinks.add("$s://$h → ${a.attrs["name"]}")
            }
        }
    }

    private fun insights(c: Collect, perms: List<Permission>, uses: List<ApiUse>, natives: Set<String>, classes: Int): List<Insight> {
        val out = ArrayList<Insight>()
        val needs = mapOf(
            "读取位置" to listOf("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION"), "发送短信" to listOf("SEND_SMS"),
            "录音 / 相机" to listOf("RECORD_AUDIO", "CAMERA")
        )
        val declared = perms.map { it.name.removePrefix("android.permission.") }.toSet()
        val cross = needs.mapNotNull { (category, wanted) ->
            val called = uses.any { it.category == category }
            val has = wanted.filter { it in declared }
            when {
                has.isNotEmpty() && !called -> "声明了 ${has.joinToString()}，但 DEX 里没找到常见调用点（可能用了反射或本地代码）"
                has.isEmpty() && called -> "代码里有「$category」调用点，但清单未声明相应权限（多半是用不到的库代码）"
                has.isNotEmpty() && called -> "「$category」：权限与调用点都存在"
                else -> null
            }
        }
        if (cross.isNotEmpty()) out.add(Insight("权限与代码对照", cross))
        if (c.deepLinks.isNotEmpty()) out.add(Insight("深链接（可从外部唤起）", c.deepLinks.toList()))
        if (c.ips.isNotEmpty()) out.add(Insight("硬编码 IP（也可能是版本号）", c.ips.entries.take(200).map { "${it.key}  ← ${it.value.joinToString()}" }))
        if (classes > 0) {
            out.add(Insight("混淆程度", listOf("类名长度不超过 2 的占 ${c.shortNames * 100 / classes}%（${c.shortNames} / $classes）")))
            out.add(Insight("代码包分布（前 60）", c.packages.entries.sortedByDescending { it.value }.take(60).map { "${it.key}  ${it.value} 个类" }))
        }
        val plain = c.urls.values.flatten().filter { it.startsWith("http://", true) }
        if (plain.isNotEmpty()) out.add(Insight("明文 HTTP 地址（传输不加密）", plain.take(200)))
        if (c.sizes.isNotEmpty()) out.add(Insight("解压后体积构成", c.sizes.entries.sortedByDescending { it.value }.map { "${it.key}  ${it.value / 1024} KB" }))
        if (natives.isNotEmpty()) out.add(Insight("本地库架构", natives.groupBy { it.split('/').getOrElse(1) { "?" } }.map { (abi, libs) -> "$abi：${libs.joinToString { it.substringAfterLast('/') }}" }))
        return out
    }

    private fun scanText(text: String, label: String, c: Collect) {
        // Only try the regex where "://" appears; most of a binary file never does.
        var at = text.indexOf("://")
        var end = 0
        var seen = 0
        while (at >= 0 && seen < 5000) {
            var start = at
            while (start > end && text[start - 1].let { it in 'a'..'z' || it in 'A'..'Z' }) start--
            urlRegex.matchAt(text, start)?.let { m ->
                seen++
                end = m.range.last + 1
                host(m.value)?.let { addUrl(c, it, m.value.take(300), label) }
            }
            at = text.indexOf("://", maxOf(at + 3, end))
        }
        Secrets.find(text) { c.secrets.getOrPut(it) { LinkedHashSet() }.add(label) }
    }

    private fun addUrl(c: Collect, host: String, url: String, source: String) {
        if (c.urls.size >= MAX_HOSTS && host !in c.urls) return
        c.urls.getOrPut(host) { LinkedHashSet() }.let { if (it.size < 20) it.add(url) }
        c.sources.getOrPut(host) { LinkedHashSet() }.add(source)
    }

    private fun host(url: String): String? {
        val h = url.substringAfter("://").substringBefore('/').substringBefore(':').lowercase().trim('.', '-')
        return h.takeIf { '.' in it && it.length in 4..253 && it !in ignoredHosts }
    }

    private fun sdkAssets(low: String, name: String, c: Collect) {
        for ((asset, id) in sdkAssetNames) if (low.contains(asset)) c.sdk.getOrPut(id) { LinkedHashSet() }.add(name)
    }

    private fun read(zip: ZipFile, e: ZipEntry, limit: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        zip.getInputStream(e).use { Importer.copyLimited(it, out, limit) }
        return out.toByteArray()
    }

    /** Lists signing certificates. This does NOT verify that the signature is valid. */
    private fun signers(file: File, zip: ZipFile): List<Signer> {
        val out = ArrayList<Signer>()
        val factory = CertificateFactory.getInstance("X.509")
        fun signer(scheme: String, der: ByteArray) {
            val cert = factory.generateCertificate(ByteArrayInputStream(der)) as X509Certificate
            out.add(Signer(scheme, cert.subjectX500Principal.name, Importer.hex(MessageDigest.getInstance("SHA-256").digest(cert.encoded))))
        }
        zip.entries().asSequence().filter { it.name.matches(Regex("META-INF/[^/]+\\.(RSA|DSA|EC)")) }.forEach { e ->
            runCatching {
                factory.generateCertificates(ByteArrayInputStream(read(zip, e, MAX_XML))).firstOrNull()?.let { signer("v1", it.encoded) }
            }
        }
        RandomAccessFile(file, "r").use { raf ->
            val tail = ByteArray(minOf(raf.length(), 65557L).toInt())
            raf.seek(raf.length() - tail.size); raf.readFully(tail)
            val le = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
            val eocd = (tail.size - 22 downTo 0).firstOrNull { le.getInt(it) == 0x06054b50 } ?: return out
            val central = le.getInt(eocd + 16).toLong() and 0xffffffffL
            if (central < 32 || central > raf.length()) return out
            val footer = ByteArray(24)
            raf.seek(central - 24); raf.readFully(footer)
            if (String(footer, 8, 16, Charsets.US_ASCII) != "APK Sig Block 42") return out
            val size = ByteBuffer.wrap(footer).order(ByteOrder.LITTLE_ENDIAN).getLong(0)
            if (size < 24 || size > 8L * 1024 * 1024 || size + 8 > central) return out
            val block = ByteArray((size - 24).toInt())
            raf.seek(central - size); raf.readFully(block)
            val b = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN)
            fun ByteBuffer.slice32(): ByteBuffer {
                val n = int
                require(n >= 0 && n <= remaining())
                val s = slice().order(ByteOrder.LITTLE_ENDIAN); s.limit(n); position(position() + n); return s
            }
            while (b.remaining() >= 12) {
                val len = b.long
                if (len < 4 || len > b.remaining()) break
                val next = b.position() + len.toInt()
                val scheme = when (b.int) { 0x7109871a -> "v2"; 0xf05368c0.toInt() -> "v3"; 0x1b93ad61 -> "v3.1"; else -> null }
                if (scheme != null) runCatching {
                    val signedData = b.slice32().slice32().slice32()
                    signedData.slice32() // digests
                    val cert = signedData.slice32().slice32()
                    signer(scheme, ByteArray(cert.remaining()).also { cert.get(it) })
                }
                b.position(next)
            }
        }
        return out
    }

    private val threads = Workers.count()

    private companion object {
        const val MAX_XML = 8L * 1024 * 1024
        const val MAX_DEX = 128L * 1024 * 1024
        const val MAX_SCAN_ENTRY = 48L * 1024 * 1024
        const val MAX_SCAN_TOTAL = 512L * 1024 * 1024
        const val MAX_LISTED = 20_000
        const val MAX_HOSTS = 5_000
        val LIBRARIES = listOf("androidx.", "android.support.", "kotlin.", "kotlinx.", "com.google.", "okhttp3.", "okio.", "org.apache.", "org.jf.", "com.android.")
        val ipRegex = Regex("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})(?::\\d{1,5})?")
        val TEXT = listOf(".json", ".txt", ".js", ".lua", ".xml", ".html", ".properties", ".cfg", ".ini", ".yml", ".yaml")
    }
}

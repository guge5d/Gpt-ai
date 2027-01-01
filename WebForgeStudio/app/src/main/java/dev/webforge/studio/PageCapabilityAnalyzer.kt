package dev.webforge.studio

import org.json.JSONArray
import org.json.JSONObject

data class PageCapabilityReport(
    val inlineScripts: Int,
    val externalScripts: Int,
    val inlineStyleBlocks: Int,
    val stylesheets: Int,
    val inlineStyleAttributes: Int,
    val inlineEventHandlers: Int,
    val forms: Int,
    val passwordFields: Int,
    val frames: Int,
    val downloadLinks: Int,
    val thirdPartyHosts: List<String>,
    val usesWebSocket: Boolean,
    val usesWebAssembly: Boolean,
    val referencesServiceWorker: Boolean,
    val usesEvalLikeCode: Boolean,
    val usesWorkerApis: Boolean,
    val usesWebRtc: Boolean,
    val usesIndexedDb: Boolean,
    val usesDomStorage: Boolean,
    val usesWebGl: Boolean,
    val usesBroadcastChannel: Boolean,
    val usesClipboard: Boolean,
    val usesGeolocation: Boolean,
    val usesMediaDevices: Boolean,
    val usesNotifications: Boolean,
    val usesPaymentRequest: Boolean,
    val usesDeviceApis: Boolean,
    val requestsSensitivePermissions: Boolean,
    val snapshotAvailable: Boolean,
    val scannedCharacters: Int,
    val warnings: List<String>
) {
    fun toJson(): JSONObject = JSONObject()
        .put("analysisType", "bounded-static-html")
        .put("complete", false)
        .put("snapshotAvailable", snapshotAvailable)
        .put("scannedCharacters", scannedCharacters)
        .put("reviewLevel", when {
            !snapshotAvailable -> "无快照，无法判断"
            usesEvalLikeCode || requestsSensitivePermissions || thirdPartyHosts.size >= 5 || inlineEventHandlers >= 10 -> "重点检查"
            (inlineScripts + externalScripts + frames + forms > 0 || usesWorkerApis) -> "存在可执行或交互能力"
            else -> "静态快照未发现明显高风险能力信号"
        })
        .put("inlineScripts", inlineScripts)
        .put("externalScripts", externalScripts)
        .put("inlineStyleBlocks", inlineStyleBlocks)
        .put("stylesheets", stylesheets)
        .put("inlineStyleAttributes", inlineStyleAttributes)
        .put("inlineEventHandlers", inlineEventHandlers)
        .put("forms", forms)
        .put("passwordFields", passwordFields)
        .put("frames", frames)
        .put("downloadLinks", downloadLinks)
        .put("thirdPartyHosts", JSONArray(thirdPartyHosts))
        .put("usesWebSocket", usesWebSocket)
        .put("usesWebAssembly", usesWebAssembly)
        .put("referencesServiceWorker", referencesServiceWorker)
        .put("usesEvalLikeCode", usesEvalLikeCode)
        .put("usesWorkerApis", usesWorkerApis)
        .put("usesWebRtc", usesWebRtc)
        .put("usesIndexedDb", usesIndexedDb)
        .put("usesDomStorage", usesDomStorage)
        .put("usesWebGl", usesWebGl)
        .put("usesBroadcastChannel", usesBroadcastChannel)
        .put("usesClipboard", usesClipboard)
        .put("usesGeolocation", usesGeolocation)
        .put("usesMediaDevices", usesMediaDevices)
        .put("usesNotifications", usesNotifications)
        .put("usesPaymentRequest", usesPaymentRequest)
        .put("usesDeviceApis", usesDeviceApis)
        .put("requestsSensitivePermissions", requestsSensitivePermissions)
        .put("warnings", JSONArray(warnings))

    companion object {
        private val scriptTagPattern = Regex("""(?is)<script\b([^>]*)>""")
        private val scriptSourcePattern = Regex("""(?i)\bsrc\s*=""")

        private fun originOf(raw: String): String? = runCatching {
            val uri = java.net.URI(raw)
            val scheme = uri.scheme?.lowercase(java.util.Locale.ROOT) ?: return null
            if (scheme != "http" && scheme != "https") return null
            val authority = uri.rawAuthority?.substringAfterLast('@') ?: return null
            val rawHost = when {
                authority.startsWith("[") -> authority.substringBefore("]") + "]"
                authority.count { it == ':' } == 1 -> authority.substringBeforeLast(':')
                else -> authority
            }
            val host = rawHost.removePrefix("[").removeSuffix("]").lowercase(java.util.Locale.ROOT)
            val canonicalHost = if (host.contains(":")) "[$host]" else java.net.IDN.toASCII(host, java.net.IDN.USE_STD3_ASCII_RULES).lowercase(java.util.Locale.ROOT)
            val portText = when {
                authority.startsWith("[") -> authority.substringAfter("]", "").removePrefix(":").takeIf { it.isNotEmpty() }
                authority.count { it == ':' } == 1 -> authority.substringAfterLast(':')
                else -> null
            }
            val port = uri.port.takeIf { it >= 0 } ?: portText?.toIntOrNull() ?: -1
            if (portText != null && port == -1) return null
            if (port !in -1..65535) return null
            val defaultPort = port == -1 || (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
            "$scheme://$canonicalHost" + if (defaultPort) "" else ":$port"
        }.getOrNull()

        fun analyze(html: String, pageUrl: String, effectiveOrigin: String? = null): PageCapabilityReport {
            val base = originOf(effectiveOrigin ?: pageUrl)
            var inlineScripts = 0
            var externalScripts = 0
            scriptTagPattern.findAll(html).forEach { match ->
                if (scriptSourcePattern.containsMatchIn(match.groupValues[1])) externalScripts++ else inlineScripts++
            }
            val styles = Regex("""(?is)<style\b""").findAll(html).count()
            val links = Regex("""(?is)<link\b[^>]*rel\s*=\s*['"][^'"]*stylesheet""").findAll(html).count()
            val inlineStyles = Regex("""(?is)\sstyle\s*=""").findAll(html).count()
            val inlineEvents = Regex("""(?is)\son[a-z]+\s*=""").findAll(html).count()
            val forms = Regex("""(?is)<form\b""").findAll(html).count()
            val passwords = Regex("""(?is)<input\b[^>]*type\s*=\s*['"]?password""").findAll(html).count()
            val frames = Regex("""(?is)<(?:iframe|frame)\b""").findAll(html).count()
            val downloads = Regex("""(?is)<a\b[^>]*\bdownload(?:\s|=|>)""").findAll(html).count()
            val hostCandidates = mutableListOf<String>()
            Regex("""(?is)(?:src|href|action|formaction|poster|data)\s*=\s*['"](https?://[^'"/#?]+)""").findAll(html).take(100).forEach { hostCandidates += it.groupValues[1] }
            Regex("""(?is)(?:fetch|import|Worker|SharedWorker|WebSocket)\s*\(\s*['"]((?:https?|wss?)://[^'"/#?]+)""").findAll(html).take(100).forEach { hostCandidates += it.groupValues[1] }
            Regex("""(?is)url\(\s*['"]?(https?://[^)'"]+)""").findAll(html).take(100).forEach { hostCandidates += it.groupValues[1] }
            val hosts = hostCandidates.mapNotNull { raw ->
                val normalized = raw.replaceFirst(Regex("""(?i)^wss://"""), "https://").replaceFirst(Regex("""(?i)^ws://"""), "http://")
                originOf(normalized)
            }.filter { it != base }.distinct().take(50)
            val serviceWorker = Regex("""(?is)navigator\.serviceWorker|serviceWorker\.register""").containsMatchIn(html)
            val evalLike = Regex("""(?is)\b(eval|new\s+Function)\s*\(""").containsMatchIn(html)
            val workers = Regex("""(?is)\bnew\s+(?:Shared)?Worker\s*\(""").containsMatchIn(html)
            val webRtc = Regex("""(?is)\bRTCPeerConnection\b|\bgetUserMedia\b""").containsMatchIn(html)
            val indexedDb = Regex("""(?is)\bindexedDB\b""").containsMatchIn(html)
            val domStorage = Regex("""(?is)\b(localStorage|sessionStorage)\b""").containsMatchIn(html)
            val webGl = Regex("""(?is)\bWebGL(?:2)?RenderingContext\b|\bgetContext\s*\(\s*['"]webgl""").containsMatchIn(html)
            val broadcast = Regex("""(?is)\bBroadcastChannel\b""").containsMatchIn(html)
            val clipboard = Regex("""(?is)navigator\.clipboard""").containsMatchIn(html)
            val geolocation = Regex("""(?is)navigator\.geolocation""").containsMatchIn(html)
            val mediaDevices = Regex("""(?is)navigator\.mediaDevices|getUserMedia""").containsMatchIn(html)
            val notifications = Regex("""(?is)Notification\.requestPermission|new\s+Notification""").containsMatchIn(html)
            val payment = Regex("""(?is)\bPaymentRequest\b""").containsMatchIn(html)
            val deviceApis = Regex("""(?is)navigator\.(bluetooth|usb|serial|hid|nfc|credentials|wakeLock)|showOpenFilePicker|showSaveFilePicker|requestMIDIAccess""").containsMatchIn(html)
            val websocket = Regex("""(?is)\bWebSocket\s*\(""").containsMatchIn(html)
            val webAssembly = Regex("""(?is)\bWebAssembly\b""").containsMatchIn(html)
            val sensitivePermissions = clipboard || geolocation || mediaDevices || notifications || payment || deviceApis
            val warnings = mutableListOf<String>()
            if (html.isBlank()) warnings += "当前没有可分析的 HTML 快照；未发现信号不能视为没有风险。"
            if (inlineScripts + externalScripts > 0) warnings += "页面包含 JavaScript；静态扫描不能证明脚本行为安全。"
            if (inlineEvents > 0) warnings += "发现内联事件处理器，禁用脚本后相关交互可能失效。"
            if (frames > 0) warnings += "页面包含 iframe/frame，子页面具有独立来源与权限边界。"
            if (hosts.isNotEmpty()) warnings += "发现第三方来源：${hosts.size} 个；静态 URL 统计不等于实际请求统计。"
            if (forms > 0) warnings += "页面包含表单；提交可能向远端发送用户输入。"
            if (passwords > 0) warnings += "发现密码输入框；导出时会遮蔽 input value，但页面可见信息仍需人工复核。"
            if (serviceWorker || workers) warnings += "页面引用 Service Worker 或 Worker 能力。"
            if (evalLike) warnings += "发现 eval/Function 类动态代码入口。"
            if (sensitivePermissions) warnings += "发现剪贴板、地理位置、媒体设备、通知、支付或其他设备能力 API 引用；是否实际获权仍由 WebView/系统权限控制。"
            if (websocket || webAssembly || webRtc || indexedDb || domStorage || webGl || broadcast || downloads > 0) warnings += "页面引用网络连接、存储、图形、实时通信或下载能力；静态引用不等于实际使用。"
            return PageCapabilityReport(
                inlineScripts = inlineScripts,
                externalScripts = externalScripts,
                inlineStyleBlocks = styles,
                stylesheets = links,
                inlineStyleAttributes = inlineStyles,
                inlineEventHandlers = inlineEvents,
                forms = forms,
                passwordFields = passwords,
                frames = frames,
                downloadLinks = downloads,
                thirdPartyHosts = hosts,
                usesWebSocket = websocket,
                usesWebAssembly = webAssembly,
                referencesServiceWorker = serviceWorker,
                usesEvalLikeCode = evalLike,
                usesWorkerApis = workers,
                usesWebRtc = webRtc,
                usesIndexedDb = indexedDb,
                usesDomStorage = domStorage,
                usesWebGl = webGl,
                usesBroadcastChannel = broadcast,
                usesClipboard = clipboard,
                usesGeolocation = geolocation,
                usesMediaDevices = mediaDevices,
                usesNotifications = notifications,
                usesPaymentRequest = payment,
                usesDeviceApis = deviceApis,
                requestsSensitivePermissions = sensitivePermissions,
                snapshotAvailable = html.isNotBlank(),
                scannedCharacters = html.length,
                warnings = warnings
            )
        }
    }
}


package dev.webforge.studio

import org.json.JSONArray
import org.json.JSONObject

data class PageCapabilityReport(
    val inlineScripts: Int,
    val externalScripts: Int,
    val inlineStyleBlocks: Int,
    val stylesheets: Int,
    val inlineEventHandlers: Int,
    val forms: Int,
    val frames: Int,
    val thirdPartyHosts: List<String>,
    val usesWebSocket: Boolean,
    val usesWebAssembly: Boolean,
    val referencesServiceWorker: Boolean,
    val usesEvalLikeCode: Boolean,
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
            inlineScripts + externalScripts + frames + forms > 0 -> "存在可执行或交互能力"
            else -> "静态快照未发现明显能力信号"
        })
        .put("inlineScripts", inlineScripts)
        .put("externalScripts", externalScripts)
        .put("inlineStyleBlocks", inlineStyleBlocks)
        .put("stylesheets", stylesheets)
        .put("inlineEventHandlers", inlineEventHandlers)
        .put("forms", forms)
        .put("frames", frames)
        .put("thirdPartyHosts", JSONArray(thirdPartyHosts))
        .put("usesWebSocket", usesWebSocket)
        .put("usesWebAssembly", usesWebAssembly)
        .put("referencesServiceWorker", referencesServiceWorker)
        .put("usesEvalLikeCode", usesEvalLikeCode)
        .put("requestsSensitivePermissions", requestsSensitivePermissions)
        .put("warnings", JSONArray(warnings))

    companion object {
        fun analyze(html: String, pageUrl: String): PageCapabilityReport {
            val base = SiteOrigin.fromUrl(pageUrl)
            val scripts = Regex("""(?is)<script\b([^>]*)>(.*?)</script\s*>""").findAll(html).toList()
            val styles = Regex("""(?is)<style\b""").findAll(html).count()
            val links = Regex("""(?is)<link\b[^>]*rel\s*=\s*['"][^'"]*stylesheet""").findAll(html).count()
            val inlineEvents = Regex("""(?is)\son[a-z]+\s*=""").findAll(html).count()
            val forms = Regex("""(?is)<form\b""").findAll(html).count()
            val frames = Regex("""(?is)<(?:iframe|frame)\b""").findAll(html).count()
            val hosts = Regex("""(?is)(?:src|href)\s*=\s*['"](https?://[^'"/#?]+)""").findAll(html)
                .mapNotNull { SiteOrigin.fromUrl(it.groupValues[1]) }
                .filter { it != base }
                .distinct().take(50).toList()
            val serviceWorker = Regex("""(?is)navigator\.serviceWorker|serviceWorker\.register""").containsMatchIn(html)
            val evalLike = Regex("""(?is)\b(eval|new\s+Function)\s*\(""").containsMatchIn(html)
            val sensitivePermissions = Regex("""(?is)getUserMedia|geolocation\.getCurrentPosition|Notification\.requestPermission|navigator\.clipboard|PaymentRequest""").containsMatchIn(html)
            val warnings = mutableListOf<String>()
            if (html.isBlank()) warnings += "当前没有可分析的 HTML 快照；未发现信号不能视为没有风险。"
            if (scripts.isNotEmpty()) warnings += "页面包含 JavaScript；静态扫描不能证明脚本行为安全。"
            if (inlineEvents > 0) warnings += "发现内联事件处理器，禁用脚本后相关交互可能失效。"
            if (frames > 0) warnings += "页面包含 iframe/frame，子页面具有独立来源与权限边界。"
            if (hosts.isNotEmpty()) warnings += "发现第三方来源：${hosts.size} 个；静态 URL 统计不等于实际请求统计。"
            if (forms > 0) warnings += "页面包含表单；提交可能向远端发送用户输入。"
            if (serviceWorker) warnings += "页面引用 Service Worker 注册能力。"
            if (evalLike) warnings += "发现 eval/Function 类动态代码入口。"
            if (sensitivePermissions) warnings += "发现敏感权限或设备能力 API 引用；是否实际获权仍由 WebView/系统权限控制。"
            return PageCapabilityReport(
                inlineScripts = scripts.count { !Regex("""(?i)\bsrc\s*=""").containsMatchIn(it.groupValues[1]) },
                externalScripts = scripts.count { Regex("""(?i)\bsrc\s*=""").containsMatchIn(it.groupValues[1]) },
                inlineStyleBlocks = styles,
                stylesheets = links,
                inlineEventHandlers = inlineEvents,
                forms = forms,
                frames = frames,
                thirdPartyHosts = hosts,
                usesWebSocket = Regex("""(?i)\bWebSocket\s*\(""").containsMatchIn(html),
                usesWebAssembly = Regex("""(?i)\bWebAssembly\b""").containsMatchIn(html),
                referencesServiceWorker = serviceWorker,
                usesEvalLikeCode = evalLike,
                requestsSensitivePermissions = sensitivePermissions,
                snapshotAvailable = html.isNotBlank(),
                scannedCharacters = html.length,
                warnings = warnings
            )
        }
    }
}

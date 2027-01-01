package dev.apkworkbench.core

object Html {
    fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
}

data class VersionDiff(val title: String, val added: List<String>, val removed: List<String>)

object Reports {
    fun diff(old: Analysis, new: Analysis): List<VersionDiff> {
        fun d(title: String, f: (Analysis) -> List<String>): VersionDiff {
            val a = f(old).toSet(); val b = f(new).toSet()
            return VersionDiff(title, (b - a).sorted(), (a - b).sorted())
        }
        return listOf(
            d("权限") { x -> x.permissions.map { it.name } },
            d("导出组件") { x -> x.components.filter { it.exported }.map { "${it.type} ${it.name}" } },
            d("网络主机") { x -> x.endpoints.map { it.host } },
            d("敏感 API") { x -> x.apiUses.map { it.api } },
            d("广告/统计 SDK") { x -> x.sdks.map { it.name } },
            d("本地库") { x -> x.nativeLibs },
            d("签名证书") { x -> x.signers.map { it.sha256 } }
        )
    }

    private data class Section(val title: String, val rows: List<String>)

    private fun sections(a: Analysis, evidence: List<Evidence>, notes: String): List<Section> = listOf(
        Section("基本信息", listOf(
            "文件：${a.name}", "格式：${a.format}（${a.parts.size} 个部分）", "大小：${a.size} 字节", "SHA-256：${a.sha256}",
            "包名：${a.packageName}", "版本：${a.versionName} (${a.versionCode})", "minSdk / targetSdk：${a.minSdk} / ${a.targetSdk}",
            "DEX：${a.dexCount} 个，类：${a.classCount}"
        )),
        Section("风险发现", a.findings.map { "[${it.severity}] ${it.title} — ${it.detail}" + it.locations.take(5).joinToString("") { l -> "\n    $l" } }),
        Section("权限", a.permissions.map { "[${it.risk}] ${it.name} — ${it.label}" }),
        Section("组件", a.components.map { "${it.type} ${it.name}${if (it.exported) "（导出）" else ""}" }),
        Section("敏感 API 调用点", a.apiUses.map { "${it.category}: ${it.api} × ${it.count}" + it.callers.take(8).joinToString("") { c -> "\n    $c" } }),
        Section("网络主机", a.endpoints.map { "${it.host}（来源：${it.sources.take(3).joinToString()}）" }),
        Section("广告/统计 SDK", a.sdks.map { "${it.name} ${it.company}" }),
        Section("签名证书（仅列出，未验证签名有效性）", a.signers.map { "${it.scheme} ${it.subject}\n    ${it.sha256}" }),
        Section("静态与运行时/网页证据的主机匹配", Correlator.correlate(a.endpoints, evidence).map { "${it.host}：${it.evidence.size} 条证据" }),
        Section("证据时间线（最近 200 条，共 ${evidence.size} 条）", evidence.takeLast(200).map { "${time(it.timestamp)} [${it.source}] ${it.category} ${it.title}" }),
        Section("备注", if (notes.isBlank()) emptyList() else listOf(notes)),
        Section("分析限制", a.warnings + "静态引用不等于运行时执行；混淆、加固和动态下发的内容可能漏检。")
    )

    private fun time(ms: Long) = if (ms <= 0) "-" else java.time.Instant.ofEpochMilli(ms).toString()

    fun markdown(a: Analysis, evidence: List<Evidence>, notes: String): String = buildString {
        append("# APK 分析报告\n\n")
        sections(a, evidence, notes).forEach { s ->
            append("## ${s.title}\n\n")
            // Indented code blocks keep untrusted strings from being rendered as Markdown/HTML.
            if (s.rows.isEmpty()) append("无\n\n")
            else { s.rows.forEach { row -> row.split('\n').forEach { append("    ").append(it.replace("\r", "")).append('\n') } }; append('\n') }
        }
    }

    fun html(a: Analysis, evidence: List<Evidence>, notes: String): String = buildString {
        append("<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">")
        append("<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'\">")
        append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>${Html.escape(a.name)}</title>")
        append("<style>body{font-family:sans-serif;max-width:900px;margin:auto;padding:16px}pre{white-space:pre-wrap;word-break:break-all;background:#f4f4f6;padding:10px;border-radius:8px}</style></head><body>")
        append("<h1>APK 分析报告</h1>")
        sections(a, evidence, notes).forEach { s ->
            append("<h2>").append(Html.escape(s.title)).append("</h2>")
            if (s.rows.isEmpty()) append("<p>无</p>")
            else append("<pre>").append(Html.escape(s.rows.joinToString("\n"))).append("</pre>")
        }
        append("</body></html>")
    }

    fun json(a: Analysis, evidence: List<Evidence>, notes: String): String = Json.write(
        mapOf("analysis" to a.toMap(), "evidence" to evidence.map { it.toMap() }, "notes" to notes)
    )

    /** Endpoints, API call sites and evidence in one table; guards against spreadsheet formula injection. */
    fun csv(a: Analysis, evidence: List<Evidence>): String {
        fun cell(s: String): String {
            val safe = if (s.isNotEmpty() && s[0] in "=+-@\t\r") "'$s" else s
            return "\"" + safe.replace("\"", "\"\"") + "\""
        }
        val rows = ArrayList<List<String>>()
        rows.add(listOf("类型", "项目", "详情", "来源", "时间"))
        a.endpoints.forEach { rows.add(listOf("主机", it.host, it.urls.joinToString(" "), it.sources.joinToString(" "), "")) }
        a.apiUses.forEach { u -> u.callers.forEach { rows.add(listOf("API", u.api, u.category, it, "")) } }
        evidence.forEach { rows.add(listOf("证据", it.title, it.detail, it.source, time(it.timestamp))) }
        return "\uFEFF" + rows.joinToString("\r\n") { r -> r.joinToString(",", transform = ::cell) }
    }

    /** The JSON shape LiveTrace's StaticReportAnalyzer reads (packageName, domains, components). */
    fun liveTrace(a: Analysis): String = Json.write(mapOf(
        "packageName" to a.packageName,
        "domains" to a.endpoints.map { it.host },
        "components" to a.components.map { mapOf("name" to it.name, "type" to it.type, "exported" to it.exported, "authority" to it.authority, "actions" to it.actions) }
    ))
}

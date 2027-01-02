package dev.apkworkbench.core

data class Permission(val name: String, val label: String, val risk: String, val explain: String)
data class Component(val name: String, val type: String, val exported: Boolean, val permission: String, val actions: List<String>, val authority: String)
data class Finding(val severity: String, val title: String, val detail: String, val locations: List<String>)
data class Endpoint(val host: String, val urls: List<String>, val sources: List<String>)
data class ApiUse(val category: String, val api: String, val count: Int, val callers: List<String>)
data class Sdk(val name: String, val company: String, val evidence: List<String>)
data class Signer(val scheme: String, val subject: String, val sha256: String)
data class Insight(val title: String, val rows: List<String>)

data class Analysis(
    val name: String, val sha256: String, val format: String, val size: Long, val analyzedAt: Long,
    val packageName: String, val versionName: String, val versionCode: String, val minSdk: String, val targetSdk: String,
    val parts: List<String>, val permissions: List<Permission>, val components: List<Component>,
    val findings: List<Finding>, val endpoints: List<Endpoint>, val apiUses: List<ApiUse>,
    val sdks: List<Sdk>, val nativeLibs: List<String>, val signers: List<Signer>,
    val dexCount: Int, val classCount: Int, val entries: List<String>, val warnings: List<String>, val manifestXml: String, val insights: List<Insight> = emptyList()
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "schema" to SCHEMA, "name" to name, "sha256" to sha256, "format" to format, "size" to size, "analyzedAt" to analyzedAt,
        "packageName" to packageName, "versionName" to versionName, "versionCode" to versionCode, "minSdk" to minSdk, "targetSdk" to targetSdk,
        "parts" to parts,
        "permissions" to permissions.map { mapOf("name" to it.name, "label" to it.label, "risk" to it.risk, "explain" to it.explain) },
        "components" to components.map { mapOf("name" to it.name, "type" to it.type, "exported" to it.exported, "permission" to it.permission, "actions" to it.actions, "authority" to it.authority) },
        "findings" to findings.map { mapOf("severity" to it.severity, "title" to it.title, "detail" to it.detail, "locations" to it.locations) },
        "endpoints" to endpoints.map { mapOf("host" to it.host, "urls" to it.urls, "sources" to it.sources) },
        "apiUses" to apiUses.map { mapOf("category" to it.category, "api" to it.api, "count" to it.count, "callers" to it.callers) },
        "sdks" to sdks.map { mapOf("name" to it.name, "company" to it.company, "evidence" to it.evidence) },
        "nativeLibs" to nativeLibs,
        "signers" to signers.map { mapOf("scheme" to it.scheme, "subject" to it.subject, "sha256" to it.sha256) },
        "dexCount" to dexCount, "classCount" to classCount, "entries" to entries, "warnings" to warnings, "manifestXml" to manifestXml,
        "insights" to insights.map { mapOf("title" to it.title, "rows" to it.rows) }
    )

    companion object {
        const val SCHEMA = "apkworkbench.analysis.v1"

        fun fromMap(m: Map<*, *>): Analysis {
            require(m.str("schema") == SCHEMA) { "不支持的分析数据版本" }
            return Analysis(
                m.str("name"), m.str("sha256"), m.str("format"), m.num("size"), m.num("analyzedAt"),
                m.str("packageName"), m.str("versionName"), m.str("versionCode"), m.str("minSdk"), m.str("targetSdk"),
                m.strs("parts"),
                m.maps("permissions").map { Permission(it.str("name"), it.str("label"), it.str("risk"), it.str("explain")) },
                m.maps("components").map { Component(it.str("name"), it.str("type"), it["exported"] == true, it.str("permission"), it.strs("actions"), it.str("authority")) },
                m.maps("findings").map { Finding(it.str("severity"), it.str("title"), it.str("detail"), it.strs("locations")) },
                m.maps("endpoints").map { Endpoint(it.str("host"), it.strs("urls"), it.strs("sources")) },
                m.maps("apiUses").map { ApiUse(it.str("category"), it.str("api"), it.num("count").toInt(), it.strs("callers")) },
                m.maps("sdks").map { Sdk(it.str("name"), it.str("company"), it.strs("evidence")) },
                m.strs("nativeLibs"),
                m.maps("signers").map { Signer(it.str("scheme"), it.str("subject"), it.str("sha256")) },
                m.num("dexCount").toInt(), m.num("classCount").toInt(), m.strs("entries"), m.strs("warnings"), m.str("manifestXml"),
                m.maps("insights").map { Insight(it.str("title"), it.strs("rows")) }
            )
        }
    }
}

/** Plain Chinese for the severity keys that are stored in projects and machine-readable exports. */
fun riskLabel(key: String) = when (key) {
    "critical" -> "很高"; "high" -> "高"; "medium" -> "中"; "low" -> "低"; "info" -> "提示"; else -> "未收录"
}

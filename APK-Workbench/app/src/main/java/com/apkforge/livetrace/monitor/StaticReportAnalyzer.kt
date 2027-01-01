package com.apkforge.livetrace.monitor

import com.apkforge.livetrace.model.RuntimeEvent
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Tolerant reader for APKForge JSON reports. It extracts only explicit fields and never invents runtime observations. */
object StaticReportAnalyzer {
    data class Component(val name: String, val type: String, val exported: Boolean?, val authority: String?, val actions: List<String>)
    data class Report(val packageName: String?, val domains: Set<String>, val components: List<Component>, val warnings: List<String>)
    data class Link(val kind: String, val subject: String, val staticEvidence: String, val runtimeEventId: String?, val runtimeEvidence: String?, val confidence: String, val note: String)
    data class Correlation(val report: Report, val links: List<Link>, val unmatchedDomains: List<String>, val unmatchedComponents: List<String>)

    fun parse(root: JSONObject): Report {
        val strings = mutableListOf<Pair<String, String>>()
        val objects = mutableListOf<JSONObject>()
        walk(root, "", strings, objects, 0)
        fun first(vararg keys: String): String? = strings.firstOrNull { (path, value) ->
            val key = path.substringAfterLast('.').lowercase(Locale.ROOT)
            keys.any { key == it.lowercase(Locale.ROOT) } && value.isNotBlank()
        }?.second
        val pkg = first("packageName", "package", "applicationId")
        val domainRegex = Regex("(?i)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,}")
        val domains = linkedSetOf<String>()
        strings.forEach { (path, value) ->
            if (path.lowercase(Locale.ROOT).contains("domain") || path.lowercase(Locale.ROOT).contains("host"))
                domainRegex.findAll(value).forEach { domains += it.value.lowercase(Locale.ROOT).trimEnd('.') }
        }
        val components = linkedMapOf<String, Component>()
        objects.forEach { o ->
            val name = o.optString("name").ifBlank { o.optString("className") }.ifBlank { o.optString("componentName") }
            val type = o.optString("type").ifBlank { o.optString("kind") }
            if (name.contains('.') && type.lowercase(Locale.ROOT) in setOf("activity", "service", "receiver", "provider")) {
                val actions = mutableListOf<String>()
                val actionValue = o.opt("actions")
                if (actionValue is JSONArray) for (i in 0 until actionValue.length()) actions += actionValue.optString(i)
                else if (actionValue is String && actionValue.isNotBlank()) actions += actionValue
                components[name] = Component(name, type, if (o.has("exported")) o.optBoolean("exported") else null,
                    o.optString("authority").takeIf { it.isNotBlank() && it != "null" }, actions)
            }
        }
        val warnings = mutableListOf<String>()
        if (pkg == null) warnings += "未识别包名字段；不会猜测目标包名。"
        if (domains.isEmpty()) warnings += "未从显式域名字段提取到域名。"
        if (components.isEmpty()) warnings += "未识别组件数组；请确认报告包含组件清单。"
        return Report(pkg, domains, components.values.toList(), warnings)
    }

    fun correlate(report: Report, events: List<RuntimeEvent>): Correlation {
        val links = mutableListOf<Link>()
        val dnsEvents = events.filter { it.category == "dns_query" }
        report.domains.forEach { domain ->
            val hit = dnsEvents.firstOrNull { ev -> domainFrom(ev.detail)?.let { it == domain || it.endsWith(".$domain") || domain.endsWith(".$it") } == true }
            if (hit != null) links += Link("domain", domain, "APK 静态报告显式提取", hit.id, hit.detail, "observed_match", "抓包 DNS 查询与静态域名匹配；不代表 HTTPS 请求成功或由特定组件发起。")
        }
        val packageEvents = events.filter { it.packageName != null && report.packageName != null && it.packageName == report.packageName }
        if (report.packageName != null && packageEvents.isNotEmpty()) {
            packageEvents.filter { it.category != "component_start" }.forEach { ev ->
                links += Link("package_activity", report.packageName, "APK 静态报告包名", ev.id, ev.detail, "observed_package_match", "仅证明系统日志或系统活动记录出现该包；不证明某个特定组件执行。")
            }
        }
        val componentEvents = events.filter { it.category == "component_start" && it.packageName == report.packageName }
        report.components.forEach { component ->
            val shortName = component.name.removePrefix((report.packageName ?: "") + ".")
            val hit = componentEvents.firstOrNull { ev ->
                val detail = ev.detail
                detail.contains("${report.packageName}/.$shortName") || detail.contains("${report.packageName}/${component.name}") ||
                    detail.contains("ComponentInfo{${report.packageName}/${component.name}}")
            }
            if (hit != null) links += Link("component", component.name, "APK 静态组件声明 (${component.type})", hit.id, hit.detail,
                "observed_component_start", "系统日志明确记录该组件启动；这不证明其后续业务逻辑成功或持续运行。")
        }
        val matched = links.filter { it.kind == "domain" }.map { it.subject }.toSet()
        val matchedComponents = links.filter { it.kind == "component" }.map { it.subject }.toSet()
        return Correlation(report, links, report.domains.filterNot { it in matched }, report.components.map { it.name }.filterNot { it in matchedComponents })
    }

    fun toJson(c: Correlation): JSONObject = JSONObject().apply {
        put("schema", "apkforge.livetrace.correlation.v1")
        put("generatedAt", System.currentTimeMillis())
        put("packageName", c.report.packageName ?: JSONObject.NULL)
        put("staticDomainCount", c.report.domains.size); put("staticComponentCount", c.report.components.size)
        put("linkCount", c.links.size)
        put("links", JSONArray().apply { c.links.forEach { l -> put(JSONObject().apply {
            put("kind", l.kind); put("subject", l.subject); put("staticEvidence", l.staticEvidence)
            put("runtimeEventId", l.runtimeEventId ?: JSONObject.NULL); put("runtimeEvidence", l.runtimeEvidence ?: JSONObject.NULL)
            put("confidence", l.confidence); put("note", l.note)
        }) } })
        put("unmatchedDomains", JSONArray(c.unmatchedDomains)); put("unmatchedComponents", JSONArray(c.unmatchedComponents))
        put("warnings", JSONArray(c.report.warnings))
        put("limitations", JSONArray(listOf("静态声明不等于运行时执行。", "PCAP DNS 匹配不等于应用 UID 归属。", "没有组件级运行时事件时，不建立组件执行关联。")))
    }

    private fun domainFrom(detail: String): String? = Regex("(?i)(?:[a-z0-9-]+\\.)+[a-z]{2,}").find(detail)?.value?.lowercase(Locale.ROOT)
    private fun walk(value: Any?, path: String, strings: MutableList<Pair<String, String>>, objects: MutableList<JSONObject>, depth: Int) {
        if (depth > 32 || value == null) return
        when (value) {
            is JSONObject -> {
                objects += value
                val keys = value.keys()
                while (keys.hasNext()) { val key = keys.next(); walk(value.opt(key), if (path.isEmpty()) key else "$path.$key", strings, objects, depth + 1) }
            }
            is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i), "$path[$i]", strings, objects, depth + 1)
            is String -> strings += path to value
        }
    }
}

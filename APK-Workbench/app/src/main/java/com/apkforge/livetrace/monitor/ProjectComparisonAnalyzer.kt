package com.apkforge.livetrace.monitor

import com.apkforge.livetrace.data.InvestigationTarget
import com.apkforge.livetrace.model.RuntimeEvent
import org.json.JSONArray
import org.json.JSONObject

/** Cross-target comparison is limited to explicitly imported static fields and observed DNS text. */
object ProjectComparisonAnalyzer {
    data class TargetInput(val target: InvestigationTarget, val report: StaticReportAnalyzer.Report)
    data class SharedItem(val value: String, val packageNames: List<String>, val targetLabels: List<String>)
    data class PairOverlap(val leftTarget: String, val rightTarget: String, val sharedDomains: Int, val sharedComponents: Int)
    data class DomainObservation(val domain: String, val eventIds: List<String>, val note: String)
    data class PackageActivityObservation(val packageName: String, val targetLabels: List<String>, val eventIds: List<String>, val categories: Map<String, Int>)
    data class Result(
        val targetCount: Int,
        val sharedDomains: List<SharedItem>,
        val sharedComponents: List<SharedItem>,
        val pairOverlaps: List<PairOverlap>,
        val packageActivityObservations: List<PackageActivityObservation>,
        val domainObservations: List<DomainObservation>,
        val limitations: List<String>
    )

    fun analyze(inputs: List<TargetInput>, events: List<RuntimeEvent>): Result {
        val valid = inputs.distinctBy { it.target.id }
        val domains = linkedMapOf<String, MutableList<InvestigationTarget>>()
        val components = linkedMapOf<String, MutableList<InvestigationTarget>>()
        valid.forEach { input ->
            input.report.domains.forEach { value -> domains.getOrPut(value.lowercase()) { mutableListOf() }.add(input.target) }
            input.report.components.forEach { component -> components.getOrPut(component.name) { mutableListOf() }.add(input.target) }
        }
        fun shared(source: Map<String, List<InvestigationTarget>>) = source.entries
            .filter { it.value.map(InvestigationTarget::id).distinct().size > 1 }
            .map { (value, targets) -> SharedItem(value, targets.mapNotNull { it.packageName }.distinct(), targets.map { it.label }.distinct()) }
            .sortedWith(compareByDescending<SharedItem> { it.targetLabels.size }.thenBy { it.value })
        val sharedDomains = shared(domains)
        val sharedComponents = shared(components)
        val pairs = mutableListOf<PairOverlap>()
        for (i in valid.indices) for (j in i + 1 until valid.size) {
            val left = valid[i]
            val right = valid[j]
            val commonDomains = left.report.domains.intersect(right.report.domains).size
            val commonComponents = left.report.components.map { it.name }.toSet().intersect(right.report.components.map { it.name }.toSet()).size
            if (commonDomains > 0 || commonComponents > 0) {
                val leftName = (left.report.packageName ?: left.target.label) + "#" + left.target.id.take(6)
                val rightName = (right.report.packageName ?: right.target.label) + "#" + right.target.id.take(6)
                pairs += PairOverlap(leftName, rightName, commonDomains, commonComponents)
            }
        }
        val packageActivity = valid.distinctBy { it.report.packageName ?: it.target.id }.mapNotNull { input ->
            val pkg = input.report.packageName ?: return@mapNotNull null
            val hits = events.filter { it.packageName == pkg }
            if (hits.isEmpty()) null else PackageActivityObservation(
                pkg, listOf(input.target.label), hits.map { it.id }.distinct(), hits.groupingBy { it.category }.eachCount()
            )
        }
        val dnsEvents = events.filter { it.category == "dns_query" }
        val observed = domains.keys.sorted().mapNotNull { domain ->
            val hits = dnsEvents.filter { event -> domainFrom(event.detail)?.let { it == domain || it.endsWith(".$domain") || domain.endsWith(".$it") } == true }
            if (hits.isEmpty()) null else DomainObservation(domain, hits.map { it.id }.distinct(),
                "项目采集材料中观察到匹配 DNS 查询；PCAP 本身无法证明该查询属于上述任何一个 APK。")
        }
        return Result(valid.size, sharedDomains, sharedComponents, pairs, packageActivity, observed, listOf(
            "相同域名/组件只表示静态报告字段重合，不证明应用之间存在通信或共享数据。",
            "包名活动匹配仅证明事件中出现相同包名，不代表特定组件执行或业务成功。",
            "DNS 查询是项目级抓包观察；除非另有可靠 UID/进程证据，不归属到某个 APK。",
            "报告字段结构和完整度可能不同；未显示重合不等于不存在共同依赖。",
            "组件类名相同不证明代码完全相同，也不证明组件曾经执行。"
        ))
    }

    fun toJson(result: Result): JSONObject = JSONObject().apply {
        put("schema", "apkforge.livetrace.project-comparison.v1")
        put("generatedAt", System.currentTimeMillis())
        put("targetCount", result.targetCount)
        put("sharedDomains", JSONArray().apply { result.sharedDomains.forEach { item -> put(JSONObject().apply {
            put("domain", item.value); put("packages", JSONArray(item.packageNames)); put("targets", JSONArray(item.targetLabels))
        }) } })
        put("sharedComponents", JSONArray().apply { result.sharedComponents.forEach { item -> put(JSONObject().apply {
            put("component", item.value); put("packages", JSONArray(item.packageNames)); put("targets", JSONArray(item.targetLabels))
        }) } })
        put("pairOverlaps", JSONArray().apply { result.pairOverlaps.forEach { pair -> put(JSONObject().apply {
            put("leftTarget", pair.leftTarget); put("rightTarget", pair.rightTarget)
            put("sharedDomains", pair.sharedDomains); put("sharedComponents", pair.sharedComponents)
        }) } })
        put("packageActivityObservations", JSONArray().apply { result.packageActivityObservations.forEach { item -> put(JSONObject().apply {
            put("packageName", item.packageName); put("targets", JSONArray(item.targetLabels)); put("eventIds", JSONArray(item.eventIds))
            put("categories", JSONObject().apply { item.categories.forEach { (key, count) -> put(key, count) } })
        }) } })
        put("domainObservations", JSONArray().apply { result.domainObservations.forEach { item -> put(JSONObject().apply {
            put("domain", item.domain); put("eventIds", JSONArray(item.eventIds)); put("note", item.note)
        }) } })
        put("limitations", JSONArray(result.limitations))
    }

    private fun domainFrom(detail: String): String? = Regex("(?i)(?:[a-z0-9-]+\\.)+[a-z]{2,}")
        .find(detail)?.value?.lowercase()?.trimEnd('.')
}

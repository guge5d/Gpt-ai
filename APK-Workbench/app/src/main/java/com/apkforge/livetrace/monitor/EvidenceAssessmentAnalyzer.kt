package com.apkforge.livetrace.monitor

import com.apkforge.livetrace.model.RuntimeEvent
import org.json.JSONArray
import org.json.JSONObject

/** Produces a conservative cross-source assessment. Correlation is never upgraded into causation. */
object EvidenceAssessmentAnalyzer {
    data class Finding(
        val id: String,
        val level: String,
        val title: String,
        val count: Int,
        val explanation: String,
        val evidenceIds: List<String> = emptyList()
    )
    data class Result(
        val packageName: String?,
        val findings: List<Finding>,
        val observedEventCount: Int,
        val temporalOnlyLinkCount: Int,
        val unattributedNetworkCount: Int,
        val limitations: List<String>
    )

    fun assess(
        correlation: StaticReportAnalyzer.Correlation?,
        events: List<RuntimeEvent>,
        processIdentity: ProcessIdentityAnalyzer.Result,
        processTimeline: ProcessTimelineAnalyzer.Result
    ): Result {
        val pkg = correlation?.report?.packageName
        val findings = mutableListOf<Finding>()
        val links = correlation?.links.orEmpty()
        val componentLinks = links.filter { it.kind == "component" && it.confidence == "observed_component_start" }
        val domainLinks = links.filter { it.kind == "domain" && it.confidence == "observed_match" }
        val processSessions = if (pkg == null) emptyList() else processIdentity.sessions.filter { it.packageName == pkg }
        val packageEvents = if (pkg == null) emptyList() else events.filter { it.packageName == pkg }

        if (componentLinks.isNotEmpty()) findings += Finding(
            "component_runtime_observed", "direct_observation", "静态声明的组件存在系统启动记录",
            componentLinks.size,
            "系统日志中出现与静态组件名称匹配的启动记录；仅证明启动记录存在，不证明组件业务逻辑成功。",
            componentLinks.mapNotNull { it.runtimeEventId }.distinct()
        )
        if (domainLinks.isNotEmpty()) findings += Finding(
            "static_domain_dns_seen", "observed_but_unattributed", "静态域名在抓包 DNS 中出现",
            domainLinks.size,
            "DNS 查询名与静态报告域名匹配；当前 PCAP 缺少可靠 Android UID/PID 归属，不能证明查询由目标应用发起。",
            domainLinks.mapNotNull { it.runtimeEventId }.distinct()
        )
        if (processSessions.isNotEmpty()) findings += Finding(
            "target_process_lifecycle_seen", "direct_observation", "目标包存在进程生命周期记录",
            processSessions.size,
            "logcat 的 am_proc_start/am_proc_died 负载中出现目标包进程名及目标 PID；不代表该进程执行了某个特定组件。",
            processSessions.flatMap { listOfNotNull(it.startEventId, it.exitEventId) }.distinct()
        )
        if (packageEvents.isNotEmpty()) findings += Finding(
            "target_package_events_seen", "package_level_observation", "目标包存在系统可见活动记录",
            packageEvents.size,
            "事件记录带有与静态报告相同的包名；包级匹配不能自动提升为组件级或方法级执行证据。",
            packageEvents.map { it.id }.distinct()
        )

        val unmatchedComponents = correlation?.unmatchedComponents.orEmpty()
        if (unmatchedComponents.isNotEmpty()) findings += Finding(
            "static_components_unverified", "not_observed", "静态组件尚无匹配的启动证据",
            unmatchedComponents.size,
            "这些组件在当前已导入证据中没有匹配记录；这不证明组件从未启动，日志可能不完整或未覆盖相关时段。"
        )
        val unmatchedDomains = correlation?.unmatchedDomains.orEmpty()
        if (unmatchedDomains.isNotEmpty()) findings += Finding(
            "static_domains_unverified", "not_observed", "静态域名尚无匹配的 DNS 证据",
            unmatchedDomains.size,
            "当前抓包中没有匹配查询；可能受抓包范围、DNS 缓存、加密 DNS、采集时段或解析格式影响。"
        )
        if (processTimeline.unattributedNetworkEvents.isNotEmpty()) findings += Finding(
            "network_events_unattributed", "unknown_attribution", "存在无法归属应用的网络事件",
            processTimeline.unattributedNetworkEvents.size,
            "PCAP 网络事件没有可靠包名/UID/PID 映射，保留为未归属证据。",
            processTimeline.unattributedNetworkEvents
        )
        if (processTimeline.links.isNotEmpty()) findings += Finding(
            "temporal_proximity_only", "temporal_only", "存在时间邻近关系",
            processTimeline.links.size,
            "这些关系仅表示同一包名事件在设定窗口内相邻，不构成因果链或调用链。",
            processTimeline.links.flatMap { listOf(it.fromEventId, it.toEventId) }.distinct()
        )

        return Result(
            packageName = pkg,
            findings = findings,
            observedEventCount = events.size,
            temporalOnlyLinkCount = processTimeline.links.size,
            unattributedNetworkCount = processTimeline.unattributedNetworkEvents.size,
            limitations = listOf(
                "本报告是规则化证据整理，不是恶意性判定，也不自动给出安全/危险结论。",
                "静态声明不等于运行时执行；没有观察到不等于没有发生。",
                "DNS 域名匹配不证明目标应用拥有该网络请求；PCAP 默认不具备 Android UID/PID 归属。",
                "时间邻近不证明因果；包级匹配不证明特定组件或方法执行。",
                "进程生命周期只依赖导入日志中明确的目标 PID 字段，日志缺失会造成会话不完整。"
            )
        )
    }

    fun toJson(result: Result): JSONObject = JSONObject().apply {
        put("schema", "apkforge.livetrace.evidence-assessment.v1")
        put("generatedAt", System.currentTimeMillis())
        put("targetPackage", result.packageName ?: JSONObject.NULL)
        put("observedEventCount", result.observedEventCount)
        put("temporalOnlyLinkCount", result.temporalOnlyLinkCount)
        put("unattributedNetworkCount", result.unattributedNetworkCount)
        put("findingCount", result.findings.size)
        put("findings", JSONArray().apply {
            result.findings.forEach { f -> put(JSONObject().apply {
                put("id", f.id); put("level", f.level); put("title", f.title)
                put("count", f.count); put("explanation", f.explanation)
                put("evidenceEventIds", JSONArray(f.evidenceIds))
            }) }
        })
        put("limitations", JSONArray(result.limitations))
    }
}

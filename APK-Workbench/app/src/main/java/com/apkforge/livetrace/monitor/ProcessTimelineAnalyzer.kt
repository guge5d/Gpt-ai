package com.apkforge.livetrace.monitor

import com.apkforge.livetrace.model.RuntimeEvent
import org.json.JSONArray
import org.json.JSONObject

/** Builds package-scoped timelines. It deliberately does not attribute PCAP traffic to a process. */
object ProcessTimelineAnalyzer {
    data class PackageTimeline(
        val packageName: String,
        val events: List<RuntimeEvent>,
        val startTime: Long,
        val endTime: Long,
        val categories: Map<String, Int>
    )
    data class TemporalLink(
        val fromEventId: String,
        val toEventId: String,
        val deltaMs: Long,
        val relation: String,
        val confidence: String
    )
    data class Result(
        val timelines: List<PackageTimeline>,
        val links: List<TemporalLink>,
        val unattributedNetworkEvents: List<String>,
        val ignoredEvents: Int
    )

    /** maxGapMs limits adjacent-event links; it is a temporal window, not a causal assertion. */
    fun analyze(events: List<RuntimeEvent>, maxGapMs: Long = 30_000L): Result {
        require(maxGapMs in 1_000L..300_000L) { "时间关联窗口必须在 1 秒到 5 分钟之间" }
        val valid = events.filter { it.timestamp > 0L }
        val groups = valid.filter { !it.packageName.isNullOrBlank() }
            .groupBy { it.packageName!! }
            .map { (pkg, rows) ->
                val sorted = rows.sortedWith(compareBy<RuntimeEvent> { it.timestamp }.thenBy { it.id })
                PackageTimeline(pkg, sorted, sorted.first().timestamp, sorted.last().timestamp,
                    sorted.groupingBy { it.category }.eachCount().toSortedMap())
            }.sortedBy { it.startTime }

        val links = mutableListOf<TemporalLink>()
        groups.forEach { timeline ->
            timeline.events.zipWithNext().forEach { (a, b) ->
                val delta = b.timestamp - a.timestamp
                if (delta in 0..maxGapMs && a.id != b.id) {
                    links += TemporalLink(a.id, b.id, delta,
                        relationFor(a.category, b.category), "temporal_proximity_only")
                }
            }
        }
        val unattributed = valid.filter { it.packageName.isNullOrBlank() &&
            (it.category == "dns_query" || it.category == "network_flow") }.map { it.id }
        return Result(groups, links, unattributed, events.size - valid.size)
    }

    private fun relationFor(a: String, b: String): String = when {
        a.contains("process") && b.contains("component") -> "process_to_component_time_order"
        a.contains("component") && b.contains("network") -> "component_to_network_time_order"
        a.contains("app_lifecycle") && b.contains("network") -> "app_activity_to_network_time_order"
        else -> "same_package_temporal_sequence"
    }

    fun toJson(result: Result, maxGapMs: Long = 30_000L): JSONObject = JSONObject().apply {
        put("schema", "apkforge.livetrace.process-timeline.v1")
        put("generatedAt", System.currentTimeMillis())
        put("windowMs", maxGapMs)
        put("timelineCount", result.timelines.size)
        put("temporalLinkCount", result.links.size)
        put("timelines", JSONArray().apply {
            result.timelines.forEach { t -> put(JSONObject().apply {
                put("packageName", t.packageName); put("startTime", t.startTime); put("endTime", t.endTime)
                put("eventCount", t.events.size)
                put("categoryCounts", JSONObject().apply { t.categories.forEach { (k, v) -> put(k, v) } })
                put("eventIds", JSONArray(t.events.map { it.id }))
            }) }
        })
        put("temporalLinks", JSONArray().apply {
            result.links.forEach { l -> put(JSONObject().apply {
                put("fromEventId", l.fromEventId); put("toEventId", l.toEventId)
                put("deltaMs", l.deltaMs); put("relation", l.relation); put("confidence", l.confidence)
            }) }
        })
        put("unattributedNetworkEventIds", JSONArray(result.unattributedNetworkEvents))
        put("ignoredEventsWithoutValidTimestamp", result.ignoredEvents)
        put("limitations", JSONArray(listOf(
            "时间邻近仅表示同一包名事件在时间上相邻，不证明因果关系。",
            "PCAP 网络事件没有可靠 UID/包名时单独列出，不会强行归属进程。",
            "多个进程共享同一包名时，本版本按包名聚合，不等同于单进程会话。",
            "事件缺失可能由权限、采样周期、日志截断或格式不支持导致。"
        )))
    }
}

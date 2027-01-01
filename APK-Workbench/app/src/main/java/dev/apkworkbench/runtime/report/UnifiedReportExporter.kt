package dev.apkworkbench.runtime.report

import dev.apkworkbench.runtime.model.RuntimeEvent
import dev.apkworkbench.runtime.store.StoredAnalysisSnapshot
import dev.apkworkbench.runtime.store.StoredSandboxSession
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExternalToolReport(val toolName: String, val content: String)

class UnifiedReportExporter(private val aggregationGapMs: Long = 1_000L) {
    fun writeJson(
        output: OutputStream,
        session: StoredSandboxSession?,
        snapshot: StoredAnalysisSnapshot?,
        events: List<RuntimeEvent>,
        externalReports: List<ExternalToolReport> = emptyList(),
        includeRawEvents: Boolean = true
    ) {
        val groups = SmartEventAggregator.aggregate(events, aggregationGapMs)
        val root = JSONObject()
            .put("schemaVersion", "apk-workbench-unified-report/1")
            .put("generatedAtEpochMs", System.currentTimeMillis())
            .put("artifact", JSONObject()
                .put("sha256", session?.apkSha256 ?: snapshot?.artifactSha256)
                .put("displayName", snapshot?.displayName))
            .put("session", session?.let {
                JSONObject().put("sessionId", it.sessionId).put("packageName", it.packageName)
                    .put("state", it.state.name).put("createdAtEpochMs", it.createdAtEpochMs)
                    .put("networkEnabled", it.networkEnabled)
            } ?: JSONObject.NULL)
            .put("staticAnalysis", snapshot?.let {
                JSONObject().put("report", it.report).put("entries", JSONArray(it.entries))
                    .put("endpoints", JSONArray(it.endpoints)).put("updatedAtEpochMs", it.updatedAtEpochMs)
            } ?: JSONObject.NULL)
            .put("dynamicSummary", JSONObject()
                .put("rawEventCount", events.size).put("operationGroupCount", groups.size)
                .put("aggregationGapMs", aggregationGapMs)
                .put("events", JSONArray().apply {
                    groups.forEach { group ->
                        put(JSONObject().put("count", group.count)
                            .put("firstTimestampEpochMs", group.firstTimestampEpochMs)
                            .put("lastTimestampEpochMs", group.lastTimestampEpochMs)
                            .put("durationMs", group.durationMs)
                            .put("eventIds", JSONArray(group.eventIds)).put("eventIdsTruncated", group.eventIdsTruncated)
                            .put("event", eventJson(group.representative)))
                    }
                }))
            .put("otherToolReports", JSONArray().apply {
                externalReports.forEach { put(JSONObject().put("toolName", it.toolName).put("content", it.content)) }
            })
        if (includeRawEvents) root.put("rawEvents", JSONArray().apply { events.forEach { put(eventJson(it)) } })
        output.bufferedWriter(StandardCharsets.UTF_8).use { it.write(root.toString(2)) }
    }

    fun writeMarkdown(
        output: OutputStream,
        session: StoredSandboxSession?,
        snapshot: StoredAnalysisSnapshot?,
        events: List<RuntimeEvent>,
        externalReports: List<ExternalToolReport> = emptyList()
    ) {
        val groups = SmartEventAggregator.aggregate(events, aggregationGapMs)
        output.bufferedWriter(StandardCharsets.UTF_8).use { w ->
            w.appendLine("# APK Workbench · Unified Analysis Report")
            w.appendLine()
            w.appendLine("- Generated: ${iso(System.currentTimeMillis())}")
            w.appendLine("- APK: ${snapshot?.displayName ?: session?.packageName ?: "Unknown"}")
            w.appendLine("- SHA-256: ${session?.apkSha256 ?: snapshot?.artifactSha256 ?: "Unavailable"}")
            w.appendLine("- Session: ${session?.sessionId ?: "No runtime session"}")
            w.appendLine("- Raw runtime events: ${events.size}")
            w.appendLine("- Compressed operation groups: ${groups.size}")
            w.appendLine("- Aggregation window: ${aggregationGapMs} ms; parameters are compared exactly.")
            w.appendLine()
            w.appendLine("> Repeated events are grouped only when their complete semantic signature and parameters match. Representative event ID samples and time bounds are retained in compact groups; include rawEvents for the complete event list. This is evidence compaction, not event deletion.")
            w.appendLine()
            w.appendLine("## Static analysis")
            w.appendLine()
            w.appendLine(snapshot?.report ?: "No static snapshot linked to this report.")
            w.appendLine()
            w.appendLine("## Dynamic operation timeline")
            w.appendLine()
            w.appendLine("| Start | End | Count | Category | Operation | Subject | Parameters | Collector |")
            w.appendLine("|---|---|---:|---|---|---|---|---|")
            groups.forEach { g ->
                val e = g.representative
                val params = e.attributes.entries.sortedBy { it.key }.joinToString("; ") { "${it.key}=${it.value}" }
                w.appendLine("| ${iso(g.firstTimestampEpochMs)} | ${iso(g.lastTimestampEpochMs)} | ${g.count} | ${cell(e.category.name)} | ${cell(e.action)} | ${cell(e.subject.orEmpty())} | ${cell(params)} | ${cell(e.collector)} |")
            }
            externalReports.forEach { extra ->
                w.appendLine()
                w.appendLine("## Other tool report · ${extra.toolName}")
                w.appendLine()
                w.appendLine(extra.content)
            }
            w.flush()
        }
    }

    /** Paged export: only one database page and one pending aggregate group are held at a time. */
    fun writeJsonPaged(
        output: OutputStream,
        session: StoredSandboxSession?,
        snapshot: StoredAnalysisSnapshot?,
        rawEventCount: Long,
        events: () -> Sequence<RuntimeEvent>,
        externalReports: List<ExternalToolReport> = emptyList(),
        includeRawEvents: Boolean = true
    ) {
        output.bufferedWriter(StandardCharsets.UTF_8).use { w ->
            val metadata = JSONObject()
                .put("schemaVersion", "apk-workbench-unified-report/1")
                .put("generatedAtEpochMs", System.currentTimeMillis())
                .put("artifact", JSONObject().put("sha256", session?.apkSha256 ?: snapshot?.artifactSha256)
                    .put("displayName", snapshot?.displayName))
                .put("session", session?.let {
                    JSONObject().put("sessionId", it.sessionId).put("packageName", it.packageName)
                        .put("state", it.state.name).put("createdAtEpochMs", it.createdAtEpochMs)
                        .put("networkEnabled", it.networkEnabled)
                } ?: JSONObject.NULL)
                .put("staticAnalysis", snapshot?.let {
                    JSONObject().put("report", it.report).put("entries", JSONArray(it.entries))
                        .put("endpoints", JSONArray(it.endpoints)).put("updatedAtEpochMs", it.updatedAtEpochMs)
                } ?: JSONObject.NULL)
            w.write(metadata.toString().dropLast(1))
            w.write(",\"dynamicSummary\":{\"rawEventCount\":$rawEventCount,\"aggregationGapMs\":$aggregationGapMs,\"events\":[")
            var first = true
            var groupCount = 0
            SmartEventAggregator.aggregateOrdered(events(), aggregationGapMs).forEach { group ->
                if (!first) w.write(",")
                first = false
                groupCount++
                w.write(JSONObject().put("count", group.count)
                    .put("firstTimestampEpochMs", group.firstTimestampEpochMs)
                    .put("lastTimestampEpochMs", group.lastTimestampEpochMs)
                    .put("durationMs", group.durationMs)
                    .put("eventIds", JSONArray(group.eventIds)).put("eventIdsTruncated", group.eventIdsTruncated)
                    .put("event", eventJson(group.representative)).toString())
            }
            w.write("],\"operationGroupCount\":$groupCount}")
            w.write(",\"otherToolReports\":")
            w.write(JSONArray().apply {
                externalReports.forEach { put(JSONObject().put("toolName", it.toolName).put("content", it.content)) }
            }.toString())
            if (includeRawEvents) {
                w.write(",\"rawEvents\":[")
                first = true
                events().forEach { event ->
                    if (!first) w.write(",")
                    first = false
                    w.write(eventJson(event).toString())
                }
                w.write("]")
            }
            w.write("}")
        }
    }

    fun writeMarkdownPaged(
        output: OutputStream,
        session: StoredSandboxSession?,
        snapshot: StoredAnalysisSnapshot?,
        rawEventCount: Long,
        events: () -> Sequence<RuntimeEvent>,
        externalReports: List<ExternalToolReport> = emptyList()
    ) {
        output.bufferedWriter(StandardCharsets.UTF_8).use { w ->
            w.appendLine("# APK Workbench · Unified Analysis Report")
            w.appendLine()
            w.appendLine("- Generated: ${iso(System.currentTimeMillis())}")
            w.appendLine("- APK: ${snapshot?.displayName ?: session?.packageName ?: "Unknown"}")
            w.appendLine("- SHA-256: ${session?.apkSha256 ?: snapshot?.artifactSha256 ?: "Unavailable"}")
            w.appendLine("- Session: ${session?.sessionId ?: "No runtime session"}")
            w.appendLine("- Raw runtime events: $rawEventCount")
            w.appendLine("- Aggregation window: ${aggregationGapMs} ms; complete parameters are compared exactly.")
            w.appendLine()
            w.appendLine("> Repeated events are grouped only when their complete semantic signature and parameters match. This is evidence compaction, not event deletion.")
            w.appendLine()
            w.appendLine("## Static analysis")
            w.appendLine()
            w.appendLine(snapshot?.report ?: "No static snapshot linked to this report.")
            w.appendLine()
            w.appendLine("## Dynamic operation timeline")
            w.appendLine()
            w.appendLine("| Start | End | Count | Category | Operation | Subject | Parameters | Event IDs | Collector |")
            w.appendLine("|---|---|---:|---|---|---|---|---|---|")
            SmartEventAggregator.aggregateOrdered(events(), aggregationGapMs).forEach { g ->
                val e = g.representative
                val params = e.attributes.entries.sortedBy { it.key }.joinToString("; ") { "${it.key}=${it.value}" }
                w.appendLine("| ${iso(g.firstTimestampEpochMs)} | ${iso(g.lastTimestampEpochMs)} | ${g.count} | ${cell(e.category.name)} | ${cell(e.action)} | ${cell(e.subject.orEmpty())} | ${cell(params)} | ${cell(g.eventIds.joinToString(",") + if (g.eventIdsTruncated) ",… truncated" else "")} | ${cell(e.collector)} |")
            }
            externalReports.forEach { extra ->
                w.appendLine()
                w.appendLine("## Other tool report · ${extra.toolName}")
                w.appendLine()
                w.appendLine(extra.content)
            }
        }
    }

    private fun eventJson(e: RuntimeEvent) = JSONObject()
        .put("id", e.id).put("sessionId", e.sessionId).put("timestampEpochMs", e.timestampEpochMs)
        .put("category", e.category.name).put("action", e.action).put("packageName", e.packageName)
        .put("processId", e.processId).put("threadId", e.threadId).put("subject", e.subject)
        .put("attributes", JSONObject().apply { e.attributes.forEach { (k, v) -> put(k, v) } })
        .put("collector", e.collector).put("coverage", e.coverage.name)
        .put("confidence", e.confidence.name).put("note", e.note)

    private fun iso(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT).format(Date(ms))
    private fun cell(s: String) = s.replace("|", "\\|").replace("\r", " ").replace("\n", " ")
}

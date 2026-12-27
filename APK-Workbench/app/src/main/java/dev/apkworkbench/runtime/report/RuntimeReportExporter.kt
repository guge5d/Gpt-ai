package dev.apkworkbench.runtime.report

import dev.apkworkbench.runtime.model.RuntimeEvent
import dev.apkworkbench.runtime.store.StoredSandboxSession
import org.json.JSONObject
import java.io.OutputStream
import java.nio.charset.StandardCharsets

class RuntimeReportExporter {
    fun writeJsonLines(output: OutputStream, session: StoredSandboxSession, events: List<RuntimeEvent>) {
        output.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
            val header = JSONObject()
                .put("recordType", "session")
                .put("sessionId", session.sessionId)
                .put("packageName", session.packageName)
                .put("apkSha256", session.apkSha256)
                .put("state", session.state.name)
                .put("createdAtEpochMs", session.createdAtEpochMs)
                .put("networkEnabled", session.networkEnabled)
            writer.append(header.toString()).append('\n')
            events.forEach { event ->
                val attributes = JSONObject()
                event.attributes.forEach { (key, value) -> attributes.put(key, value) }
                val record = JSONObject()
                    .put("recordType", "event")
                    .put("id", event.id)
                    .put("sessionId", event.sessionId)
                    .put("timestampEpochMs", event.timestampEpochMs)
                    .put("category", event.category.name)
                    .put("action", event.action)
                    .put("packageName", event.packageName)
                    .put("processId", event.processId)
                    .put("threadId", event.threadId)
                    .put("subject", event.subject)
                    .put("attributes", attributes)
                    .put("collector", event.collector)
                    .put("coverage", event.coverage.name)
                    .put("confidence", event.confidence.name)
                    .put("note", event.note)
                writer.append(record.toString()).append('\n')
            }
            writer.flush()
        }
    }

    fun writeMarkdown(output: OutputStream, session: StoredSandboxSession, events: List<RuntimeEvent>) {
        output.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
            writer.appendLine("# Runtime Analysis Report")
            writer.appendLine()
            writer.appendLine("- Session: ${session.sessionId}")
            writer.appendLine("- Package: ${session.packageName}")
            writer.appendLine("- APK SHA-256: ${session.apkSha256}")
            writer.appendLine("- State: ${session.state.name}")
            writer.appendLine("- Network enabled: ${session.networkEnabled}")
            writer.appendLine("- Event count: ${events.size}")
            writer.appendLine()
            writer.appendLine("> Events are observations, not proof of complete visibility. Coverage and confidence describe each collector's observation boundary.")
            writer.appendLine()
            writer.appendLine("| Time (epoch ms) | Category | Action | Subject | Collector | Coverage | Confidence |")
            writer.appendLine("|---:|---|---|---|---|---|---|")
            events.forEach { event ->
                writer.append("| ${event.timestampEpochMs} | ${cell(event.category.name)} | ${cell(event.action)} | ${cell(event.subject.orEmpty())} | ${cell(event.collector)} | ${event.coverage.name} | ${event.confidence.name} |")
                writer.appendLine()
            }
            writer.flush()
        }
    }

    private fun cell(value: String): String =
        value.replace("|", "\\|").replace("\r", " ").replace("\n", " ")
}
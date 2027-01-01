package com.apkforge.livetrace.data

import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

/** Streams a complete project archive; the project event log is never loaded into memory as one string. */
object ProjectBundleExporter {
    fun writeTo(
        output: OutputStream,
        project: InvestigationProject,
        targets: List<InvestigationTarget>,
        sessions: List<InvestigationSession>,
        eventsFile: File,
        annotationsJson: String,
        comparison: com.apkforge.livetrace.monitor.ProjectComparisonAnalyzer.Result
    ) {
        require(targets.all { it.staticReportJson != null }) { "项目中存在无法读取的静态报告目标，请先重新导入该目标报告后再导出。" }
        require(targets.size <= 50) { "项目目标超过 50 个导出限制。" }
        require(sessions.size <= 20_000) { "项目会话超过 20,000 个导出限制。" }
        require(eventsFile.length() <= 512L * 1024L * 1024L) { "项目事件 JSONL 超过 512 MiB 导出上限。" }
        eventsFile.parentFile?.mkdirs()
        if (!eventsFile.exists()) eventsFile.createNewFile()
        val sessionIds = sessions.map { it.id }.toSet()
        val eventStats = EventLogScanner.scan(eventsFile, sessionIds)
        val eventCount = eventStats.validLines
        require(eventCount <= 5_000_000L) { "项目有效事件数量超过 500 万条导出上限。" }
        val eventDigest = digestFile("events/events.jsonl", eventsFile)
        val sessionCounts = eventStats.eventsBySession
        val payloads = linkedMapOf<String, ByteArray>()
        fun add(path: String, content: String) { payloads[path] = content.toByteArray(Charsets.UTF_8) }
        add("project/manifest.json", JSONObject().apply {
            put("schema", "apkforge.livetrace.project-bundle.v1")
            put("app", "APKForge LiveTrace"); put("version", "1.6.0")
            put("projectId", project.id); put("projectName", project.name)
            put("createdAt", project.createdAt); put("updatedAt", project.updatedAt)
            put("exportedAt", System.currentTimeMillis())
            put("targetCount", targets.size); put("sessionCount", sessions.size); put("eventCount", eventCount)
            put("invalidEventLineCount", eventStats.invalidLines)
            put("unlinkedSessionReferenceCount", eventStats.unlinkedSessionReferences)
            put("eventStorage", "events/events.jsonl")
            put("eventCountNote", "Counted from the full on-device JSONL stream, including older records outside the timeline window.")
            put("limitations", JSONArray(listOf(
                "导出包含设备本地已收集/导入的证据，不包含其他应用私有内存或 HTTPS 明文。",
                "项目级静态/动态重合不等于应用间通信或因果关系。",
                "事件 sessionId 用于追溯采集/导入会话；历史上没有 sessionId 的事件仍保留。",
                "JSONL 中发现的 ${eventStats.invalidLines} 条非空无效/未完成记录原样保留并计入哈希清单，不计入有效事件数。",
                "有效事件中有 ${eventStats.unlinkedSessionReferences} 条 sessionId 未出现在当前会话索引；保留事件原文并在清单中单独计数。",
                "跨目标比较使用当前界面已载入的事件窗口，不代表对所有历史事件重新扫描。",
                "SHA-256 清单只能检测归档内容变化，不是数字签名，也不验证采集设备身份。"
            )))
        }.toString(2))
        add("targets/index.json", JSONObject().apply {
            put("schema", "apkforge.livetrace.targets.v1")
            put("items", JSONArray().apply { targets.forEach { target -> put(JSONObject().apply {
                put("id", target.id); put("packageName", target.packageName ?: JSONObject.NULL)
                put("label", target.label); put("importedAt", target.importedAt)
                put("staticReportPath", "targets/${target.id}/static-report.json")
            }) } })
        }.toString(2))
        targets.forEach { target -> target.staticReportJson?.let { report -> add("targets/${target.id}/static-report.json", report) } }
        add("sessions/index.json", JSONObject().apply {
            put("schema", "apkforge.livetrace.sessions.v1")
            put("items", JSONArray().apply { sessions.forEach { session -> put(sessionJson(session, sessionCounts[session.id] ?: session.eventCount)) } })
        }.toString(2))
        sessions.forEach { session -> add("sessions/${session.id}/manifest.json", sessionJson(session, sessionCounts[session.id] ?: session.eventCount).toString(2)) }
        add("analysis/cross-target-comparison.json", com.apkforge.livetrace.monitor.ProjectComparisonAnalyzer.toJson(comparison).toString(2))
        add("review/evidence-annotations.json", annotationsJson)
        add("README.txt", """APKForge LiveTrace 1.6.0 — Investigation Project Bundle

This archive contains multiple APK targets, collection/import sessions, the complete project event
stream, static report source files, cross-target comparison output, and separate human review annotations.

The canonical event stream is events/events.jsonl. Each event's sessionId normally links it to an entry in
sessions/index.json; orphan session references are counted in the project manifest. Session-specific
duplicate event files are intentionally omitted to avoid copying the same potentially large evidence records multiple times.

Invalid or incomplete nonblank JSONL lines are preserved byte-for-byte and included in the integrity inventory,
but excluded from the valid event count. Event lines above 1 MiB are treated as invalid by the bounded scanner.

Human annotations never overwrite original event records. Items marked false-match/excluded are omitted
from derived analysis, but remain in the canonical event stream and integrity inventory.

Do not interpret shared static domains/components as proof of inter-app communication. DNS observations
from PCAP are project-level and are not assigned to a package without independent evidence. The integrity
inventory is not a digital signature or proof of origin.
""".trimIndent())
        val inventory = EvidenceIntegrity.inventory(payloads) + eventDigest
        add("integrity/sha256.json", JSONObject().apply {
            put("algorithm", "SHA-256"); put("scope", "all payloads except this file")
            put("fileCount", inventory.size)
            put("files", JSONArray().apply { inventory.forEach { item -> put(JSONObject().apply {
                put("path", item.path); put("sha256", item.sha256); put("sizeBytes", item.sizeBytes)
            }) } })
        }.toString(2))
        ZipOutputStream(output).use { zip ->
            payloads.forEach { (path, bytes) ->
                zip.putNextEntry(ZipEntry(path)); zip.write(bytes); zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("events/events.jsonl"))
            FileInputStream(eventsFile).use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }

    private fun digestFile(path: String, file: File): EvidenceIntegrity.FileDigest {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        return EvidenceIntegrity.FileDigest(path, hash, file.length())
    }

    private fun sessionJson(session: InvestigationSession, actualEventCount: Int = session.eventCount) = JSONObject().apply {
        put("id", session.id); put("type", session.type)
        put("targetPackage", session.targetPackage ?: JSONObject.NULL)
        put("targetLabel", session.targetLabel); put("sourceName", session.sourceName)
        put("startedAt", session.startedAt); put("endedAt", session.endedAt ?: JSONObject.NULL)
        put("eventCount", actualEventCount); put("status", session.status)
    }
}

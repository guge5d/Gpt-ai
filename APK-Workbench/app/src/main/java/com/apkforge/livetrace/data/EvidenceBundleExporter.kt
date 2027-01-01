package com.apkforge.livetrace.data

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

/** Creates a portable, offline evidence archive. Inputs are already serialized by the app. */
object EvidenceBundleExporter {
    fun create(manifestJson: String, eventsJsonl: String, correlationJson: String?, staticReportJson: String?, processTimelineJson: String? = null, processIdentityJson: String? = null, assessmentJson: String? = null, htmlReport: String? = null, reverseTraceJson: String? = null, annotationsJson: String? = null): ByteArray {
        val output = ByteArrayOutputStream()
        val payloads = linkedMapOf<String, ByteArray>()
        fun payload(path: String, content: String) { payloads[path] = content.toByteArray(Charsets.UTF_8) }
        payload("manifest.json", manifestJson)
        payload("events/events.jsonl", eventsJsonl)
        if (!correlationJson.isNullOrBlank()) payload("analysis/correlation.json", correlationJson)
        if (!staticReportJson.isNullOrBlank()) payload("source/apkforge-static-report.json", staticReportJson)
        if (!processTimelineJson.isNullOrBlank()) payload("analysis/process-timeline.json", processTimelineJson)
        if (!processIdentityJson.isNullOrBlank()) payload("analysis/process-identity.json", processIdentityJson)
        if (!assessmentJson.isNullOrBlank()) payload("analysis/evidence-assessment.json", assessmentJson)
        if (!htmlReport.isNullOrBlank()) payload("report/investigation-report.html", htmlReport)
        if (!reverseTraceJson.isNullOrBlank()) payload("analysis/reverse-evidence-trace.json", reverseTraceJson)
        if (!annotationsJson.isNullOrBlank()) payload("review/evidence-annotations.json", annotationsJson)
        payload("README.txt", """APKForge LiveTrace Evidence Bundle

Contents:
- manifest.json: session metadata and collection limitations
- events/events.jsonl: runtime evidence records; one JSON object per line
- analysis/*.json: derived correlation, process, evidence assessment and reverse-trace results
- report/investigation-report.html: human-readable offline investigation report
- source/apkforge-static-report.json: original imported static report, when available
- review/evidence-annotations.json: human review labels and notes, stored separately from original events
- integrity/sha256.json: SHA-256 and byte length for every payload except this inventory

Evidence handling:
1. Verify integrity/sha256.json before analysis; it detects accidental or deliberate payload changes after export.
2. The inventory does not authenticate who created the archive and is not a digital signature.
3. Preserve original files. Do not treat correlation as proof of causation.
4. Each event's source, confidence and limitation fields define its provenance.
5. Missing events may reflect permissions, sampling delays, log truncation or unsupported formats.
6. PCAP DNS/IP metadata is not attributable to an Android UID/PID from the capture alone.
7. PID sessions use target PID values explicitly present in am_proc_start/am_proc_died records; logcat header PID is the log writer.
8. Missing process-exit records leave sessions open_at_capture_end; this does not prove the process is still running.
9. No HTTPS payload decryption or private app memory inspection is performed.
10. This archive is generated locally and is not uploaded by LiveTrace.
""".trimIndent())
        val inventory = EvidenceIntegrity.inventory(payloads.mapValues { it.value })
        val integrityJson = JSONObject().apply {
            put("algorithm", "SHA-256")
            put("scope", "all archive payload files except integrity/sha256.json")
            put("fileCount", inventory.size)
            put("files", JSONArray().apply { inventory.forEach { item ->
                put(JSONObject().apply { put("path", item.path); put("sha256", item.sha256); put("sizeBytes", item.sizeBytes) })
            } })
        }.toString(2).toByteArray(Charsets.UTF_8)
        ZipOutputStream(output).use { zip ->
            payloads.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("integrity/sha256.json")); zip.write(integrityJson); zip.closeEntry()
        }
        return output.toByteArray()
    }

}

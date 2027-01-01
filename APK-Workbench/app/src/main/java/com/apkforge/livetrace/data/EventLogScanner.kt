package com.apkforge.livetrace.data

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream

/** Bounded-memory JSONL scanner shared by project archive validation and export accounting. */
object EventLogScanner {
    data class Stats(
        val validLines: Long,
        val invalidLines: Long,
        val unlinkedSessionReferences: Long,
        val eventsBySession: Map<String, Int>
    )

    fun scan(file: File, knownSessionIds: Set<String>, maxRecords: Long = 5_000_000L): Stats {
        if (!file.isFile || file.length() == 0L) return Stats(0L, 0L, 0L, emptyMap())
        var valid = 0L
        var invalid = 0L
        var unlinked = 0L
        val bySession = linkedMapOf<String, Int>()
        forEachLine(file) { line, oversized ->
            if (!oversized && line.isNullOrBlank()) return@forEachLine
            val item = if (!oversized && line != null) parseValidEvent(line) else null
            if (item == null) {
                invalid++
            } else {
                valid++
                val sessionId = item.optString("sessionId")
                if (sessionId.isNotBlank() && sessionId != "null") {
                    if (sessionId in knownSessionIds) bySession[sessionId] = (bySession[sessionId] ?: 0) + 1
                    else unlinked++
                }
            }
            require(valid + invalid <= maxRecords) { "事件记录行数量超过安全限制" }
        }
        return Stats(valid, invalid, unlinked, bySession)
    }

    fun parseValidEvent(line: String): JSONObject? = runCatching {
        val item = JSONObject(line)
        val id = item.optString("id")
        require(id.isNotBlank() && id != "null")
        require(item.has("timestamp") && item.has("category") && item.has("title") && item.has("detail") && item.has("source"))
        item
    }.getOrNull()

    /** Reads UTF-8 lines with a hard byte cap, discarding oversized content without allocating it. */
    private inline fun forEachLine(file: File, crossinline action: (String?, Boolean) -> Unit) {
        FileInputStream(file).buffered(64 * 1024).use { input ->
            var line = ByteArrayOutputStream(4096)
            var oversized = false
            var hasBytes = false
            while (true) {
                val next = input.read()
                if (next < 0 || next == 0x0A) {
                    if (hasBytes || oversized || (next == 0x0A && line.size() > 0)) {
                        val bytes = if (oversized) null else line.toByteArray()
                        var text = bytes?.toString(Charsets.UTF_8)
                        if (text?.endsWith('\r') == true) text = text.dropLast(1)
                        action(text, oversized)
                    }
                    if (next < 0) break
                    line = ByteArrayOutputStream(4096)
                    oversized = false
                    hasBytes = false
                } else {
                    hasBytes = true
                    if (!oversized) {
                        if (line.size() < MAX_LINE_BYTES) line.write(next) else {
                            oversized = true
                            line.reset()
                        }
                    }
                }
            }
        }
    }

    private const val MAX_LINE_BYTES = 1_048_576
}

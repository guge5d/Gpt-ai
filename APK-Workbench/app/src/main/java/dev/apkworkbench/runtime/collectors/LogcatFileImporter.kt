package dev.apkworkbench.runtime.collectors

import dev.apkworkbench.runtime.engine.RuntimeEventSink
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.model.*
import java.io.BufferedReader
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

data class LogcatImportSummary(
    val linesRead: Int,
    val eventsWritten: Int,
    val continuationLines: Int,
    val ignoredLines: Int
)

/** Imports user-selected logcat -v threadtime text; PID/TID never imply package identity. */
object LogcatFileImporter {
    private const val MAX_BYTES = 64L * 1024L * 1024L
    private const val MAX_LINES = 100_000
    private const val MAX_MESSAGE_CHARS = 16_384
    private val pattern = Regex(
        """^(\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3})\s+(\d+)\s+(\d+)\s+([VDIWEFA])\s+(.+?)\s*:\s?(.*)$"""
    )

    fun import(input: InputStream, session: SandboxSessionConfig, sink: RuntimeEventSink): LogcatImportSummary {
        val reader = BufferedReader(InputStreamReader(LimitedInputStream(input, MAX_BYTES), Charsets.UTF_8))
        val inferredYear = Calendar.getInstance().get(Calendar.YEAR)
        var lines = 0
        var written = 0
        var continuation = 0
        var ignored = 0
        var pending: ParsedLine? = null

        fun flush() {
            val row = pending ?: return
            val parser = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).apply {
                isLenient = false
                timeZone = TimeZone.getDefault()
            }
            val timestamp = parser.parse(inferredYear.toString() + "-" + row.rawTimestamp)?.time
                ?: throw IllegalArgumentException("Invalid threadtime timestamp: " + row.rawTimestamp)
            sink.emit(RuntimeEvent(
                id = UUID.randomUUID().toString(),
                sessionId = session.sessionId,
                timestampEpochMs = timestamp,
                category = if (row.level == "E" || row.level == "F" || row.level == "A")
                    RuntimeEventCategory.EXCEPTION else RuntimeEventCategory.COLLECTOR_DIAGNOSTIC,
                action = "logcat_threadtime_line_observed",
                packageName = null,
                processId = row.pid,
                threadId = row.tid.toLong(),
                subject = row.tag.take(256),
                attributes = mapOf(
                    "logLevel" to row.level,
                    "tag" to row.tag.take(256),
                    "message" to row.message.take(MAX_MESSAGE_CHARS),
                    "timestampRaw" to row.rawTimestamp,
                    "yearInference" to inferredYear.toString(),
                    "source" to "user_imported_logcat_threadtime"
                ),
                collector = "adb-logcat-file-import",
                coverage = ObservationCoverage.DIRECT,
                confidence = ObservationConfidence.HIGH,
                note = "User-selected threadtime log. Year is inferred from current local year. PID/TID are preserved as printed and are not attributed to the selected APK."
            ))
            written++
            pending = null
        }

        reader.use { buffered ->
            while (true) {
                val raw = buffered.readLine() ?: break
                lines++
                require(lines <= MAX_LINES) { "Logcat exceeds 100000 line limit" }
                val match = pattern.matchEntire(raw)
                if (match != null) {
                    flush()
                    pending = ParsedLine(
                        rawTimestamp = match.groupValues[1],
                        pid = match.groupValues[2].toInt(),
                        tid = match.groupValues[3].toInt(),
                        level = match.groupValues[4],
                        tag = match.groupValues[5].trim(),
                        message = match.groupValues[6].take(MAX_MESSAGE_CHARS)
                    )
                } else if (pending != null && raw.isNotBlank()) {
                    continuation++
                    pending = pending!!.copy(
                        message = (pending!!.message + "\n" + raw).take(MAX_MESSAGE_CHARS)
                    )
                } else {
                    ignored++
                }
            }
        }
        flush()
        return LogcatImportSummary(lines, written, continuation, ignored)
    }

    private data class ParsedLine(
        val rawTimestamp: String,
        val pid: Int,
        val tid: Int,
        val level: String,
        val tag: String,
        val message: String
    )

    private class LimitedInputStream(input: InputStream, private val limit: Long) : FilterInputStream(input) {
        private var total = 0L
        override fun read(): Int {
            val value = super.read()
            if (value >= 0) {
                total++
                check(total <= limit) { "Logcat exceeds 64 MiB import limit" }
            }
            return value
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val allowed = minOf(length.toLong(), (limit - total + 1).coerceAtLeast(1)).toInt()
            val count = super.read(buffer, offset, allowed)
            if (count > 0) {
                total += count
                check(total <= limit) { "Logcat exceeds 64 MiB import limit" }
            }
            return count
        }
    }
}

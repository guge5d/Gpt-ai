package com.apkforge.livetrace.data

import android.content.Context
import com.apkforge.livetrace.model.RuntimeEvent
import org.json.JSONObject
import java.io.File
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.io.OutputStreamWriter
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID

/** Append-only local event store. One JSON object per line for resilient streaming exports. */
class EventStore(context: Context, private val projectId: String? = null) {
    private val file = if (projectId.isNullOrBlank()) File(context.filesDir, "events.jsonl")
        else File(File(File(context.filesDir, "investigation-projects"), projectId), "events.jsonl")

    private val fileLock = EventFileLocks.lockFor(file.absolutePath)
    private val cachedEvents = java.util.ArrayDeque<RuntimeEvent>()
    private var lastReadPosition = 0L
    private var lastObservedModified = 0L
    private var cachedLimit = -1

    init {
        // One-time migration of pre-project event history into the default workspace.
        if (projectId == "default") {
            val legacy = File(context.filesDir, "events.jsonl")
            val marker = File(file.parentFile, "legacy-events-migrated.flag")
            if (!marker.exists()) {
                if (!file.exists() && legacy.isFile && legacy.absolutePath != file.absolutePath) {
                    file.parentFile?.mkdirs()
                    runCatching { legacy.copyTo(file, overwrite = false) }
                }
                marker.parentFile?.mkdirs()
                marker.writeText("checked\n", Charsets.UTF_8)
            }
        }
    }

    fun append(event: RuntimeEvent, sessionId: String? = null) {
        appendAll(listOf(event), sessionId)
    }

    /** Appends a group under one shared file lock and one buffered writer. */
    fun appendAll(events: List<RuntimeEvent>, sessionId: String? = null): Int = synchronized(fileLock) {
        if (events.isEmpty()) return@synchronized 0
        file.parentFile?.mkdirs()
        // A process can be killed between writing a JSON object and its newline. Preserve
        // that incomplete tail as an invalid, isolated line instead of concatenating it
        // with the next valid event.
        if (file.isFile && file.length() > 0L) {
            RandomAccessFile(file, "r").use { random ->
                random.seek(random.length() - 1L)
                if (random.read() != 0x0A) FileOutputStream(file, true).use { it.write(0x0A) }
            }
        }
        OutputStreamWriter(FileOutputStream(file, true), Charsets.UTF_8).buffered(64 * 1024).use { writer ->
            events.forEach { event ->
                val persisted = if (sessionId.isNullOrBlank()) event else event.copy(sessionId = sessionId)
                writer.append(persisted.toJson().toString()).append('\n')
            }
        }
        events.size
    }

    /** Incrementally tails the append-only JSONL file and retains only the requested window. */
    fun readAll(limit: Int = 2000): List<RuntimeEvent> = synchronized(fileLock) {
        if (limit <= 0 || !file.isFile) {
            resetReadCache(limit, 0L, 0L)
            return@synchronized emptyList()
        }
        val length = file.length()
        val modified = file.lastModified()
        if (cachedLimit != limit || length < lastReadPosition || (length == lastReadPosition && modified != lastObservedModified)) {
            resetReadCache(limit, length, modified)
        }
        if (length > lastReadPosition) {
            FileInputStream(file).use { input ->
                var remaining = lastReadPosition
                while (remaining > 0L) {
                    val skipped = input.skip(remaining)
                    if (skipped <= 0L) {
                        if (input.read() < 0) break else remaining--
                    } else remaining -= skipped
                }
                BufferedInputStream(input, 64 * 1024).use { reader ->
                    while (true) {
                        val line = readBoundedLine(reader) ?: break
                        if (line.isEmpty()) continue
                        parseEvent(String(line, Charsets.UTF_8))?.let { event ->
                            cachedEvents.addLast(event)
                            while (cachedEvents.size > limit) cachedEvents.removeFirst()
                        }
                    }
                }
            }
            lastReadPosition = length
            lastObservedModified = modified
        }
        if (length == lastReadPosition) lastObservedModified = modified
        cachedEvents.toList()
    }

    /** Reads one UTF-8 line with a hard byte cap, even for malformed imported records. */
    private fun readBoundedLine(input: InputStream): ByteArray? {
        val line = ByteArrayOutputStream(4096)
        var started = false
        var oversized = false
        while (true) {
            val value = input.read()
            if (value < 0) {
                if (!started) return null
                break
            }
            started = true
            if (value == 0x0A) break
            if (line.size() < MAX_EVENT_LINE_BYTES) line.write(value) else oversized = true
        }
        if (oversized) return ByteArray(0)
        val bytes = line.toByteArray()
        return if (bytes.lastOrNull() == 0x0D.toByte()) bytes.copyOf(bytes.size - 1) else bytes
    }

    /** Loads only the newest valid records on a cold start; old history stays on disk. */
    private fun readTailEvents(limit: Int, snapshotLength: Long): List<RuntimeEvent> {
        if (limit <= 0 || snapshotLength <= 0L) return emptyList()
        val newestFirst = ArrayList<RuntimeEvent>(limit)
        val reverseLine = java.io.ByteArrayOutputStream(4096)
        var oversized = false
        var position = snapshotLength
        var complete = false

        fun emitLine() {
            if (!oversized && reverseLine.size() > 0) {
                val bytes = reverseLine.toByteArray()
                bytes.reverse()
                parseEvent(String(bytes, Charsets.UTF_8).removeSuffix("\r"))?.let(newestFirst::add)
            }
            reverseLine.reset()
            oversized = false
        }

        RandomAccessFile(file, "r").use { random ->
            val blockSize = 64 * 1024
            while (position > 0L && !complete) {
                val blockStart = maxOf(0L, position - blockSize)
                val count = (position - blockStart).toInt()
                val buffer = ByteArray(count)
                random.seek(blockStart)
                random.readFully(buffer)
                for (index in buffer.lastIndex downTo 0) {
                    val value = buffer[index].toInt() and 0xff
                    if (value == 0x0A) {
                        emitLine()
                        if (newestFirst.size >= limit) { complete = true; break }
                    } else if (!oversized) {
                        if (reverseLine.size() < MAX_EVENT_LINE_BYTES) reverseLine.write(value)
                        else { oversized = true; reverseLine.reset() }
                    }
                }
                position = blockStart
            }
        }
        if (!complete) emitLine()
        return newestFirst.asReversed()
    }

    private fun parseEvent(line: String): RuntimeEvent? = runCatching {
        val o = JSONObject(line)
        require(o.optString("id").isNotBlank() && o.optString("id") != "null")
        require(o.has("timestamp") && o.has("category") && o.has("title") && o.has("detail") && o.has("source"))
        RuntimeEvent(o.optString("id"), o.optLong("timestamp"), o.optString("category"),
            o.optString("packageName").takeUnless { it == "null" || it.isBlank() },
            o.optString("title"), o.optString("detail"), o.optString("source"),
            o.optString("confidence", "observed"), o.optString("limitation").takeUnless { it == "null" || it.isBlank() },
            o.optInt("processId").takeIf { o.has("processId") && !o.isNull("processId") && it > 0 },
            o.optString("processName").takeUnless { it == "null" || it.isBlank() },
            o.optInt("loggerPid").takeIf { o.has("loggerPid") && !o.isNull("loggerPid") && it > 0 },
            o.optInt("threadId").takeIf { o.has("threadId") && !o.isNull("threadId") && it > 0 },
            o.optString("sessionId").takeUnless { it == "null" || it.isBlank() })
    }.getOrNull()

    private fun resetReadCache(limit: Int, snapshotLength: Long, modified: Long) {
        cachedEvents.clear()
        cachedLimit = limit
        if (limit > 0 && snapshotLength > 0L && file.isFile) {
            cachedEvents.addAll(readTailEvents(limit, snapshotLength))
        }
        lastReadPosition = snapshotLength
        lastObservedModified = modified
    }
    fun fileForExport(): File = file

    /** Stable byte-for-byte snapshot for long-running ZIP export while capture may continue. */
    fun snapshotForExport(cacheDir: File): File = synchronized(fileLock) {
        cacheDir.mkdirs()
        val snapshot = File(cacheDir, "livetrace-events-${UUID.randomUUID()}.jsonl")
        if (file.isFile) file.copyTo(snapshot, overwrite = true) else snapshot.createNewFile()
        snapshot
    }

    fun clear() = synchronized(fileLock) {
        if (file.exists()) file.delete()
        resetReadCache(cachedLimit.takeIf { it > 0 } ?: 2000, 0L, 0L)
    }

    private companion object {
        const val MAX_EVENT_LINE_BYTES = 1_048_576
    }

    private object EventFileLocks {
        private val locks = ConcurrentHashMap<String, Any>()
        fun lockFor(path: String): Any = locks.computeIfAbsent(path) { Any() }
    }
}

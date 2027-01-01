package dev.webforge.studio

import android.content.Context
import android.util.Base64
import java.util.UUID

/** Durable task ledger. A WebView capture cannot be resumed after process death because its live DOM is gone. */
class ArchiveTaskStore(context: Context) {
    data class Task(
        val id: String,
        val pageUrl: String,
        val status: String,
        val createdAt: Long,
        val updatedAt: Long,
        val processed: Int = 0,
        val saved: Int = 0,
        val pending: Int = 0,
        val totalBytes: Long = 0,
        val archivePath: String? = null,
        val error: String? = null
    )

    private val prefs = context.getSharedPreferences("webforge_tasks", Context.MODE_PRIVATE)
    private val lock = Any()

    fun list(): List<Task> = synchronized(lock) { readAll().sortedByDescending { it.updatedAt } }

    fun enqueue(pageUrl: String): Task = synchronized(lock) {
        val now = System.currentTimeMillis()
        Task(UUID.randomUUID().toString(), pageUrl, "QUEUED", now, now).also { save(readAll() + it) }
    }

    fun nextQueued(): Task? = synchronized(lock) { readAll().filter { it.status == "QUEUED" }.minByOrNull { it.createdAt } }

    fun create(pageUrl: String): Task = synchronized(lock) {
        val now = System.currentTimeMillis()
        Task(UUID.randomUUID().toString(), pageUrl, "RUNNING", now, now).also { save(readAll() + it) }
    }

    fun update(id: String, transform: (Task) -> Task): Task? = synchronized(lock) {
        var changed: Task? = null
        val updated = readAll().map { if (it.id == id) transform(it).also { task -> changed = task } else it }
        save(updated)
        changed
    }

    /** Mark tasks left in active states as interrupted; they must be explicitly retried from their URL. */
    fun recoverInterrupted(): Int = synchronized(lock) {
        var count = 0
        val now = System.currentTimeMillis()
        val updated = readAll().map { task ->
            if (task.status == "RUNNING" || task.status == "PAUSED") {
                count++
                task.copy(status = "INTERRUPTED", updatedAt = now, error = "应用进程结束；需重新加载网页后重试")
            } else task
        }
        save(updated)
        count
    }

    private fun encode(value: String?): String = if (value == null) "-" else Base64.encodeToString(value.toByteArray(Charsets.UTF_8), Base64.NO_WRAP or Base64.URL_SAFE)
    private fun decode(value: String): String? = if (value == "-") null else runCatching {
        String(Base64.decode(value, Base64.NO_WRAP or Base64.URL_SAFE), Charsets.UTF_8)
    }.getOrNull()

    private fun readAll(): List<Task> = runCatching {
        prefs.getString("tasks", "").orEmpty().lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
            val f = line.split('\t')
            if (f.size != 11) return@mapNotNull null
            val id = decode(f[0]) ?: return@mapNotNull null
            val url = decode(f[1]) ?: return@mapNotNull null
            Task(
                id = id, pageUrl = url, status = decode(f[2]) ?: "FAILED",
                createdAt = f[3].toLongOrNull() ?: 0, updatedAt = f[4].toLongOrNull() ?: 0,
                processed = f[5].toIntOrNull() ?: 0, saved = f[6].toIntOrNull() ?: 0,
                pending = f[7].toIntOrNull() ?: 0, totalBytes = f[8].toLongOrNull() ?: 0,
                archivePath = decode(f[9]), error = decode(f[10])
            )
        }.toList()
    }.getOrDefault(emptyList())

    private fun save(tasks: List<Task>) {
        val serialized = tasks.sortedByDescending { it.updatedAt }.take(100).joinToString("\n") { task ->
            listOf(encode(task.id), encode(task.pageUrl), encode(task.status), task.createdAt.toString(),
                task.updatedAt.toString(), task.processed.toString(), task.saved.toString(), task.pending.toString(),
                task.totalBytes.toString(), encode(task.archivePath), encode(task.error)).joinToString("\t")
        }
        prefs.edit().putString("tasks", serialized).apply()
    }

}

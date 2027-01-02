package dev.apkworkbench.core

import java.io.File

/**
 * Crash-safe activity trail and fault reports. Every line is written as it happens,
 * so it survives the process being killed. Safe to call from any thread.
 */
class Journal(private val dir: File, private val now: () -> Long = System::currentTimeMillis) {
    private val trail = File(dir, "trail.log")
    private val reports = File(dir, "reports")

    @Synchronized fun log(event: String) {
        dir.mkdirs()
        if (trail.length() > TRAIL_LIMIT) trail.writeText(trail.readText().takeLast(TRAIL_LIMIT / 2).substringAfter('\n'))
        trail.appendText("${stamp(now())}  ${clean(event)}\n")
    }

    @Synchronized fun tail(lines: Int = 80): String =
        if (trail.isFile) trail.readText().trimEnd().lines().takeLast(lines).joinToString("\n") else ""

    /** Writes one report made of titled sections and returns its file. */
    @Synchronized fun report(kind: String, sections: List<Pair<String, String>>): File {
        reports.mkdirs()
        var at = now()
        while (File(reports, "$at.txt").exists()) at++
        val file = File(reports, "$at.txt")
        file.writeText(buildString {
            append(clean(kind)).append('\n').append("时间：").append(stamp(at)).append('\n')
            sections.filter { it.second.isNotBlank() }.forEach { (title, body) -> append("\n== ").append(title).append(" ==\n").append(body.trimEnd()).append('\n') }
        })
        list().drop(KEEP).forEach { it.delete() }
        return file
    }

    /** Newest first. */
    fun list(): List<File> = reports.listFiles()?.filter { it.name.endsWith(".txt") }?.sortedByDescending { it.name }.orEmpty()

    fun find(name: String): File? = list().firstOrNull { it.name == name }

    fun clear() { list().forEach { it.delete() } }

    private fun stamp(t: Long) = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.ROOT).format(java.util.Date(t))

    /** One line per event; query strings can carry tokens, so they are dropped. */
    private fun clean(s: String) = s.replace(Regex("(https?://[^\\s?#]+)[?#]\\S*"), "$1?…").replace('\n', ' ').take(600)

    private companion object {
        const val TRAIL_LIMIT = 64 * 1024
        const val KEEP = 30
    }
}

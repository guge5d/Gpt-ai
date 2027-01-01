package dev.apkworkbench.core

import java.io.File
import java.util.zip.ZipFile

/** One piece of dynamic/web evidence, whichever tool produced it. */
data class Evidence(
    val id: String, val timestamp: Long, val source: String, val category: String,
    val title: String, val detail: String, val packageName: String, val confidence: String
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "id" to id, "timestamp" to timestamp, "source" to source, "category" to category,
        "title" to title, "detail" to detail, "packageName" to packageName, "confidence" to confidence
    )

    companion object {
        const val MAX_LINES = 100_000

        fun fromMap(m: Map<*, *>) = Evidence(
            m.str("id"), m.num("timestamp"), m.str("source"), m.str("category"), m.str("title"),
            m.str("detail").take(4000), m.str("packageName"), m.str("confidence")
        )

        /** Reads LiveTrace events.jsonl (or our own evidence.jsonl). Bad lines are skipped. */
        fun fromJsonLines(lines: Sequence<String>, defaultSource: String): List<Evidence> =
            lines.filter { it.isNotBlank() && it.length <= 1_000_000 }.take(MAX_LINES).mapNotNull { line ->
                runCatching {
                    val m = Json.obj(line)
                    val e = fromMap(m)
                    e.copy(
                        id = e.id.ifBlank { "$defaultSource-${line.hashCode()}" },
                        source = e.source.ifBlank { defaultSource }
                    )
                }.getOrNull()
            }.toList()

        /** Accepts a LiveTrace JSONL, a LiveTrace project bundle zip, or a WebForge archive zip. */
        fun fromFile(file: File, name: String): List<Evidence> {
            val zipped = file.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }
            if (!zipped) return file.bufferedReader().use { fromJsonLines(it.lineSequence(), "livetrace") }
                .also { require(it.isNotEmpty()) { "文件里没有可识别的事件记录" } }
            ZipFile(file).use { zip ->
                val manifest = zip.getEntry("manifest.json")
                if (manifest != null && zip.getEntry("index.html") != null) {
                    require(manifest.size <= 16L * 1024 * 1024) { "网页归档清单过大" }
                    val root = Json.obj(zip.getInputStream(manifest).use { it.readBytes() }.toString(Charsets.UTF_8))
                    return root.maps("assets").take(MAX_LINES).mapNotNull { a ->
                        val url = a.str("originalUrl")
                        if (url.isBlank()) null else web(url, manifest.time.coerceAtLeast(0), "网页归档 $name：${a.str("status")}")
                    }
                }
                val events = zip.entries().asSequence().filter { !it.isDirectory && it.name.substringAfterLast('/').endsWith("events.jsonl") }.toList()
                require(events.isNotEmpty()) { "压缩包不是 LiveTrace 项目包，也不是 WebForge 归档" }
                return events.flatMap { e ->
                    require(e.size <= 64L * 1024 * 1024) { "事件文件过大" }
                    zip.getInputStream(e).bufferedReader().use { fromJsonLines(it.lineSequence(), "livetrace") }
                }
            }
        }

        fun web(url: String, time: Long, note: String) =
            Evidence("web-${url.hashCode()}-${url.length}", time, "webforge", "web_resource", url.take(300), "$note\n$url".take(4000), "", "captured")
    }
}

data class Correlation(val host: String, val staticSources: List<String>, val evidence: List<Evidence>)

object Correlator {
    private val hostToken = Regex("(?i)[a-z0-9_-]+(?:\\.[a-z0-9_-]+)+")

    /** Exact host or sub-domain match only; substring matches would produce false links. */
    fun correlate(endpoints: List<Endpoint>, evidence: List<Evidence>): List<Correlation> {
        val byHost = endpoints.associateBy { it.host }
        val hits = LinkedHashMap<String, MutableList<Evidence>>()
        for (e in evidence) {
            val seen = HashSet<String>()
            hostToken.findAll(e.title + " " + e.detail).forEach { m ->
                var h = m.value.lowercase()
                while (h.count { it == '.' } >= 1) {
                    if (h in byHost && seen.add(h)) hits.getOrPut(h) { ArrayList() }.add(e)
                    h = h.substringAfter('.')
                }
            }
        }
        return hits.map { (host, list) -> Correlation(host, byHost.getValue(host).sources, list.take(50)) }.sortedBy { it.host }
    }
}

package dev.apkworkbench.core

import java.io.File
import java.util.zip.ZipFile

data class SearchHit(val kind: String, val target: String, val where: String)

/** On-demand search across every class, method call and string literal of a stored package. */
object Search {
    const val MAX_HITS = 1000

    fun run(source: File, displayName: String, query: String, workDir: File): List<SearchHit> {
        require(query.length >= 3) { "关键词至少 3 个字符" }
        val hits = LinkedHashSet<SearchHit>()
        val opened = Importer.open(source, displayName, workDir)
        fun match(s: String) = s.contains(query, ignoreCase = true)
        fun scan(bytes: ByteArray, label: String): List<SearchHit> {
            val found = LinkedHashSet<SearchHit>()
            val dex = Dex(bytes)
            dex.classNames.asSequence().filter(::match).take(200).forEach { found.add(SearchHit("类", it, label)) }
            dex.scan(::match, ::match,
                { if (found.size < MAX_HITS) found.add(SearchHit("调用", it.target, it.caller)) },
                { if (found.size < MAX_HITS) found.add(SearchHit("字符串", it.target.take(300), it.caller)) })
            return found.toList()
        }
        val pool = java.util.concurrent.Executors.newFixedThreadPool(Workers.count())
        try {
            for (part in opened.parts) {
                if (opened.format == PackageFormat.DEX) { hits.addAll(scan(part.file.readBytes(), part.label)); continue }
                ZipFile(part.file).use { zip ->
                    val running = ArrayList<java.util.concurrent.Future<List<SearchHit>>>()
                    zip.entries().asSequence().filter { !it.isDirectory }.forEach { e ->
                        if (match(e.name) && hits.size < MAX_HITS) hits.add(SearchHit("文件", e.name, part.label))
                        if (e.name.endsWith(".dex") && e.size in 112..(128L * 1024 * 1024))
                            running.add(pool.submit(java.util.concurrent.Callable {
                                runCatching { scan(zip.getInputStream(e).use { it.readBytes() }, e.name) }.getOrDefault(emptyList())
                            }))
                    }
                    running.forEach { hits.addAll(it.get()) }
                }
            }
        } finally {
            pool.shutdownNow()
        }
        return hits.take(MAX_HITS)
    }
}

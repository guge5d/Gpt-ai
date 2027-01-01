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
        fun scan(bytes: ByteArray, label: String) {
            val dex = Dex(bytes)
            dex.classNames.asSequence().filter(::match).take(200).forEach { hits.add(SearchHit("类", it, label)) }
            dex.scan(::match, ::match,
                { if (hits.size < MAX_HITS) hits.add(SearchHit("调用", it.target, it.caller)) },
                { if (hits.size < MAX_HITS) hits.add(SearchHit("字符串", it.target.take(300), it.caller)) })
        }
        for (part in opened.parts) {
            if (opened.format == PackageFormat.DEX) { scan(part.file.readBytes(), part.label); continue }
            ZipFile(part.file).use { zip ->
                zip.entries().asSequence().filter { !it.isDirectory }.forEach { e ->
                    if (match(e.name) && hits.size < MAX_HITS) hits.add(SearchHit("文件", e.name, part.label))
                    if (e.name.endsWith(".dex") && e.size in 112..(128L * 1024 * 1024) && hits.size < MAX_HITS)
                        runCatching { scan(zip.getInputStream(e).use { it.readBytes() }, e.name) }
                }
            }
        }
        return hits.take(MAX_HITS)
    }
}

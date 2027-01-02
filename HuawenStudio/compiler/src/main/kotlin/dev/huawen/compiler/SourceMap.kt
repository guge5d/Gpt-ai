package dev.huawen.compiler

/**
 * A decoded mapping record. Line numbers are zero-based; columns follow the
 * Source Map v3 convention (UTF-16 code units, zero-based).
 */
data class SourceMapEntry(
    val generatedLine: Int,
    val generatedColumn: Int,
    val sourceIndex: Int,
    val originalLine: Int,
    val originalColumn: Int,
    val irNodeId: String,
    val originNodeIds: List<String>
)

data class SourceMapV3(
    val sources: List<String>,
    val mappings: String,
    val sourcesContent: List<String?>,
    val entries: List<SourceMapEntry>,
    val file: String? = null,
    val version: Int = 3,
    val names: List<String> = emptyList()
) {
    init {
        require(version == 3) { "Only Source Map version 3 is supported." }
        require(sources.size == sourcesContent.size) {
            "sources and sourcesContent must have matching lengths."
        }
        require(entries.all {
            it.generatedLine >= 0 &&
                it.generatedColumn >= 0 &&
                it.sourceIndex in sources.indices &&
                it.originalLine >= 0 &&
                it.originalColumn >= 0
        }) { "Source map entries contain an invalid coordinate." }
    }

    fun toJson(): String = buildString {
        append("{\"version\":").append(version)
        if (file != null) append(",\"file\":").append(jsonString(file))
        append(",\"sources\":").append(jsonArray(sources))
        append(",\"names\":").append(jsonArray(names))
        append(",\"mappings\":").append(jsonString(mappings))
        append(",\"sourcesContent\":").append(
            sourcesContent.joinToString(prefix = "[", postfix = "]") {
                it?.let(::jsonString) ?: "null"
            }
        )
        append('}')
    }

    private fun jsonArray(values: List<String>): String =
        values.joinToString(prefix = "[", postfix = "]") { jsonString(it) }

    private fun jsonString(value: String): String = buildString {
        append('"')
        value.forEachIndexed { index, ch ->
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> when {
                    ch.code < 0x20 -> append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    Character.isHighSurrogate(ch) &&
                        (index + 1 >= value.length || !Character.isLowSurrogate(value[index + 1])) ->
                        append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    Character.isLowSurrogate(ch) &&
                        (index == 0 || !Character.isHighSurrogate(value[index - 1])) ->
                        append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    else -> append(ch)
                }
            }
        }
        append('"')
    }
}

/** Encodes Source Map v3 mappings using Base64 VLQ deltas. */
internal object SourceMapV3Encoder {
    private const val BASE64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    fun encode(entries: List<SourceMapEntry>): String {
        if (entries.isEmpty()) return ""
        val sorted = entries.sortedWith(
            compareBy<SourceMapEntry> { it.generatedLine }
                .thenBy { it.generatedColumn }
        )
        val lastLine = sorted.last().generatedLine
        val byLine = sorted.groupBy { it.generatedLine }
        return buildString {
            var previousSource = 0
            var previousOriginalLine = 0
            var previousOriginalColumn = 0
            for (line in 0..lastLine) {
                if (line > 0) append(';')
                var previousGeneratedColumn = 0
                val lineEntries = byLine[line].orEmpty()
                lineEntries.forEachIndexed { index, entry ->
                    if (index > 0) append(',')
                    appendVlq(entry.generatedColumn - previousGeneratedColumn)
                    appendVlq(entry.sourceIndex - previousSource)
                    appendVlq(entry.originalLine - previousOriginalLine)
                    appendVlq(entry.originalColumn - previousOriginalColumn)
                    previousGeneratedColumn = entry.generatedColumn
                    previousSource = entry.sourceIndex
                    previousOriginalLine = entry.originalLine
                    previousOriginalColumn = entry.originalColumn
                }
            }
        }
    }

    private fun StringBuilder.appendVlq(value: Int) {
        var encoded = if (value < 0) ((-value.toLong()) shl 1) or 1L else value.toLong() shl 1
        do {
            var digit = (encoded and 31L).toInt()
            encoded = encoded ushr 5
            if (encoded > 0) digit = digit or 32
            append(BASE64[digit])
        } while (encoded > 0)
    }
}

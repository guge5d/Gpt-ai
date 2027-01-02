package dev.huawen.compiler

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Immutable source text captured for one compilation.
 *
 * Offsets are deliberately named by unit: UTF-16 offsets are used by Kotlin
 * String APIs, UTF-8 offsets are used by file formats, and columns count
 * Unicode code points as required by the Hua language specification.
 */
data class SourceFile(
    val id: String,
    val path: String,
    val version: Long,
    val contentHash: String,
    val text: String
)

data class SourcePosition(
    val utf16Offset: Int,
    val utf8ByteOffset: Int,
    val line: Int,
    val column: Int,
    val utf16Column: Int
)

data class SourceRange(
    val fileId: String,
    val start: SourcePosition,
    val end: SourcePosition
)

private fun normalizeSourcePath(path: String): String {
    require(path.isNotBlank()) { "Source path must not be blank." }
    val portable = path.replace('\\', '/')
    require(!portable.startsWith('/') && !Regex("^[A-Za-z]:").containsMatchIn(portable)) {
        "Source path must be relative to the project root."
    }
    require(portable.none { it.code == 0 || it.code < 0x20 || it.code == 0x7F }) {
        "Source path contains a control character."
    }
    val segments = mutableListOf<String>()
    for (segment in portable.split('/')) {
        when (segment) {
            "", "." -> Unit
            ".." -> {
                require(segments.isNotEmpty()) { "Source path escapes the project root." }
                segments.removeAt(segments.lastIndex)
            }
            else -> segments += segment
        }
    }
    require(segments.isNotEmpty()) { "Source path must identify a file." }
    return segments.joinToString("/")
}

class SourceSnapshot internal constructor(val file: SourceFile) {
    val text: String get() = file.text
    private val utf8Offsets = buildUtf8OffsetMap(text)
    private val lineStarts = buildLineStarts(text)

    fun positionAt(utf16Offset: Int): SourcePosition {
        require(utf16Offset in 0..text.length) { "Source offset is outside the file." }
        val lineIndex = lineStarts.binarySearch(utf16Offset).let { if (it >= 0) it else -it - 2 }
            .coerceAtLeast(0)
        val lineStart = lineStarts[lineIndex]
        require(!(utf16Offset > 0 && utf16Offset < text.length &&
            Character.isLowSurrogate(text[utf16Offset]) &&
            Character.isHighSurrogate(text[utf16Offset - 1]))) {
            "Source offset must not split a Unicode surrogate pair."
        }
        return SourcePosition(
            utf16Offset = utf16Offset,
            utf8ByteOffset = utf8Offsets[utf16Offset],
            line = lineIndex + 1,
            column = text.codePointCount(lineStart, utf16Offset) + 1,
            utf16Column = utf16Offset - lineStart + 1
        )
    }

    fun range(startUtf16: Int, endUtf16: Int): SourceRange {
        require(startUtf16 <= endUtf16) { "Source range start must not exceed end." }
        return SourceRange(file.id, positionAt(startUtf16), positionAt(endUtf16))
    }

    private fun buildUtf8OffsetMap(value: String): IntArray {
        val offsets = IntArray(value.length + 1)
        var index = 0
        var bytes = 0
        while (index < value.length) {
            val current = value[index]
            require(!Character.isLowSurrogate(current)) { "Source text contains an unpaired low surrogate." }
            require(!Character.isHighSurrogate(current) ||
                (index + 1 < value.length && Character.isLowSurrogate(value[index + 1]))) {
                "Source text contains an unpaired high surrogate."
            }
            val cp = value.codePointAt(index)
            val width = Character.charCount(cp)
            offsets[index] = bytes
            if (width == 2) offsets[index + 1] = bytes
            bytes += when {
                cp <= 0x7F -> 1
                cp <= 0x7FF -> 2
                cp <= 0xFFFF -> 3
                else -> 4
            }
            index += width
            offsets[index] = bytes
        }
        return offsets
    }

    private fun buildLineStarts(value: String): IntArray {
        val starts = mutableListOf(0)
        var i = 0
        while (i < value.length) {
            when (value[i]) {
                '\r' -> {
                    if (i + 1 < value.length && value[i + 1] == '\n') i++
                    starts += i + 1
                }
                '\n' -> starts += i + 1
            }
            i++
        }
        return starts.toIntArray()
    }
}

/**
 * Owns source versions and creates immutable snapshots. Registering the same
 * path again advances its version; previously returned snapshots never change.
 */
class SourceManager {
    private val latestByPath = linkedMapOf<String, SourceFile>()
    private var nextId = 1L

    @Synchronized
    fun register(path: String, text: String): SourceSnapshot {
        require(text.length <= HuaCompilerLimits.MAX_SOURCE_CHARS) {
            "Source text exceeds the compiler character budget."
        }
        val normalizedPath = normalizeSourcePath(path)
        val previous = latestByPath[normalizedPath]
        val version = (previous?.version ?: 0L) + 1L
        val id = previous?.id ?: "source:" + nextId++
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val file = SourceFile(id, normalizedPath, version, hash, text)
        latestByPath[normalizedPath] = file
        return SourceSnapshot(file)
    }

    /**
     * Removes one registered path. Existing snapshots remain immutable and valid
     * while callers retain them; this only releases the manager's strong reference.
     */
    @Synchronized
    fun unregister(path: String): Boolean =
        latestByPath.remove(normalizeSourcePath(path)) != null

    /**
     * Releases every source file retained by this manager. Hosts should call this
     * when a project/workspace is closed and discard snapshots owned by that project.
     */
    @Synchronized
    fun clear() {
        latestByPath.clear()
    }

    @Synchronized
    fun latest(path: String): SourceSnapshot? =
        latestByPath[normalizeSourcePath(path)]?.let(::SourceSnapshot)

    @Synchronized
    fun files(): List<SourceFile> = latestByPath.values.toList()
}

package dev.webforge.studio

import java.io.File
import java.util.Base64
import java.util.zip.ZipFile

/** Best-effort single-file HTML exporter for a WebForge ZIP archive. */
object SingleFileHtmlExporter {
    data class Result(val html: String, val embeddedResources: Int, val skippedReferences: Int, val embeddedBytes: Long)

    private val attribute = Regex("(?is)(\\b(?:src|href|poster)\\s*=\\s*)(['\\\"])(.*?)\\2")
    private val cssUrl = Regex("(?is)url\\(\\s*(['\\\"]?)(.*?)\\1\\s*\\)")
    private val cssImport = Regex("(?is)@import\\s+(?:url\\(\\s*)?(['\\\"])(.*?)\\1\\s*\\)?([^;]*);")
    private val srcsetAttr = Regex("(?is)(\\bsrcset\\s*=\\s*)(['\\\"])(.*?)\\2")
    private val styleAttr = Regex("(?is)(\\bstyle\\s*=\\s*)(['\\\"])(.*?)\\2")

    fun build(archive: File, maxEmbeddedBytes: Long = 20L * 1024 * 1024): Result {
        require(archive.isFile) { "归档文件不存在" }
        require(maxEmbeddedBytes > 0) { "嵌入大小上限必须大于 0" }
        ZipFile(archive).use { zip ->
            val index = zip.getEntry("index.html") ?: error("归档缺少 index.html")
            require(!index.isDirectory) { "index.html 无效" }
            var usedBytes = 0L
            var embedded = 0
            var skipped = 0
            fun dataUri(path: String, basePath: String, depth: Int = 0): String? {
                val raw = path.trim()
                if (raw.isEmpty() || raw.startsWith("#") || raw.startsWith("data:", true) || raw.startsWith("blob:", true) || raw.startsWith("http:", true) || raw.startsWith("https:", true) || raw.startsWith("//") || raw.startsWith("javascript:", true) || raw.startsWith("mailto:", true)) return null
                val clean = raw.substringBefore('#').substringBefore('?')
                if (clean.isBlank()) return null
                val parent = basePath.substringBeforeLast('/', "")
                val combined = if (clean.startsWith('/')) clean.removePrefix("/") else listOf(parent, clean).filter { it.isNotEmpty() }.joinToString("/")
                val normalized = normalize(combined) ?: return null
                val entry = zip.getEntry(normalized)?.takeUnless { it.isDirectory } ?: return null
                val size = entry.size
                if (size < 0 || usedBytes + size > maxEmbeddedBytes) return null
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                if (usedBytes + bytes.size > maxEmbeddedBytes) return null
                val mime = mimeFor(normalized)
                val payload = if (mime == "text/css" && depth < 3) {
                    rewriteCss(bytes.toString(Charsets.UTF_8), normalized, depth + 1, ::dataUri).toByteArray(Charsets.UTF_8)
                } else bytes
                usedBytes += payload.size
                embedded++
                return "data:$mime;base64," + Base64.getEncoder().encodeToString(payload)
            }
            var html = zip.getInputStream(index).bufferedReader(Charsets.UTF_8).use { it.readText() }
            html = html.replace(attribute) { match ->
                val prefix = match.groupValues[1]
                val quote = match.groupValues[2]
                val ref = match.groupValues[3]
                val uri = dataUri(ref, "index.html")
                if (uri == null) { if (ref.isNotBlank() && !ref.startsWith("#") && !ref.startsWith("data:", true) && !ref.startsWith("http:", true) && !ref.startsWith("https:", true)) skipped++; match.value }
                else "$prefix$quote$uri$quote"
            }
            html = html.replace(srcsetAttr) { match ->
                val rewritten = rewriteSrcset(match.groupValues[3]) { ref -> dataUri(ref, "index.html") }
                "${match.groupValues[1]}${match.groupValues[2]}$rewritten${match.groupValues[2]}"
            }
            html = html.replace(styleAttr) { match ->
                val rewritten = rewriteCss(match.groupValues[3], "index.html", 1, ::dataUri)
                "${match.groupValues[1]}${match.groupValues[2]}$rewritten${match.groupValues[2]}"
            }
            html = Regex("(?is)(<style\\b[^>]*>)(.*?)(</style\\s*>)").replace(html) { match ->
                match.groupValues[1] + rewriteCss(match.groupValues[2], "index.html", 1, ::dataUri) + match.groupValues[3]
            }
            val note = "<!-- WebForge single-file export: best-effort; dynamic imports, runtime requests, iframe documents and external URLs may remain unavailable. -->\n"
            return Result(note + html, embedded, skipped, usedBytes)
        }
    }

    private fun rewriteCss(css: String, basePath: String, depth: Int, resolver: (String, String, Int) -> String?): String {
        var output = css.replace(cssImport) { match ->
            val ref = match.groupValues[2]
            val embedded = resolver(ref, basePath, depth)
            if (embedded == null) { "@import ${match.groupValues[1]}$ref${match.groupValues[1]}${match.groupValues[3]};" }
            else "@import url(\'$embedded\')${match.groupValues[3]};"
        }
        output = output.replace(cssUrl) { match ->
            val ref = match.groupValues[2]
            val embedded = resolver(ref, basePath, depth)
            if (embedded == null) match.value else "url(\'$embedded\')"
        }
        return output
    }

    private fun rewriteSrcset(value: String, resolver: (String) -> String?): String {
        // Data URLs contain commas; leave the complete attribute untouched rather than corrupting candidates.
        if (value.contains("data:", ignoreCase = true)) return value
        return value.split(',').joinToString(",") { candidate ->
        val trimmed = candidate.trim()
        if (trimmed.isEmpty()) return@joinToString candidate
        val parts = trimmed.split(Regex("\\s+"), limit = 2)
        val embedded = resolver(parts[0])
        if (embedded == null) trimmed
        else listOf(embedded, parts.getOrNull(1)).filterNotNull().joinToString(" ")
        }
    }

    private fun normalize(path: String): String? {
        val parts = ArrayDeque<String>()
        path.replace('\\', '/').split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isEmpty()) return null else parts.removeLast()
                else -> parts.add(part)
            }
        }
        return parts.joinToString("/").takeIf { it.isNotBlank() }
    }

    private fun mimeFor(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "css" -> "text/css"
        "js", "mjs" -> "text/javascript"
        "html", "htm" -> "text/html"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "avif" -> "image/avif"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        "mp3" -> "audio/mpeg"
        "ogg" -> "audio/ogg"
        "json", "map" -> "application/json"
        else -> "application/octet-stream"
    }
}

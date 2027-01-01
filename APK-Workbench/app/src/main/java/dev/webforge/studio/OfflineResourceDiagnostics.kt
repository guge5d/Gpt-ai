package dev.webforge.studio

import java.io.File
import java.net.URI

/** Scans archived HTML/CSS references without making network requests. */
object OfflineResourceDiagnostics {
    data class Result(
        val scannedDocuments: Int,
        val localReferences: Int,
        val missingLocal: List<String>,
        val externalReferences: List<String>,
        val ignoredReferences: Int
    ) {
        val isClean: Boolean get() = missingLocal.isEmpty()
        fun toMarkdown(): String = buildString {
            appendLine("# WebForge 离线资源诊断")
            appendLine()
            appendLine("- 扫描文档：$scannedDocuments")
            appendLine("- 本地引用：$localReferences")
            appendLine("- 缺失本地资源：${missingLocal.size}")
            appendLine("- 外部网络引用：${externalReferences.size}")
            appendLine("- 忽略引用：$ignoredReferences")
            appendLine()
            appendLine("## 缺失的本地资源")
            if (missingLocal.isEmpty()) appendLine("无") else missingLocal.distinct().forEach { appendLine("- `$it`") }
            appendLine()
            appendLine("## 仍指向网络的资源")
            if (externalReferences.isEmpty()) appendLine("无") else externalReferences.distinct().forEach { appendLine("- `$it`") }
            appendLine()
            appendLine("> 本报告仅检查归档中 HTML/CSS 可静态识别的引用，不代表运行时动态加载、脚本逻辑或媒体播放一定完整。")
        }
    }

    private val attrPattern = Regex("(?is)\\b(?:src|href|poster|data|action)\\s*=\\s*(?:\\\"([^\\\"]*)\\\"|'([^']*)'|([^\\s>]+))")
    private val cssPattern = Regex("(?is)url\\(\\s*(['\\\"]?)(.*?)\\1\\s*\\)|@import\\s+(?:url\\()?\\s*(['\\\"])(.*?)\\3")
    private val srcsetPattern = Regex("(?is)\\bsrcset\\s*=\\s*(?:\\\"([^\\\"]*)\\\"|'([^']*)')")

    fun scan(root: File): Result {
        require(root.isDirectory) { "预览目录不存在" }
        val canonicalRoot = root.canonicalFile
        val docs = root.walkTopDown().filter { it.isFile && (it.extension.equals("html", true) || it.extension.equals("htm", true) || it.extension.equals("css", true)) }.toList()
        val missing = linkedSetOf<String>()
        val external = linkedSetOf<String>()
        var localCount = 0
        var ignored = 0
        docs.forEach { document ->
            val text = runCatching { document.readText(Charsets.UTF_8) }.getOrDefault("")
            val refs = mutableListOf<String>()
            attrPattern.findAll(text).forEach { m -> refs += (1..3).firstNotNullOfOrNull { m.groups[it]?.value } ?: "" }
            srcsetPattern.findAll(text).forEach { m ->
                val value = m.groups[1]?.value ?: m.groups[2]?.value.orEmpty()
                value.split(',').forEach { candidate -> refs += candidate.trim().split(Regex("\\s+"), limit = 2).first() }
            }
            if (document.extension.equals("css", true)) {
                cssPattern.findAll(text).forEach { m -> refs += (m.groups[2]?.value ?: m.groups[4]?.value).orEmpty() }
            } else {
                text.splitToSequence("<style", "</style>").drop(1).forEach { block ->
                    cssPattern.findAll(block).forEach { m -> refs += (m.groups[2]?.value ?: m.groups[4]?.value).orEmpty() }
                }
            }
            refs.forEach refLoop@ { raw ->
                val ref = raw.trim().trim('"', '\'')
                if (ref.isEmpty() || ref.startsWith("#") || ref.startsWith("data:", true) || ref.startsWith("blob:", true) || ref.startsWith("javascript:", true) || ref.startsWith("mailto:", true) || ref.startsWith("tel:", true)) {
                    ignored++; return@refLoop
                }
                if (ref.startsWith("http://", true) || ref.startsWith("https://", true) || ref.startsWith("//")) {
                    external += ref; return@refLoop
                }
                val pathPart = ref.substringBefore('#').substringBefore('?')
                if (pathPart.isBlank()) { ignored++; return@refLoop }
                val resolved = runCatching {
                    val base = URI(document.relativeTo(canonicalRoot).invariantSeparatorsPath)
                    val target = base.resolve(URI(pathPart)).normalize().path
                    File(canonicalRoot, target.removePrefix("/"))
                }.getOrNull()
                if (resolved == null || (resolved.canonicalFile != canonicalRoot && !resolved.canonicalPath.startsWith(canonicalRoot.path + File.separator))) {
                    missing += "${document.relativeTo(canonicalRoot).invariantSeparatorsPath} -> $ref"
                } else {
                    localCount++
                    if (!resolved.isFile) missing += "${document.relativeTo(canonicalRoot).invariantSeparatorsPath} -> $ref"
                }
            }
        }
        return Result(docs.size, localCount, missing.toList(), external.toList(), ignored)
    }
}

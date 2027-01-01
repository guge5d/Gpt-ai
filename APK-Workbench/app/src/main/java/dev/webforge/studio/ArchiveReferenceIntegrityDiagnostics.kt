package dev.webforge.studio

import java.io.File
import java.net.URI

/**
 * Checks statically discoverable references in archived HTML, CSS and JavaScript.
 * It deliberately does not execute scripts or attempt network requests.
 */
object ArchiveReferenceIntegrityDiagnostics {
    data class Result(
        val scannedDocuments: Int,
        val scannedScripts: Int,
        val checkedReferences: Int,
        val resolvedReferences: Int,
        val missingLocal: List<String>,
        val externalReferences: List<String>,
        val unsupportedDynamicReferences: Int
    ) {
        val isClean: Boolean get() = missingLocal.isEmpty()

        fun toMarkdown(): String = buildString {
            appendLine("## 资源引用完整性检查")
            appendLine("- 扫描文档（HTML/CSS/JS）：$scannedDocuments")
            appendLine("- JavaScript 文件：$scannedScripts")
            appendLine("- 检查的静态引用：$checkedReferences")
            appendLine("- 已解析到本地文件：$resolvedReferences")
            appendLine("- 缺失本地引用：${missingLocal.size}")
            appendLine("- 外部网络引用：${externalReferences.size}")
            appendLine("- 未静态解析的动态引用提示：$unsupportedDynamicReferences")
            appendLine()
            appendLine("### 缺失引用")
            if (missingLocal.isEmpty()) appendLine("无") else missingLocal.distinct().take(200).forEach { appendLine("- `$it`") }
            appendLine()
            appendLine("### 外部引用")
            if (externalReferences.isEmpty()) appendLine("无") else externalReferences.distinct().take(100).forEach { appendLine("- `$it`") }
            appendLine()
            appendLine("> 本检查不会执行网页脚本或发起网络请求。仅识别 HTML 属性、srcset、CSS url/@import，以及 JavaScript 静态 import/export-from、require、importScripts 和字面量 import()。变量拼接、运行时计算 URL、XHR/fetch 动态目标及框架运行时加载不在静态验证范围内。")
        }
    }

    private data class Ref(val value: String, val base: String, val owner: String)

    private val attribute = Regex("(?is)\\b(?:src|href|poster|data|action)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))")
    private val srcset = Regex("(?is)\\bsrcset\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')")
    private val cssUrl = Regex("(?is)url\\(\\s*(['\"]?)(.*?)\\1\\s*\\)|@import\\s+(?:url\\()?\\s*(['\"])(.*?)\\3")
    private val jsImport = Regex("(?m)(?:\\b(?:import|export)\\s+(?:[^;]*?\\s+from\\s+)?|\\bimport\\s*\\(|\\brequire\\s*\\(|\\bimportScripts\\s*\\()\\s*(['\"])(.*?)\\1")
    private val htmlBase = Regex("(?is)<base\\b[^>]*\\bhref\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))")
    private val scriptBlock = Regex("(?is)<script\\b[^>]*>(.*?)</script\\s*>")
    private val styleBlock = Regex("(?is)<style\\b[^>]*>(.*?)</style\\s*>")

    fun scan(root: File): Result {
        require(root.isDirectory) { "归档目录不存在" }
        val canonicalRoot = root.canonicalFile
        val files = root.walkTopDown().filter {
            it.isFile && it.extension.lowercase() in setOf("html", "htm", "css", "js", "mjs", "cjs")
        }.toList()
        val missing = linkedSetOf<String>()
        val external = linkedSetOf<String>()
        var checked = 0
        var resolved = 0
        var scripts = 0
        var dynamicHints = 0

        fun addReference(raw: String, base: String, owner: String) {
            val value = raw.trim().trim('"', '\'')
            if (value.isEmpty() || value.startsWith("#") || value.startsWith("data:", true) ||
                value.startsWith("blob:", true) || value.startsWith("javascript:", true) ||
                value.startsWith("mailto:", true) || value.startsWith("tel:", true)) return
            if (value.startsWith("http://", true) || value.startsWith("https://", true) || value.startsWith("//")) {
                external += "$owner -> $value"
                return
            }
            if (base.startsWith("http://", true) || base.startsWith("https://", true)) {
                val resolvedExternal = runCatching { URI(base).resolve(URI(value)).toString() }.getOrDefault(value)
                external += "$owner -> $resolvedExternal"
                return
            }
            val path = value.substringBefore('#').substringBefore('?')
            if (path.isBlank()) return
            checked++
            val target = runCatching {
                val baseUri = URI(base)
                val resolvedUri = baseUri.resolve(URI(path)).normalize()
                if (resolvedUri.isAbsolute && resolvedUri.scheme !in setOf("file")) return@runCatching null
                val relative = if (resolvedUri.isAbsolute) resolvedUri.path else resolvedUri.path
                val clean = relative.removePrefix("/")
                File(canonicalRoot, clean)
            }.getOrNull()
            if (target == null) {
                missing += "$owner -> $value (无法解析路径)"
                return
            }
            val canonical = runCatching { target.canonicalFile }.getOrNull()
            if (canonical == null || (canonical != canonicalRoot && !canonical.path.startsWith(canonicalRoot.path + File.separator))) {
                missing += "$owner -> $value (路径越界)"
            } else if (!canonical.isFile) {
                missing += "$owner -> $value"
            } else resolved++
        }

        files.forEach { file ->
            val owner = file.relativeTo(canonicalRoot).invariantSeparatorsPath
            val content = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
            val isHtml = file.extension.lowercase() in setOf("html", "htm")
            val isCss = file.extension.equals("css", true)
            val isJs = file.extension.lowercase() in setOf("js", "mjs", "cjs")
            if (isJs) scripts++
            var documentBase = owner
            if (isHtml) {
                val baseValue = htmlBase.find(content)?.let { m -> (1..3).firstNotNullOfOrNull { m.groups[it]?.value } }
                if (!baseValue.isNullOrBlank()) {
                    val basePath = baseValue.substringBefore('#').substringBefore('?')
                    if (basePath.startsWith("http://", true) || basePath.startsWith("https://", true) || basePath.startsWith("//")) {
                        external += "$owner -> <base href=$baseValue>"
                        documentBase = baseValue
                    } else if (basePath.isNotBlank()) {
                        documentBase = runCatching {
                            URI(owner).resolve(URI(basePath)).normalize().path.removePrefix("/")
                        }.getOrDefault(owner)
                    }
                }
                attribute.findAll(content).forEach { m ->
                    val v = (1..3).firstNotNullOfOrNull { m.groups[it]?.value }.orEmpty()
                    addReference(v, documentBase, owner)
                }
                srcset.findAll(content).forEach { m ->
                    (m.groups[1]?.value ?: m.groups[2]?.value.orEmpty()).split(',').forEach { candidate ->
                        candidate.trim().split(Regex("\\s+"), limit = 2).firstOrNull()?.let { addReference(it, documentBase, owner) }
                    }
                }
                styleBlock.findAll(content).forEach { block ->
                    cssUrl.findAll(block.groupValues[1]).forEach { m ->
                        addReference(m.groups[2]?.value ?: m.groups[4]?.value.orEmpty(), documentBase, owner)
                    }
                }
                scriptBlock.findAll(content).forEach { block ->
                    collectJs(block.groupValues[1], documentBase, owner, ::addReference).also { dynamicHints += it }
                }
            }
            if (isCss) {
                cssUrl.findAll(content).forEach { m ->
                    addReference(m.groups[2]?.value ?: m.groups[4]?.value.orEmpty(), owner, owner)
                }
            }
            if (isJs) dynamicHints += collectJs(content, owner, owner, ::addReference)
        }
        return Result(files.size, scripts, checked, resolved, missing.toList(), external.toList(), dynamicHints)
    }

    private fun collectJs(text: String, base: String, owner: String, add: (String, String, String) -> Unit): Int {
        var count = 0
        jsImport.findAll(text).forEach { match ->
            val target = match.groups[2]?.value.orEmpty()
            if (target.startsWith("./") || target.startsWith("../") || target.startsWith("/")) add(target, base, owner)
        }
        // Count likely computed/dynamic loading constructs that cannot be resolved safely.
        Regex("(?is)\\b(?:import|require|fetch|XMLHttpRequest)\\s*\\([^'\"]|\\bsrc\\s*=\\s*[^'\"]").findAll(text).forEach { count++ }
        return count
    }
}

package dev.webforge.studio

import com.google.gson.JsonParser
import java.io.File

/** Audits the collector's manifest-to-file mapping without executing page code or using the network. */
object ArchiveResourceMapDiagnostics {
    data class Result(
        val manifestPresent: Boolean,
        val totalAssets: Int,
        val savedAssets: Int,
        val unresolvedAssets: Int,
        val missingMappedFiles: List<String>,
        val unsafePaths: List<String>,
        val duplicateLocalPaths: List<String>,
        val savedWithoutProvenance: List<String>,
        val parseError: String? = null
    ) {
        val mappingClean: Boolean get() = manifestPresent && parseError == null && missingMappedFiles.isEmpty() && unsafePaths.isEmpty() && duplicateLocalPaths.isEmpty()

        fun toMarkdown(): String = buildString {
            appendLine("## 归档资源映射审计")
            if (!manifestPresent) {
                appendLine("未找到 `manifest.json`，无法核对来源 URL 与本地文件映射。")
                return@buildString
            }
            if (parseError != null) {
                appendLine("清单无法解析：$parseError")
                return@buildString
            }
            appendLine("- 清单资源：$totalAssets")
            appendLine("- 已保存：$savedAssets")
            appendLine("- 未成功采集：$unresolvedAssets")
            appendLine("- 映射文件缺失：${missingMappedFiles.size}")
            appendLine("- 不安全本地路径：${unsafePaths.size}")
            appendLine("- 重复本地路径：${duplicateLocalPaths.size}")
            appendLine("- 缺少来源关系：${savedWithoutProvenance.size}")
            fun section(title: String, values: List<String>) {
                appendLine(); appendLine("### $title")
                if (values.isEmpty()) appendLine("无") else values.distinct().take(100).forEach { appendLine("- `$it`") }
            }
            section("映射文件缺失", missingMappedFiles)
            section("不安全本地路径", unsafePaths)
            section("重复本地路径", duplicateLocalPaths)
            section("缺少来源关系", savedWithoutProvenance)
            appendLine()
            appendLine("> 本审计核对 manifest.json 中记录的静态映射，不会执行 JavaScript，也不会验证动态请求或网页运行时行为。")
        }
    }

    fun scan(root: File): Result {
        require(root.isDirectory) { "归档目录不存在" }
        val manifest = File(root, "manifest.json")
        if (!manifest.isFile) return Result(false, 0, 0, 0, emptyList(), emptyList(), emptyList(), emptyList())
        val json = runCatching { JsonParser.parseString(manifest.readText(Charsets.UTF_8)).asJsonObject }
            .getOrElse { error ->
                return Result(true, 0, 0, 0, emptyList(), emptyList(), emptyList(), emptyList(), error.message ?: "JSON 格式无效")
            }
        val assets = json.getAsJsonArray("assets")
        val missing = mutableListOf<String>()
        val unsafe = mutableListOf<String>()
        val duplicates = mutableListOf<String>()
        val noProvenance = mutableListOf<String>()
        val seenPaths = mutableSetOf<String>()
        var saved = 0
        var unresolved = 0
        val canonicalRoot = root.canonicalFile
        assets?.forEach { element ->
            if (!element.isJsonObject) return@forEach
            val asset = element.asJsonObject
            val status = asset.string("status")
            val source = asset.string("originalUrl") ?: "<unknown>"
            if (status != "saved") {
                unresolved++
                return@forEach
            }
            saved++
            val localPath = asset.string("localPath")
            if (localPath.isNullOrBlank()) {
                missing += "$source -> <empty localPath>"
                return@forEach
            }
            val normalized = localPath.replace('\\', '/')
            if (normalized.startsWith('/') || normalized.split('/').any { it == ".." } || Regex("^[A-Za-z]:").containsMatchIn(normalized)) {
                unsafe += "$source -> $localPath"
                return@forEach
            }
            if (!seenPaths.add(normalized)) duplicates += normalized
            val target = File(root, normalized)
            val safe = runCatching {
                val canonical = target.canonicalFile
                canonical == canonicalRoot || canonical.path.startsWith(canonicalRoot.path + File.separator)
            }.getOrDefault(false)
            if (!safe) {
                unsafe += "$source -> $localPath"
                return@forEach
            }
            if (!target.isFile) missing += "$source -> $localPath"
            val refs = asset.get("referencedBy")
            if (refs == null || refs.isJsonNull || !refs.isJsonArray || refs.asJsonArray.size() == 0) noProvenance += "$source -> $localPath"
        }
        return Result( true, assets?.size() ?: 0, saved, unresolved, missing, unsafe, duplicates, noProvenance)
    }

    private fun com.google.gson.JsonObject.string(key: String): String? =
        get(key)?.takeUnless { it.isJsonNull }?.let { runCatching { it.asString }.getOrNull() }
}

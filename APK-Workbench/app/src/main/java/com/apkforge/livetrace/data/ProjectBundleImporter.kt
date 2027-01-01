package com.apkforge.livetrace.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

/** Validates and restores a LiveTrace project bundle into a new, isolated local project. */
object ProjectBundleImporter {
    data class Result(
        val project: InvestigationProject,
        val targetCount: Int,
        val sessionCount: Int,
        val eventCount: Long,
        val annotationCount: Int
    )

    fun importFrom(input: InputStream, context: Context, repository: InvestigationProjectRepository, cacheDir: File): Result {
        val staging = File(cacheDir, "livetrace-project-import-${UUID.randomUUID()}")
        require(staging.mkdirs() || staging.isDirectory) { "无法创建项目导入临时目录" }
        var createdProjectId: String? = null
        try {
            extractSafely(input, staging)
            val manifestFile = File(staging, "project/manifest.json")
            require(manifestFile.isFile) { "缺少项目清单" }
            require(manifestFile.length() <= MAX_METADATA_FILE_BYTES) { "项目清单文件过大" }
            val manifest = JSONObject(manifestFile.readText(Charsets.UTF_8))
            require(manifest.optString("schema") == "apkforge.livetrace.project-bundle.v1") { "不支持的项目 ZIP 版本" }
            verifyIntegrity(staging)

            val eventFile = File(staging, "events/events.jsonl")
            require(eventFile.isFile) { "缺少完整事件 JSONL" }
            val sourceName = manifest.optString("projectName", "导入调查项目").trim().ifBlank { "导入调查项目" }
            val safeName = ("导入 · " + sourceName).take(80)
            val project = repository.createProject(safeName)
            createdProjectId = project.id

            val targetsIndexFile = File(staging, "targets/index.json")
            require(targetsIndexFile.length() <= MAX_METADATA_FILE_BYTES) { "目标索引文件过大" }
            val targetsIndex = JSONObject(targetsIndexFile.readText(Charsets.UTF_8))
            val targetItems = targetsIndex.optJSONArray("items") ?: JSONArray()
            require(targetItems.length() <= MAX_TARGETS && targetItems.length() == manifest.optInt("targetCount")) { "目标数量与项目清单不一致或超过安全限制" }
            var targetCount = 0
            val expectedTargetPaths = linkedSetOf<String>()
            val targetIds = HashSet<String>()
            for (i in 0 until targetItems.length()) {
                val item = targetItems.getJSONObject(i)
                val targetId = item.optString("id")
                require(targetId.matches(Regex("[A-Za-z0-9_-]{1,64}")) && targetIds.add(targetId)) { "目标 ID 无效或重复" }
                val path = safeBundlePath(item.optString("staticReportPath"))
                require(path == "targets/$targetId/static-report.json") { "目标报告路径与目标 ID 不匹配" }
                expectedTargetPaths += path
                val reportFile = File(staging, path)
                require(reportFile.isFile && reportFile.length() <= MAX_REPORT_BYTES) { "目标静态报告缺失或超出 32 MiB 限制" }
                val reportJson = reportFile.readText(Charsets.UTF_8)
                JSONObject(reportJson)
                val packageName = item.optString("packageName").takeUnless { it.isBlank() || it == "null" }
                val label = item.optString("label", packageName ?: "未识别目标")
                repository.upsertTarget(project.id, packageName, label, reportJson)
                targetCount++
            }
            val actualTargetPaths = staging.walkTopDown().filter { it.isFile && it.relativeTo(staging).invariantSeparatorsPath.startsWith("targets/") && it.name == "static-report.json" }
                .map { it.relativeTo(staging).invariantSeparatorsPath }.toSet()
            require(actualTargetPaths == expectedTargetPaths) { "目标索引与静态报告文件不一致" }

            val sessionsIndexFile = File(staging, "sessions/index.json")
            require(sessionsIndexFile.length() <= MAX_METADATA_FILE_BYTES) { "会话索引文件过大" }
            val sessionsIndex = JSONObject(sessionsIndexFile.readText(Charsets.UTF_8))
            val sessionItems = sessionsIndex.optJSONArray("items") ?: JSONArray()
            require(sessionItems.length() <= MAX_SESSIONS && sessionItems.length() == manifest.optInt("sessionCount")) { "会话数量与项目清单不一致或超过安全限制" }
            var sessionCount = 0
            val sessionIds = HashSet<String>()
            val expectedSessionPaths = linkedSetOf<String>()
            for (i in 0 until sessionItems.length()) {
                val item = sessionItems.getJSONObject(i)
                val id = item.optString("id")
                require(id.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "会话 ID 无效" }
                require(sessionIds.add(id)) { "会话清单包含重复 ID" }
                val sessionPath = "sessions/$id/manifest.json"
                expectedSessionPaths += sessionPath
                val sessionManifestFile = File(staging, sessionPath)
                require(sessionManifestFile.isFile && sessionManifestFile.length() <= MAX_METADATA_FILE_BYTES) { "会话 $id 缺少独立清单或清单过大" }
                val sessionManifest = JSONObject(sessionManifestFile.readText(Charsets.UTF_8))
                require(sessionManifest.optString("id") == id &&
                    sessionManifest.optString("type") == item.optString("type") &&
                    sessionManifest.optString("status") == item.optString("status") &&
                    sessionManifest.optLong("startedAt") == item.optLong("startedAt") &&
                    sessionManifest.optInt("eventCount") == item.optInt("eventCount")) { "会话索引与独立清单不一致：$id" }
                val importedStatus = item.optString("status", "unknown")
                repository.importSession(project.id, InvestigationSession(
                    id = id,
                    type = item.optString("type", "unknown"),
                    targetPackage = item.optString("targetPackage").takeUnless { it.isBlank() || it == "null" },
                    targetLabel = item.optString("targetLabel", "未命名目标"),
                    sourceName = item.optString("sourceName", ""),
                    startedAt = item.optLong("startedAt"),
                    endedAt = if (item.isNull("endedAt")) null else item.optLong("endedAt"),
                    eventCount = item.optInt("eventCount").coerceAtLeast(0),
                    status = importedStatus
                ))
                sessionCount++
            }
            val actualSessionPaths = staging.walkTopDown().filter { it.isFile && it.relativeTo(staging).invariantSeparatorsPath.startsWith("sessions/") && it.name == "manifest.json" }
                .map { it.relativeTo(staging).invariantSeparatorsPath }.toSet()
            require(actualSessionPaths == expectedSessionPaths) { "会话索引与独立会话清单文件不一致" }

            val eventStats = EventLogScanner.scan(eventFile, sessionIds, MAX_EVENTS)
            require(eventStats.validLines == manifest.optLong("eventCount")) { "有效事件数量与项目清单不一致" }
            require(eventStats.invalidLines == manifest.optLong("invalidEventLineCount", 0L)) { "无效/未完成事件行数量与项目清单不一致" }
            require(eventStats.unlinkedSessionReferences == manifest.optLong("unlinkedSessionReferenceCount", 0L)) { "未关联会话的事件数量与项目清单不一致" }

            val projectEvents = File(repository.projectDirectory(project.id), "events.jsonl")
            projectEvents.parentFile?.mkdirs()
            eventFile.copyTo(projectEvents, overwrite = true)

            val annotationsFile = File(staging, "review/evidence-annotations.json")
            var annotationCount = 0
            if (annotationsFile.isFile) {
                require(annotationsFile.length() <= MAX_ANNOTATION_BYTES) { "人工标注文件超过 64 MiB 限制" }
                val root = JSONObject(annotationsFile.readText(Charsets.UTF_8))
                require(root.optString("schema") == "apkforge.livetrace.annotations.v1") { "人工标注文件版本不受支持" }
                val items = root.optJSONArray("items") ?: JSONArray()
                require(items.length() <= MAX_ANNOTATIONS) { "人工标注数量超过安全限制" }
                val restoredAnnotations = ArrayList<EvidenceAnnotation>(items.length())
                for (i in 0 until items.length()) {
                    val item = items.getJSONObject(i)
                    restoredAnnotations += EvidenceAnnotation(
                        eventId = item.optString("eventId"),
                        verdict = item.optString("verdict"),
                        note = item.optString("note"),
                        updatedAt = item.optLong("updatedAt")
                    )
                }
                EvidenceAnnotations(context, project.id).replaceAll(restoredAnnotations)
                annotationCount = restoredAnnotations.size
            }
            return Result(project, targetCount, sessionCount, eventStats.validLines, annotationCount)
        } catch (error: Throwable) {
            createdProjectId?.let { runCatching { repository.deleteProject(it) } }
            throw error
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun extractSafely(input: InputStream, staging: File) {
        val root = staging.canonicalFile
        val seen = HashSet<String>()
        var totalBytes = 0L
        var entries = 0
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries++
                require(entries <= MAX_ENTRIES) { "ZIP 条目数量超过限制" }
                val normalized = entry.name.replace('\\', '/').trimEnd('/')
                require(normalized.isNotBlank() && !normalized.startsWith('/') && !normalized.contains('\u0000')) { "ZIP 中存在非法路径" }
                val parts = normalized.split('/')
                require(parts.none { it == ".." || it == "." || it.isBlank() }) { "ZIP 路径包含目录穿越片段" }
                if (entry.isDirectory) {
                    zip.closeEntry()
                    continue
                }
                require(seen.add(normalized)) { "ZIP 中存在重复文件：$normalized" }
                require(isAllowedPath(normalized)) { "ZIP 含有不支持的文件：$normalized" }
                val output = File(staging, normalized)
                require(output.canonicalFile.toPath().startsWith(root.toPath())) { "ZIP 路径越界" }
                output.parentFile?.mkdirs()
                var fileBytes = 0L
                FileOutputStream(output).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        fileBytes += count
                        totalBytes += count
                        require(fileBytes <= MAX_ENTRY_BYTES && totalBytes <= MAX_TOTAL_BYTES) { "ZIP 解压数据超过安全上限" }
                        out.write(buffer, 0, count)
                    }
                }
                zip.closeEntry()
            }
        }
        require(seen.containsAll(REQUIRED_FILES)) { "ZIP 缺少必要项目文件" }
    }

    private fun isAllowedPath(path: String): Boolean {
        if (path in REQUIRED_FILES || path == "README.txt") return true
        if (Regex("targets/[A-Za-z0-9_-]{1,64}/static-report\\.json").matches(path)) return true
        if (Regex("sessions/[A-Za-z0-9_-]{1,64}/manifest\\.json").matches(path)) return true
        return false
    }

    private fun safeBundlePath(path: String): String {
        require(path.isNotBlank() && !path.startsWith('/') && !path.contains('\\')) { "清单文件路径无效" }
        require(path.split('/').none { it == ".." || it == "." || it.isBlank() }) { "清单文件路径越界" }
        return path
    }

    private fun verifyIntegrity(staging: File) {
        val inventoryFile = File(staging, "integrity/sha256.json")
        require(inventoryFile.isFile) { "缺少 SHA-256 完整性清单" }
        require(inventoryFile.length() <= MAX_INVENTORY_BYTES) { "完整性清单文件过大" }
        val inventory = JSONObject(inventoryFile.readText(Charsets.UTF_8))
        require(inventory.optString("algorithm") == "SHA-256") { "不支持的完整性算法" }
        val files = inventory.optJSONArray("files") ?: error("完整性清单缺少文件数组")
        val expected = linkedMapOf<String, Pair<String, Long>>()
        for (i in 0 until files.length()) {
            val item = files.getJSONObject(i)
            val path = safeBundlePath(item.optString("path"))
            require(path != "integrity/sha256.json") { "完整性清单不能包含自身" }
            require(expected.put(path, item.optString("sha256") to item.optLong("sizeBytes")) == null) { "完整性清单含有重复路径" }
        }
        val actualPaths = staging.walkTopDown().filter { it.isFile && it.relativeTo(staging).invariantSeparatorsPath != "integrity/sha256.json" }
            .map { it.relativeTo(staging).invariantSeparatorsPath }.toSet()
        require(actualPaths == expected.keys) { "归档文件列表与 SHA-256 清单不一致" }
        expected.forEach { (path, expectedValue) ->
            val file = File(staging, path)
            require(file.isFile && file.length() == expectedValue.second) { "文件大小校验失败：$path" }
            require(sha256(file) == expectedValue.first) { "SHA-256 校验失败：$path" }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private val REQUIRED_FILES = setOf(
        "project/manifest.json", "targets/index.json", "sessions/index.json", "events/events.jsonl",
        "analysis/cross-target-comparison.json", "review/evidence-annotations.json", "integrity/sha256.json"
    )
    private const val MAX_ENTRIES = 25_000
    private const val MAX_ENTRY_BYTES = 512L * 1024L * 1024L
    private const val MAX_TOTAL_BYTES = 768L * 1024L * 1024L
    private const val MAX_REPORT_BYTES = 32L * 1024L * 1024L
    private const val MAX_TARGETS = 50
    private const val MAX_SESSIONS = 20_000
    private const val MAX_ANNOTATIONS = 100_000
    private const val MAX_ANNOTATION_BYTES = 64L * 1024L * 1024L
    private const val MAX_METADATA_FILE_BYTES = 16L * 1024L * 1024L
    private const val MAX_INVENTORY_BYTES = 32L * 1024L * 1024L
    private const val MAX_EVENTS = 5_000_000L
}

package dev.webforge.studio

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/** A small app-private archive index. The ZIP remains the source of truth. */
class ArchiveLibrary(context: Context) {
    data class Entry(
        val filePath: String,
        val fileName: String,
        val pageUrl: String,
        val createdAt: Long,
        val fileBytes: Long
    )

    private val gson = Gson()
    private val indexFile = File(context.filesDir, "webforge/archive-history.json")

    @Synchronized fun list(): List<Entry> {
        if (!indexFile.isFile) return emptyList()
        return runCatching {
            val type = object : TypeToken<List<Entry>>() {}.type
            gson.fromJson<List<Entry>>(indexFile.readText(Charsets.UTF_8), type).orEmpty()
                .filter { File(it.filePath).isFile }
                .sortedByDescending { it.createdAt }
        }.getOrDefault(emptyList())
    }

    @Synchronized fun add(file: File, pageUrl: String) {
        val updated = (list().filterNot { it.filePath == file.absolutePath } + Entry(
            file.absolutePath, file.name, pageUrl, file.lastModified(), file.length()
        )).sortedByDescending { it.createdAt }.take(100)
        indexFile.parentFile?.mkdirs()
        indexFile.writeText(gson.toJson(updated), Charsets.UTF_8)
    }
}

/** Verifies ZIP structure and each saved resource's post-rewrite digest from manifest.json. */
object ArchiveIntegrityChecker {
    data class Result(
        val validZip: Boolean,
        val hasIndex: Boolean,
        val hasManifest: Boolean,
        val checkedAssets: Int,
        val missingAssets: List<String>,
        val hashMismatches: List<String>,
        val unresolvedCount: Int,
        val message: String
    ) {
        val isComplete: Boolean get() = validZip && hasIndex && hasManifest && missingAssets.isEmpty() && hashMismatches.isEmpty() && unresolvedCount == 0
    }

    fun check(file: File): Result {
        if (!file.isFile) return Result(false, false, false, 0, emptyList(), emptyList(), 0, "归档文件不存在")
        return runCatching {
            ZipFile(file).use { zip ->
                // Force every ZIP member through its decompressor so CRC/truncation errors surface.
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (!entry.isDirectory) zip.getInputStream(entry).use { input ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count == 0 && input.read() < 0) break
                        }
                    }
                }
                val indexEntry = zip.getEntry("index.html")
                val index = indexEntry != null && !indexEntry.isDirectory
                val manifestEntry = zip.getEntry("manifest.json")?.takeUnless { it.isDirectory }
                if (manifestEntry == null) return@use Result(true, index, false, 0, emptyList(), emptyList(), 0, "缺少 manifest.json")
                val manifest = zip.getInputStream(manifestEntry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                val root = com.google.gson.JsonParser.parseString(manifest).asJsonObject
                val assets = root.getAsJsonArray("assets")
                val missing = mutableListOf<String>()
                val mismatches = mutableListOf<String>()
                var checked = 0
                assets?.forEach { element ->
                    val asset = element.asJsonObject
                    if (asset.get("status")?.asString != "saved") return@forEach
                    checked++
                    val path = asset.get("localPath")?.takeUnless { it.isJsonNull }?.asString
                    if (path.isNullOrBlank()) {
                        missing += asset.get("originalUrl")?.asString ?: "<unknown>"
                        return@forEach
                    }
                    val entry = zip.getEntry(path)
                    if (entry == null || entry.isDirectory) {
                        missing += path
                        return@forEach
                    }
                    val expected = asset.get("storedSha256")?.takeUnless { it.isJsonNull }?.asString
                    if (!expected.isNullOrBlank()) {
                        val actual = zip.getInputStream(entry).use { input ->
                            val digest = MessageDigest.getInstance("SHA-256")
                            val buffer = ByteArray(8192)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                digest.update(buffer, 0, n)
                            }
                            digest.digest().joinToString("") { "%02x".format(it) }
                        }
                        if (!actual.equals(expected, true)) mismatches += path
                    }
                }
                val unresolved = root.get("unresolvedCount")?.asInt ?: 0
                val message = buildString {
                    append("ZIP 结构正常；入口页 ").append(if (index) "存在" else "缺失")
                    append("；资源校验 ").append(checked).append(" 项")
                    append("；缺失 ").append(missing.size).append(" 项；哈希异常 ").append(mismatches.size).append(" 项")
                    append("；未成功采集资源 ").append(unresolved).append(" 项")
                }
                Result(true, index, true, checked, missing, mismatches, unresolved, message)
            }
        }.getOrElse { error ->
            Result(false, false, false, 0, emptyList(), emptyList(), 0, "归档校验失败：${error.message ?: error.javaClass.simpleName}")
        }
    }
}

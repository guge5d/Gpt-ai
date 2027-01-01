package dev.apkworkbench.core

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

data class ProjectInfo(val id: String, val title: String, val packageName: String, val versionName: String, val updatedAt: Long, val evidenceCount: Int)

/**
 * One directory per analysed artifact (keyed by SHA-256) holding static analysis,
 * evidence from every tool, and user notes. All writes are atomic.
 */
class ProjectStore(private val root: File) {
    private fun dir(id: String): File {
        require(ID.matches(id)) { "无效项目编号" }
        return File(root, id)
    }

    @Synchronized
    fun save(a: Analysis): String {
        require(a.sha256.length == 64)
        val id = a.sha256.take(24)
        atomic(File(dir(id), ANALYSIS), Json.write(a.toMap()))
        return id
    }

    fun load(id: String): Analysis = Analysis.fromMap(Json.obj(File(dir(id), ANALYSIS).readText()))

    fun list(): List<ProjectInfo> = root.listFiles().orEmpty().filter { ID.matches(it.name) }.mapNotNull { d ->
        runCatching {
            val a = load(d.name)
            ProjectInfo(d.name, title(d.name) ?: a.name, a.packageName, a.versionName,
                d.listFiles().orEmpty().maxOf { it.lastModified() }, evidence(d.name).size)
        }.getOrNull()
    }.sortedByDescending { it.updatedAt }

    private fun title(id: String) = File(dir(id), TITLE).takeIf { it.isFile }?.readText()?.ifBlank { null }
    fun rename(id: String, title: String) = atomic(File(dir(id), TITLE), title.trim().take(120))
    fun notes(id: String) = File(dir(id), NOTES).takeIf { it.isFile }?.readText().orEmpty()
    fun saveNotes(id: String, text: String) = atomic(File(dir(id), NOTES), text.take(200_000))
    /** Bookmarks are "view<TAB>line text" so they survive re-analysis that shifts line numbers. */
    fun bookmarks(id: String): List<String> = File(dir(id), BOOKMARKS).takeIf { it.isFile }?.readLines()?.filter { it.isNotBlank() }.orEmpty()
    @Synchronized fun toggleBookmark(id: String, mark: String): List<String> {
        val clean = mark.replace('\n', ' ').take(600)
        val all = bookmarks(id).toMutableList()
        if (!all.remove(clean)) all.add(clean)
        atomic(File(dir(id), BOOKMARKS), all.takeLast(500).joinToString("\n"))
        return all
    }
    fun delete(id: String) { dir(id).deleteRecursively() }

    fun evidence(id: String): List<Evidence> = File(dir(id), EVIDENCE).takeIf { it.isFile }
        ?.bufferedReader()?.use { Evidence.fromJsonLines(it.lineSequence(), "unknown") }.orEmpty()

    /** Merges by id so repeated syncs never duplicate records. Returns how many were new. */
    @Synchronized
    fun addEvidence(id: String, incoming: List<Evidence>): Int {
        val all = LinkedHashMap<String, Evidence>()
        evidence(id).forEach { all["${it.source}\u0000${it.id}"] = it }
        val before = all.size
        incoming.forEach { all.putIfAbsent("${it.source}\u0000${it.id}", it) }
        val kept = all.values.sortedBy { it.timestamp }.takeLast(Evidence.MAX_LINES)
        atomic(File(dir(id), EVIDENCE), kept.joinToString("") { Json.write(it.toMap()) + "\n" })
        return all.size - before
    }

    /** Portable project bundle with a checksum list. The original APK is not included. */
    fun export(id: String, out: OutputStream) {
        val d = dir(id)
        require(File(d, ANALYSIS).isFile) { "项目不存在" }
        val sums = LinkedHashMap<String, String>()
        ZipOutputStream(out).use { zip ->
            for (name in FILES) {
                val f = File(d, name)
                if (!f.isFile) continue
                val digest = MessageDigest.getInstance("SHA-256")
                zip.putNextEntry(ZipEntry(name))
                val tee = DigestOutputStream(zip, digest)
                f.inputStream().use { it.copyTo(tee) }
                tee.flush()
                zip.closeEntry()
                sums[name] = Importer.hex(digest.digest())
            }
            zip.putNextEntry(ZipEntry(CHECKSUMS))
            zip.write(Json.write(mapOf("schema" to BUNDLE, "files" to sums)).toByteArray())
            zip.closeEntry()
        }
    }

    /** Verifies every checksum before touching the store; merges evidence into an existing project. */
    @Synchronized
    fun import(bundle: File): String {
        ZipFile(bundle).use { zip ->
            fun bytes(name: String): ByteArray {
                val e = zip.getEntry(name) ?: throw ImportException("项目包缺少 $name")
                val out = java.io.ByteArrayOutputStream()
                zip.getInputStream(e).use { Importer.copyLimited(it, out, MAX_FILE) }
                return out.toByteArray()
            }
            val index = Json.obj(bytes(CHECKSUMS).toString(Charsets.UTF_8))
            require(index.str("schema") == BUNDLE) { "不支持的项目包版本" }
            val sums = index["files"] as? Map<*, *> ?: throw ImportException("校验清单损坏")
            val content = FILES.filter { it in sums.keys }.associateWith { name ->
                bytes(name).also {
                    if (Importer.hex(MessageDigest.getInstance("SHA-256").digest(it)) != sums[name]) throw ImportException("$name 校验失败，项目包已损坏或被改动")
                }
            }
            val analysis = Analysis.fromMap(Json.obj(content[ANALYSIS]?.toString(Charsets.UTF_8) ?: throw ImportException("项目包没有分析数据")))
            require(analysis.sha256.matches(Regex("[0-9a-f]{64}"))) { "分析数据里的哈希无效" }
            val existed = File(dir(analysis.sha256.take(24)), ANALYSIS).isFile
            val id = if (existed) analysis.sha256.take(24) else save(analysis)
            content[EVIDENCE]?.let { addEvidence(id, Evidence.fromJsonLines(it.toString(Charsets.UTF_8).lineSequence(), "unknown")) }
            content[NOTES]?.toString(Charsets.UTF_8)?.let { incoming ->
                val current = notes(id)
                if (current.isBlank()) saveNotes(id, incoming) else if (incoming.isNotBlank() && incoming !in current) saveNotes(id, "$current\n\n--- 导入的备注 ---\n$incoming")
            }
            content[BOOKMARKS]?.toString(Charsets.UTF_8)?.lines()?.filter { it.isNotBlank() && it !in bookmarks(id) }?.forEach { toggleBookmark(id, it) }
            content[TITLE]?.toString(Charsets.UTF_8)?.let { if (title(id) == null) rename(id, it) }
            return id
        }
    }

    private fun atomic(target: File, text: String) {
        target.parentFile!!.mkdirs()
        val tmp = File.createTempFile("write", ".tmp", target.parentFile)
        try {
            tmp.writeText(text)
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
    }

    private companion object {
        val ID = Regex("[0-9a-f]{24}")
        const val ANALYSIS = "analysis.json"
        const val EVIDENCE = "evidence.jsonl"
        const val NOTES = "notes.txt"
        const val TITLE = "title.txt"
        const val BOOKMARKS = "bookmarks.txt"
        const val CHECKSUMS = "checksums.json"
        const val BUNDLE = "apkworkbench.project.v1"
        const val MAX_FILE = 128L * 1024 * 1024
        val FILES = listOf(ANALYSIS, EVIDENCE, NOTES, TITLE, BOOKMARKS)
    }
}

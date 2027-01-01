package com.apkforge.livetrace.data

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Properties
import java.util.UUID

/** Project-scoped metadata store. Runtime events and annotations live beside the project metadata. */
data class InvestigationProject(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long
)

data class InvestigationTarget(
    val id: String,
    val packageName: String?,
    val label: String,
    val importedAt: Long,
    val staticReportJson: String?
)

data class InvestigationSession(
    val id: String,
    val type: String,
    val targetPackage: String?,
    val targetLabel: String,
    val sourceName: String,
    val startedAt: Long,
    val endedAt: Long?,
    val eventCount: Int,
    val status: String
)

class InvestigationProjectRepository(private val filesDir: File) {
    private val projectsRoot = File(filesDir, "investigation-projects")

    init { projectsRoot.mkdirs() }

    @Synchronized fun ensureDefaultProject(): InvestigationProject {
        val existing = readProject("default")
        if (existing != null) return existing
        val now = System.currentTimeMillis()
        val project = InvestigationProject("default", "默认调查项目", now, now)
        writeProject(project)
        return project
    }

    @Synchronized fun listProjects(): List<InvestigationProject> {
        ensureDefaultProject()
        return projectsRoot.listFiles()?.filter { it.isDirectory && it.name.matches(Regex("[A-Za-z0-9_-]{1,64}")) }
            ?.mapNotNull { readProject(it.name) }
            ?.sortedWith(compareByDescending<InvestigationProject> { it.updatedAt }.thenBy { it.name })
            ?: emptyList()
    }

    @Synchronized fun createProject(name: String): InvestigationProject {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "项目名称不能为空" }
        require(clean.length <= 80) { "项目名称不能超过 80 个字符" }
        require(listProjects().size < 50) { "单设备最多创建 50 个调查项目" }
        val now = System.currentTimeMillis()
        val project = InvestigationProject(UUID.randomUUID().toString(), clean, now, now)
        writeProject(project)
        return project
    }

    @Synchronized fun renameProject(projectId: String, name: String): InvestigationProject {
        val old = readProject(projectId) ?: error("调查项目不存在")
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= 80) { "项目名称需为 1–80 个字符" }
        return old.copy(name = clean, updatedAt = System.currentTimeMillis()).also(::writeProject)
    }

    @Synchronized fun getProject(projectId: String): InvestigationProject? = readProject(projectId)

    @Synchronized fun listTargets(projectId: String): List<InvestigationTarget> {
        val dir = File(projectDir(projectId), "targets")
        if (!dir.exists()) return emptyList()
        return dir.listFiles()?.filter { it.isDirectory }?.mapNotNull { folder ->
            val p = readProperties(File(folder, "target.properties")) ?: return@mapNotNull null
            val reportFile = File(folder, "static-report.json")
            InvestigationTarget(
                id = p.getProperty("id", folder.name),
                packageName = p.getProperty("packageName")?.takeIf { it.isNotBlank() },
                label = p.getProperty("label", "未命名目标"),
                importedAt = p.getProperty("importedAt", "0").toLongOrNull() ?: 0L,
                staticReportJson = if (reportFile.isFile && reportFile.length() <= MAX_REPORT_BYTES) reportFile.readText(Charsets.UTF_8) else null
            )
        }?.sortedByDescending { it.importedAt } ?: emptyList()
    }

    @Synchronized fun upsertTarget(projectId: String, packageName: String?, label: String, reportJson: String): InvestigationTarget {
        require(reportJson.toByteArray(Charsets.UTF_8).size <= MAX_REPORT_BYTES) { "静态报告超过 32 MiB 限制" }
        val existing = listTargets(projectId)
        val pkg = packageName?.trim()?.takeIf { it.isNotEmpty() }
        // A changed report for the same package is retained as a distinct imported build snapshot.
        val identity = (pkg ?: "unidentified") + ":" + sha256(reportJson)
        val id = sha256(identity).take(24)
        val folder = File(File(projectDir(projectId), "targets"), id)
        if (existing.none { it.id == id }) require(existing.size < 50) { "单个项目最多登记 50 个 APK 目标/报告版本" }
        val targetsRoot = File(projectDir(projectId), "targets")
        val existingBytes = targetsRoot.walkTopDown().filter { it.isFile && it.name == "static-report.json" && it.parentFile?.name != id }.sumOf { it.length() }
        require(existingBytes + reportJson.toByteArray(Charsets.UTF_8).size <= MAX_PROJECT_REPORT_BYTES) { "当前项目静态报告累计超过 96 MiB，请拆分项目后再导入" }
        folder.mkdirs()
        val now = System.currentTimeMillis()
        val old = readProperties(File(folder, "target.properties"))
        val baseLabel = label.trim().ifBlank { pkg ?: "未识别包名目标" }
        val suffix = " · " + id.take(6)
        val displayLabel = if (baseLabel.endsWith(suffix)) baseLabel else baseLabel + suffix
        val target = InvestigationTarget(id, pkg, displayLabel, now, reportJson)
        writeProperties(File(folder, "target.properties"), Properties().apply {
            setProperty("id", target.id)
            setProperty("packageName", target.packageName ?: "")
            setProperty("label", target.label)
            setProperty("importedAt", now.toString())
            setProperty("createdAt", old?.getProperty("createdAt") ?: now.toString())
        })
        atomicWrite(File(folder, "static-report.json"), reportJson.toByteArray(Charsets.UTF_8))
        touchProject(projectId)
        return target
    }

    @Synchronized fun listSessions(projectId: String): List<InvestigationSession> {
        val dir = File(projectDir(projectId), "sessions")
        if (!dir.exists()) return emptyList()
        return dir.listFiles()?.filter { it.isFile && it.name.endsWith(".properties") }
            ?.mapNotNull { file -> readSession(file) }
            ?.sortedByDescending { it.startedAt } ?: emptyList()
    }

    @Synchronized fun beginSession(projectId: String, type: String, targetPackage: String?, targetLabel: String, sourceName: String = ""): InvestigationSession {
        val id = UUID.randomUUID().toString()
        val session = InvestigationSession(id, type, targetPackage, targetLabel, sourceName, System.currentTimeMillis(), null, 0, "running")
        writeSession(projectId, session)
        touchProject(projectId)
        return session
    }

    @Synchronized fun finishSession(projectId: String, sessionId: String, eventCount: Int, status: String = "completed") {
        val file = sessionFile(projectId, sessionId)
        val current = readSession(file) ?: return
        writeSession(projectId, current.copy(endedAt = System.currentTimeMillis(), eventCount = eventCount.coerceAtLeast(0), status = status))
        touchProject(projectId)
    }

    @Synchronized fun closeInterruptedSessions(projectId: String) {
        listSessions(projectId).filter { it.status == "running" && it.endedAt == null }.forEach { session ->
            writeSession(projectId, session.copy(endedAt = System.currentTimeMillis(), status = "interrupted"))
        }
    }

    @Synchronized fun recordImportedSession(projectId: String, type: String, targetPackage: String?, targetLabel: String, sourceName: String, eventCount: Int): InvestigationSession {
        val now = System.currentTimeMillis()
        val session = InvestigationSession(UUID.randomUUID().toString(), type, targetPackage, targetLabel, sourceName, now, now, eventCount.coerceAtLeast(0), "completed")
        writeSession(projectId, session)
        touchProject(projectId)
        return session
    }

    /** Restores a session using its original ID so event.sessionId links remain valid after project import. */
    @Synchronized fun importSession(projectId: String, session: InvestigationSession) {
        require(session.id.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "无效导入会话 ID" }
        require(readProject(projectId) != null) { "调查项目不存在" }
        val restored = if (session.status == "running") session.copy(
            endedAt = session.endedAt ?: System.currentTimeMillis(), status = "interrupted"
        ) else session
        writeSession(projectId, restored)
        touchProject(projectId)
    }

    @Synchronized fun deleteProject(projectId: String): Boolean {
        require(projectId != "default") { "默认项目不能删除" }
        val dir = projectDir(projectId)
        if (!dir.exists()) return false
        return dir.deleteRecursively()
    }

    fun projectDirectory(projectId: String): File = projectDir(projectId)

    private fun projectDir(projectId: String): File {
        require(projectId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "无效项目 ID" }
        return File(projectsRoot, projectId)
    }

    private fun readProject(id: String): InvestigationProject? {
        val p = readProperties(File(projectDir(id), "project.properties")) ?: return null
        return InvestigationProject(id, p.getProperty("name", "未命名项目"), p.getProperty("createdAt", "0").toLongOrNull() ?: 0L,
            p.getProperty("updatedAt", "0").toLongOrNull() ?: 0L)
    }

    private fun writeProject(project: InvestigationProject) {
        projectDir(project.id).mkdirs()
        writeProperties(File(projectDir(project.id), "project.properties"), Properties().apply {
            setProperty("schema", "apkforge.livetrace.project.v1")
            setProperty("name", project.name)
            setProperty("createdAt", project.createdAt.toString())
            setProperty("updatedAt", project.updatedAt.toString())
        })
    }

    private fun touchProject(projectId: String) {
        val current = readProject(projectId) ?: return
        writeProject(current.copy(updatedAt = System.currentTimeMillis()))
    }

    private fun sessionFile(projectId: String, sessionId: String): File {
        require(sessionId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "无效会话 ID" }
        return File(File(projectDir(projectId), "sessions"), "$sessionId.properties")
    }

    private fun writeSession(projectId: String, session: InvestigationSession) {
        val file = sessionFile(projectId, session.id)
        writeProperties(file, Properties().apply {
            setProperty("id", session.id); setProperty("type", session.type)
            setProperty("targetPackage", session.targetPackage ?: ""); setProperty("targetLabel", session.targetLabel)
            setProperty("sourceName", session.sourceName); setProperty("startedAt", session.startedAt.toString())
            setProperty("endedAt", session.endedAt?.toString() ?: ""); setProperty("eventCount", session.eventCount.toString())
            setProperty("status", session.status)
        })
    }

    private fun readSession(file: File): InvestigationSession? {
        val p = readProperties(file) ?: return null
        return runCatching {
            InvestigationSession(p.getProperty("id") ?: file.nameWithoutExtension, p.getProperty("type", "unknown"),
                p.getProperty("targetPackage")?.takeIf { it.isNotBlank() }, p.getProperty("targetLabel", "全部可见应用"),
                p.getProperty("sourceName", ""), p.getProperty("startedAt", "0").toLong(),
                p.getProperty("endedAt")?.takeIf { it.isNotBlank() }?.toLong(),
                p.getProperty("eventCount", "0").toInt().coerceAtLeast(0), p.getProperty("status", "unknown"))
        }.getOrNull()
    }

    private fun readProperties(file: File): Properties? {
        if (!file.isFile || file.length() > MAX_METADATA_BYTES) return null
        return runCatching { Properties().apply { FileInputStream(file).use(::load) } }.getOrNull()
    }

    private fun writeProperties(file: File, properties: Properties) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(temp).use { properties.store(it, "APKForge LiveTrace local metadata") }
        if (!temp.renameTo(file)) {
            FileOutputStream(file).use { out -> temp.inputStream().use { input -> input.copyTo(out) } }
            temp.delete()
        }
    }

    private fun atomicWrite(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(temp).use { it.write(bytes); it.fd.sync() }
        if (!temp.renameTo(file)) {
            FileOutputStream(file).use { it.write(bytes); it.fd.sync() }
            temp.delete()
        }
    }

    private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    companion object {
        private const val MAX_REPORT_BYTES = 32L * 1024L * 1024L
        private const val MAX_PROJECT_REPORT_BYTES = 96L * 1024L * 1024L
        private const val MAX_METADATA_BYTES = 1024L * 1024L
    }
}

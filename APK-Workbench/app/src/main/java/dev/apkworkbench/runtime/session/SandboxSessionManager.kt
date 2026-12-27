package dev.apkworkbench.runtime.session

import android.content.Context
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.engine.SandboxSessionState
import dev.apkworkbench.runtime.engine.SandboxTarget
import dev.apkworkbench.runtime.store.RuntimeEventDatabase
import java.io.File
import java.util.UUID

data class CreatedSandboxSession(val config: SandboxSessionConfig, val workspace: File)

/** Creates app-private session workspaces; this is storage isolation, not process virtualization. */
class SandboxSessionManager(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.noBackupFilesDir, "runtime-sandbox/sessions")
    private val database = RuntimeEventDatabase(appContext)

    fun create(
        importedApk: File,
        target: SandboxTarget,
        networkEnabled: Boolean = false,
        maxStorageBytes: Long = 256L * 1024L * 1024L,
        maxRuntimeMs: Long = 15L * 60L * 1000L
    ): Result<CreatedSandboxSession> = runCatching {
        require(importedApk.isFile && importedApk.canRead()) { "Imported APK is not readable" }
        require(importedApk.length() > 0L) { "Imported APK is empty" }
        require(importedApk.length() <= maxStorageBytes) { "APK exceeds session storage quota" }
        require(maxStorageBytes in 1L..(2L * 1024L * 1024L * 1024L)) { "Invalid storage quota" }
        require(maxRuntimeMs in 1_000L..86_400_000L) { "Invalid runtime limit" }
        require(target.privateApkPath == importedApk.absolutePath) { "APK path does not match import result" }

        check(root.exists() || root.mkdirs()) { "Unable to create session root" }
        val id = UUID.randomUUID().toString()
        val workspace = File(root, id)
        check(workspace.mkdir()) { "Unable to create session workspace" }
        try {
            val targetDir = File(workspace, "target")
            check(targetDir.mkdir()) { "Unable to create target directory" }
            val staged = File(targetDir, "target.apk")
            importedApk.inputStream().buffered().use { input ->
                staged.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            check(staged.length() == importedApk.length()) { "APK staging copy was incomplete" }
            val config = SandboxSessionConfig(
                sessionId = id,
                target = target.copy(privateApkPath = staged.absolutePath),
                networkEnabled = networkEnabled,
                maxStorageBytes = maxStorageBytes,
                maxRuntimeMs = maxRuntimeMs
            )
            database.createSession(config)
            CreatedSandboxSession(config, workspace)
        } catch (error: Throwable) {
            workspace.deleteRecursively()
            throw error
        }
    }

    fun updateState(sessionId: String, state: SandboxSessionState) =
        database.updateSessionState(sessionId, state)

    fun listSessions() = database.listSessions()

    fun deleteSession(sessionId: String) {
        require(runCatching { UUID.fromString(sessionId) }.isSuccess) { "Invalid session ID" }
        database.deleteSession(sessionId)
        File(root, sessionId).deleteRecursively()
    }
}
package dev.apkworkbench.runtime.session

import android.content.Context
import dev.apkworkbench.runtime.engine.SandboxPreflight
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.engine.SandboxSessionState
import dev.apkworkbench.runtime.engine.SandboxTarget
import dev.apkworkbench.runtime.store.RuntimeEventDatabase
import java.io.File
import java.security.MessageDigest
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
        require(sha256(importedApk).equals(target.apkSha256, ignoreCase = true)) { "APK digest mismatch" }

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
            check(sha256(staged).equals(target.apkSha256, ignoreCase = true)) { "Staged APK digest mismatch" }

            val config = SandboxSessionConfig(
                sessionId = id,
                target = target.copy(privateApkPath = staged.absolutePath),
                networkEnabled = networkEnabled,
                maxStorageBytes = maxStorageBytes,
                maxRuntimeMs = maxRuntimeMs
            )
            val preflight = SandboxPreflight.validate(config, workspace)
            check(preflight.accepted) { "Sandbox preflight rejected: ${preflight.issues.joinToString()}" }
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

    /** Returns persisted runtime evidence for a session. */
    fun listEvents(sessionId: String, limit: Int = 500) = database.listEvents(sessionId, limit)

    fun deleteSession(sessionId: String) {
        require(runCatching { UUID.fromString(sessionId) }.isSuccess) { "Invalid session ID" }
        database.deleteSession(sessionId)
        File(root, sessionId).deleteRecursively()
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
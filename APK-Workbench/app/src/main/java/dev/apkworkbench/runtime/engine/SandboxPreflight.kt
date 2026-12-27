package dev.apkworkbench.runtime.engine

import java.io.File

data class SandboxPreflightResult(
    val accepted: Boolean,
    val issues: List<String>
)

/** Pure validation logic, kept separate so policy branches can be unit-tested. */
object SandboxPreflight {
    fun validate(config: SandboxSessionConfig, workspace: File): SandboxPreflightResult {
        val issues = mutableListOf<String>()
        if (!workspace.exists() || !workspace.isDirectory) issues += "workspace_missing"
        if (config.sessionId.isBlank()) issues += "session_id_empty"
        if (!config.sessionId.matches(Regex("[0-9a-fA-F-]{36}"))) issues += "session_id_invalid"
        if (!config.target.packageName.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))) {
            issues += "package_name_invalid"
        }
        if (!config.target.apkSha256.matches(Regex("[a-fA-F0-9]{64}"))) issues += "apk_sha256_invalid"
        if (config.maxStorageBytes !in 1L..(2L * 1024L * 1024L * 1024L)) issues += "storage_quota_invalid"
        if (config.maxRuntimeMs !in 1_000L..86_400_000L) issues += "runtime_limit_invalid"

        val apkPath = config.target.privateApkPath
        if (apkPath.isNullOrBlank()) {
            issues += "staged_apk_missing"
        } else {
            val root = workspace.canonicalFile
            val apk = File(apkPath).canonicalFile
            if (!apk.path.startsWith(root.path + File.separator)) issues += "apk_outside_workspace"
            if (!apk.isFile || !apk.canRead()) issues += "apk_unreadable"
            if (apk.isFile && apk.length() > config.maxStorageBytes) issues += "apk_exceeds_quota"
        }
        return SandboxPreflightResult(issues.isEmpty(), issues)
    }
}
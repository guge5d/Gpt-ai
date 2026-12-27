package dev.apkworkbench.runtime.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class SandboxPreflightTest {
    private fun fixture(): Pair<SandboxSessionConfig, File> {
        val root = createTempDir(prefix = "sandbox-preflight-")
        val targetDir = File(root, "target").apply { mkdirs() }
        val apk = File(targetDir, "target.apk").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val config = SandboxSessionConfig(
            sessionId = UUID.randomUUID().toString(),
            target = SandboxTarget("content://test/apk", "org.example.sample", "a".repeat(64), "1", 1,
                privateApkPath = apk.absolutePath)
        )
        return config to root
    }

    @Test fun acceptsValidWorkspaceAndStagedApk() {
        val (config, root) = fixture()
        try { assertTrue(SandboxPreflight.validate(config, root).accepted) }
        finally { root.deleteRecursively() }
    }

    @Test fun rejectsWorkspaceMissingOrNotDirectory() {
        val (config, root) = fixture()
        try {
            val missing = File(root, "does-not-exist")
            val result = SandboxPreflight.validate(config, missing)
            assertFalse(result.accepted)
            assertTrue("workspace_missing" in result.issues)
            val file = File(root, "not-a-directory").apply { writeText("x") }
            assertTrue("workspace_missing" in SandboxPreflight.validate(config, file).issues)
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsBlankAndMalformedSessionIds() {
        val (config, root) = fixture()
        try {
            assertTrue("session_id_empty" in SandboxPreflight.validate(config.copy(sessionId = ""), root).issues)
            assertTrue("session_id_invalid" in SandboxPreflight.validate(config.copy(sessionId = "bad"), root).issues)
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsMalformedPackageAndDigest() {
        val (config, root) = fixture()
        try {
            val changed = config.copy(target = config.target.copy(packageName = "not a package", apkSha256 = "bad"))
            val result = SandboxPreflight.validate(changed, root)
            assertFalse(result.accepted)
            assertTrue("package_name_invalid" in result.issues)
            assertTrue("apk_sha256_invalid" in result.issues)
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsInvalidStorageAndRuntimeLimits() {
        val (config, root) = fixture()
        try {
            val result = SandboxPreflight.validate(config.copy(maxStorageBytes = 0, maxRuntimeMs = -1), root)
            assertTrue("storage_quota_invalid" in result.issues)
            assertTrue("runtime_limit_invalid" in result.issues)
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsMissingApkPath() {
        val (config, root) = fixture()
        try {
            val result = SandboxPreflight.validate(config.copy(target = config.target.copy(privateApkPath = null)), root)
            assertFalse(result.accepted)
            assertTrue("staged_apk_missing" in result.issues)
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsApkOutsideWorkspace() {
        val (config, root) = fixture()
        val outside = File(root.parentFile, "outside-${UUID.randomUUID()}.apk").apply { writeBytes(byteArrayOf(1)) }
        try {
            val changed = config.copy(target = config.target.copy(privateApkPath = outside.absolutePath))
            assertTrue("apk_outside_workspace" in SandboxPreflight.validate(changed, root).issues)
        } finally { root.deleteRecursively(); outside.delete() }
    }

    @Test fun rejectsUnreadableOrNonFileApk() {
        val (config, root) = fixture()
        try {
            val directory = File(root, "target").absolutePath
            val result = SandboxPreflight.validate(config.copy(target = config.target.copy(privateApkPath = directory)), root)
            assertTrue("apk_unreadable" in result.issues)
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsApkLargerThanQuota() {
        val (config, root) = fixture()
        try {
            val result = SandboxPreflight.validate(config.copy(maxStorageBytes = 1), root)
            assertTrue("apk_exceeds_quota" in result.issues)
        } finally { root.deleteRecursively() }
    }
}
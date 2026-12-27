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
            target = SandboxTarget(
                sourceUri = "content://test/apk",
                packageName = "org.example.sample",
                apkSha256 = "a".repeat(64),
                versionName = "1",
                versionCode = 1,
                privateApkPath = apk.absolutePath
            )
        )
        return config to root
    }

    @Test fun acceptsValidWorkspaceAndStagedApk() {
        val (config, root) = fixture()
        try {
            assertTrue(SandboxPreflight.validate(config, root).accepted)
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsApkOutsideWorkspace() {
        val (config, root) = fixture()
        val outside = File(root.parentFile, "outside-target.apk").apply { writeBytes(byteArrayOf(1)) }
        try {
            val changed = config.copy(target = config.target.copy(privateApkPath = outside.absolutePath))
            assertFalse(SandboxPreflight.validate(changed, root).accepted)
            assertTrue("apk_outside_workspace" in SandboxPreflight.validate(changed, root).issues)
        } finally {
            root.deleteRecursively()
            outside.delete()
        }
    }

    @Test fun rejectsMalformedIdentityAndLimits() {
        val (config, root) = fixture()
        try {
            val changed = config.copy(
                target = config.target.copy(packageName = "not a package", apkSha256 = "bad"),
                maxRuntimeMs = -1
            )
            val result = SandboxPreflight.validate(changed, root)
            assertFalse(result.accepted)
            assertTrue("package_name_invalid" in result.issues)
            assertTrue("apk_sha256_invalid" in result.issues)
            assertTrue("runtime_limit_invalid" in result.issues)
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsMissingStagedApk() {
        val (config, root) = fixture()
        try {
            val changed = config.copy(target = config.target.copy(privateApkPath = null))
            assertFalse(SandboxPreflight.validate(changed, root).accepted)
            assertTrue("staged_apk_missing" in SandboxPreflight.validate(changed, root).issues)
        } finally { root.deleteRecursively() }
    }
}
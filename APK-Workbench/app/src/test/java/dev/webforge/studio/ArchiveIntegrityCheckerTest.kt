package dev.webforge.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveIntegrityCheckerTest {
    private fun sha256(value: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(value).joinToString("") { "%02x".format(it) }

    private fun createArchive(assetBytes: ByteArray, expectedHash: String, includeAsset: Boolean = true): File {
        val file = File.createTempFile("webforge-integrity", ".zip")
        val manifest = """{"unresolvedCount":0,"assets":[{"status":"saved","originalUrl":"https://example.test/a.css","localPath":"assets/a.css","storedSha256":"$expectedHash"}]}"""
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("index.html")); zip.write("<html></html>".toByteArray()); zip.closeEntry()
            zip.putNextEntry(ZipEntry("manifest.json")); zip.write(manifest.toByteArray()); zip.closeEntry()
            if (includeAsset) {
                zip.putNextEntry(ZipEntry("assets/a.css")); zip.write(assetBytes); zip.closeEntry()
            }
        }
        return file
    }

    @Test fun validatesSavedAssetDigestAndReportsUnresolvedResources() {
        val bytes = "body{color:red}".toByteArray()
        val archive = createArchive(bytes, sha256(bytes))
        try {
            val result = ArchiveIntegrityChecker.check(archive)
            assertTrue(result.validZip)
            assertTrue(result.hasIndex)
            assertTrue(result.hasManifest)
            assertEquals(1, result.checkedAssets)
            assertEquals(0, result.unresolvedCount)
            assertTrue(result.isComplete)
        } finally { archive.delete() }
    }

    @Test fun detectsMissingSavedAsset() {
        val bytes = "body{}".toByteArray()
        val archive = createArchive(bytes, sha256(bytes), includeAsset = false)
        try {
            val result = ArchiveIntegrityChecker.check(archive)
            assertEquals(1, result.missingAssets.size)
            assertFalse(result.isComplete)
        } finally { archive.delete() }
    }

    @Test fun detectsPostRewriteHashMismatch() {
        val expected = "original".toByteArray()
        val archive = createArchive("tampered".toByteArray(), sha256(expected))
        try {
            val result = ArchiveIntegrityChecker.check(archive)
            assertEquals(1, result.hashMismatches.size)
            assertFalse(result.isComplete)
        } finally { archive.delete() }
    }
}

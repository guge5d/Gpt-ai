package dev.webforge.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OfflineArchivePreviewTest {
    @Test fun extractsIndexAndAssets() {
        val root = createTempDir(prefix = "wfs-preview-test")
        try {
            val zip = File(root, "site.zip")
            ZipOutputStream(zip.outputStream()).use { out ->
                out.putNextEntry(ZipEntry("index.html")); out.write("<h1>offline</h1>".toByteArray()); out.closeEntry()
                out.putNextEntry(ZipEntry("assets/a.css")); out.write("body{}".toByteArray()); out.closeEntry()
            }
            val index = OfflineArchivePreview.extract(zip, File(root, "preview"))
            assertTrue(index.isFile)
            assertEquals("<h1>offline</h1>", index.readText())
            assertEquals("body{}", File(index.parentFile, "assets/a.css").readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsZipSlipPath() {
        val root = createTempDir(prefix = "wfs-preview-slip")
        try {
            val zip = File(root, "bad.zip")
            ZipOutputStream(zip.outputStream()).use { out ->
                out.putNextEntry(ZipEntry("../escaped.txt")); out.write("bad".toByteArray()); out.closeEntry()
                out.putNextEntry(ZipEntry("index.html")); out.write("ok".toByteArray()); out.closeEntry()
            }
            val result = runCatching { OfflineArchivePreview.extract(zip, File(root, "preview")) }
            assertTrue(result.isFailure)
            assertTrue(!File(root, "escaped.txt").exists())
        } finally { root.deleteRecursively() }
    }
}

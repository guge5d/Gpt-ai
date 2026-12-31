package dev.webforge.studio

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class OfflineResourceDiagnosticsTest {
    @Test fun findsMissingLocalAndExternalReferences() {
        val root = createTempDir(prefix = "wf-diagnostics")
        try {
            File(root, "assets").mkdirs()
            File(root, "assets/site.css").writeText("body{background:url('../img/bg.png')} @import url('missing.css')")
            File(root, "index.html").writeText("""<link href="assets/site.css"><img src="assets/logo.png"><script src="https://cdn.example/app.js"></script><img src="data:image/png;base64,AA">""")
            val result = OfflineResourceDiagnostics.scan(root)
            assertEquals(2, result.scannedDocuments)
            assertTrue(result.missingLocal.any { it.contains("logo.png") })
            assertTrue(result.missingLocal.any { it.contains("bg.png") })
            assertTrue(result.missingLocal.any { it.contains("missing.css") })
            assertTrue(result.externalReferences.any { it.contains("cdn.example") })
            assertFalse(result.isClean)
            assertTrue(result.toMarkdown().contains("缺失本地资源"))
        } finally { root.deleteRecursively() }
    }

    @Test fun acceptsExistingLocalAndIgnoresDataAndFragment() {
        val root = createTempDir(prefix = "wf-diagnostics")
        try {
            File(root, "img").mkdirs()
            File(root, "img/a.png").writeBytes(byteArrayOf(1, 2, 3))
            File(root, "index.html").writeText("<img src='img/a.png'><a href='#top'>top</a><img src='data:image/png;base64,AA'>")
            val result = OfflineResourceDiagnostics.scan(root)
            assertTrue(result.isClean)
            assertEquals(1, result.localReferences)
            assertTrue(result.ignoredReferences >= 2)
        } finally { root.deleteRecursively() }
    }

    @Test fun flagsPathTraversalReference() {
        val root = createTempDir(prefix = "wf-diagnostics")
        try {
            File(root, "index.html").writeText("<img src='../outside.png'>")
            val result = OfflineResourceDiagnostics.scan(root)
            assertEquals(1, result.missingLocal.size)
        } finally { root.deleteRecursively() }
    }
}

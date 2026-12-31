package dev.webforge.studio

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ArchiveResourceMapDiagnosticsTest {
    @Test fun reportsMissingAndDuplicateMappingsAndUnresolvedAssets() {
        val root = createTempDir(prefix = "wf-map")
        try {
            File(root, "assets").mkdirs()
            File(root, "assets/a.js").writeText("ok")
            File(root, "manifest.json").writeText("""{
              "assets": [
                {"originalUrl":"https://example.test/a.js","localPath":"assets/a.js","status":"saved","referencedBy":["index.html"]},
                {"originalUrl":"https://example.test/b.js","localPath":"assets/missing.js","status":"saved","referencedBy":["index.html"]},
                {"originalUrl":"https://example.test/c.js","localPath":"assets/a.js","status":"saved","referencedBy":[]},
                {"originalUrl":"https://example.test/d.js","localPath":null,"status":"blocked"}
              ]
            }""")
            val result = ArchiveResourceMapDiagnostics.scan(root)
            assertEquals(4, result.totalAssets)
            assertEquals(3, result.savedAssets)
            assertEquals(1, result.unresolvedAssets)
            assertEquals(1, result.missingMappedFiles.size)
            assertEquals(listOf("assets/a.js"), result.duplicateLocalPaths)
            assertEquals(1, result.savedWithoutProvenance.size)
            assertFalse(result.mappingClean)
            assertTrue(result.toMarkdown().contains("归档资源映射审计"))
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsTraversalPathsAndHandlesMissingManifest() {
        val root = createTempDir(prefix = "wf-map")
        try {
            assertFalse(ArchiveResourceMapDiagnostics.scan(root).manifestPresent)
            File(root, "manifest.json").writeText("""{"assets":[{"originalUrl":"https://example.test/x","localPath":"../outside","status":"saved","referencedBy":[]}] }""")
            val result = ArchiveResourceMapDiagnostics.scan(root)
            assertEquals(1, result.unsafePaths.size)
            assertFalse(result.mappingClean)
            File(root, "manifest.json").writeText("{broken json")
            val malformed = ArchiveResourceMapDiagnostics.scan(root)
            assertNotNull(malformed.parseError)
            assertFalse(malformed.mappingClean)
        } finally { root.deleteRecursively() }
    }
}

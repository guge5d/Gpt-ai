package dev.webforge.studio

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ArchiveReferenceIntegrityDiagnosticsTest {
    @Test fun resolvesHtmlCssAndStaticJsReferences() {
        val root = createTempDir(prefix = "wf-ref-integrity")
        try {
            File(root, "assets/js").mkdirs()
            File(root, "assets/css").mkdirs()
            File(root, "assets/img").mkdirs()
            File(root, "assets/js/chunk.js").writeText("export const ok = true;")
            File(root, "assets/img/logo.svg").writeText("<svg/>")
            File(root, "assets/css/site.css").writeText(".logo{background:url('../img/logo.svg')}")
            File(root, "assets/js/app.js").writeText("import './chunk.js'; fetch(route);")
            File(root, "index.html").writeText("""<link rel='stylesheet' href='assets/css/site.css'><script src='assets/js/app.js'></script><img src='assets/img/logo.svg'>""")
            val result = ArchiveReferenceIntegrityDiagnostics.scan(root)
            assertTrue(result.missingLocal.isEmpty())
            assertTrue(result.checkedReferences >= 4)
            assertTrue(result.scannedScripts >= 2)
            assertTrue(result.unsupportedDynamicReferences >= 1)
        } finally { root.deleteRecursively() }
    }

    @Test fun reportsMissingAndExternalReferencesAndHonorsHtmlBase() {
        val root = createTempDir(prefix = "wf-ref-integrity")
        try {
            File(root, "sub").mkdirs()
            File(root, "sub/existing.js").writeText("// ok")
            File(root, "index.html").writeText("""<base href='sub/'><script src='existing.js'></script><img src='missing.png'><script src='https://cdn.example/x.js'></script>""")
            val result = ArchiveReferenceIntegrityDiagnostics.scan(root)
            assertTrue(result.missingLocal.any { it.contains("missing.png") })
            assertTrue(result.externalReferences.any { it.contains("cdn.example") })
            assertTrue(result.resolvedReferences >= 1)
        } finally { root.deleteRecursively() }
    }

    @Test fun reportsTraversalAndDoesNotExecuteJavascript() {
        val root = createTempDir(prefix = "wf-ref-integrity")
        try {
            File(root, "index.html").writeText("<script>import('../outside.js');</script>")
            val result = ArchiveReferenceIntegrityDiagnostics.scan(root)
            assertTrue(result.missingLocal.any { it.contains("outside.js") })
            assertTrue(result.toMarkdown().contains("不会执行"))
        } finally { root.deleteRecursively() }
    }
}

package dev.webforge.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.Base64

class SingleFileHtmlExporterTest {
    private fun fixture(): File {
        val file = File.createTempFile("webforge-single-", ".zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            fun put(path: String, value: String) {
                zip.putNextEntry(ZipEntry(path)); zip.write(value.toByteArray()); zip.closeEntry()
            }
            put("index.html", "<html><head><link rel=\"stylesheet\" href=\"assets/site.css\"><style>.hero{background:url('img/bg.svg')}</style></head><body><img src=\"assets/a.png\" srcset=\"assets/a.png 1x, assets/b.png 2x\" style=\"background:url('img/bg.svg')\"><script src=\"assets/app.js\"></script><a href=\"missing.html\">next</a></body></html>")
            put("assets/site.css", "@import \"theme.css\"; body{background:url(../img/bg.svg)}")
            put("assets/theme.css", ".x{color:red}")
            put("assets/b.png", "PNGBB")
            put("img/bg.svg", "<svg></svg>")
            put("assets/app.js", "console.log('ok')")
            put("assets/a.png", "PNGDATA")
        }
        return file
    }

    @Test fun embedsLocalAssetsAndNestedCssUrls() {
        val file = fixture()
        try {
            val result = SingleFileHtmlExporter.build(file)
            assertTrue(result.embeddedResources >= 6)
            assertTrue(result.html.contains("data:text/css;base64,"))
            assertTrue(result.html.contains("data:image/png;base64,"))
            assertTrue(result.html.contains("data:text/javascript;base64,"))
            assertTrue(result.html.contains("data:image/svg+xml;base64,"))
            assertTrue(result.html.contains("srcset=\"data:image/png;base64,"))
            val cssData = Regex("href=\"data:text/css;base64,([^\"]+)\"").find(result.html)!!.groupValues[1]
            val cssText = Base64.getDecoder().decode(cssData).toString(Charsets.UTF_8)
            assertTrue(cssText.contains("@import url('data:text/css;base64,"))
            assertTrue(result.html.contains("style=\"background:url(\'data:image/svg+xml;base64,"))
            assertTrue(result.skippedReferences >= 1)
        } finally { file.delete() }
    }

    @Test fun keepsExistingDataSrcsetIntact() {
        val file = File.createTempFile("webforge-data-srcset-", ".zip")
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("index.html"))
                zip.write("<img srcset=\"data:image/png;base64,AAAA 1x, assets/a.png 2x\">".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("assets/a.png")); zip.write("PNGDATA".toByteArray()); zip.closeEntry()
            }
            val result = SingleFileHtmlExporter.build(file)
            assertTrue(result.html.contains("data:image/png;base64,AAAA 1x, assets/a.png 2x"))
        } finally { file.delete() }
    }

    @Test fun enforcesEmbeddedByteLimit() {
        val file = fixture()
        try {
            val result = SingleFileHtmlExporter.build(file, 4)
            assertEquals(0, result.embeddedResources)
            assertTrue(result.skippedReferences >= 3)
        } finally { file.delete() }
    }
}

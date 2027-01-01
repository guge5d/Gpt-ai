package dev.apkworkbench.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CoreTest {
    private fun temp() = File.createTempFile("core", "").apply { delete(); mkdirs(); deleteOnExit() }

    @Test fun jsonRoundTrip() {
        val v = mapOf("a" to "中\n\"<", "b" to listOf(1L, true, null))
        assertEquals(v, Json.parse(Json.write(v)))
    }

    @Test fun rejectsUnknownFile() {
        val dir = temp()
        val f = File(dir, "x.apk").apply { writeText("not a package") }
        assertTrue(runCatching { Importer.open(f, f.name, dir) }.exceptionOrNull() is ImportException)
    }

    @Test fun picksBaseFromSplits() {
        val dir = temp()
        val f = File(dir, "x.apks")
        ZipOutputStream(f.outputStream()).use { z ->
            listOf("split_config.arm64.apk", "base.apk").forEach { z.putNextEntry(ZipEntry(it)); z.write(ByteArray(40)); z.closeEntry() }
        }
        val r = Importer.open(f, f.name, File(dir, "parts"))
        assertEquals(PackageFormat.APKS, r.format)
        assertEquals("base.apk", r.parts.first().label)
    }

    @Test fun correlationNeedsWholeLabels() {
        val endpoints = listOf(Endpoint("a.com", emptyList(), emptyList()))
        assertTrue(Correlator.correlate(endpoints, listOf(Evidence.web("https://aa.com/", 0, ""))).isEmpty())
        assertEquals(1, Correlator.correlate(endpoints, listOf(Evidence.web("https://x.a.com/", 0, ""))).size)
    }

    @Test fun csvGuardsFormulas() {
        val a = Analysis("n", "0".repeat(64), "APK", 1, 0, "", "", "", "", "", emptyList(), emptyList(), emptyList(), emptyList(),
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), 0, 0, emptyList(), emptyList(), "")
        assertTrue(Reports.csv(a, listOf(Evidence("1", 0, "s", "c", "=1+1", "", "", ""))).contains("\"'=1+1\""))
        assertEquals(a, Analysis.fromMap(Json.obj(Json.write(a.toMap()))))
    }
}

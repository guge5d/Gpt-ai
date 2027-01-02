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

    @Test fun restoresRenamedPackageNames() {
        assertEquals("微信.apk", Importer.cleanName("微信.apk.1"))
        assertEquals("a.apk", Importer.cleanName("a.apk.1.1"))
        assertEquals("a.apks", Importer.cleanName("a.apks(2)"))
        assertEquals("a.apk", Importer.cleanName("a.APK (1)").lowercase())
        assertEquals("app-1.2.3.apk", Importer.cleanName("app-1.2.3.apk"))
        assertEquals("notes.1", Importer.cleanName("notes.1"))
    }

    @Test fun opensRenamedSplitContainer() {
        val dir = temp()
        val f = File(dir, "x.apks.1")
        ZipOutputStream(f.outputStream()).use { z ->
            listOf("split_a.apk.1", "base.apk.1").forEach { z.putNextEntry(ZipEntry(it)); z.write(ByteArray(40)); z.closeEntry() }
        }
        val r = Importer.open(f, f.name, File(dir, "parts"))
        assertEquals(PackageFormat.APKS, r.format)
        assertEquals("base.apk.1", r.parts.first().label)
    }

    @Test fun clipboardPartsLoseNothing() {
        val text = "ab\n".repeat(50) + "x".repeat(35) + "\uD83D\uDE00".repeat(20)
        val parts = Share.parts(text, 16)
        assertEquals(text, parts.joinToString(""))
        assertTrue(parts.all { it.length in 1..16 && !it.last().isHighSurrogate() })
    }

    @Test fun unrelatedFilesAreNotMergedAsSplits() {
        val dir = temp()
        val files = listOf("a.apks", "b.zip").map { n -> n to File(dir, n).apply { writeText("not a manifest") } }
        assertEquals(2, Importer.groupSplits(files).size)
    }

    @Test fun journalKeepsTrailAndReports() {
        var clock = 1000L
        val journal = Journal(temp()) { clock++ }
        journal.log("打开 https://example.com/a?token=secret")
        repeat(3000) { journal.log("事件 $it " + "x".repeat(40)) }
        assertTrue(journal.tail(5).lines().size == 5 && journal.tail().contains("事件 2999"))
        val first = journal.report("应用闪退", listOf("错误" to "boom", "空" to ""))
        assertTrue(first.readText().contains("== 错误 ==") && !first.readText().contains("== 空 =="))
        repeat(40) { journal.report("任务失败", listOf("错误" to "x")) }
        assertEquals(30, journal.list().size)
    }

    @Test fun journalDropsQueryStrings() {
        val journal = Journal(temp())
        journal.log("打开 https://example.com/a?token=secret")
        assertTrue(!journal.tail().contains("secret"))
    }

    @Test fun secretsNeedAWordBoundaryAndAFullKey() {
        fun kinds(s: String) = ArrayList<String>().also { out -> Secrets.find(s) { out.add(it) } }
        assertEquals(listOf("AWS Access Key"), kinds("key=AKIAABCDEFGHIJKLMNOP;"))
        assertTrue(kinds("xxAKIAABCDEFGHIJKLMNOP").isEmpty())
        assertTrue(kinds("AKIA AKIAshort").isEmpty())
    }
}

package dev.huawen.compiler

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertFailsWith

class SourceModelTest {
    @Test
    fun mapsUtf16OffsetsToUtf8BytesAndCodePointColumns() {
        val snapshot = SourceManager().register("src/main.hua", "A中😀\r\nB")

        val afterSupplementaryCharacter = snapshot.positionAt(4)
        assertEquals(8, afterSupplementaryCharacter.utf8ByteOffset)
        assertEquals(1, afterSupplementaryCharacter.line)
        assertEquals(4, afterSupplementaryCharacter.column)
        assertEquals(5, afterSupplementaryCharacter.utf16Column)

        val secondLine = snapshot.positionAt(6)
        assertEquals(10, secondLine.utf8ByteOffset)
        assertEquals(2, secondLine.line)
        assertEquals(1, secondLine.column)
    }

    @Test
    fun rangeRetainsFileIdentityAndBothOffsetUnits() {
        val snapshot = SourceManager().register("src/main.hua", "变量 = 1")
        val range = snapshot.range(0, 2)

        assertEquals(snapshot.file.id, range.fileId)
        assertEquals(0, range.start.utf8ByteOffset)
        assertEquals(6, range.end.utf8ByteOffset)
        assertEquals(3, range.end.column)
    }

    @Test
    fun snapshotsRemainImmutableWhenAFileIsReRegistered() {
        val manager = SourceManager()
        val first = manager.register("src/main.hua", "显示(1)")
        val second = manager.register("src\\main.hua", "显示(2)")

        assertEquals(first.file.id, second.file.id)
        assertEquals(1L, first.file.version)
        assertEquals(2L, second.file.version)
        assertEquals("显示(1)", first.text)
        assertEquals("显示(2)", second.text)
        assertNotEquals(first.file.contentHash, second.file.contentHash)
        assertEquals("显示(2)", assertNotNull(manager.latest("src/main.hua")).text)
    }
    @Test
    fun calculatesUtf8WidthsWithoutPerCodePointEncodingAllocations() {
        val snapshot = SourceManager().register("src/widths.hua", "Aé中😀")
        assertEquals(1, snapshot.positionAt(1).utf8ByteOffset)
        assertEquals(3, snapshot.positionAt(2).utf8ByteOffset)
        assertEquals(6, snapshot.positionAt(3).utf8ByteOffset)
        assertEquals(10, snapshot.positionAt(5).utf8ByteOffset)
        assertEquals(5, snapshot.positionAt(5).column)
    }

    @Test
    fun unregisterReleasesManagerReferenceWithoutInvalidatingExistingSnapshot() {
        val manager = SourceManager()
        val snapshot = manager.register("src/temporary.hua", "显示(1)")
        assertEquals(true, manager.unregister("src/temporary.hua"))
        assertEquals(false, manager.unregister("src/temporary.hua"))
        assertEquals(null, manager.latest("src/temporary.hua"))
        assertEquals("显示(1)", snapshot.text)
        assertEquals(0, manager.files().size)
    }

    @Test
    fun clearReleasesAllRegisteredProjectSources() {
        val manager = SourceManager()
        manager.register("a/main.hua", "显示(1)")
        manager.register("b/main.hua", "显示(2)")
        manager.clear()
        assertEquals(0, manager.files().size)
        assertEquals(null, manager.latest("a/main.hua"))
        assertEquals(null, manager.latest("b/main.hua"))
    }

    @Test
    fun rejectsOffsetsInsideSurrogatePairsAndMalformedSourceText() {
        val snapshot = SourceManager().register("src/unicode.hua", "A😀B")
        assertFailsWith<IllegalArgumentException> { snapshot.positionAt(2) }
        assertFailsWith<IllegalArgumentException> {
            SourceManager().register("src/invalid.hua", "\uD800")
        }
    }

    @Test
    fun canonicalizesEquivalentRelativePathSpellingsToOneSourceIdentity() {
        val manager = SourceManager()
        val first = manager.register("src/main.hua", "显示(1)")
        val second = manager.register("src//./nested/../main.hua", "显示(2)")
        val third = manager.register("src\\main.hua", "显示(3)")

        assertEquals(first.file.id, second.file.id)
        assertEquals(second.file.id, third.file.id)
        assertEquals(1L, first.file.version)
        assertEquals(2L, second.file.version)
        assertEquals(3L, third.file.version)
        assertEquals("src/main.hua", third.file.path)
        assertEquals("显示(3)", assertNotNull(manager.latest("src/./main.hua")).text)
        assertEquals(1, manager.files().size)
    }

    @Test
    fun rejectsAbsoluteAndProjectRootEscapingSourcePaths() {
        val manager = SourceManager()
        assertFailsWith<IllegalArgumentException> { manager.register("/etc/passwd", "显示(1)") }
        assertFailsWith<IllegalArgumentException> { manager.register("C:\\temp\\main.hua", "显示(1)") }
        assertFailsWith<IllegalArgumentException> { manager.register("../../outside.hua", "显示(1)") }
        assertFailsWith<IllegalArgumentException> { manager.register("src/../../outside.hua", "显示(1)") }
        assertFailsWith<IllegalArgumentException> { manager.register("src/\u0000main.hua", "显示(1)") }
    }

    @Test
    fun unregisterAndLookupUseTheSameCanonicalPathRules() {
        val manager = SourceManager()
        manager.register("src//./main.hua", "显示(1)")
        assertEquals("显示(1)", assertNotNull(manager.latest("src/nested/../main.hua")).text)
        assertEquals(true, manager.unregister("src/./main.hua"))
        assertEquals(null, manager.latest("src/main.hua"))
    }

}

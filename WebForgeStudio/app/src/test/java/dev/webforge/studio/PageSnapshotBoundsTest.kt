package dev.webforge.studio

import org.junit.Assert.*
import org.junit.Test

class PageSnapshotBoundsTest {
    @Test fun preservesSnapshotsWithinLimit() {
        val source = "x".repeat(4096)
        val result = PageSnapshotBounds.bound(source, 4096)
        assertEquals(source, result.text)
        assertEquals(4096, result.capturedCharacters)
        assertFalse(result.truncated)
    }

    @Test fun truncatesOversizedSnapshotsAtExactBoundary() {
        val source = "a".repeat(PageSnapshotBounds.MAX_HTML_CHARS + 17)
        val result = PageSnapshotBounds.bound(source)
        assertEquals(PageSnapshotBounds.MAX_HTML_CHARS, result.text.length)
        assertEquals(PageSnapshotBounds.MAX_HTML_CHARS, result.capturedCharacters)
        assertTrue(result.truncated)
    }

    @Test fun clampsNegativeAndOversizedRequestedLimits() {
        assertEquals("", PageSnapshotBounds.bound("hello", -1).text)
        val source = "z".repeat(PageSnapshotBounds.MAX_HTML_CHARS + 1)
        assertEquals(PageSnapshotBounds.MAX_HTML_CHARS, PageSnapshotBounds.bound(source, Int.MAX_VALUE).text.length)
    }
}

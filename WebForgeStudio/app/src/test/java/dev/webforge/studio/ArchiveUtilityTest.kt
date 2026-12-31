package dev.webforge.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveUtilityTest {
    @Test fun resolvesRelativeAssetAgainstDocumentBase() {
        assertEquals(
            "https://example.com/assets/a.png",
            ArchiveUrlUtils.canonicalHttpUrl("../assets/a.png", "https://example.com/page/")
        )
    }

    @Test fun stripsFragmentsAndNormalizesDefaultPorts() {
        assertEquals(
            "https://example.com/a.js?x=1",
            ArchiveUrlUtils.canonicalHttpUrl("https://EXAMPLE.com:443/a/../a.js?x=1#section")
        )
    }

    @Test fun rejectsNonHttpSchemesAndCredentials() {
        assertNull(ArchiveUrlUtils.canonicalHttpUrl("javascript:alert(1)", "https://example.com/"))
        assertNull(ArchiveUrlUtils.canonicalHttpUrl("data:image/png;base64,AA=="))
        assertNull(ArchiveUrlUtils.canonicalHttpUrl("https://user:secret@example.com/"))
    }

    @Test fun sameOriginIncludesPortAndScheme() {
        assertTrue(ArchiveUrlUtils.sameOrigin("https://example.com/a", "https://example.com:443/b"))
        assertFalse(ArchiveUrlUtils.sameOrigin("https://example.com/a", "http://example.com/b"))
        assertFalse(ArchiveUrlUtils.sameOrigin("https://example.com/a", "https://cdn.example.com/b"))
    }

    @Test fun parsesSrcsetWithDescriptors() {
        assertEquals(
            listOf("small.jpg", "large.jpg"),
            ArchiveUrlUtils.parseSrcset("small.jpg 1x, large.jpg 2x")
        )
        assertEquals(
            listOf("1x", "2x"),
            ArchiveUrlUtils.parseSrcsetEntries("small.jpg 1x, large.jpg 2x").map { it.descriptor }
        )
    }

    @Test fun blocksLoopbackLocalNamesAndDocumentationRanges() {
        assertFalse(ArchiveUrlUtils.isPublicInternetUrl("http://127.0.0.1/"))
        assertFalse(ArchiveUrlUtils.isPublicInternetUrl("http://localhost/"))
        assertFalse(ArchiveUrlUtils.isPublicInternetUrl("https://192.0.2.10/"))
        assertFalse(ArchiveUrlUtils.isPublicInternetUrl("https://198.51.100.10/"))
    }
}

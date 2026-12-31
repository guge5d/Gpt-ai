package dev.apkworkbench.runtime.report

import dev.apkworkbench.runtime.model.*
import org.junit.Assert.assertEquals
import org.junit.Test

class StaticRuntimeCorrelatorTest {
    private fun event(id: String, category: RuntimeEventCategory, subject: String?, attrs: Map<String, String> = emptyMap()) =
        RuntimeEvent(id, "session", 1000L, category, "observed", "sample.app", 123, null, subject, attrs, "test", ObservationCoverage.DIRECT, ObservationConfidence.HIGH)

    @Test fun matchesObservedHostAndRejectsSubstringLookalikes() {
        val events = listOf(event("1", RuntimeEventCategory.NETWORK, "api.example.com"), event("2", RuntimeEventCategory.NETWORK, "notexample.com"))
        val matches = StaticRuntimeCorrelator.correlate(listOf("example.com"), events)
        assertEquals(listOf("1"), matches.map { it.event.id })
        assertEquals(EvidenceMatchKind.NETWORK_HOST, matches.single().kind)
    }

    @Test fun matchesNativeLibraryByBasenameOnlyInNativeEvents() {
        val events = listOf(event("1", RuntimeEventCategory.NATIVE_LIBRARY, "/data/app/lib/arm64/libcrypto.so"), event("2", RuntimeEventCategory.FILE, "/data/app/lib/arm64/libcrypto.so"))
        val matches = StaticRuntimeCorrelator.correlate(listOf("libcrypto.so"), events)
        assertEquals(listOf("1"), matches.map { it.event.id })
        assertEquals(EvidenceMatchKind.NATIVE_LIBRARY, matches.single().kind)
    }

    @Test fun matchesFilePathExactly() {
        val events = listOf(event("1", RuntimeEventCategory.FILE, "/data/user/0/sample/cache/item.bin"), event("2", RuntimeEventCategory.FILE, "/data/user/0/sample/cache/item.bin.bak"))
        val matches = StaticRuntimeCorrelator.correlate(listOf("/data/user/0/sample/cache/item.bin"), events)
        assertEquals(listOf("1"), matches.map { it.event.id })
        assertEquals(EvidenceMatchKind.FILE_PATH, matches.single().kind)
    }

    @Test fun doesNotCreateMatchesWithoutObservedEvents() {
        assertEquals(emptyList<EvidenceMatch>(), StaticRuntimeCorrelator.correlate(listOf("example.com"), emptyList()))
    }
}

package dev.apkworkbench.runtime.report

import dev.apkworkbench.runtime.model.*
import org.junit.Assert.*
import org.junit.Test

class SmartEventAggregatorTest {
    private fun event(id: String, time: Long, params: Map<String, String> = mapOf("url" to "/health")) =
        RuntimeEvent(id, "session", time, RuntimeEventCategory.NETWORK, "request", "pkg", 10, 1,
            "api.example", params, "test", ObservationCoverage.DIRECT, ObservationConfidence.HIGH)

    @Test fun mergesAdjacentEquivalentOperationsAndKeepsTimeAndIds() {
        val groups = SmartEventAggregator.aggregate(listOf(event("a", 1000), event("b", 1400), event("c", 1900)))
        assertEquals(1, groups.size)
        assertEquals(3, groups.single().count)
        assertEquals(1000L, groups.single().firstTimestampEpochMs)
        assertEquals(1900L, groups.single().lastTimestampEpochMs)
        assertEquals(listOf("a", "b", "c"), groups.single().eventIds)
    }

    @Test fun parameterChangeCreatesSeparateGroup() {
        val groups = SmartEventAggregator.aggregate(listOf(event("a", 1000), event("b", 1100, mapOf("url" to "/login"))))
        assertEquals(2, groups.size)
    }

    @Test fun timeGapCreatesSeparateGroup() {
        val groups = SmartEventAggregator.aggregate(listOf(event("a", 1000), event("b", 3001)))
        assertEquals(2, groups.size)
    }

    @Test fun longRepeatedRunsKeepBoundedIdSamples() {
        val events = (0 until 1000).map { event("event-$it", it.toLong() * 10) }
        val group = SmartEventAggregator.aggregate(events).single()
        assertEquals(1000, group.count)
        assertEquals(16, group.eventIds.size)
        assertTrue(group.eventIdsTruncated)
        assertEquals("event-0", group.eventIds.first())
        assertEquals("event-999", group.eventIds.last())
    }

    @Test fun outOfOrderInputIsSorted() {
        val groups = SmartEventAggregator.aggregate(listOf(event("b", 1200), event("a", 1000)))
        assertEquals(1, groups.size)
        assertEquals(1000L, groups.single().firstTimestampEpochMs)
    }
}

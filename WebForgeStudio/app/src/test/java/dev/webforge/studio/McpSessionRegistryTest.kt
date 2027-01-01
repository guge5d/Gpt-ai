package dev.webforge.studio

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class McpSessionRegistryTest {
    @Test fun capacityDoesNotEvictExistingSessions() {
        val registry = McpSessionRegistry(2)
        assertTrue(registry.create("client-a"))
        assertTrue(registry.create("client-b"))
        assertFalse(registry.create("client-c"))
        assertTrue(registry.contains("client-a"))
        assertTrue(registry.contains("client-b"))
        assertEquals(2, registry.size())
    }

    @Test fun concurrentCreationNeverExceedsCapacity() {
        val registry = McpSessionRegistry(16)
        val pool = Executors.newFixedThreadPool(12)
        try {
            val tasks = (0 until 128).map { index ->
                Callable { registry.create("session-$index") }
            }
            val accepted = pool.invokeAll(tasks).count { it.get() }
            assertEquals(16, accepted)
            assertEquals(16, registry.size())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun removalFreesExactlyOneSlotAndClearResetsRegistry() {
        val registry = McpSessionRegistry(1)
        assertTrue(registry.create("first"))
        assertTrue(registry.remove("first"))
        assertFalse(registry.contains("first"))
        assertTrue(registry.create("second"))
        registry.clear()
        assertEquals(0, registry.size())
        assertTrue(registry.create("third"))
    }
    @Test fun activeRequestsRefreshIdleExpiryAndExpiredSessionsReleaseCapacity() {
        var now = 0L
        val registry = McpSessionRegistry(maxSessions = 1, maxIdleMillis = 100L) { now }
        assertTrue(registry.create("first"))
        now = 90L
        assertTrue(registry.contains("first"))
        now = 150L
        assertFalse(registry.create("second"))
        now = 190L
        assertTrue(registry.create("second"))
        assertFalse(registry.contains("first"))
        assertTrue(registry.contains("second"))
    }

}

package dev.webforge.studio

/**
 * Thread-safe bounded registry for MCP HTTP sessions.
 *
 * Reaching capacity never evicts a live session. Idle sessions expire after
 * maxIdleMillis so disconnected clients cannot permanently consume all slots.
 */
internal class McpSessionRegistry(
    private val maxSessions: Int,
    private val maxIdleMillis: Long = 30 * 60 * 1000L,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val lock = Any()
    private val lastSeen = LinkedHashMap<String, Long>()

    init {
        require(maxSessions > 0) { "maxSessions must be positive" }
        require(maxIdleMillis > 0) { "maxIdleMillis must be positive" }
    }

    fun create(sessionId: String): Boolean = synchronized(lock) {
        val now = clock()
        pruneExpired(now)
        if (sessionId.isBlank() || sessionId in lastSeen || lastSeen.size >= maxSessions) return@synchronized false
        lastSeen[sessionId] = now
        true
    }

    fun contains(sessionId: String): Boolean = synchronized(lock) {
        val now = clock()
        pruneExpired(now)
        if (!lastSeen.containsKey(sessionId)) return@synchronized false
        lastSeen[sessionId] = now
        true
    }

    fun remove(sessionId: String): Boolean = synchronized(lock) {
        lastSeen.remove(sessionId) != null
    }

    fun clear() = synchronized(lock) {
        lastSeen.clear()
    }

    fun size(): Int = synchronized(lock) {
        pruneExpired(clock())
        lastSeen.size
    }

    private fun pruneExpired(now: Long) {
        val iterator = lastSeen.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (now - entry.value >= maxIdleMillis) iterator.remove()
        }
    }
}

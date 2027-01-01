package dev.webforge.studio

/**
 * Thread-safe bounded registry for MCP HTTP sessions.
 *
 * Reaching capacity must never evict live sessions: the caller rejects the
 * new initialization request and lets existing clients continue normally.
 */
internal class McpSessionRegistry(private val maxSessions: Int) {
    private val lock = Any()
    private val sessionIds = LinkedHashSet<String>()

    init {
        require(maxSessions > 0) { "maxSessions must be positive" }
    }

    fun create(sessionId: String): Boolean = synchronized(lock) {
        if (sessionId.isBlank() || sessionIds.size >= maxSessions) return@synchronized false
        sessionIds.add(sessionId)
    }

    fun contains(sessionId: String): Boolean = synchronized(lock) {
        sessionId in sessionIds
    }

    fun remove(sessionId: String): Boolean = synchronized(lock) {
        sessionIds.remove(sessionId)
    }

    fun clear() = synchronized(lock) {
        sessionIds.clear()
    }

    fun size(): Int = synchronized(lock) {
        sessionIds.size
    }
}

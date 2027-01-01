package dev.webforge.studio

internal data class BoundedSnapshot(
    val text: String,
    val capturedCharacters: Int,
    val truncated: Boolean
)

/** Shared JVM-side limits for page snapshots and capability samples. */
internal object PageSnapshotBounds {
    const val MAX_HTML_CHARS = 2_097_152
    const val CAPABILITY_SAMPLE_CHARS = 262_144

    fun bound(html: String, limit: Int = MAX_HTML_CHARS): BoundedSnapshot {
        val safeLimit = limit.coerceIn(0, MAX_HTML_CHARS)
        val text = if (html.length <= safeLimit) html else html.substring(0, safeLimit)
        return BoundedSnapshot(
            text = text,
            capturedCharacters = text.length,
            truncated = text.length < html.length
        )
    }
}

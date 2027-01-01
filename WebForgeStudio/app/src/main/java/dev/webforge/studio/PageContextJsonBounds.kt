package dev.webforge.studio

import org.json.JSONObject

/**
 * Keeps the combined AI/MCP page context below its transport budget.
 * It first reduces HTML, then drops bulky diagnostic sections only if the
 * non-HTML payload alone exceeds the limit.
 */
internal object PageContextJsonBounds {
    const val MAX_JSON_CHARS = 1_900_000

    fun fit(
        context: JSONObject,
        page: JSONObject,
        originalHtml: String,
        maxChars: Int = MAX_JSON_CHARS
    ): JSONObject {
        require(maxChars > 0) { "maxChars must be positive" }
        context.put("contextTruncated", false)
        if (context.toString().length <= maxChars) return context

        context.put("contextTruncated", true)
        page.put("htmlTruncated", true)

        fun fitHtml() {
            var low = 0
            var high = originalHtml.length
            var best = 0
            while (low <= high) {
                val middle = low + (high - low) / 2
                page.put("htmlSnapshot", originalHtml.substring(0, middle))
                if (context.toString().length <= maxChars) {
                    best = middle
                    low = middle + 1
                } else {
                    high = middle - 1
                }
            }
            page.put("htmlSnapshot", originalHtml.substring(0, best))
            page.put("htmlSnapshotAvailable", best > 0)
            page.put("htmlTruncated", best < originalHtml.length || originalHtml.isNotEmpty())
        }

        fitHtml()
        if (context.toString().length > maxChars) {
            context.remove("diagnostics")
            context.remove("archives")
            context.put("diagnosticsOmitted", true)
            context.put("archivesOmitted", true)
            fitHtml()
        }
        if (context.toString().length > maxChars) {
            context.remove("capabilities")
            context.remove("securityNotes")
            context.put("capabilitiesOmitted", true)
        }
        return context
    }
}

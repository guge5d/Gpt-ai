package dev.webforge.studio

import org.json.JSONObject

/**
 * Keeps the combined AI/MCP page context below its transport budget.
 * When diagnostics plus HTML exceed the cap, HTML is reduced last because
 * it is the largest source artifact and its truncation is explicitly marked.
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

        var low = 0
        var high = originalHtml.length
        var best = -1
        context.put("contextTruncated", true)
        page.put("htmlTruncated", true)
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
        page.put("htmlSnapshot", originalHtml.substring(0, best.coerceAtLeast(0)))
        page.put("htmlTruncated", true)
        return context
    }
}

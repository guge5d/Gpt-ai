package dev.webforge.studio

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PageContextJsonBoundsTest {
    @Test fun reducesHtmlToFitTheCombinedJsonBudget() {
        val html = "x".repeat(100_000)
        val page = JSONObject()
            .put("htmlSnapshot", html)
            .put("htmlSnapshotAvailable", true)
            .put("htmlTruncated", false)
        val context = JSONObject().put("page", page).put("smallMetadata", "ok")

        val result = PageContextJsonBounds.fit(context, page, html, maxChars = 4096)

        assertTrue(result.toString().length <= 4096)
        assertTrue(result.optBoolean("contextTruncated"))
        assertTrue(page.optBoolean("htmlTruncated"))
        assertTrue(page.optBoolean("htmlSnapshotAvailable"))
        assertTrue(page.optString("htmlSnapshot").length < html.length)
    }

    @Test fun dropsDiagnosticSectionsOnlyWhenTheyAloneExceedTheBudget() {
        val html = "small-page"
        val page = JSONObject().put("htmlSnapshot", html).put("htmlSnapshotAvailable", true)
            .put("htmlTruncated", false)
        val context = JSONObject().put("page", page)
            .put("diagnostics", JSONObject().put("logs", "d".repeat(20_000)))
            .put("archives", JSONObject().put("history", "a".repeat(20_000)))

        val result = PageContextJsonBounds.fit(context, page, html, maxChars = 1024)

        assertTrue(result.toString().length <= 1024)
        assertTrue(result.optBoolean("diagnosticsOmitted"))
        assertTrue(result.optBoolean("archivesOmitted"))
        assertTrue(page.optBoolean("htmlSnapshotAvailable"))
    }

    @Test fun leavesContextsWithinBudgetUnchangedApartFromMetadata() {
        val html = "small-page"
        val page = JSONObject().put("htmlSnapshot", html).put("htmlSnapshotAvailable", true)
            .put("htmlTruncated", false)
        val context = JSONObject().put("page", page).put("metadata", "small")

        val result = PageContextJsonBounds.fit(context, page, html, maxChars = 4096)

        assertFalse(result.optBoolean("contextTruncated"))
        assertEquals(html, page.optString("htmlSnapshot"))
        assertFalse(page.optBoolean("htmlTruncated"))
    }
}

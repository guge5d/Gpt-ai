package dev.apkworkbench.runtime.report

import dev.apkworkbench.runtime.model.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class UnifiedReportExporterTest {
    private fun event(id: String, time: Long, path: String = "/ping") =
        RuntimeEvent(id, "session", time, RuntimeEventCategory.NETWORK, "request", "pkg", 1, 2,
            "api.example", mapOf("path" to path), "collector", ObservationCoverage.DIRECT, ObservationConfidence.HIGH)

    @Test fun pagedJsonExportKeepsGroupsAndOptionalRawEvents() {
        val all = listOf(event("a", 1000), event("b", 1300), event("c", 1600), event("d", 1800, "/login"))
        val output = ByteArrayOutputStream()
        UnifiedReportExporter().writeJsonPaged(output, null, null, all.size.toLong(),
            events = { all.asSequence() }, includeRawEvents = true)
        val json = JSONObject(output.toString("UTF-8"))
        val summary = json.getJSONObject("dynamicSummary")
        assertEquals(4, summary.getInt("rawEventCount"))
        assertEquals(2, summary.getInt("operationGroupCount"))
        assertEquals(4, json.getJSONArray("rawEvents").length())
        assertEquals(3, summary.getJSONArray("events").getJSONObject(0).getInt("count"))
    }

    @Test fun pagedJsonCanOmitRawEventsToReduceSize() {
        val all = listOf(event("a", 1000), event("b", 1200))
        val output = ByteArrayOutputStream()
        UnifiedReportExporter().writeJsonPaged(output, null, null, 2,
            events = { all.asSequence() }, includeRawEvents = false)
        val json = JSONObject(output.toString("UTF-8"))
        assertFalse(json.has("rawEvents"))
        assertEquals(1, json.getJSONObject("dynamicSummary").getInt("operationGroupCount"))
    }
}

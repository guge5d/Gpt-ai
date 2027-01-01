package com.apkforge.livetrace.data

import com.apkforge.livetrace.model.RuntimeEvent

/** Human exclusions affect derived analysis only; callers should retain the full source list for export. */
object EvidenceReviewFilter {
    val excludedVerdicts: Set<String> = setOf("误匹配", "已排除")

    fun analysisEvents(events: List<RuntimeEvent>, annotations: Map<String, EvidenceAnnotation>): List<RuntimeEvent> =
        events.filterNot { annotations[it.id]?.verdict in excludedVerdicts }

    fun excludedCount(events: List<RuntimeEvent>, annotations: Map<String, EvidenceAnnotation>): Int =
        events.count { annotations[it.id]?.verdict in excludedVerdicts }
}

package dev.apkworkbench.runtime.report

import dev.apkworkbench.runtime.model.RuntimeEvent

data class AggregatedRuntimeEvent(
    val representative: RuntimeEvent,
    val count: Int,
    val firstTimestampEpochMs: Long,
    val lastTimestampEpochMs: Long,
    val eventIds: List<String>
) {
    val durationMs: Long get() = (lastTimestampEpochMs - firstTimestampEpochMs).coerceAtLeast(0)
}

/**
 * Lossless semantic compaction. Only adjacent events with identical operation,
 * source, identity and complete parameter maps are grouped. Original event IDs
 * and time bounds remain available for drill-down and audit.
 */
object SmartEventAggregator {
    fun aggregate(events: Collection<RuntimeEvent>, maxGapMs: Long = 1_000L): List<AggregatedRuntimeEvent> {
        require(maxGapMs >= 0) { "maxGapMs must not be negative" }
        val sorted = events.sortedWith(compareBy<RuntimeEvent> { it.timestampEpochMs }.thenBy { it.id })
        if (sorted.isEmpty()) return emptyList()
        val result = mutableListOf<AggregatedRuntimeEvent>()
        var representative = sorted.first()
        var first = representative.timestampEpochMs
        var last = first
        var count = 1
        var ids = mutableListOf(representative.id)

        fun flush() {
            result += AggregatedRuntimeEvent(representative, count, first, last, ids.toList())
        }
        for (event in sorted.drop(1)) {
            val gap = event.timestampEpochMs - last
            if (sameOperation(representative, event) && gap in 0..maxGapMs) {
                last = event.timestampEpochMs
                count++
                ids += event.id
            } else {
                flush()
                representative = event
                first = event.timestampEpochMs
                last = first
                count = 1
                ids = mutableListOf(event.id)
            }
        }
        flush()
        return result
    }

    private fun sameOperation(a: RuntimeEvent, b: RuntimeEvent): Boolean =
        a.sessionId == b.sessionId &&
            a.category == b.category &&
            a.action == b.action &&
            a.packageName == b.packageName &&
            a.processId == b.processId &&
            a.threadId == b.threadId &&
            a.subject == b.subject &&
            a.attributes == b.attributes &&
            a.collector == b.collector &&
            a.coverage == b.coverage &&
            a.confidence == b.confidence &&
            a.note == b.note
}

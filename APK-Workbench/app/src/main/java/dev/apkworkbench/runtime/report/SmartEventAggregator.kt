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
    val eventIdsTruncated: Boolean get() = count > eventIds.size
}

/**
 * Lossless semantic compaction. Only adjacent events with identical operation,
 * source, identity and complete parameter maps are grouped. Original event IDs
 * and time bounds remain available for drill-down and audit.
 */
object SmartEventAggregator {
    fun aggregate(events: Collection<RuntimeEvent>, maxGapMs: Long = 1_000L): List<AggregatedRuntimeEvent> {
        return aggregateOrdered(events.sortedWith(compareBy<RuntimeEvent> { it.timestampEpochMs }.thenBy { it.id }).asSequence(), maxGapMs).toList()
    }

    /** Consumes an already time-ordered sequence and retains only one pending group in memory. */
    fun aggregateOrdered(events: Sequence<RuntimeEvent>, maxGapMs: Long = 1_000L): Sequence<AggregatedRuntimeEvent> = sequence {
        require(maxGapMs >= 0) { "maxGapMs must not be negative" }
        var representative: RuntimeEvent? = null
        var first = 0L
        var last = 0L
        var count = 0
        var ids = mutableListOf<String>()
        fun recordId(id: String) {
            if (ids.size < 16) ids += id
            else {
                ids.removeAt(8)
                ids += id
            }
        }

        fun snapshot() = AggregatedRuntimeEvent(representative!!, count, first, last, ids.toList())
        for (event in events) {
            val current = representative
            if (current == null) {
                representative = event
                first = event.timestampEpochMs
                last = event.timestampEpochMs
                count = 1
                ids = mutableListOf(event.id)
                continue
            }
            val gap = event.timestampEpochMs - last
            if (sameOperation(current, event) && gap in 0..maxGapMs) {
                last = event.timestampEpochMs
                count++
                recordId(event.id)
            } else {
                yield(snapshot())
                representative = event
                first = event.timestampEpochMs
                last = event.timestampEpochMs
                count = 1
                ids = mutableListOf(event.id)
            }
        }
        if (representative != null) yield(snapshot())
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

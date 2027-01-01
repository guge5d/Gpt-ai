package dev.apkworkbench.runtime.store

/** Pure state rules shared by the durable batch journal and its tests. */
object ToolBatchStatePolicy {
    fun resolveBatchStatus(callStatuses: Collection<String>): String {
        if (callStatuses.isEmpty()) return "FAILED"
        if (callStatuses.any { it == "PENDING" || it == "RUNNING" }) return "INTERRUPTED"
        val succeeded = callStatuses.count { it == "SUCCEEDED" }
        return when {
            succeeded == callStatuses.size -> "COMPLETED"
            succeeded > 0 -> "PARTIAL"
            else -> "FAILED"
        }
    }

    fun isRetryable(callStatus: String): Boolean =
        callStatus == "PENDING" || callStatus == "FAILED"
}

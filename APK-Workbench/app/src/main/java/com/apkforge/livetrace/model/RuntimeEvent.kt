package com.apkforge.livetrace.model

import org.json.JSONObject

/** Evidence is always tagged with its provenance; inferred data is never presented as observed. */
data class RuntimeEvent(
    val id: String,
    val timestamp: Long,
    val category: String,
    val packageName: String?,
    val title: String,
    val detail: String,
    val source: String,
    val confidence: String = "observed",
    val limitation: String? = null,
    /** Target app PID only when explicitly present in a lifecycle record; never the log writer PID. */
    val processId: Int? = null,
    val processName: String? = null,
    /** PID/TID from the logcat header; identifies the process that emitted the log line. */
    val loggerPid: Int? = null,
    val threadId: Int? = null,
    /** Project session that imported or captured this record; null for legacy events. */
    val sessionId: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("timestamp", timestamp); put("category", category)
        put("packageName", packageName ?: JSONObject.NULL); put("title", title)
        put("detail", detail); put("source", source); put("confidence", confidence)
        put("limitation", limitation ?: JSONObject.NULL)
        put("processId", processId ?: JSONObject.NULL); put("processName", processName ?: JSONObject.NULL)
        put("loggerPid", loggerPid ?: JSONObject.NULL); put("threadId", threadId ?: JSONObject.NULL)
        put("sessionId", sessionId ?: JSONObject.NULL)
    }
}

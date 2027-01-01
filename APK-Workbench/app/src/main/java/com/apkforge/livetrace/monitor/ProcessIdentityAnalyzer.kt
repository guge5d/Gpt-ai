package com.apkforge.livetrace.monitor

import com.apkforge.livetrace.model.RuntimeEvent
import org.json.JSONArray
import org.json.JSONObject

/** Reconstructs PID lifetimes only from explicit process lifecycle records in imported logcat. */
object ProcessIdentityAnalyzer {
    data class ProcessSession(
        val packageName: String?,
        val processName: String?,
        val pid: Int,
        val startTime: Long,
        val endTime: Long?,
        val startEventId: String,
        val exitEventId: String?,
        val state: String
    )

    data class Result(
        val sessions: List<ProcessSession>,
        val lifecycleEventsWithoutPid: List<String>,
        val unmatchedExitEvents: List<String>,
        val duplicateStartEvents: List<String>
    )

    fun analyze(events: List<RuntimeEvent>): Result {
        val lifecycle = events.asSequence()
            .filter { it.source == "ADB logcat 离线导入" && (it.category == "process_start" || it.category == "process_exit") }
            .sortedWith(compareBy<RuntimeEvent> { it.timestamp }.thenBy { it.id })
            .toList()
        val withoutPid = lifecycle.filter { it.processId == null || it.processId <= 0 }.map { it.id }
        val active = linkedMapOf<Int, RuntimeEvent>()
        val sessions = mutableListOf<ProcessSession>()
        val unmatchedExit = mutableListOf<String>()
        val duplicateStarts = mutableListOf<String>()

        lifecycle.filter { it.processId != null && it.processId > 0 }.forEach { event ->
            val pid = event.processId!!
            when (event.category) {
                "process_start" -> {
                    val previous = active.remove(pid)
                    if (previous != null) {
                        duplicateStarts += event.id
                        sessions += session(previous, null, "superseded_by_pid_reuse")
                    }
                    active[pid] = event
                }
                "process_exit" -> {
                    val start = active.remove(pid)
                    if (start == null) unmatchedExit += event.id
                    else sessions += session(start, event, "closed")
                }
            }
        }
        active.values.forEach { sessions += session(it, null, "open_at_capture_end") }
        return Result(
            sessions.sortedWith(compareBy<ProcessSession> { it.startTime }.thenBy { it.pid }),
            withoutPid, unmatchedExit, duplicateStarts
        )
    }

    private fun session(start: RuntimeEvent, end: RuntimeEvent?, state: String) = ProcessSession(
        packageName = start.packageName,
        processName = start.processName,
        pid = start.processId ?: -1,
        startTime = start.timestamp,
        endTime = end?.timestamp,
        startEventId = start.id,
        exitEventId = end?.id,
        state = state
    )

    fun toJson(result: Result): JSONObject = JSONObject().apply {
        put("schema", "apkforge.livetrace.process-identity.v1")
        put("generatedAt", System.currentTimeMillis())
        put("sessionCount", result.sessions.size)
        put("sessions", JSONArray().apply {
            result.sessions.forEach { s -> put(JSONObject().apply {
                put("packageName", s.packageName ?: JSONObject.NULL)
                put("processName", s.processName ?: JSONObject.NULL)
                put("pid", s.pid); put("startTime", s.startTime)
                put("endTime", s.endTime ?: JSONObject.NULL)
                put("startEventId", s.startEventId)
                put("exitEventId", s.exitEventId ?: JSONObject.NULL)
                put("state", s.state)
            }) }
        })
        put("lifecycleEventsWithoutPid", JSONArray(result.lifecycleEventsWithoutPid))
        put("unmatchedExitEventIds", JSONArray(result.unmatchedExitEvents))
        put("duplicateStartEventIds", JSONArray(result.duplicateStartEvents))
        put("limitations", JSONArray(listOf(
            "PID 仅取自 logcat am_proc_start/am_proc_died 生命周期事件，不使用 logcat 行首 PID 冒充目标应用 PID。",
            "PID 会被系统复用；重复启动会关闭旧会话并标记 superseded_by_pid_reuse。",
            "缺少退出记录时标记 open_at_capture_end，不推断进程仍在运行。",
            "ActivityManager 的组件启动日志通常由 system_server 写出，不能据此确定目标进程 PID。",
            "NetworkStats 是 UID 聚合数据，PCAP 通常无 Android PID；本分析不会将其强行映射到 PID。"
        )))
    }
}

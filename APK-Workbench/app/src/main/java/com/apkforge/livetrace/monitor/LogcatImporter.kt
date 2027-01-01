package com.apkforge.livetrace.monitor

import com.apkforge.livetrace.model.RuntimeEvent
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/** Offline parser for user-exported Android logcat text. It does not start adb or read other apps' private data. */
object LogcatImporter {
    data class Result(val events: List<RuntimeEvent>, val linesRead: Int, val linesRecognized: Int, val warning: String)

    private val threadTime = Regex("^(\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}:\\d{2}\\.\\d{3})\\s+(\\d+)\\s+(\\d+)\\s+([VDIWEAF])\\s+([^:]+):\\s?(.*)$")
    private val epochTime = Regex("^(\\d{10,13}\\.\\d{3})\\s+(\\d+)\\s+(\\d+)\\s+([VDIWEAF])\\s+([^:]+):\\s?(.*)$")
    private val component = Regex("(?:cmp=|ComponentInfo\\{)([A-Za-z0-9_.$]+/[A-Za-z0-9_.$]+)")
    private val process = Regex("(?:Start proc\\s+\\d+:\\s*|for\\s+)([A-Za-z0-9_.$]+)(?=\\s|/|$)")

    fun parse(text: String, referenceYear: Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)): Result {
        require(text.length <= 16 * 1024 * 1024) { "Logcat 文件超过 16 MiB 限制" }
        val lines = text.lineSequence().take(250_001).toList()
        require(lines.size <= 250_000) { "Logcat 行数超过 250,000 限制" }
        val out = mutableListOf<RuntimeEvent>()
        var recognized = 0
        lines.forEachIndexed { index, raw ->
            val m = threadTime.matchEntire(raw) ?: epochTime.matchEntire(raw) ?: return@forEachIndexed
            val loggerPid = m.groupValues[2].toIntOrNull()
            val threadId = m.groupValues[3].toIntOrNull()
            val tag = m.groupValues[5].trim()
            val msg = m.groupValues[6]
            val parsed = classify(tag, msg) ?: return@forEachIndexed
            recognized++
            val ts = if (m.groupValues[1].length <= 15 && m.groupValues[1].contains("-")) parseThreadTime(m.groupValues[1], referenceYear) else parseEpoch(m.groupValues[1])
            out += RuntimeEvent(
                id = "logcat-${UUID.randomUUID()}", timestamp = ts,
                category = parsed.category, packageName = parsed.packageName,
                title = parsed.title, detail = "tag=$tag · ${msg.take(1800)}",
                source = "ADB logcat 离线导入", confidence = "observed_from_logcat",
                limitation = "仅表示日志文件中存在该记录；日志可能不完整、可被裁剪或受系统版本影响，不能据此证明完整调用链。行号=${index + 1}",
                processId = parsed.targetPid,
                processName = parsed.processName,
                loggerPid = loggerPid,
                threadId = threadId
            )
        }
        val warning = if (recognized == 0) "未识别到 ActivityManager / ActivityTaskManager / am_proc 等活动日志。请优先导出 logcat -v threadtime。" else "已解析系统活动日志；不包含应用私有方法调用、完整 Binder 链或 HTTPS 明文。"
        return Result(out, lines.size, recognized, warning)
    }

    private data class ParsedEvent(
        val category: String,
        val packageName: String?,
        val title: String,
        val targetPid: Int? = null,
        val processName: String? = null
    )

    private fun classify(tag: String, msg: String): ParsedEvent? {
        val t = tag.lowercase(Locale.ROOT)
        val m = msg.lowercase(Locale.ROOT)
        if (t.contains("activitytaskmanager") && (m.contains("start u") || m.contains("cmp="))) {
            val comp = component.find(msg)?.groupValues?.getOrNull(1)
            val pkg = comp?.substringBefore('/')
            return ParsedEvent("component_start", pkg, "Activity 启动记录")
        }
        if (t == "am_proc_start" || m.contains("am_proc_start:")) {
            val fields = bracketFields(msg)
            // Common event format: [userId, pid, uid, processName, hostingType, ...].
            val targetPid = fields.getOrNull(1)?.trim()?.toIntOrNull()
            val processName = fields.getOrNull(3)?.trim()?.takeIf { it.isNotEmpty() }
                ?: fields.getOrNull(2)?.trim()?.takeIf { it.contains('.') || it.contains(':') }
                ?: process.find(msg)?.groupValues?.getOrNull(1)
            val pkg = processName?.substringBefore(':')
            return ParsedEvent("process_start", pkg, "进程启动记录", targetPid, processName)
        }
        if (t == "am_proc_died" || m.contains("am_proc_died:")) {
            val fields = bracketFields(msg)
            val targetPid = fields.getOrNull(1)?.trim()?.toIntOrNull()
            val processName = fields.getOrNull(3)?.trim()?.takeIf { it.isNotEmpty() }
                ?: fields.getOrNull(2)?.trim()?.takeIf { it.contains('.') || it.contains(':') }
                ?: process.find(msg)?.groupValues?.getOrNull(1)
            val pkg = processName?.substringBefore(':')
            return ParsedEvent("process_exit", pkg, "进程退出记录", targetPid, processName)
        }
        if (t.contains("activitymanager") && (m.contains("start proc") || m.contains("start service"))) {
            val processName = process.find(msg)?.groupValues?.getOrNull(1)
            val pkg = processName?.substringBefore(':')
            return ParsedEvent("system_activity", pkg, "ActivityManager 活动记录", processName = processName)
        }
        return null
    }

    private fun bracketFields(message: String): List<String> {
        val content = message.substringAfter('[', "").substringBefore(']')
        if (content.isBlank()) return emptyList()
        return content.split(',')
    }

    private fun parseEpoch(value: String): Long = value.substringBefore('.').toLongOrNull()?.times(1000L)
        ?.plus(value.substringAfter('.', "000").take(3).toLongOrNull() ?: 0L) ?: System.currentTimeMillis()

    private fun parseThreadTime(value: String, year: Int): Long = runCatching {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).apply { isLenient = false; timeZone = TimeZone.getDefault() }
        fmt.parse("$year-$value")?.time
    }.getOrNull() ?: System.currentTimeMillis()
}

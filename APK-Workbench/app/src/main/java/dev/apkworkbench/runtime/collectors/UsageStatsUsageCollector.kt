package dev.apkworkbench.runtime.collectors

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import dev.apkworkbench.runtime.engine.Availability
import dev.apkworkbench.runtime.engine.RuntimeCollector
import dev.apkworkbench.runtime.engine.RuntimeEventSink
import dev.apkworkbench.runtime.engine.SandboxCapability
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.model.ObservationConfidence
import dev.apkworkbench.runtime.model.ObservationCoverage
import dev.apkworkbench.runtime.model.RuntimeEvent
import dev.apkworkbench.runtime.model.RuntimeEventCategory
import java.nio.charset.StandardCharsets
import java.util.LinkedHashSet
import java.util.UUID

/**
 * Observes OS-reported foreground/background transitions for an already-installed
 * target package. This is not process-level tracing or guest-VM execution evidence.
 */
class UsageStatsUsageCollector(context: Context) : RuntimeCollector {
    private val appContext = context.applicationContext
    override val collectorId: String = "android-usage-stats"

    @Volatile private var active = false
    private var worker: HandlerThread? = null
    private var handler: Handler? = null
    private var config: SandboxSessionConfig? = null
    private var sink: RuntimeEventSink? = null
    private var lastQueryTime = 0L
    private val seenIds = LinkedHashSet<String>()
    private val pollIntervalMs = 1_500L

    override fun capabilities(): List<SandboxCapability> = listOf(
        SandboxCapability(
            id = "usage-stats-activity-transitions",
            title = "系统应用前后台活动事件",
            availability = if (UsageAccess.hasAccess(appContext)) Availability.PARTIAL else Availability.UNAVAILABLE,
            limitation = "需要用户在系统设置中授予使用情况访问权限；仅适用于系统可见的已安装目标包，不提供 PID、线程、网络载荷、Java/JNI 调用或虚拟机内部事件。"
        )
    )

    @Synchronized
    override fun start(config: SandboxSessionConfig, eventSink: RuntimeEventSink): Result<Unit> = runCatching {
        check(!active) { "UsageStats collector is already running" }
        check(UsageAccess.hasAccess(appContext)) { "Usage access is not granted; open Android Usage Access settings first" }
        this.config = config
        this.sink = eventSink
        lastQueryTime = (System.currentTimeMillis() - 30_000L).coerceAtLeast(0L)
        worker = HandlerThread("apk-workbench-usage-stats").also { it.start() }
        handler = Handler(worker!!.looper)
        active = true
        handler!!.post(pollRunnable)
    }

    @Synchronized
    override fun stop(): Result<Unit> = runCatching {
        active = false
        handler?.removeCallbacksAndMessages(null)
        worker?.quitSafely()
        worker = null
        handler = null
        config = null
        sink = null
        synchronized(seenIds) { seenIds.clear() }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!active) return
            runCatching { collectWindow() }.onFailure { emitDiagnostic(it) }
            if (active) handler?.postDelayed(this, pollIntervalMs)
        }
    }

    private fun collectWindow() {
        val session = config ?: return
        val eventSink = sink ?: return
        val now = System.currentTimeMillis()
        val from = (lastQueryTime - 1_000L).coerceAtLeast(0L)
        lastQueryTime = now
        val manager = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = manager.queryEvents(from, now)
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val packageName = event.packageName ?: continue
            if (packageName != session.target.packageName) continue
            val action = actionForType(event.eventType, Build.VERSION.SDK_INT) ?: continue
            val stableId = UUID.nameUUIDFromBytes(
                "${session.sessionId}|${event.timeStamp}|${event.eventType}|$packageName".toByteArray(StandardCharsets.UTF_8)
            ).toString()
            if (!remember(stableId)) continue
            eventSink.emit(
                RuntimeEvent(
                    id = stableId,
                    sessionId = session.sessionId,
                    timestampEpochMs = event.timeStamp,
                    category = RuntimeEventCategory.ANDROID_COMPONENT,
                    action = action,
                    packageName = packageName,
                    processId = null,
                    threadId = null,
                    subject = packageName,
                    attributes = mapOf(
                        "source" to "UsageStatsManager",
                        "usageEventType" to event.eventType.toString(),
                        "observation" to "activity_visibility_transition"
                    ),
                    collector = collectorId,
                    coverage = ObservationCoverage.PARTIAL,
                    confidence = ObservationConfidence.MEDIUM,
                    note = "OS usage event only: indicates activity visibility transition; not proof of process creation, guest execution, or an API/network operation."
                )
            )
        }
    }

    companion object {
        internal fun actionForType(type: Int, sdkInt: Int): String? = when {
            sdkInt >= Build.VERSION_CODES.Q && type == UsageEvents.Event.ACTIVITY_RESUMED -> "activity_resumed_observed"
            sdkInt >= Build.VERSION_CODES.Q && type == UsageEvents.Event.ACTIVITY_PAUSED -> "activity_paused_observed"
            type == UsageEvents.Event.MOVE_TO_FOREGROUND -> "activity_foreground_observed"
            type == UsageEvents.Event.MOVE_TO_BACKGROUND -> "activity_background_observed"
            else -> null
        }
    }

    private fun remember(id: String): Boolean = synchronized(seenIds) {
        if (!seenIds.add(id)) return@synchronized false
        while (seenIds.size > 2_048) seenIds.remove(seenIds.first())
        true
    }

    private fun emitDiagnostic(error: Throwable) {
        val session = config ?: return
        val eventSink = sink ?: return
        runCatching {
            eventSink.emit(
                RuntimeEvent(
                    id = UUID.randomUUID().toString(),
                    sessionId = session.sessionId,
                    timestampEpochMs = System.currentTimeMillis(),
                    category = RuntimeEventCategory.COLLECTOR_DIAGNOSTIC,
                    action = "usage_stats_poll_failed",
                    packageName = session.target.packageName,
                    processId = null,
                    threadId = null,
                    subject = collectorId,
                    attributes = mapOf("error" to (error.message ?: error.javaClass.simpleName)),
                    collector = collectorId,
                    coverage = ObservationCoverage.DIRECT,
                    confidence = ObservationConfidence.HIGH,
                    note = "Collector diagnostic; no target behavior is inferred from this failure."
                )
            )
        }
    }
}

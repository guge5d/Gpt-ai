package dev.apkworkbench.runtime.collectors

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import dev.apkworkbench.runtime.engine.Availability
import dev.apkworkbench.runtime.engine.RuntimeCollector
import dev.apkworkbench.runtime.engine.RuntimeEventSink
import dev.apkworkbench.runtime.engine.SandboxCapability
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.model.ObservationConfidence
import dev.apkworkbench.runtime.model.ObservationCoverage
import dev.apkworkbench.runtime.model.RuntimeEvent
import dev.apkworkbench.runtime.model.RuntimeEventCategory
import java.util.UUID

/**
 * Samples OS aggregate network counters for the installed target application's UID.
 * It cannot identify hosts, sockets, packet contents, or traffic from an uninstalled APK.
 */
class NetworkStatsUsageCollector(context: Context) : RuntimeCollector {
    private val appContext = context.applicationContext
    override val collectorId: String = "android-network-stats"

    @Volatile private var active = false
    private var worker: HandlerThread? = null
    private var handler: Handler? = null
    private var config: SandboxSessionConfig? = null
    private var sink: RuntimeEventSink? = null
    private var targetUid: Int? = null
    private var previousTotals = mutableMapOf<Int, Totals>()
    private val pollIntervalMs = 15_000L

    override fun capabilities(): List<SandboxCapability> = listOf(
        SandboxCapability(
            id = "network-stats-per-uid",
            title = "系统按 UID 网络流量统计",
            availability = if (UsageAccess.hasAccess(appContext)) Availability.PARTIAL else Availability.UNAVAILABLE,
            limitation = "需要 Usage Access；目标包必须已安装。系统只提供 UID 级聚合字节/包计数，不提供域名、连接明细或载荷。"
        )
    )

    @Synchronized
    override fun start(config: SandboxSessionConfig, eventSink: RuntimeEventSink): Result<Unit> = runCatching {
        check(!active) { "NetworkStats collector is already running" }
        check(UsageAccess.hasAccess(appContext)) { "Usage access is not granted" }
        val uid = appContext.packageManager.getApplicationInfo(config.target.packageName, 0).uid
        this.config = config
        this.sink = eventSink
        targetUid = uid
        previousTotals.clear()
        worker = HandlerThread("apk-workbench-network-stats").also { it.start() }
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
        targetUid = null
        previousTotals.clear()
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!active) return
            sampleNetworks()
            if (active) handler?.postDelayed(this, pollIntervalMs)
        }
    }

    private fun sampleNetworks() {
        val session = config ?: return
        val eventSink = sink ?: return
        val uid = targetUid ?: return
        val manager = appContext.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
        listOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE).forEach { networkType ->
            runCatching {
                val now = System.currentTimeMillis()
                val start = (now - 60L * 60L * 1000L).coerceAtLeast(0L)
                val totals = queryTotals(manager, networkType, start, now, uid)
                val previous = previousTotals[networkType]
                previousTotals[networkType] = totals
                if (previous != null) {
                    val delta = totals - previous
                    if (delta.rxBytes > 0 || delta.txBytes > 0 || delta.rxPackets > 0 || delta.txPackets > 0) {
                        eventSink.emit(
                            RuntimeEvent(
                                id = UUID.randomUUID().toString(),
                                sessionId = session.sessionId,
                                timestampEpochMs = now,
                                category = RuntimeEventCategory.NETWORK,
                                action = "uid_network_counters_delta",
                                packageName = session.target.packageName,
                                processId = null,
                                threadId = null,
                                subject = "uid:$uid",
                                attributes = mapOf(
                                    "networkType" to if (networkType == ConnectivityManager.TYPE_WIFI) "WIFI" else "MOBILE",
                                    "rxBytes" to delta.rxBytes.toString(),
                                    "txBytes" to delta.txBytes.toString(),
                                    "rxPackets" to delta.rxPackets.toString(),
                                    "txPackets" to delta.txPackets.toString(),
                                    "uid" to uid.toString(),
                                    "counterWindow" to "rolling_1h"
                                ),
                                collector = collectorId,
                                coverage = ObservationCoverage.PARTIAL,
                                confidence = ObservationConfidence.MEDIUM,
                                note = "OS UID aggregate counter delta; does not identify remote hosts, individual sockets, packet payloads, or prove traffic originated from a sandbox guest."
                            )
                        )
                    }
                }
            }.onFailure { error -> emitDiagnostic(networkType, error) }
        }
    }

    private fun queryTotals(
        manager: NetworkStatsManager,
        networkType: Int,
        start: Long,
        end: Long,
        uid: Int
    ): Totals {
        var totals = Totals()
        @Suppress("DEPRECATION")
        val stats = manager.queryDetailsForUid(networkType, null, start, end, uid)
        stats.use {
            val bucket = NetworkStats.Bucket()
            while (it.hasNextBucket()) {
                it.getNextBucket(bucket)
                totals += Totals(bucket.rxBytes, bucket.txBytes, bucket.rxPackets, bucket.txPackets)
            }
        }
        return totals
    }

    private fun emitDiagnostic(networkType: Int, error: Throwable) {
        val session = config ?: return
        val eventSink = sink ?: return
        runCatching {
            eventSink.emit(
                RuntimeEvent(
                    id = UUID.randomUUID().toString(),
                    sessionId = session.sessionId,
                    timestampEpochMs = System.currentTimeMillis(),
                    category = RuntimeEventCategory.COLLECTOR_DIAGNOSTIC,
                    action = "network_stats_query_failed",
                    packageName = session.target.packageName,
                    processId = null,
                    threadId = null,
                    subject = if (networkType == ConnectivityManager.TYPE_WIFI) "WIFI" else "MOBILE",
                    attributes = mapOf("error" to (error.message ?: error.javaClass.simpleName)),
                    collector = collectorId,
                    coverage = ObservationCoverage.DIRECT,
                    confidence = ObservationConfidence.HIGH,
                    note = "The OS denied or failed this counter query; no network behavior is inferred."
                )
            )
        }
    }

    private data class Totals(
        val rxBytes: Long = 0,
        val txBytes: Long = 0,
        val rxPackets: Long = 0,
        val txPackets: Long = 0
    ) {
        operator fun plus(other: Totals) = Totals(
            rxBytes + other.rxBytes, txBytes + other.txBytes,
            rxPackets + other.rxPackets, txPackets + other.txPackets
        )
        operator fun minus(other: Totals) = Totals(
            (rxBytes - other.rxBytes).coerceAtLeast(0),
            (txBytes - other.txBytes).coerceAtLeast(0),
            (rxPackets - other.rxPackets).coerceAtLeast(0),
            (txPackets - other.txPackets).coerceAtLeast(0)
        )
    }
}

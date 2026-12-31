package dev.apkworkbench.runtime.collectors

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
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
import java.util.UUID

/**
 * Samples OS-reported per-UID network history for an installed target package.
 * Android returns coarse time buckets (typically hours), not live socket counters.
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
    private val previousBuckets = LinkedHashMap<String, Totals>()
    private val diagnosticNetworks = mutableSetOf<Int>()
    private val pollIntervalMs = 5L * 60L * 1000L
    private val historyWindowMs = 24L * 60L * 60L * 1000L

    override fun capabilities(): List<SandboxCapability> = listOf(
        SandboxCapability(
            id = "network-stats-per-uid",
            title = "系统按 UID 网络流量历史",
            availability = if (UsageAccess.hasAccess(appContext)) Availability.PARTIAL else Availability.UNAVAILABLE,
            limitation = "需要 Usage Access；目标包必须已安装。系统按小时级时间桶提供 UID 聚合流量，不提供实时连接、域名或载荷。共享 UID 可能混入同 UID 其他应用的流量。"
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
        previousBuckets.clear()
        diagnosticNetworks.clear()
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
        previousBuckets.clear()
        diagnosticNetworks.clear()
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
                val start = (now - historyWindowMs).coerceAtLeast(0L)
                queryBuckets(manager, networkType, start, now, uid).forEach { (key, bucket) ->
                    val current = Totals(bucket.rxBytes, bucket.txBytes, bucket.rxPackets, bucket.txPackets)
                    val previous = previousBuckets.put(key, current)
                    if (previous != null) {
                        val delta = current - previous
                        if (delta.hasTraffic()) {
                            eventSink.emit(
                                RuntimeEvent(
                                    id = UUID.randomUUID().toString(),
                                    sessionId = session.sessionId,
                                    timestampEpochMs = now,
                                    category = RuntimeEventCategory.NETWORK,
                                    action = "uid_network_bucket_delta_observed",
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
                                        "bucketStartEpochMs" to bucket.startTimeStamp.toString(),
                                        "bucketEndEpochMs" to bucket.endTimeStamp.toString(),
                                        "samplingCadenceMs" to pollIntervalMs.toString(),
                                        "granularity" to "os_time_bucket_not_realtime"
                                    ),
                                    collector = collectorId,
                                    coverage = ObservationCoverage.PARTIAL,
                                    confidence = ObservationConfidence.MEDIUM,
                                    note = "Delta in an OS-reported per-UID time bucket. Bucket granularity is coarse (typically hours); this is not a five-minute traffic measurement and does not identify hosts, sockets, payloads, or guest-originated traffic."
                                )
                            )
                        }
                    }
                }
                diagnosticNetworks.remove(networkType)
            }.onFailure { error ->
                if (diagnosticNetworks.add(networkType)) emitDiagnostic(networkType, error)
            }
        }
        while (previousBuckets.size > 512) {
            previousBuckets.remove(previousBuckets.keys.first())
        }
    }

    private fun queryBuckets(
        manager: NetworkStatsManager,
        networkType: Int,
        start: Long,
        end: Long,
        uid: Int
    ): List<Pair<String, NetworkStats.Bucket>> {
        val result = mutableListOf<Pair<String, BucketSnapshot>>()
        @Suppress("DEPRECATION")
        val stats = manager.queryDetailsForUid(networkType, null, start, end, uid)
        stats.use {
            val bucket = NetworkStats.Bucket()
            while (it.hasNextBucket()) {
                it.getNextBucket(bucket)
                val snapshot = BucketSnapshot(
                    startTimeStamp = bucket.startTimeStamp,
                    endTimeStamp = bucket.endTimeStamp,
                    rxBytes = bucket.rxBytes,
                    txBytes = bucket.txBytes,
                    rxPackets = bucket.rxPackets,
                    txPackets = bucket.txPackets
                )
                val key = "${networkType}:${bucket.startTimeStamp}:${bucket.endTimeStamp}:${bucket.tag}:${bucket.state}"
                result += key to snapshot
            }
        }
        return result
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
                    note = "The OS denied or failed this history query; no network behavior is inferred."
                )
            )
        }
    }

    private data class BucketSnapshot(
        val startTimeStamp: Long,
        val endTimeStamp: Long,
        val rxBytes: Long,
        val txBytes: Long,
        val rxPackets: Long,
        val txPackets: Long
    )
    private data class Totals(
        val rxBytes: Long,
        val txBytes: Long,
        val rxPackets: Long,
        val txPackets: Long
    ) {
        operator fun minus(other: Totals) = Totals(
            (rxBytes - other.rxBytes).coerceAtLeast(0),
            (txBytes - other.txBytes).coerceAtLeast(0),
            (rxPackets - other.rxPackets).coerceAtLeast(0),
            (txPackets - other.txPackets).coerceAtLeast(0)
        )
        fun hasTraffic() = rxBytes > 0 || txBytes > 0 || rxPackets > 0 || txPackets > 0
    }
}

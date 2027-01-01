package com.apkforge.livetrace.monitor

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import com.apkforge.livetrace.model.RuntimeEvent
import java.util.UUID

/**
 * Reads Android's per-UID aggregate network counters. This is deliberately not a packet sniffer:
 * it cannot expose remote endpoints, DNS names, URLs, payloads, or HTTPS plaintext.
 */
class NetworkUsageMonitor(private val context: Context) {
    private val manager = context.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
    private val previous = mutableMapOf<String, Pair<Long, Long>>()
    private var baselineReady = false

    @Suppress("DEPRECATION")
    fun sample(sessionStart: Long, targetPackage: String): List<RuntimeEvent> {
        val now = System.currentTimeMillis()
        val totals = linkedMapOf<String, Counter>()
        val types = listOf(
            ConnectivityManager.TYPE_WIFI to "Wi-Fi",
            ConnectivityManager.TYPE_MOBILE to "移动网络"
        )
        for ((networkType, label) in types) {
            val stats = try {
                manager.querySummary(networkType, null, sessionStart, now)
            } catch (_: SecurityException) {
                continue
            } catch (_: RuntimeException) {
                continue
            }

            stats.useBuckets { bucket ->
                if (bucket.uid < 0) return@useBuckets
                val key = "$networkType:${bucket.uid}"
                val old = totals[key] ?: Counter(bucket.uid, label, 0L, 0L)
                totals[key] = old.copy(rx = old.rx + bucket.rxBytes, tx = old.tx + bucket.txBytes)
            }
        }

        if (!baselineReady) {
            totals.forEach { (key, value) -> previous[key] = value.rx to value.tx }
            baselineReady = true
            return emptyList()
        }

        val events = mutableListOf<RuntimeEvent>()
        totals.forEach { (key, value) ->
            val old = previous[key] ?: (value.rx to value.tx)
            val rxDelta = (value.rx - old.first).coerceAtLeast(0L)
            val txDelta = (value.tx - old.second).coerceAtLeast(0L)
            previous[key] = value.rx to value.tx
            if (rxDelta == 0L && txDelta == 0L) return@forEach

            val packages = try { context.packageManager.getPackagesForUid(value.uid)?.toList().orEmpty() }
                catch (_: RuntimeException) { emptyList() }
            if (packages.isEmpty()) return@forEach
            if (targetPackage != "*" && targetPackage !in packages) return@forEach
            val packageLabel = if (targetPackage == "*") packages.joinToString(",") else targetPackage
            events += RuntimeEvent(
                id = UUID.randomUUID().toString(),
                timestamp = now,
                category = "network_usage",
                packageName = packageLabel,
                title = "${value.networkLabel} 流量变化",
                detail = "UID ${value.uid} · 接收 +${rxDelta} B · 发送 +${txDelta} B",
                source = "NetworkStatsManager",
                confidence = "observed_aggregate",
                limitation = "Android 按 UID 聚合的流量统计，可能存在系统更新延迟；共享 UID 无法区分包；不包含远端 IP、端口、域名、URL 或请求内容。"
            )
        }
        // Remove disappeared UIDs so a later reinstall/UID reuse starts with a fresh baseline.
        previous.keys.retainAll(totals.keys)
        return events
    }

    private data class Counter(val uid: Int, val networkLabel: String, val rx: Long, val tx: Long)

    private inline fun NetworkStats.useBuckets(block: (NetworkStats.Bucket) -> Unit) {
        val bucket = NetworkStats.Bucket()
        try {
            while (hasNextBucket()) {
                if (getNextBucket(bucket)) block(bucket)
            }
        } finally {
            close()
        }
    }
}

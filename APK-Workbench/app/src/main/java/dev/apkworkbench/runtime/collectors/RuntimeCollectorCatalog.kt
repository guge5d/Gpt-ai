package dev.apkworkbench.runtime.collectors

import android.content.Context
import dev.apkworkbench.runtime.engine.RuntimeCollector

/** Host-side collectors available without a virtualization engine. */
object RuntimeCollectorCatalog {
    fun create(context: Context): List<RuntimeCollector> = listOf(
        UsageStatsUsageCollector(context.applicationContext),
        NetworkStatsUsageCollector(context.applicationContext)
    )
}

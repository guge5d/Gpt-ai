package dev.apkworkbench.runtime.store

import android.content.Context

/**
 * Single application-facing data boundary for APK analysis and runtime evidence.
 * Storage implementations remain replaceable without changing UI/tool callers.
 */
class ApkWorkbenchRepository(context: Context) {
    val runtimeEvents: RuntimeEventDatabase = RuntimeEventDatabase(context.applicationContext)
    val toolBatches: ToolBatchHistoryStore = ToolBatchHistoryStore(context.applicationContext)

    fun recoverInterruptedToolBatches() = toolBatches.recoverInterruptedBatches()

    fun close() {
        runtimeEvents.close()
        toolBatches.close()
    }
}

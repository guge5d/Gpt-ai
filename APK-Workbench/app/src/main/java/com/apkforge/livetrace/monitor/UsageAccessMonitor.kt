package com.apkforge.livetrace.monitor

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.os.Process
import com.apkforge.livetrace.model.RuntimeEvent
import java.util.UUID

class UsageAccessMonitor(private val context: Context) {
    fun hasAccess(): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return ops.checkOpNoThrow("android:get_usage_stats", Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }

    fun openSettings() {
        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun recentForegroundEvents(since: Long): List<RuntimeEvent> {
        if (!hasAccess()) return emptyList()
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = manager.queryEvents(since, System.currentTimeMillis())
        val result = mutableListOf<RuntimeEvent>()
        val event = android.app.usage.UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val type = when (event.eventType) {
                android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND -> "前台活动"
                android.app.usage.UsageEvents.Event.MOVE_TO_BACKGROUND -> "后台活动"
                android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED -> "Activity 恢复"
                android.app.usage.UsageEvents.Event.ACTIVITY_PAUSED -> "Activity 暂停"
                else -> continue
            }
            result += RuntimeEvent(UUID.randomUUID().toString(), event.timeStamp, "app_lifecycle",
                event.packageName, type, "系统 UsageStats 可见的应用活动事件", "UsageStatsManager",
                limitation = "不代表该应用内部方法调用或 Binder 调用记录")
        }
        return result
    }
}

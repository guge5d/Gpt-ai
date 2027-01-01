package com.apkforge.livetrace.monitor

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

 data class TargetApp(val packageName: String, val label: String, val isSystem: Boolean, val isDebuggable: Boolean)

class TargetAppRepository(private val context: Context) {
    @Suppress("DEPRECATION")
    fun listVisibleApps(): List<TargetApp> {
        val pm = context.packageManager
        return pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { it.packageName != context.packageName }
            .map { info -> TargetApp(info.packageName, pm.getApplicationLabel(info).toString(),
                (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                (info.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) }
            .sortedWith(compareBy<TargetApp> { it.label.lowercase() }.thenBy { it.packageName })
    }
}

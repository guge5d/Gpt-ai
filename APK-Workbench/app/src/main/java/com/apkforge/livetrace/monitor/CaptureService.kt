package com.apkforge.livetrace.monitor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import com.apkforge.livetrace.data.EventStore
import com.apkforge.livetrace.data.InvestigationProjectRepository
import com.apkforge.livetrace.model.RuntimeEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

class CaptureService : Service() {
    private val scope = CoroutineScope(Dispatchers.IO)
    private var pollJob: Job? = null
    private lateinit var monitor: UsageAccessMonitor
    private lateinit var store: EventStore
    private lateinit var projectRepository: InvestigationProjectRepository
    private var activeProjectId: String = "default"
    private var activeSessionId: String? = null
    private var sessionEventCount: Int = 0
    private lateinit var networkMonitor: NetworkUsageMonitor
    private var cursor = 0L
    private var networkSessionStart = 0L

    override fun onCreate() {
        super.onCreate()
        monitor = UsageAccessMonitor(this)
        projectRepository = InvestigationProjectRepository(filesDir)
        projectRepository.ensureDefaultProject()
        activeProjectId = getSharedPreferences("livetrace", MODE_PRIVATE).getString("active_project_id", "default") ?: "default"
        store = EventStore(this, activeProjectId)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopCapture(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY }
            else -> startCapture()
        }
        return START_NOT_STICKY
    }

    private fun startCapture() {
        getSharedPreferences("livetrace", MODE_PRIVATE).edit().putBoolean("running_hint", true).apply()
        startForeground(NOTIFICATION_ID, notification())
        if (pollJob?.isActive == true) return
        val prefs = getSharedPreferences("livetrace", MODE_PRIVATE)
        projectRepository.closeInterruptedSessions(activeProjectId)
        val targetPackage = prefs.getString("target_package", "*") ?: "*"
        val targetLabel = prefs.getString("target_label", "全部可见应用") ?: "全部可见应用"
        val session = projectRepository.beginSession(activeProjectId, "live_capture", targetPackage.takeUnless { it == "*" }, targetLabel, "UsageStatsManager + NetworkStatsManager")
        activeSessionId = session.id
        sessionEventCount = 0
        cursor = System.currentTimeMillis() - 5_000
        networkSessionStart = System.currentTimeMillis()
        networkMonitor = NetworkUsageMonitor(this)
        var lastNetworkSample = 0L
        dev.apkworkbench.diag.Diag.log("开始采集，目标 $targetPackage")
        pollJob = scope.launch {
            try {
            while (isActive) {
                if (monitor.hasAccess()) {
                    val batch = monitor.recentForegroundEvents(cursor)
                    val target = getSharedPreferences("livetrace", MODE_PRIVATE).getString("target_package", "*") ?: "*"
                    batch.filter { target == "*" || it.packageName == target }.forEach { event ->
                        store.append(event, activeSessionId)
                        sessionEventCount++
                    }
                    cursor = System.currentTimeMillis()
                    val now = System.currentTimeMillis()
                    if (now - lastNetworkSample >= 15_000) {
                        networkMonitor.sample(networkSessionStart, target).forEach { event ->
                            store.append(event, activeSessionId)
                            sessionEventCount++
                        }
                        lastNetworkSample = now
                    }
                }
                delay(2_000)
            }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                dev.apkworkbench.diag.Diag.report("运行时采集出错，已停止", e, "目标 $targetPackage，已记录 $sessionEventCount 条")
                stopCapture()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun stopCapture() {
        pollJob?.cancel(); pollJob = null
        activeSessionId?.let { projectRepository.finishSession(activeProjectId, it, sessionEventCount) }
        activeSessionId = null
        sessionEventCount = 0
        getSharedPreferences("livetrace", MODE_PRIVATE).edit().putBoolean("running_hint", false).apply()
    }
    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "LiveTrace 采集", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
    private fun notification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        return builder.setContentTitle("APKForge LiveTrace 正在采集")
            .setContentText("记录应用活动与系统可见的 UID 流量统计")
            .setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true).build()
    }
    override fun onDestroy() { stopCapture(); scope.cancel(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.apkforge.livetrace.START"
        const val ACTION_STOP = "com.apkforge.livetrace.STOP"
        private const val CHANNEL_ID = "livetrace_capture"
        private const val NOTIFICATION_ID = 4102
    }
}

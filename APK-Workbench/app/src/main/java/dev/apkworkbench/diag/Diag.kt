package dev.apkworkbench.diag

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import dev.apkworkbench.core.Journal
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.system.exitProcess

/** Runtime monitoring: what was happening, what broke, and where it is written down. */
object Diag {
    private lateinit var app: Context
    private lateinit var journal: Journal
    /** Current project, section, file and analysis step; included in every report. */
    private val state = ConcurrentHashMap<String, String>()
    @Volatile var visible = false

    fun journalOf(context: Context) = Journal(File(context.filesDir, "diag"))

    fun log(event: String) { if (::journal.isInitialized) runCatching { journal.log(event) } }

    fun set(key: String, value: String?) { if (value.isNullOrEmpty()) state.remove(key) else state[key] = value }

    /** Records a fault the app survived (or is about to die from). Returns the report's file name. */
    fun report(kind: String, error: Throwable? = null, extra: String = ""): String? = runCatching {
        journal.report(kind, listOf(
            "错误" to (error?.let { "${it.javaClass.name}: ${it.message.orEmpty()}" } ?: ""),
            "说明" to extra,
            "执行到的代码（调用栈）" to (error?.stackTraceToString()?.take(20_000) ?: ""),
            "当时的参数与文件" to state.entries.sortedBy { it.key }.joinToString("\n") { "${it.key}：${it.value}" },
            "最近操作记录" to journal.tail(),
            "设备与版本" to environment()
        )).also { journal.log("生成故障报告 ${it.name}：$kind") }.name
    }.getOrNull()

    private fun environment(): String {
        val runtime = Runtime.getRuntime()
        val memory = ActivityManager.MemoryInfo().also { (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()
        return "应用 $version\nAndroid ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}） ${Build.MANUFACTURER} ${Build.MODEL} ${Build.SUPPORTED_ABIS.firstOrNull()}\n" +
            "堆内存 已用 ${(runtime.totalMemory() - runtime.freeMemory()) / MB} / 上限 ${runtime.maxMemory() / MB} MB\n" +
            "系统可用内存 ${memory.availMem / MB} / ${memory.totalMem / MB} MB${if (memory.lowMemory) "（内存紧张）" else ""}\n" +
            "可用存储 ${app.filesDir.usableSpace / MB} MB"
    }

    fun install(application: Application) {
        app = application
        journal = journalOf(application)
        // The report viewer runs in its own process; it must not watch or restart itself.
        if (processName().endsWith(":report")) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            Log.e("AndroidRuntime", "FATAL EXCEPTION: ${thread.name}", error)
            set("崩溃线程", thread.name)
            val name = report("应用闪退", error)
            prefs().edit().putLong(SEEN, System.currentTimeMillis()).putString(PENDING, name).commit()
            val shown = name != null && runCatching {
                app.startActivity(Intent(app, CrashActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putExtra(CrashActivity.REPORT, name))
            }.isSuccess
            if (shown) { android.os.Process.killProcess(android.os.Process.myPid()); exitProcess(10) }
            else previous?.uncaughtException(thread, error)
        }
        log("应用启动")
        Thread({ runCatching { pastExits() } }, "diag-exits").start()
        watchMainThread()
    }

    /** Native crashes, ANRs and memory kills bypass the handler above; Android remembers them. */
    private fun pastExits() {
        if (Build.VERSION.SDK_INT < 30) return
        val since = prefs().getLong(SEEN, 0L)
        val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val exits = manager.getHistoricalProcessExitReasons(null, 0, 8).filter { it.timestamp > since && it.processName == app.packageName }
        prefs().edit().putLong(SEEN, System.currentTimeMillis()).apply()
        val (kind, exit) = exits.firstNotNullOfOrNull { e ->
            when (e.reason) {
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "本地代码崩溃" to e
                ApplicationExitInfo.REASON_ANR -> "应用无响应（ANR）" to e
                ApplicationExitInfo.REASON_LOW_MEMORY -> "内存不足，被系统结束" to e
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "占用资源过多，被系统结束" to e
                else -> null
            }
        } ?: return
        // ANR traces are text; native tombstones are binary and are not copied.
        val trace = if (exit.reason == ApplicationExitInfo.REASON_ANR) runCatching {
            exit.traceInputStream?.bufferedReader()?.use { it.readText().take(20_000) }
        }.getOrNull().orEmpty() else ""
        report(kind, extra = "上次运行在 ${java.util.Date(exit.timestamp)} 结束。\n系统说明：${exit.description.orEmpty()}\n占用内存 ${exit.pss / 1024} MB\n$trace")
            ?.let { prefs().edit().putString(PENDING, it).apply() }
    }

    /** Writes down where the UI thread is stuck when it stops answering for five seconds. */
    private fun watchMainThread() {
        val main = Handler(Looper.getMainLooper())
        Thread({
            var answered = SystemClock.uptimeMillis()
            var asked = false
            var reported = false
            while (true) {
                Thread.sleep(1000)
                if (!visible) { answered = SystemClock.uptimeMillis(); continue }
                if (!asked) { asked = true; main.post { answered = SystemClock.uptimeMillis(); asked = false; reported = false } }
                val stalled = SystemClock.uptimeMillis() - answered
                if (stalled > 5000 && !reported) {
                    reported = true
                    val stack = Looper.getMainLooper().thread.stackTrace.joinToString("\n") { "    at $it" }
                    report("界面卡住超过 5 秒", extra = "主线程当时停在：\n$stack")
                }
            }
        }, "diag-watchdog").apply { isDaemon = true }.start()
    }

    /** A report from the previous run that the user has not seen yet. */
    fun pending(): String? = prefs().getString(PENDING, null)?.takeIf { journal.find(it) != null }
    fun dismissPending() { prefs().edit().remove(PENDING).apply() }

    private fun processName(): String = if (Build.VERSION.SDK_INT >= 28) Application.getProcessName() else app.packageName
    private fun prefs() = app.getSharedPreferences("diag", Context.MODE_PRIVATE)

    private const val SEEN = "seen"
    private const val PENDING = "pending"
    private const val MB = 1024L * 1024
}

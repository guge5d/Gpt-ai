package dev.webforge.studio

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import android.content.Intent
import android.content.ClipboardManager
import android.content.ClipData
import android.net.Uri
import android.content.pm.ApplicationInfo
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.PermissionRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class NetworkEntry(
    val kind: String,
    val url: String,
    val status: Int,
    val durationMs: Int,
    val headers: String,
    val preview: String,
    val failed: Boolean,
    val pageUrl: String = ""
)

class MainActivity : ComponentActivity() {
    private data class PageCapabilitiesInput(val html: String, val url: String, val policy: SitePolicy)
    private lateinit var browser: WebView
    private val consoleLines = mutableStateListOf<String>()
    private val requestLines = mutableStateListOf<String>()
    private val elementLines = mutableStateListOf<String>()
    private val sourceLines = mutableStateListOf<String>()
    private val networkEntries = mutableStateListOf<NetworkEntry>()
    private val pendingNetworkEntries = ConcurrentLinkedQueue<NetworkEntry>()
    private val networkFlushScheduled = AtomicBoolean(false)
    private val pendingRequestLines = ConcurrentLinkedQueue<String>()
    private val pendingRequestLineCount = AtomicInteger(0)
    private val pendingNetworkEntryCount = AtomicInteger(0)
    @Volatile private var captureNativeRequests = false
    private val requestFlushScheduled = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pageSnapshotQueue = java.util.ArrayDeque<() -> Unit>()
    private var pageSnapshotInProgress = false
    private val requestUrlSeen = ConcurrentHashMap.newKeySet<String>()
    private var networkSearch by mutableStateOf("")
    private var networkFilter by mutableStateOf("ALL")
    private var selectedNetworkEntry by mutableStateOf<NetworkEntry?>(null)
    private val popupWindows = mutableStateListOf<WebView>()
    private var popupUrl by mutableStateOf("")
    private var popupTitle by mutableStateOf("新窗口")
    private val selectedElementLines = mutableStateListOf<String>()
    private var sourceQuery by mutableStateOf("")
    private var latestHtmlSnapshot by mutableStateOf("")
    private var latestHtmlCharacters by mutableStateOf(0)
    private var latestHtmlTruncated by mutableStateOf(false)
    private var includeNetworkPreviews by mutableStateOf(false)
    private var selectedElementSelector by mutableStateOf("")
    private var panel by mutableStateOf("Browser")
    private var pageTitle by mutableStateOf("New tab")
    private var pageUrl by mutableStateOf("https://example.com")
    private val archiveLines = mutableStateListOf<String>()
    private var lastArchiveFile: File? = null
    private var archiveStatus by mutableStateOf("尚无归档")
    private var archiveProgress by mutableStateOf("")
    private var archiveTaskControl: ArchiveTaskControl? = null
    private var archiveTaskRunning by mutableStateOf(false)
    private var archiveTaskPaused by mutableStateOf(false)
    private lateinit var taskStore: ArchiveTaskStore
    private var activeTaskId: String? = null
    private var queuedTaskId: String? = null
    private val taskLines = mutableStateListOf<String>()
    private var offlinePreviewUrl by mutableStateOf<String?>(null)
    private var previewWebView: WebView? = null
    private lateinit var exportArchiveLauncher: ActivityResultLauncher<String>
    private lateinit var exportHtmlLauncher: ActivityResultLauncher<String>
    private lateinit var exportMhtmlLauncher: ActivityResultLauncher<String>
    private lateinit var exportSingleFileLauncher: ActivityResultLauncher<String>
    private var pendingMhtmlFile: File? = null
    private var pendingHtmlSnapshot: String? = null
    private var pendingSingleFileHtml: String? = null
    private var pendingPageJson: String? = null
    private lateinit var exportPageJsonLauncher: ActivityResultLauncher<String>
    private lateinit var sitePolicyStore: SitePolicyStore
    private lateinit var mcpServer: LocalMcpServer
    private val webViewOrigins = ConcurrentHashMap<WebView, String>()
    private var sitePolicy by mutableStateOf(SitePolicy())
    private var currentSiteOrigin by mutableStateOf("")
    private var mcpServerStatus by mutableStateOf("已停止")
    private var mcpServerRunning by mutableStateOf(false)
    private var aiToolInput by mutableStateOf("")
    private var aiToolOutput by mutableStateOf("")
    private var aiToolError by mutableStateOf("")
    private var aiToolRequests by mutableStateOf<List<AiToolRequest>>(emptyList())
    private var aiBatchRunning by mutableStateOf(false)
    private var aiBatchProgress by mutableStateOf("")
    @Volatile private var activityTearingDown = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        exportArchiveLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { destination ->
            val source = lastArchiveFile
            if (destination == null || source == null || !source.isFile) return@registerForActivityResult
            runCatching {
                contentResolver.openOutputStream(destination)?.use { output -> source.inputStream().use { it.copyTo(output) } }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "归档已导出", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        exportHtmlLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { destination ->
            val html = pendingHtmlSnapshot
            pendingHtmlSnapshot = null
            if (destination == null) return@registerForActivityResult
            runCatching {
                if (html.isNullOrBlank()) throw IOException("当前页面尚无可导出的 HTML 快照")
                contentResolver.openOutputStream(destination)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(html) }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "HTML 快照已导出（外部资源仍可能需要联网）", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "HTML 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        exportPageJsonLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { destination ->
            val json = pendingPageJson
            pendingPageJson = null
            if (destination == null) return@registerForActivityResult
            Thread {
                val result = runCatching {
                    if (json.isNullOrBlank()) throw IOException("页面 JSON 尚未生成")
                    contentResolver.openOutputStream(destination)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(json) }
                        ?: throw IOException("无法打开目标文件")
                }
                runOnUiThread {
                    result.onSuccess { android.widget.Toast.makeText(this, "页面 JSON 已导出", android.widget.Toast.LENGTH_LONG).show() }
                        .onFailure { android.widget.Toast.makeText(this, "JSON 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show() }
                }
            }.start()
        }
        exportSingleFileLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { destination ->
            val html = pendingSingleFileHtml
            pendingSingleFileHtml = null
            if (destination == null) return@registerForActivityResult
            runCatching {
                if (html.isNullOrBlank()) throw IOException("单文件 HTML 尚未生成")
                contentResolver.openOutputStream(destination)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(html) }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "单文件 HTML 已导出；请查看诊断提示确认资源完整性", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "单文件 HTML 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        exportMhtmlLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/x-mimearchive")) { destination ->
            val source = pendingMhtmlFile
            pendingMhtmlFile = null
            if (destination == null || source == null || !source.isFile) {
                source?.delete()
                return@registerForActivityResult
            }
            runCatching {
                contentResolver.openOutputStream(destination)?.use { output -> source.inputStream().use { it.copyTo(output) } }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "MHTML 归档已导出", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "MHTML 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
            source.delete()
        }
        taskStore = ArchiveTaskStore(this)
        sitePolicyStore = SitePolicyStore(this)
        mcpServer = LocalMcpServer(McpSnapshotProvider { name, args -> readMcpToolOnMain(name, args) })
        val interrupted = taskStore.recoverInterrupted()
        refreshTaskLines()
        if (interrupted > 0) archiveProgress = "$interrupted 个未完成任务已标记为中断，可从任务记录重试"
        val savedArchives = ArchiveLibrary(this).list()
        lastArchiveFile = savedArchives.firstOrNull()?.let { File(it.filePath) }
        if (lastArchiveFile?.isFile == true) archiveStatus = "最近归档：${lastArchiveFile!!.name} · ${lastArchiveFile!!.length() / 1024} KB"
        archiveLines.clear()
        archiveLines.addAll(savedArchives.take(20).map { "${it.fileName} · ${it.fileBytes / 1024} KB · ${it.pageUrl}" })
        WebView.setWebContentsDebuggingEnabled((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0)
        browser = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.safeBrowsingEnabled = true
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            package dev.webforge.studio

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import android.content.Intent
import android.content.ClipboardManager
import android.content.ClipData
import android.net.Uri
import android.content.pm.ApplicationInfo
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.PermissionRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class NetworkEntry(
    val kind: String,
    val url: String,
    val status: Int,
    val durationMs: Int,
    val headers: String,
    val preview: String,
    val failed: Boolean,
    val pageUrl: String = ""
)

class MainActivity : ComponentActivity() {
    private data class PageCapabilitiesInput(val html: String, val url: String, val policy: SitePolicy)
    private lateinit var browser: WebView
    private val consoleLines = mutableStateListOf<String>()
    private val requestLines = mutableStateListOf<String>()
    private val elementLines = mutableStateListOf<String>()
    private val sourceLines = mutableStateListOf<String>()
    private val networkEntries = mutableStateListOf<NetworkEntry>()
    private val pendingNetworkEntries = ConcurrentLinkedQueue<NetworkEntry>()
    private val networkFlushScheduled = AtomicBoolean(false)
    private val pendingRequestLines = ConcurrentLinkedQueue<String>()
    private val pendingRequestLineCount = AtomicInteger(0)
    private val pendingNetworkEntryCount = AtomicInteger(0)
    @Volatile private var captureNativeRequests = false
    private val requestFlushScheduled = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val requestUrlSeen = ConcurrentHashMap.newKeySet<String>()
    private var networkSearch by mutableStateOf("")
    private var networkFilter by mutableStateOf("ALL")
    private var selectedNetworkEntry by mutableStateOf<NetworkEntry?>(null)
    private val popupWindows = mutableStateListOf<WebView>()
    private var popupUrl by mutableStateOf("")
    private var popupTitle by mutableStateOf("新窗口")
    private val selectedElementLines = mutableStateListOf<String>()
    private var sourceQuery by mutableStateOf("")
    private var latestHtmlSnapshot by mutableStateOf("")
    private var latestHtmlCharacters by mutableStateOf(0)
    private var latestHtmlTruncated by mutableStateOf(false)
    private var includeNetworkPreviews by mutableStateOf(false)
    private var selectedElementSelector by mutableStateOf("")
    private var panel by mutableStateOf("Browser")
    private var pageTitle by mutableStateOf("New tab")
    private var pageUrl by mutableStateOf("https://example.com")
    private val archiveLines = mutableStateListOf<String>()
    private var lastArchiveFile: File? = null
    private var archiveStatus by mutableStateOf("尚无归档")
    private var archiveProgress by mutableStateOf("")
    private var archiveTaskControl: ArchiveTaskControl? = null
    private var archiveTaskRunning by mutableStateOf(false)
    private var archiveTaskPaused by mutableStateOf(false)
    private lateinit var taskStore: ArchiveTaskStore
    private var activeTaskId: String? = null
    private var queuedTaskId: String? = null
    private val taskLines = mutableStateListOf<String>()
    private var offlinePreviewUrl by mutableStateOf<String?>(null)
    private var previewWebView: WebView? = null
    private lateinit var exportArchiveLauncher: ActivityResultLauncher<String>
    private lateinit var exportHtmlLauncher: ActivityResultLauncher<String>
    private lateinit var exportMhtmlLauncher: ActivityResultLauncher<String>
    private lateinit var exportSingleFileLauncher: ActivityResultLauncher<String>
    private var pendingMhtmlFile: File? = null
    private var pendingHtmlSnapshot: String? = null
    private var pendingSingleFileHtml: String? = null
    private var pendingPageJson: String? = null
    private lateinit var exportPageJsonLauncher: ActivityResultLauncher<String>
    private lateinit var sitePolicyStore: SitePolicyStore
    private lateinit var mcpServer: LocalMcpServer
    private val webViewOrigins = ConcurrentHashMap<WebView, String>()
    private var sitePolicy by mutableStateOf(SitePolicy())
    private var currentSiteOrigin by mutableStateOf("")
    private var mcpServerStatus by mutableStateOf("已停止")
    private var mcpServerRunning by mutableStateOf(false)
    private var aiToolInput by mutableStateOf("")
    private var aiToolOutput by mutableStateOf("")
    private var aiToolError by mutableStateOf("")
    private var aiToolRequests by mutableStateOf<List<AiToolRequest>>(emptyList())
    private var aiBatchRunning by mutableStateOf(false)
    private var aiBatchProgress by mutableStateOf("")
    @Volatile private var activityTearingDown = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        exportArchiveLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { destination ->
            val source = lastArchiveFile
            if (destination == null || source == null || !source.isFile) return@registerForActivityResult
            runCatching {
                contentResolver.openOutputStream(destination)?.use { output -> source.inputStream().use { it.copyTo(output) } }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "归档已导出", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        exportHtmlLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { destination ->
            val html = pendingHtmlSnapshot
            pendingHtmlSnapshot = null
            if (destination == null) return@registerForActivityResult
            runCatching {
                if (html.isNullOrBlank()) throw IOException("当前页面尚无可导出的 HTML 快照")
                contentResolver.openOutputStream(destination)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(html) }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "HTML 快照已导出（外部资源仍可能需要联网）", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "HTML 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        exportPageJsonLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { destination ->
            val json = pendingPageJson
            pendingPageJson = null
            if (destination == null) return@registerForActivityResult
            Thread {
                val result = runCatching {
                    if (json.isNullOrBlank()) throw IOException("页面 JSON 尚未生成")
                    contentResolver.openOutputStream(destination)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(json) }
                        ?: throw IOException("无法打开目标文件")
                }
                runOnUiThread {
                    result.onSuccess { android.widget.Toast.makeText(this, "页面 JSON 已导出", android.widget.Toast.LENGTH_LONG).show() }
                        .onFailure { android.widget.Toast.makeText(this, "JSON 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show() }
                }
            }.start()
        }
        exportSingleFileLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { destination ->
            val html = pendingSingleFileHtml
            pendingSingleFileHtml = null
            if (destination == null) return@registerForActivityResult
            runCatching {
                if (html.isNullOrBlank()) throw IOException("单文件 HTML 尚未生成")
                contentResolver.openOutputStream(destination)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(html) }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "单文件 HTML 已导出；请查看诊断提示确认资源完整性", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "单文件 HTML 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        exportMhtmlLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/x-mimearchive")) { destination ->
            val source = pendingMhtmlFile
            pendingMhtmlFile = null
            if (destination == null || source == null || !source.isFile) {
                source?.delete()
                return@registerForActivityResult
            }
            runCatching {
                contentResolver.openOutputStream(destination)?.use { output -> source.inputStream().use { it.copyTo(output) } }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "MHTML 归档已导出", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "MHTML 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
            source.delete()
        }
        taskStore = ArchiveTaskStore(this)
        sitePolicyStore = SitePolicyStore(this)
        mcpServer = LocalMcpServer(McpSnapshotProvider { name, args -> readMcpToolOnMain(name, args) })
        val interrupted = taskStore.recoverInterrupted()
        refreshTaskLines()
        if (interrupted > 0) archiveProgress = "$interrupted 个未完成任务已标记为中断，可从任务记录重试"
        val savedArchives = ArchiveLibrary(this).list()
        lastArchiveFile = savedArchives.firstOrNull()?.let { File(it.filePath) }
        if (lastArchiveFile?.isFile == true) archiveStatus = "最近归档：${lastArchiveFile!!.name} · ${lastArchiveFile!!.length() / 1024} KB"
        archiveLines.clear()
        archiveLines.addAll(savedArchives.take(20).map { "${it.fileName} · ${it.fileBytes / 1024} KB · ${it.pageUrl}" })
        WebView.setWebContentsDebuggingEnabled((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0)
        browser = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.safeBrowsingEnabled = true
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            package dev.webforge.studio

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import android.content.Intent
import android.content.ClipboardManager
import android.content.ClipData
import android.net.Uri
import android.content.pm.ApplicationInfo
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.PermissionRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class NetworkEntry(
    val kind: String,
    val url: String,
    val status: Int,
    val durationMs: Int,
    val headers: String,
    val preview: String,
    val failed: Boolean,
    val pageUrl: String = ""
)

class MainActivity : ComponentActivity() {
    private data class PageCapabilitiesInput(val html: String, val url: String, val policy: SitePolicy)
    private lateinit var browser: WebView
    private val consoleLines = mutableStateListOf<String>()
    private val requestLines = mutableStateListOf<String>()
    private val elementLines = mutableStateListOf<String>()
    private val sourceLines = mutableStateListOf<String>()
    private val networkEntries = mutableStateListOf<NetworkEntry>()
    private val pendingNetworkEntries = ConcurrentLinkedQueue<NetworkEntry>()
    private val networkFlushScheduled = AtomicBoolean(false)
    private val pendingRequestLines = ConcurrentLinkedQueue<String>()
    private val pendingRequestLineCount = AtomicInteger(0)
    private val pendingNetworkEntryCount = AtomicInteger(0)
    @Volatile private var captureNativeRequests = false
    private val requestFlushScheduled = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val requestUrlSeen = ConcurrentHashMap.newKeySet<String>()
    private var networkSearch by mutableStateOf("")
    private var networkFilter by mutableStateOf("ALL")
    private var selectedNetworkEntry by mutableStateOf<NetworkEntry?>(null)
    private val popupWindows = mutableStateListOf<WebView>()
    private var popupUrl by mutableStateOf("")
    private var popupTitle by mutableStateOf("新窗口")
    private val selectedElementLines = mutableStateListOf<String>()
    private var sourceQuery by mutableStateOf("")
    private var latestHtmlSnapshot by mutableStateOf("")
    private var latestHtmlCharacters by mutableStateOf(0)
    private var latestHtmlTruncated by mutableStateOf(false)
    private var includeNetworkPreviews by mutableStateOf(false)
    private var selectedElementSelector by mutableStateOf("")
    private var panel by mutableStateOf("Browser")
    private var pageTitle by mutableStateOf("New tab")
    private var pageUrl by mutableStateOf("https://example.com")
    private val archiveLines = mutableStateListOf<String>()
    private var lastArchiveFile: File? = null
    private var archiveStatus by mutableStateOf("尚无归档")
    private var archiveProgress by mutableStateOf("")
    private var archiveTaskControl: ArchiveTaskControl? = null
    private var archiveTaskRunning by mutableStateOf(false)
    private var archiveTaskPaused by mutableStateOf(false)
    private lateinit var taskStore: ArchiveTaskStore
    private var activeTaskId: String? = null
    private var queuedTaskId: String? = null
    private val taskLines = mutableStateListOf<String>()
    private var offlinePreviewUrl by mutableStateOf<String?>(null)
    private var previewWebView: WebView? = null
    private lateinit var exportArchiveLauncher: ActivityResultLauncher<String>
    private lateinit var exportHtmlLauncher: ActivityResultLauncher<String>
    private lateinit var exportMhtmlLauncher: ActivityResultLauncher<String>
    private lateinit var exportSingleFileLauncher: ActivityResultLauncher<String>
    private var pendingMhtmlFile: File? = null
    private var pendingHtmlSnapshot: String? = null
    private var pendingSingleFileHtml: String? = null
    private var pendingPageJson: String? = null
    private lateinit var exportPageJsonLauncher: ActivityResultLauncher<String>
    private lateinit var sitePolicyStore: SitePolicyStore
    private lateinit var mcpServer: LocalMcpServer
    private val webViewOrigins = ConcurrentHashMap<WebView, String>()
    private var sitePolicy by mutableStateOf(SitePolicy())
    private var currentSiteOrigin by mutableStateOf("")
    private var mcpServerStatus by mutableStateOf("已停止")
    private var mcpServerRunning by mutableStateOf(false)
    private var aiToolInput by mutableStateOf("")
    private var aiToolOutput by mutableStateOf("")
    private var aiToolError by mutableStateOf("")
    private var aiToolRequests by mutableStateOf<List<AiToolRequest>>(emptyList())
    private var aiBatchRunning by mutableStateOf(false)
    private var aiBatchProgress by mutableStateOf("")
    @Volatile private var activityTearingDown = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        exportArchiveLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { destination ->
            val source = lastArchiveFile
            if (destination == null || source == null || !source.isFile) return@registerForActivityResult
            runCatching {
                contentResolver.openOutputStream(destination)?.use { output -> source.inputStream().use { it.copyTo(output) } }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "归档已导出", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        exportHtmlLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { destination ->
            val html = pendingHtmlSnapshot
            pendingHtmlSnapshot = null
            if (destination == null) return@registerForActivityResult
            runCatching {
                if (html.isNullOrBlank()) throw IOException("当前页面尚无可导出的 HTML 快照")
                contentResolver.openOutputStream(destination)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(html) }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "HTML 快照已导出（外部资源仍可能需要联网）", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "HTML 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        exportPageJsonLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { destination ->
            val json = pendingPageJson
            pendingPageJson = null
            if (destination == null) return@registerForActivityResult
            Thread {
                val result = runCatching {
                    if (json.isNullOrBlank()) throw IOException("页面 JSON 尚未生成")
                    contentResolver.openOutputStream(destination)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(json) }
                        ?: throw IOException("无法打开目标文件")
                }
                runOnUiThread {
                    result.onSuccess { android.widget.Toast.makeText(this, "页面 JSON 已导出", android.widget.Toast.LENGTH_LONG).show() }
                        .onFailure { android.widget.Toast.makeText(this, "JSON 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show() }
                }
            }.start()
        }
        exportSingleFileLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { destination ->
            val html = pendingSingleFileHtml
            pendingSingleFileHtml = null
            if (destination == null) return@registerForActivityResult
            runCatching {
                if (html.isNullOrBlank()) throw IOException("单文件 HTML 尚未生成")
                contentResolver.openOutputStream(destination)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(html) }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "单文件 HTML 已导出；请查看诊断提示确认资源完整性", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "单文件 HTML 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        exportMhtmlLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/x-mimearchive")) { destination ->
            val source = pendingMhtmlFile
            pendingMhtmlFile = null
            if (destination == null || source == null || !source.isFile) {
                source?.delete()
                return@registerForActivityResult
            }
            runCatching {
                contentResolver.openOutputStream(destination)?.use { output -> source.inputStream().use { it.copyTo(output) } }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "MHTML 归档已导出", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "MHTML 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
            source.delete()
        }
        taskStore = ArchiveTaskStore(this)
        sitePolicyStore = SitePolicyStore(this)
        mcpServer = LocalMcpServer(McpSnapshotProvider { name, args -> readMcpToolOnMain(name, args) })
        val interrupted = taskStore.recoverInterrupted()
        refreshTaskLines()
        if (interrupted > 0) archiveProgress = "$interrupted 个未完成任务已标记为中断，可从任务记录重试"
        val savedArchives = ArchiveLibrary(this).list()
        lastArchiveFile = savedArchives.firstOrNull()?.let { File(it.filePath) }
        if (lastArchiveFile?.isFile == true) archiveStatus = "最近归档：${lastArchiveFile!!.name} · ${lastArchiveFile!!.length() / 1024} KB"
        archiveLines.clear()
        archiveLines.addAll(savedArchives.take(20).map { "${it.fileName} · ${it.fileBytes / 1024} KB · ${it.pageUrl}" })
        WebView.setWebContentsDebuggingEnabled((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0)
        browser = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.safeBrowsingEnabled = true
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            package dev.webforge.studio

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import android.content.Intent
import android.content.ClipboardManager
import android.content.ClipData
import android.net.Uri
import android.content.pm.ApplicationInfo
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.PermissionRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class NetworkEntry(
    val kind: String,
    val url: String,
    val status: Int,
    val durationMs: Int,
    val headers: String,
    val preview: String,
    val failed: Boolean,
    val pageUrl: String = ""
)

class MainActivity : ComponentActivity() {
    private data class PageCapabilitiesInput(val html: String, val url: String, val policy: SitePolicy)
    private lateinit var browser: WebView
    private val consoleLines = mutableStateListOf<String>()
    private val requestLines = mutableStateListOf<String>()
    private val elementLines = mutableStateListOf<String>()
    private val sourceLines = mutableStateListOf<String>()
    private val networkEntries = mutableStateListOf<NetworkEntry>()
    private val pendingNetworkEntries = ConcurrentLinkedQueue<NetworkEntry>()
    private val networkFlushScheduled = AtomicBoolean(false)
    private val pendingRequestLines = ConcurrentLinkedQueue<String>()
    private val pendingRequestLineCount = AtomicInteger(0)
    private val pendingNetworkEntryCount = AtomicInteger(0)
    @Volatile private var captureNativeRequests = false
    private val requestFlushScheduled = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val requestUrlSeen = ConcurrentHashMap.newKeySet<String>()
    private var networkSearch by mutableStateOf("")
    private var networkFilter by mutableStateOf("ALL")
    private var selectedNetworkEntry by mutableStateOf<NetworkEntry?>(null)
    private val popupWindows = mutableStateListOf<WebView>()
    private var popupUrl by mutableStateOf("")
    private var popupTitle by mutableStateOf("新窗口")
    private val selectedElementLines = mutableStateListOf<String>()
    private var sourceQuery by mutableStateOf("")
    private var latestHtmlSnapshot by mutableStateOf("")
    private var latestHtmlCharacters by mutableStateOf(0)
    private var latestHtmlTruncated by mutableStateOf(false)
    private var includeNetworkPreviews by mutableStateOf(false)
    private var selectedElementSelector by mutableStateOf("")
    private var panel by mutableStateOf("Browser")
    private var pageTitle by mutableStateOf("New tab")
    private var pageUrl by mutableStateOf("https://example.com")
    private val archiveLines = mutableStateListOf<String>()
    private var lastArchiveFile: File? = null
    private var archiveStatus by mutableStateOf("尚无归档")
    private var archiveProgress by mutableStateOf("")
    private var archiveTaskControl: ArchiveTaskControl? = null
    private var archiveTaskRunning by mutableStateOf(false)
    private var archiveTaskPaused by mutableStateOf(false)
    private lateinit var taskStore: ArchiveTaskStore
    private var activeTaskId: String? = null
    private var queuedTaskId: String? = null
    private val taskLines = mutableStateListOf<String>()
    private var offlinePreviewUrl by mutableStateOf<String?>(null)
    private var previewWebView: WebView? = null
    private lateinit var exportArchiveLauncher: ActivityResultLauncher<String>
    private lateinit var exportHtmlLauncher: ActivityResultLauncher<String>
    private lateinit var exportMhtmlLauncher: ActivityResultLauncher<String>
    private lateinit var exportSingleFileLauncher: ActivityResultLauncher<String>
    private var pendingMhtmlFile: File? = null
    private var pendingHtmlSnapshot: String? = null
    private var pendingSingleFileHtml: String? = null
    private var pendingPageJson: String? = null
    private lateinit var exportPageJsonLauncher: ActivityResultLauncher<String>
    private lateinit var sitePolicyStore: SitePolicyStore
    private lateinit var mcpServer: LocalMcpServer
    private val webViewOrigins = ConcurrentHashMap<WebView, String>()
    private var sitePolicy by mutableStateOf(SitePolicy())
    private var currentSiteOrigin by mutableStateOf("")
    private var mcpServerStatus by mutableStateOf("已停止")
    private var mcpServerRunning by mutableStateOf(false)
    private var aiToolInput by mutableStateOf("")
    private var aiToolOutput by mutableStateOf("")
    private var aiToolError by mutableStateOf("")
    private var aiToolRequests by mutableStateOf<List<AiToolRequest>>(emptyList())
    private var aiBatchRunning by mutableStateOf(false)
    private var aiBatchProgress by mutableStateOf("")
    @Volatile private var activityTearingDown = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        exportArchiveLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { destination ->
            val source = lastArchiveFile
            if (destination == null || source == null || !source.isFile) return@registerForActivityResult
            runCatching {
                contentResolver.openOutputStream(destination)?.use { output -> source.inputStream().use { it.copyTo(output) } }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "归档已导出", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        exportHtmlLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { destination ->
            val html = pendingHtmlSnapshot
            pendingHtmlSnapshot = null
            if (destination == null) return@registerForActivityResult
            runCatching {
                if (html.isNullOrBlank()) throw IOException("当前页面尚无可导出的 HTML 快照")
                contentResolver.openOutputStream(destination)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(html) }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "HTML 快照已导出（外部资源仍可能需要联网）", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "HTML 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        exportPageJsonLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { destination ->
            val json = pendingPageJson
            pendingPageJson = null
            if (destination == null) return@registerForActivityResult
            Thread {
                val result = runCatching {
                    if (json.isNullOrBlank()) throw IOException("页面 JSON 尚未生成")
                    contentResolver.openOutputStream(destination)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(json) }
                        ?: throw IOException("无法打开目标文件")
                }
                runOnUiThread {
                    result.onSuccess { android.widget.Toast.makeText(this, "页面 JSON 已导出", android.widget.Toast.LENGTH_LONG).show() }
                        .onFailure { android.widget.Toast.makeText(this, "JSON 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show() }
                }
            }.start()
        }
        exportSingleFileLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { destination ->
            val html = pendingSingleFileHtml
            pendingSingleFileHtml = null
            if (destination == null) return@registerForActivityResult
            runCatching {
                if (html.isNullOrBlank()) throw IOException("单文件 HTML 尚未生成")
                contentResolver.openOutputStream(destination)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(html) }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "单文件 HTML 已导出；请查看诊断提示确认资源完整性", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "单文件 HTML 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        exportMhtmlLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/x-mimearchive")) { destination ->
            val source = pendingMhtmlFile
            pendingMhtmlFile = null
            if (destination == null || source == null || !source.isFile) {
                source?.delete()
                return@registerForActivityResult
            }
            runCatching {
                contentResolver.openOutputStream(destination)?.use { output -> source.inputStream().use { it.copyTo(output) } }
                    ?: throw IOException("无法打开目标文件")
            }.onSuccess {
                android.widget.Toast.makeText(this, "MHTML 归档已导出", android.widget.Toast.LENGTH_LONG).show()
            }.onFailure {
                android.widget.Toast.makeText(this, "MHTML 导出失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
            }
            source.delete()
        }
        taskStore = ArchiveTaskStore(this)
        sitePolicyStore = SitePolicyStore(this)
        mcpServer = LocalMcpServer(McpSnapshotProvider { name, args -> readMcpToolOnMain(name, args) })
        val interrupted = taskStore.recoverInterrupted()
        refreshTaskLines()
        if (interrupted > 0) archiveProgress = "$interrupted 个未完成任务已标记为中断，可从任务记录重试"
        val savedArchives = ArchiveLibrary(this).list()
        lastArchiveFile = savedArchives.firstOrNull()?.let { File(it.filePath) }
        if (lastArchiveFile?.isFile == true) archiveStatus = "最近归档：${lastArchiveFile!!.name} · ${lastArchiveFile!!.length() / 1024} KB"
        archiveLines.clear()
        archiveLines.addAll(savedArchives.take(20).map { "${it.fileName} · ${it.fileBytes / 1024} KB · ${it.pageUrl}" })
        WebView.setWebContentsDebuggingEnabled((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0)
        browser = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.safeBrowsingEnabled = true
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            
            addJavascriptInterface(ConsoleBridge(
                logSink = { line -> runOnUiThread { appendBounded(consoleLines, line, 500) } },
                networkSink = { entry -> enqueueNetworkEntry(entry) },
                elementSink = { selector, summary -> runOnUiThread {
                    selectedElementSelector = selector
                    selectedElementLines.clear()
                    selectedElementLines.addAll(summary.lines().take(12))
                } }
            ), "WebForgeBridge")
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                    appendBounded(consoleLines, "${message.messageLevel()}: ${message.message()} (${message.sourceId()}:${message.lineNumber()})", 500)
                    return true
                }
                override fun onReceivedTitle(view: WebView?, title: String?) { if (view === browser) pageTitle = title ?: "Untitled" }
                override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean =
                    createPopupWindow(isUserGesture, resultMsg, view)
                override fun onPermissionRequest(request: PermissionRequest?) { request?.deny() }
                override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: android.webkit.GeolocationPermissions.Callback?) { callback?.invoke(origin, false, false) }
                override fun onCloseWindow(window: WebView?) {
                    window?.let(::closePopupWindow)
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return false
                    val handledExternally = handleExternalNavigation(uri, view)
                    if (!handledExternally && request.isForMainFrame) applySitePolicy(view, uri.toString())
                    return handledExternally
                }
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    if (routeGoogleOAuthFromPageStart(view, url)) return
                    if (view === activeWebView()) { latestHtmlSnapshot = ""; latestHtmlCharacters = 0; latestHtmlTruncated = false; sourceLines.clear(); elementLines.clear(); selectedElementLines.clear(); selectedElementSelector = "" }
                    applySitePolicy(view, url)
                    if (view === browser) pageUrl = url ?: pageUrl
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (view === browser) pageUrl = url ?: pageUrl
                    if (view != null) applyCssPolicy(view, sitePolicyStore.get(url ?: view.url).cssEnabled)
                    if ((panel == "Network" || panel == "Elements") && view?.settings?.javaScriptEnabled == true) installPageInstrumentation(view)
                    if (view === activeWebView() && (panel == "Site" || panel == "Sources" || panel == "Elements" || panel == "AI Tools")) refreshPageDiagnostics(view)
                    if (queuedTaskId != null && view === browser) {
                        val queuedId = queuedTaskId
                        val queuedTask = queuedId?.let { id -> taskStore.list().firstOrNull { it.id == id } }
                        if (queuedTask == null) {
                            queuedTaskId = null
                        } else if (url == queuedTask.pageUrl) {
                            queuedTaskId = null
                            view?.postDelayed({
                                if (!archiveTaskRunning && browser.url == queuedTask.pageUrl) startArchive(queuedTask.id, browser)
                                else if (!archiveTaskRunning) archiveProgress = "队列任务页面已变化，任务保留待运行：${queuedTask.pageUrl}"
                            }, 500)
                        }
                    }
                }
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    if (view != null && request != null && shouldBlockSiteResource(view, request)) return blockedResourceResponse()
                    if (captureNativeRequests) request?.let {
                        val safeHeaders = it.requestHeaders.keys.filterNot { key -> key.equals("cookie", true) || key.equals("authorization", true) }
                            .take(12).joinToString(",")
                        val pageOrigin = view?.let { webViewOrigins[it] }.orEmpty()
                        val line = "[origin=$pageOrigin] ${it.method} ${it.url} ${if (it.isForMainFrame) "[document]" else "[resource]"} headers=$safeHeaders"
                        enqueueRequestLine(line)
                    }
                    return null // Observe only; let WebView perform the actual request.
                }
                override fun onLoadResource(view: WebView?, url: String?) {
                    val dedupeKey = "${view?.let { System.identityHashCode(it) } ?: 0}|$url"
                    if (captureNativeRequests && url != null && requestUrlSeen.add(dedupeKey)) {
                        if (requestUrlSeen.size > 1000) requestUrlSeen.remove(requestUrlSeen.first())
                        enqueueRequestLine("[origin=${view?.let { webViewOrigins[it] }.orEmpty()}] LOAD $url")
                    }
                }
            }
        }
        setContent { WebForgeApp() }
        applySitePolicy(browser, pageUrl)
        browser.loadUrl(pageUrl)
    }

    inner class ConsoleBridge(
        private val logSink: (String) -> Unit,
        private val networkSink: (NetworkEntry) -> Unit,
        private val elementSink: (String, String) -> Unit
    ) {
        @JavascriptInterface fun log(value: String) = logSink(value.take(4000))
        @JavascriptInterface fun network(value: String) {
            runCatching {
                val obj = JSONObject(value)
                val kind = obj.optString("kind", "UNKNOWN").take(32)
                val status = obj.optInt("status")
                networkSink(NetworkEntry(
                    kind = kind,
                    url = obj.optString("url").take(500),
                    status = status,
                    durationMs = obj.optInt("duration").coerceAtLeast(0),
                    headers = obj.optString("headers").take(500),
                    preview = obj.optString("preview").take(900),
                    failed = status >= 400 || (status == 0 && (kind.startsWith("FETCH") || kind.startsWith("XHR"))),
                    pageUrl = obj.optString("page").take(500)
                ))
            }
        }
        @JavascriptInterface fun resource(value: String) {
            runCatching {
                val obj = JSONObject(value)
                val url = obj.optString("url").take(500)
                val source = obj.optString("source", "runtime").take(40)
                if (url.startsWith("https://", true) || url.startsWith("http://", true)) {
                    networkSink(NetworkEntry("DISCOVERED", url, -1, 0, "", source, false, obj.optString("page").take(500)))
                }
            }
        }
        @JavascriptInterface fun element(selector: String, summary: String) = elementSink(selector.take(600), summary.take(4000))
    }

    private fun applySitePolicy(view: WebView?, rawUrl: String?) {
        if (view == null) return
        val origin = SiteOrigin.fromUrl(rawUrl)
        if (origin == null) {
            val scheme = runCatching { Uri.parse(rawUrl.orEmpty()).scheme?.lowercase(java.util.Locale.ROOT) }.getOrNull()
            if (scheme == "data" || scheme == "file" || scheme == "content") {
                webViewOrigins.remove(view)
                if (view === activeWebView()) {
                    currentSiteOrigin = ""
                    sitePolicy = SitePolicy()
                }
            }
            return
        }
        val policy = sitePolicyStore.get(rawUrl)
        webViewOrigins[view] = origin
        view.settings.javaScriptEnabled = policy.javaScriptEnabled
        view.settings.domStorageEnabled = policy.domStorageEnabled
        view.settings.loadsImagesAutomatically = policy.imagesEnabled
        view.settings.mediaPlaybackRequiresUserGesture = policy.mediaPlaybackRequiresUserGesture
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(view, policy.thirdPartyCookiesEnabled)
        view.settings.javaScriptCanOpenWindowsAutomatically = policy.popupsEnabled
        view.settings.setSupportMultipleWindows(policy.popupsEnabled)
        if (view === activeWebView() || (view === browser && popupWindows.isEmpty())) {
            currentSiteOrigin = origin
            sitePolicy = policy
        }
    }

    private fun applyCssPolicy(view: WebView, enabled: Boolean) {
        val flag = if (enabled) "true" else "false"
        view.evaluateJavascript("""
            (function(enable){
              try {
                const w=window;
                const sheetStates=w.__wfSheetStates||(w.__wfSheetStates=new WeakMap());
                const inlineStates=w.__wfInlineStyleStates||(w.__wfInlineStyleStates=new WeakMap());
                const selector='style,link[rel~="stylesheet"],[style]';
                const disableNode=(e)=>{
                  if(!e||e.nodeType!==1)return;
                  if(e.matches('style,link[rel~="stylesheet"]')){
                    if(!sheetStates.has(e))sheetStates.set(e,!!e.disabled);
                    e.disabled=true;
                  }
                  if(e.hasAttribute('style')){
                    if(!inlineStates.has(e))inlineStates.set(e,e.getAttribute('style'));
                    if(e.getAttribute('style')!=='')e.setAttribute('style','');
                  }
                  if(e.querySelectorAll)e.querySelectorAll(selector).forEach(disableNode);
                };
                const restoreNode=(e)=>{
                  if(!e||e.nodeType!==1)return;
                  if(sheetStates.has(e)){e.disabled=sheetStates.get(e);sheetStates.delete(e)}
                  if(inlineStates.has(e)){e.setAttribute('style',inlineStates.get(e));inlineStates.delete(e)}
                };
                if(w.__wfCssObserver){w.__wfCssObserver.disconnect();w.__wfCssObserver=null}
                if(enable){
                  w.__wfCssApplying=true;
                  document.querySelectorAll(selector).forEach(restoreNode);
                  Array.from(document.styleSheets||[]).forEach(sheet=>{
                    try{if(sheetStates.has(sheet)){sheet.disabled=sheetStates.get(sheet);sheetStates.delete(sheet)}}catch(_){}
                  });
                  w.__wfCssApplying=false;
                }else{
                  document.querySelectorAll(selector).forEach(disableNode);
                  Array.from(document.styleSheets||[]).forEach(sheet=>{
                    try{if(!sheetStates.has(sheet))sheetStates.set(sheet,!!sheet.disabled);sheet.disabled=true}catch(_){}
                  });
                  if(document.documentElement){
                    w.__wfCssObserver=new MutationObserver(records=>records.forEach(r=>{
                      if(r.type==='attributes'){if(!w.__wfCssApplying)disableNode(r.target)}
                      else Array.from(r.addedNodes||[]).forEach(disableNode)
                    }));
                    w.__wfCssObserver.observe(document.documentElement,{childList:true,subtree:true,attributes:true,attributeFilter:['style']});
                  }
                }
              }catch(e){try{window.__wfCssApplying=false}catch(_){}}
            })($flag);
        """.trimIndent(), null)
    }

    private fun shouldBlockSiteResource(view: WebView, request: WebResourceRequest): Boolean {
        if (request.isForMainFrame) return false
        val scheme = request.url.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val topOrigin = webViewOrigins[view] ?: return false
        val policy = sitePolicyStore.get(topOrigin)
        val targetOrigin = SiteOrigin.fromUrl(request.url.toString()) ?: return false
        if (targetOrigin != topOrigin && !policy.thirdPartyResourcesEnabled) return true
        val accept = request.requestHeaders.entries.firstOrNull { it.key.equals("Accept", true) }?.value.orEmpty().lowercase()
        val path = request.url.path.orEmpty().lowercase()
        if (!policy.cssEnabled && (accept.contains("text/css") || path.endsWith(".css"))) return true
        if (!policy.imagesEnabled && (accept.contains("image/") || path.endsWith(".png") || path.endsWith(".jpg") ||
                path.endsWith(".jpeg") || path.endsWith(".gif") || path.endsWith(".webp") || path.endsWith(".svg") ||
                path.endsWith(".avif") || path.endsWith(".ico"))) return true
        return false
    }

    private fun blockedResourceResponse() = WebResourceResponse(
        "text/plain", "UTF-8", 403, "Blocked by WebForge site policy",
        mapOf("Cache-Control" to "no-store"),
        java.io.ByteArrayInputStream(ByteArray(0))
    )

    private fun updateCurrentSitePolicy(updated: SitePolicy) {
        val target = activeWebView() ?: return
        val url = target.url ?: pageUrl
        val origin = SiteOrigin.fromUrl(url) ?: return
        val previous = sitePolicyStore.get(url)
        if (!sitePolicyStore.put(url, updated)) {
            android.widget.Toast.makeText(this, "站点策略保存失败", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        sitePolicy = updated
        currentSiteOrigin = origin
        if (previous.javaScriptEnabled && !updated.javaScriptEnabled) {
            latestHtmlSnapshot = ""
            latestHtmlCharacters = 0
            latestHtmlTruncated = false
            sourceLines.clear()
            elementLines.clear()
            selectedElementLines.clear()
            selectedElementSelector = ""
        }
        applySitePolicy(target, url)
        applyCssPolicy(target, updated.cssEnabled)
        if (previous.javaScriptEnabled != updated.javaScriptEnabled) {
            android.widget.Toast.makeText(this, "JavaScript 设置已更新；建议重新加载页面以完整应用", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun capturePageContextInput(): PageContextInput {
        val target = activeWebView()
        val url = target?.url ?: pageUrl
        val title = target?.title ?: pageTitle
        val tasks = if (::taskStore.isInitialized) taskStore.list().takeLast(50).map { task ->
            "${task.status} | ${task.saved}/${task.processed} | ${task.pageUrl} | ${task.error.orEmpty()}"
        } else emptyList()
        val archives = runCatching { ArchiveLibrary(this).list().takeLast(50).map { "${it.fileName} | ${it.fileBytes} bytes | ${it.pageUrl}" } }.getOrDefault(emptyList())
        return PageContextInput(
            url = url,
            title = title,
            html = latestHtmlSnapshot,
            policy = sitePolicyStore.get(url),
            network = networkEntries.toList(),
            console = consoleLines.toList(),
            nativeRequests = requestLines.toList(),
            selectedSelector = selectedElementSelector,
            selectedElement = selectedElementLines.toList(),
            archiveStatus = archiveStatus,
            archiveProgress = archiveProgress,
            archiveTasks = tasks,
            archiveHistory = archives,
            includeNetworkPreviews = includeNetworkPreviews,
            htmlCharacters = latestHtmlCharacters,
            htmlTruncated = latestHtmlTruncated
        )
    }

    private fun currentPageContext(): JSONObject = PageContextBuilder.build(capturePageContextInput())
    private fun capturePageCapabilitiesInput(): PageCapabilitiesInput {
        val target = activeWebView()
        val url = target?.url ?: pageUrl
        return PageCapabilitiesInput(
            html = latestHtmlSnapshot.take(PageSnapshotBounds.CAPABILITY_SAMPLE_CHARS),
            url = url,
            policy = sitePolicyStore.get(url)
        )
    }


    private fun readMcpToolOnMain(name: String, arguments: JSONObject): JSONObject {
        if (activityTearingDown) return JSONObject().put("error", "WebForge Activity is shutting down")
        if (Looper.myLooper() == Looper.getMainLooper()) return readMcpTool(name, arguments)
        val latch = java.util.concurrent.CountDownLatch(1)
        val result = java.util.concurrent.atomic.AtomicReference<Any?>()
        mainHandler.post {
            if (activityTearingDown) {
                result.set(JSONObject().put("error", "WebForge Activity is shutting down"))
                latch.countDown()
                return@post
            }
            if (name == "get_page_context" || name == "get_page_capabilities") {
                val target = activeWebView()
                if (target != null && target.settings.javaScriptEnabled && !activityTearingDown) {
                    val snapshotLimit = if (name == "get_page_context") PageSnapshotBounds.MAX_HTML_CHARS else PageSnapshotBounds.CAPABILITY_SAMPLE_CHARS
                    refreshPageDiagnostics(target, maxHtmlChars = snapshotLimit) {
                        result.set(if (name == "get_page_context") capturePageContextInput() else capturePageCapabilitiesInput())
                        latch.countDown()
                    }
                } else {
                    result.set(if (name == "get_page_context") capturePageContextInput() else capturePageCapabilitiesInput())
                    latch.countDown()
                }
            } else {
                runCatching { readMcpTool(name, arguments) }
                    .onSuccess { result.set(it) }
                    .onFailure { result.set(JSONObject().put("error", it.message ?: "Tool failed")) }
                latch.countDown()
            }
        }
        val waitSeconds = if (name == "get_page_context" || name == "get_page_capabilities") 55L else 5L
        if (!latch.await(waitSeconds, java.util.concurrent.TimeUnit.SECONDS)) return JSONObject().put("error", "Main-thread snapshot timed out")
        return when (val captured = result.get()) {
            is PageContextInput -> PageContextBuilder.build(captured)
            is PageCapabilitiesInput -> JSONObject()
                .put("sitePolicy", captured.policy.toJson())
                .put("capabilities", PageCapabilityAnalyzer.analyze(captured.html, captured.url).toJson())
            is JSONObject -> captured
            else -> JSONObject().put("error", "No tool result")
        }
    }

    private fun readMcpTool(name: String, arguments: JSONObject): JSONObject {
        val limit = arguments.optInt("limit", 100).coerceIn(1, if (name == "get_archive_history") 100 else 500)
        return when (name) {
            "get_page_context" -> currentPageContext()
            "get_page_capabilities" -> {
                val report = PageCapabilityAnalyzer.analyze(latestHtmlSnapshot.take(PageSnapshotBounds.CAPABILITY_SAMPLE_CHARS), activeWebView()?.url ?: pageUrl)
                JSONObject().put("pageUrl", PageContextBuilder.safeUrl(activeWebView()?.url ?: pageUrl))
                    .put("sitePolicy", sitePolicyStore.get(activeWebView()?.url ?: pageUrl).toJson()).put("capabilities", report.toJson())
            }
            "get_network_events" -> JSONObject().put("events", org.json.JSONArray(networkEntries.toList().takeLast(limit).map { entry ->
                JSONObject().put("type", entry.kind).put("url", PageContextBuilder.safeUrl(entry.url))
                    .put("status", entry.status).put("durationMs", entry.durationMs)
                    .put("sourcePage", PageContextBuilder.safeUrl(entry.pageUrl))
                    .put("headers", PageContextBuilder.redact(entry.headers))
                    .put("preview", if (includeNetworkPreviews) PageContextBuilder.redactHtmlSnapshot(entry.preview) else JSONObject.NULL).put("failed", entry.failed)
            }))
            "get_console_logs" -> JSONObject().put("logs", org.json.JSONArray(consoleLines.toList().takeLast(limit).map { PageContextBuilder.redact(it) }))
            "get_archive_history" -> JSONObject()
                .put("tasks", org.json.JSONArray(if (::taskStore.isInitialized) taskStore.list().takeLast(limit).map { JSONObject().put("status", it.status).put("url", PageContextBuilder.safeUrl(it.pageUrl)).put("saved", it.saved).put("processed", it.processed).put("error", it.error.orEmpty()) } else emptyList<JSONObject>()))
                .put("archives", org.json.JSONArray(runCatching { ArchiveLibrary(this).list().take(limit).map { JSONObject().put("name", it.fileName).put("bytes", it.fileBytes).put("url", PageContextBuilder.safeUrl(it.pageUrl)) } }.getOrDefault(emptyList())))
            else -> JSONObject().put("error", "Tool is not allowed")
        }
    }

    private fun executeAiToolBatch() {
        if (aiBatchRunning) return
        val requests = aiToolRequests.toList()
        aiBatchRunning = true
        aiBatchProgress = "准备执行 ${requests.size} 个只读请求…"
        Thread {
            val results = org.json.JSONArray()
            var remainingBudget = 2_000_000
            requests.forEachIndexed { index, request ->
                if (remainingBudget <= 0) return@forEachIndexed
                val result = runCatching { readMcpToolOnMain(request.name, request.arguments) }
                    .getOrElse { JSONObject().put("error", it.message ?: "执行失败") }
                val serialized = result.toString()
                if (serialized.length > remainingBudget) {
                    results.put(JSONObject().put("index", index + 1).put("tool", request.name)
                        .put("result", JSONObject().put("error", "批量结果达到 2 MB 安全上限；请拆分请求或降低条数。")))
                    remainingBudget = 0
                } else {
                    results.put(JSONObject().put("index", index + 1).put("tool", request.name).put("result", result))
                    remainingBudget -= serialized.length
                }
                runOnUiThread { aiBatchProgress = "已处理 ${index + 1}/${requests.size}" }
            }
            val output = JSONObject().put("schemaVersion", "webforge.ai-tool-results.v1")
                .put("executedAt", System.currentTimeMillis()).put("results", results)
                .put("truncated", remainingBudget <= 0).toString(2)
            runOnUiThread {
                aiToolOutput = output
                aiToolError = ""
                aiBatchRunning = false
                aiBatchProgress = "批量处理完成"
            }
        }.start()
    }

    private fun copyAiPromptAndContext() {
        val target = activeWebView() ?: return
        refreshPageDiagnostics(target, maxHtmlChars = PageSnapshotBounds.MAX_HTML_CHARS) {
            val input = capturePageContextInput()
            Thread {
                val combined = AiToolRequestProcessor.prompt() + "\n\n页面上下文 JSON：\n" + PageContextBuilder.build(input).toString(2)
                runOnUiThread { copyToClipboard("WebForge AI 提示词与页面 JSON", combined) }
            }.start()
        }
    }

    private fun exportCurrentPageJson() {
        val target = activeWebView() ?: return
        refreshPageDiagnostics(target, maxHtmlChars = PageSnapshotBounds.MAX_HTML_CHARS) {
            val input = capturePageContextInput()
            Thread {
                val result = runCatching { PageContextBuilder.build(input).toString(2) }
                runOnUiThread {
                    result.onSuccess { json ->
                        pendingPageJson = json
                        exportPageJsonLauncher.launch("webforge-page-context-${System.currentTimeMillis()}.json")
                    }.onFailure { error ->
                        android.widget.Toast.makeText(this, "页面 JSON 生成失败：${error.message}", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }
    }

    private fun copyToClipboard(label: String, content: String) {
        if (content.isBlank()) {
            android.widget.Toast.makeText(this, "没有可复制的内容", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, content))
        android.widget.Toast.makeText(this, "已复制：$label（${content.length} 字符）", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun <T> appendBounded(target: MutableList<T>, value: T, max: Int) {
        if (target.size >= max) target.removeAt(0)
        target.add(value)
    }

    private fun enqueueNetworkEntry(entry: NetworkEntry) {
        pendingNetworkEntries.offer(entry)
        if (pendingNetworkEntryCount.incrementAndGet() > 1000 && pendingNetworkEntries.poll() != null) {
            pendingNetworkEntryCount.decrementAndGet()
        }
        scheduleNetworkFlush()
    }

    private fun enqueueRequestLine(line: String) {
        pendingRequestLines.offer(line)
        if (pendingRequestLineCount.incrementAndGet() > 500 && pendingRequestLines.poll() != null) {
            pendingRequestLineCount.decrementAndGet()
        }
        scheduleRequestFlush()
    }

    private fun scheduleRequestFlush() {
        if (!requestFlushScheduled.compareAndSet(false, true)) return
        mainHandler.postDelayed({
            var drained = 0
            while (drained < 100) {
                val next = pendingRequestLines.poll() ?: break
                pendingRequestLineCount.decrementAndGet()
                appendBounded(requestLines, next, 500)
                drained++
            }
            requestFlushScheduled.set(false)
            if (pendingRequestLines.isNotEmpty()) scheduleRequestFlush()
        }, 250L)
    }
    private fun scheduleNetworkFlush() {
        if (!networkFlushScheduled.compareAndSet(false, true)) return
        mainHandler.postDelayed({
            var drained = 0
            while (drained < 80) {
                val next = pendingNetworkEntries.poll() ?: break
                pendingNetworkEntryCount.decrementAndGet()
                appendBounded(networkEntries, next, 500)
                drained++
            }
            networkFlushScheduled.set(false)
            if (pendingNetworkEntries.isNotEmpty()) scheduleNetworkFlush()
        }, 120L)
    }

    private fun installPageInstrumentation(view: WebView?) {
        view?.evaluateJavascript("""
                        (function(){
                          if(!window.__wfInstalled){
                            window.__wfInstalled=true; window.__wfRequests=window.__wfRequests||[];
                            const safe=(v)=>String(v||'').replace(/[\r\n]/g,' ').slice(0,500);
                            const report=(kind,url,status,duration,headers,preview)=>{try{WebForgeBridge.network(JSON.stringify({kind,url:safe(url),page:safe(location.href),status:Number(status)||0,duration:Math.max(0,Math.round(duration)),headers:safe(headers),preview:safe(preview)}))}catch(e){}};
                            const originalFetch=window.fetch;window.fetch=function(input,init){const raw=typeof input==='string'?input:(input&&input.url);let url='';try{url=new URL(raw,document.baseURI).href}catch(e){}if(url)discover(url,'fetch');const started=performance.now();return originalFetch.apply(this,arguments).then(response=>{let h='';try{['content-type','content-length','cache-control','last-modified'].forEach(k=>{const v=response.headers.get(k);if(v)h+=k+': '+v+'; '})}catch(e){}report('FETCH',url,response.status,performance.now()-started,h,'');return response},error=>{report('FETCH',url,0,performance.now()-started,'',error&&error.message);throw error})};
                            const originalOpen=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(method,url){this.__wfMeta={method:method||'GET',url:(()=>{try{return new URL(url,document.baseURI).href}catch(e){return String(url)}})(),started:0};if(this.__wfMeta.url)discover(this.__wfMeta.url,'xhr');return originalOpen.apply(this,arguments)};
                            const originalSend=XMLHttpRequest.prototype.send;XMLHttpRequest.prototype.send=function(){const x=this;if(x.__wfMeta){x.__wfMeta.started=performance.now();x.addEventListener('loadend',function(){let h='';try{['content-type','content-length','cache-control','last-modified'].forEach(k=>{const v=x.getResponseHeader(k);if(v)h+=k+': '+v+'; '})}catch(e){}let preview='';try{if(typeof x.responseText==='string')preview=x.responseText.slice(0,240)}catch(e){}report('XHR '+x.__wfMeta.method,x.__wfMeta.url,x.status,performance.now()-x.__wfMeta.started,h,preview)},{once:true})}return originalSend.apply(this,arguments)};
                            // Runtime resource discovery: PerformanceObserver catches actual loads; DOM mutation scanning catches URLs before/while they load.
                            window.__wfRequests=window.__wfRequests||[];window.__wfSeen=window.__wfSeen||new Set(window.__wfRequests);
                            const discover=(raw,source)=>{try{if(!raw)return;const u=new URL(String(raw).trim(),document.baseURI);if(u.protocol!=='http:'&&u.protocol!=='https:')return;u.hash='';const value=u.href;if(window.__wfSeen.has(value))return;while(window.__wfRequests.length>=2500){const removed=window.__wfRequests.shift();window.__wfSeen.delete(removed)}window.__wfSeen.add(value);window.__wfRequests.push(value);try{WebForgeBridge.resource(JSON.stringify({url:value,source:String(source||'runtime').slice(0,40),page:safe(location.href)}))}catch(e){}}catch(e){}};
                            const scanCss=(value,source)=>{const re=/url\(\s*(['\"]?)(.*?)\1\s*\)/ig;let m;while((m=re.exec(String(value||''))))discover(m[2],source)};
                            const scanNode=(node)=>{if(!node||node.nodeType!==1)return;const tag=(node.tagName||'').toLowerCase();const resourceTags=['img','script','iframe','frame','source','video','audio','track','embed','object','input'];if(resourceTags.includes(tag)){['src','poster','data'].forEach(a=>discover(node.getAttribute(a),'dom:'+tag));const ss=node.getAttribute('srcset');if(ss&&!/^\s*data:/i.test(ss))ss.split(',').forEach(part=>discover(part.trim().split(/\s+/)[0],'dom:srcset'))}if(tag==='link'){const rel=(node.getAttribute('rel')||'').toLowerCase();if(/stylesheet|preload|modulepreload|icon|manifest/.test(rel))discover(node.getAttribute('href'),'dom:link')}if(node.hasAttribute('style'))scanCss(node.getAttribute('style'),'dom:style');if(tag==='style')scanCss(node.textContent,'dom:style-block');};
                            const scanTree=(root)=>{if(!root)return;scanNode(root);if(root.querySelectorAll)Array.from(root.querySelectorAll('img,script,iframe,frame,source,video,audio,track,embed,object,input[src],link[href],[srcset],[poster],[data],[style],style')).slice(0,60).forEach(scanNode)};
                            const observeRoot=(root)=>{try{const observer=new MutationObserver(records=>records.slice(0,20).forEach(r=>{if(r.type==='attributes')scanNode(r.target);else Array.from(r.addedNodes).slice(0,5).forEach(scanTree)}));observer.observe(root,{subtree:true,childList:true,attributes:true,attributeFilter:['src','href','srcset','poster','data','style']});(window.__wfMutationObservers=window.__wfMutationObservers||[]).push(observer);scanTree(root)}catch(e){}};
                            try{const originalAttachShadow=Element.prototype.attachShadow;Element.prototype.attachShadow=function(init){const root=originalAttachShadow.call(this,init);if(init&&init.mode==='open')observeRoot(root);return root}}catch(e){};
                            const initialResources=()=>{try{performance.getEntriesByType('resource').slice(-300).forEach(e=>discover(e.name,'performance:resource'))}catch(e){};try{Array.from(document.querySelectorAll('img,script,iframe,frame,source,video,audio,track,embed,object,input[src],link[href],[style],style')).slice(0,200).forEach(scanNode)}catch(e){}};
                            initialResources();try{const po=new PerformanceObserver(list=>list.getEntries().forEach(e=>discover(e.name,'performance:resource')));po.observe({type:'resource',buffered:true});window.__wfPerformanceObserver=po}catch(e){};
                            if(document.documentElement)observeRoot(document.documentElement);
                            document.addEventListener('click',function(ev){const e=ev.target&&ev.target.closest?ev.target.closest('*'):ev.target;if(!e)return;const parts=[];if(e.id)parts.push('#'+CSS.escape(e.id));else{let n=e;while(n&&n.nodeType===1&&parts.length<5){let part=n.tagName.toLowerCase();if(n.classList&&n.classList.length)part+='.'+Array.from(n.classList).slice(0,2).map(CSS.escape).join('.');const parent=n.parentElement;if(parent){const same=Array.from(parent.children).filter(x=>x.tagName===n.tagName);if(same.length>1)part+=':nth-of-type('+(same.indexOf(n)+1)+')'}parts.unshift(part);n=parent}}const selector=parts.join(' > ');try{WebForgeBridge.element(selector,(e.outerHTML||'').slice(0,3000)+'\n文本：'+(e.innerText||'').slice(0,500))}catch(err){}},true);
                          }
                        })();

        """.trimIndent(), null)
    }
    private fun refreshPageDiagnostics(view: WebView?, maxHtmlChars: Int = PageSnapshotBounds.CAPABILITY_SAMPLE_CHARS, onComplete: (() -> Unit)? = null) {
        if (activityTearingDown || view == null) { onComplete?.invoke(); return }
        if (pageSnapshotInProgress) {
            if (pageSnapshotQueue.size < 8) {
                pageSnapshotQueue.addLast { refreshPageDiagnostics(view, maxHtmlChars, onComplete) }
            } else {
                latestHtmlSnapshot = ""
                latestHtmlCharacters = 0
                latestHtmlTruncated = true
                sourceLines.clear()
                elementLines.clear()
                selectedElementLines.clear()
                selectedElementSelector = ""
                runCatching { onComplete?.invoke() }
            }
            return
        }
        pageSnapshotInProgress = true
        val invalidateSnapshot = {
            latestHtmlSnapshot = ""
            latestHtmlCharacters = 0
            latestHtmlTruncated = true
            sourceLines.clear()
            elementLines.clear()
            selectedElementLines.clear()
            selectedElementSelector = ""
        }
        val callbackDelivered = AtomicBoolean(false)
        var timeoutTask: Runnable? = null
        val complete = {
            if (callbackDelivered.compareAndSet(false, true)) {
                pageSnapshotInProgress = false
                timeoutTask?.let(mainHandler::removeCallbacks)
                runCatching { onComplete?.invoke() }
                if (!activityTearingDown && pageSnapshotQueue.isNotEmpty()) {
                    val next = pageSnapshotQueue.removeFirst()
                    mainHandler.post { next() }
                }
            }
        }
        val boundedChars = maxHtmlChars.coerceIn(PageSnapshotBounds.CAPABILITY_SAMPLE_CHARS, PageSnapshotBounds.MAX_HTML_CHARS)
        val requestedUrl = view.url
        val snapshotId = java.util.UUID.randomUUID().toString().replace("-", "")
        val clearSnapshotCache = { runCatching { view.evaluateJavascript("window.__wfSnapshotPayloads&&delete window.__wfSnapshotPayloads['$snapshotId']", null) } }
        if (!view.settings.javaScriptEnabled) {
            invalidateSnapshot()
            complete()
            return
        }
        timeoutTask = Runnable {
            if (!callbackDelivered.get()) {
                invalidateSnapshot()
                clearSnapshotCache()
                complete()
            }
        }
        mainHandler.postDelayed(timeoutTask!!, 12_000L)
        val serializer = """
            (function(){
              const maxChars=${boundedChars};
              const chunks=[];
              let size=0;
              let truncated=false;
              const push=value=>{
                const text=String(value||'');
                if(size>=maxChars){truncated=true;return}
                const part=text.slice(0,maxChars-size);
                chunks.push(part);size+=part.length;
                if(part.length<text.length)truncated=true;
              };
              const escAttr=value=>String(value||'').replace(/&/g,'&amp;').replace(/"/g,'&quot;').replace(/</g,'&lt;').replace(/>/g,'&gt;');
              const escText=value=>String(value||'').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');
              const voidTags=new Set(['area','base','br','col','embed','hr','img','input','link','meta','param','source','track','wbr']);
              const root=document.documentElement;
              const stack=root?[{node:root,closing:false}]:[];
              const maxNodes=100000;
              let processed=0;
              push('<!doctype html>'+String.fromCharCode(10));
              while(stack.length&&size<maxChars&&processed<maxNodes){
                const item=stack.pop();
                const node=item.node;
                if(item.closing){push('</'+node.tagName.toLowerCase()+'>');continue}
                processed++;
                if(node.nodeType===1){
                  const tag=node.tagName.toLowerCase();
                  const attributes=Array.from(node.attributes||[]);
                  if(attributes.length>40)truncated=true;
                  const attrs=attributes.slice(0,40).map(a=>{
                    if(a.value.length>1000)truncated=true;
                    return ' '+a.name+'="'+escAttr(a.value.slice(0,1000))+'"';
                  }).join('');
                  push('<'+tag+attrs+'>');
                  if(!voidTags.has(tag)){
                    stack.push({node:node,closing:true});
                    const children=node.childNodes;
                    const count=Math.min(children.length,10000);
                    if(children.length>count)truncated=true;
                    for(let i=count-1;i>=0;i--)stack.push({node:children[i],closing:false});
                  }
                }else if(node.nodeType===3){
                  const parent=node.parentElement;
                  const parentTag=parent&&parent.tagName?parent.tagName.toLowerCase():'';
                  push(parentTag==='script'||parentTag==='style'?node.nodeValue||'':escText(node.nodeValue||''));
                }
              }
              if(stack.length||processed>=maxNodes)truncated=true;
              const html=chunks.join('');
              window.__wfSnapshotPayloads=window.__wfSnapshotPayloads||Object.create(null);
              window.__wfSnapshotPayloads['${snapshotId}']={html:html};
              const elements=[];
              const walker=document.createTreeWalker(document.body||root,NodeFilter.SHOW_ELEMENT);
              let total=0;
              while(total<3000&&walker.nextNode()){
                const e=walker.currentNode;total++;
                if(elements.length<120){
                  const id=e.id?'#'+e.id:'';
                  const cls=typeof e.className==='string'&&e.className.trim()?'.'+e.className.trim().split(/\s+/).slice(0,3).join('.'):''; 
                  const attrs=['src','href','alt','role'].map(k=>e.getAttribute(k)?k+'='+e.getAttribute(k).slice(0,120):'').filter(Boolean).join(' ');
                  elements.push(e.tagName.toLowerCase()+id+cls+(attrs?'  '+attrs:''));
                }
              }
              const elementsTruncated=total>=3000&&walker.nextNode()!==null;
              return JSON.stringify({htmlCharacters:html.length,htmlTruncated:truncated,elements:elements,total:total,elementsTruncated:elementsTruncated});
            })();
        """.trimIndent()
        runCatching {
            view.evaluateJavascript(serializer) { raw ->
                if (callbackDelivered.get()) { clearSnapshotCache(); return@evaluateJavascript }
                if (view !== activeWebView() || view.url != requestedUrl) { invalidateSnapshot(); clearSnapshotCache(); complete(); return@evaluateJavascript }
                runCatching {
                    val decoded = (JSONTokener(raw ?: "null").nextValue() as? String) ?: error("页面快照元数据无效")
                    val metadata = JSONObject(decoded)
                    val reportedLength = metadata.optInt("htmlCharacters", 0).coerceAtLeast(0)
                    val expectedLength = reportedLength.coerceAtMost(boundedChars)
                    val htmlBuilder = StringBuilder(expectedLength)
                    val chunkSize = 32_768

                    fun finishSnapshot() {
                        if (view !== activeWebView() || view.url != requestedUrl) { invalidateSnapshot(); clearSnapshotCache(); complete(); return }
                        val html = htmlBuilder.toString()
                        latestHtmlSnapshot = html
                        latestHtmlCharacters = reportedLength
                        latestHtmlTruncated = metadata.optBoolean("htmlTruncated") ||
                            reportedLength > html.length || htmlBuilder.length < expectedLength
                        sourceLines.clear()
                        sourceLines.addAll(PageContextBuilder.redactHtmlSnapshot(html).lineSequence().take(3000).toList())
                        elementLines.clear()
                        val elementCount = metadata.optInt("total")
                        elementLines.add("DOM 元素采样数：$elementCount" + if (metadata.optBoolean("elementsTruncated")) "（达到 3000 项上限）" else "")
                        val elements = metadata.optJSONArray("elements")
                        if (elements != null) for (i in 0 until elements.length()) elementLines.add(elements.optString(i))
                        clearSnapshotCache()
                        complete()
                    }

                    fun fetchNextChunk() {
                        if (view !== activeWebView() || view.url != requestedUrl) { invalidateSnapshot(); clearSnapshotCache(); complete(); return }
                        if (htmlBuilder.length >= expectedLength) { finishSnapshot(); return }
                        val offset = htmlBuilder.length
                        val end = (offset + chunkSize).coerceAtMost(expectedLength)
                        val script = "(function(){const p=window.__wfSnapshotPayloads&&window.__wfSnapshotPayloads['$snapshotId'];return p&&typeof p.html==='string'?p.html.slice($offset,$end):null})()"
                        runCatching {
                            view.evaluateJavascript(script) { chunkRaw ->
                                if (callbackDelivered.get()) { clearSnapshotCache(); return@evaluateJavascript }
                                if (view !== activeWebView() || view.url != requestedUrl) { invalidateSnapshot(); clearSnapshotCache(); complete(); return@evaluateJavascript }
                                runCatching {
                                    val chunk = JSONTokener(chunkRaw ?: "null").nextValue() as? String
                                        ?: error("页面快照分块读取失败")
                                    if (chunk.isEmpty() && offset < expectedLength) error("页面快照分块意外为空")
                                    htmlBuilder.append(chunk)
                                    fetchNextChunk()
                                }.onFailure {
                                    invalidateSnapshot()
                                    clearSnapshotCache()
                                    complete()
                                }
                            }
                        }.onFailure {
                            invalidateSnapshot()
                            clearSnapshotCache()
                            complete()
                        }
                    }

                    fetchNextChunk()
                }.onFailure { invalidateSnapshot(); clearSnapshotCache(); complete() }
            }
        }.onFailure { invalidateSnapshot(); clearSnapshotCache(); complete() }
    }

    @Composable private fun WebForgeApp() {
        var address by remember { mutableStateOf(pageUrl) }
        LaunchedEffect(pageUrl) { if (popupWindows.isEmpty()) address = pageUrl }
        LaunchedEffect(popupUrl, popupWindows.size) {
            address = if (popupWindows.isNotEmpty()) popupUrl.ifBlank { "about:blank" } else pageUrl
        }
        LaunchedEffect(panel, pageUrl) {
            captureNativeRequests = panel == "Network"
            val target = activeWebView() ?: browser
            if ((panel == "Network" || panel == "Elements") && target.settings.javaScriptEnabled) {
                target.post { if (activeWebView() === target) installPageInstrumentation(target) }
            }
            if (panel == "Sources" || panel == "Elements" || panel == "Site" || panel == "AI Tools") {
                target.post { if (activeWebView() === target) refreshPageDiagnostics(target) }
            }
        }
        val dark = Color(0xFF11131A)
        val tabs = listOf("Browser", "Site", "Elements", "Console", "Network", "Sources", "Archives", "AI Tools")
        val submitAddress = {
            val target = normalizeUrl(address)
            offlinePreviewUrl = null
            (activeWebView() ?: browser).loadUrl(target)
            address = target
        }
        val colors = darkColorScheme(
            primary = Color(0xFFB8CCFF), onPrimary = Color(0xFF14213B),
            primaryContainer = Color(0xFF30466F), onPrimaryContainer = Color(0xFFE0E9FF),
            secondary = Color(0xFFB8C7E8), onSecondary = Color(0xFF1D2A42),
            secondaryContainer = Color(0xFF34445F), onSecondaryContainer = Color(0xFFE0E8FA),
            background = dark, onBackground = Color(0xFFF0F2F8),
            surface = Color(0xFF1B1E28), onSurface = Color(0xFFF0F2F8),
            surfaceVariant = Color(0xFF303543), onSurfaceVariant = Color(0xFFD0D6E4),
            outline = Color(0xFF8994A8), outlineVariant = Color(0xFF596274),
            error = Color(0xFFFFB4AB), onError = Color(0xFF690005)
        )
        MaterialTheme(colorScheme = colors) {
            BoxWithConstraints(
                Modifier.fillMaxSize()
                    .background(dark)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
            ) {
                val wideLayout = maxWidth >= 720.dp
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("WEBFORGE", color = Color(0xFFB7C9FF), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.width(10.dp))
                        OutlinedTextField(
                            value = address,
                            onValueChange = { address = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = { Text("输入网址或搜索内容") },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { submitAddress() }),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color(0xFFF4F6FC), unfocusedTextColor = Color(0xFFE0E5F0),
                                focusedContainerColor = Color(0xFF202633), unfocusedContainerColor = Color(0xFF1A202B),
                                focusedBorderColor = Color(0xFFB8CCFF), unfocusedBorderColor = Color(0xFF657187),
                                focusedLabelColor = Color(0xFFB8CCFF), unfocusedLabelColor = Color(0xFFB9C2D3),
                                cursorColor = Color(0xFFB8CCFF)
                            )
                        )
                        FilledIconButton(
                            onClick = submitAddress,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = Color(0xFFB8CCFF), contentColor = Color(0xFF14213B)
                            )
                        ) { Icon(Icons.Default.ArrowForward, "Go") }
                    }
                    if (wideLayout) {
                        Row(Modifier.weight(1f).fillMaxWidth()) {
                            Column(
                                Modifier.width(148.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                tabs.forEach { tab -> ToolTab(tab, panel) { panel = it } }
                            }
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                BrowserOrPanel(dark, Modifier.fillMaxSize())
                            }
                        }
                    } else {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            tabs.forEach { tab -> ToolTab(tab, panel) { panel = it } }
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            BrowserOrPanel(dark, Modifier.fillMaxSize())
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        FilledTonalIconButton(onClick = {
                            val active = activeWebView()
                            if (active?.canGoBack() == true) active.goBack()
                            else if (popupWindows.isNotEmpty()) closePopupWindow(popupWindows.last())
                        }) { Icon(Icons.Default.ArrowBack, "Back / Close popup") }
                        FilledTonalIconButton(onClick = { activeWebView()?.takeIf { it.canGoForward() }?.goForward() }) { Icon(Icons.Default.ArrowForward, "Forward") }
                        FilledTonalIconButton(onClick = { activeWebView()?.reload() }) { Icon(Icons.Default.Refresh, "Reload") }
                        FilledTonalIconButton(onClick = { panel = "Console" }) { Icon(Icons.Default.Terminal, "Console") }
                        FilledTonalIconButton(onClick = { startArchive() }) { Icon(Icons.Default.Archive, "Archive") }
                    }
                }
            }
        }
    }

    @Composable private fun BrowserOrPanel(dark: Color, modifier: Modifier = Modifier) {
        if (panel == "Site") {
            SitePolicyPanel(modifier)
        } else if (panel == "AI Tools") {
            AiToolsPanel(modifier)
        } else if (panel == "Browser") {
            if (offlinePreviewUrl == null) {
                Box(modifier) {
                    AndroidView(factory = { browser }, modifier = Modifier.fillMaxSize())
                    if (popupWindows.isNotEmpty()) {
                        Column(Modifier.fillMaxSize().background(dark)) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(popupTitle, color = Color(0xFFF0F2F8), maxLines = 1)
                                    Text(popupUrl, color = Color(0xFFB9C2D3), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                                TextButton(onClick = { closePopupWindow(popupWindows.last()) }) { Text("关闭窗口") }
                            }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                popupWindows.forEachIndexed { index, popup ->
                                    AndroidView(
                                        factory = { popup },
                                        update = { it.visibility = if (index == popupWindows.lastIndex) android.view.View.VISIBLE else android.view.View.INVISIBLE },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Column(modifier) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("离线预览", color = Color(0xFF9FE3B1), modifier = Modifier.weight(1f))
                        TextButton(onClick = { offlinePreviewUrl = null }) { Text("返回在线浏览") }
                    }
                    AndroidView(
                        factory = { getPreviewWebView() },
                        update = { view ->
                            val target = offlinePreviewUrl
                            if (target != null && view.url != target) view.loadUrl(target)
                        },
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                }
            }
        } else if (panel == "Site" || panel == "AI Tools") {
            // Dedicated panels are rendered above.
        } else {
            DevPanel(panel, dark, modifier)
        }
    }

    @Composable private fun SitePolicyPanel(modifier: Modifier = Modifier) {
        val target = activeWebView()
        val url = target?.url ?: pageUrl
        val canApply = SiteOrigin.fromUrl(url) != null
        val snapshotForAnalysis = remember(latestHtmlSnapshot, url) { latestHtmlSnapshot.take(PageSnapshotBounds.CAPABILITY_SAMPLE_CHARS) }
        val report = remember(snapshotForAnalysis, url) { PageCapabilityAnalyzer.analyze(snapshotForAnalysis, url) }
        Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp)) {
            Text("站点权限与网页能力", color = Color(0xFFB7C9FF), style = MaterialTheme.typography.titleMedium)
            Text(currentSiteOrigin.ifBlank { SiteOrigin.fromUrl(url) ?: "当前页面不是 HTTP(S) 来源" }, color = Color.LightGray)
            Text("以下策略按站点 Origin 单独保存，不会自动放宽其他网站的权限。", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            if (!canApply) Text("当前页面不是 HTTP(S) 站点，无法保存站点策略。", color = Color(0xFFFFC58A))
            if (sourceLines.isEmpty()) Text("当前尚无可分析的 HTML 快照；如果站点禁用了 JavaScript，DOM 快照将不可用。", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(10.dp))
            SitePolicyToggle("允许 JavaScript", "关闭后脚本和依赖脚本的交互可能失效；修改后建议重新加载。", sitePolicy.javaScriptEnabled, enabled = canApply) { updateCurrentSitePolicy(sitePolicy.copy(javaScriptEnabled = it)) }
            SitePolicyToggle("允许 CSS 样式", "关闭会阻断外部样式表并尝试移除内联样式；若同时关闭 JavaScript，部分内联样式可能无法后处理。", sitePolicy.cssEnabled, enabled = canApply) { updateCurrentSitePolicy(sitePolicy.copy(cssEnabled = it)) }
            SitePolicyToggle("自动加载图片", "关闭可减少图片流量和页面绘制负担。", sitePolicy.imagesEnabled, enabled = canApply) { updateCurrentSitePolicy(sitePolicy.copy(imagesEnabled = it)) }
            SitePolicyToggle("允许第三方来源资源", "关闭会拦截跨 Origin 的 HTTP(S) 子资源；可能影响 CDN、登录、视频和字体。", sitePolicy.thirdPartyResourcesEnabled, enabled = canApply) { updateCurrentSitePolicy(sitePolicy.copy(thirdPartyResourcesEnabled = it)) }
            SitePolicyToggle("允许弹出窗口", "仅允许带用户手势的弹窗；默认关闭。", sitePolicy.popupsEnabled, enabled = canApply) { updateCurrentSitePolicy(sitePolicy.copy(popupsEnabled = it)) }
            SitePolicyToggle("允许 DOM Storage", "控制网页 localStorage/sessionStorage 等 DOM 存储能力。", sitePolicy.domStorageEnabled, enabled = canApply) { updateCurrentSitePolicy(sitePolicy.copy(domStorageEnabled = it)) }
            SitePolicyToggle("允许第三方 Cookie", "默认关闭；关闭可能影响跨站登录、支付和嵌入式内容。", sitePolicy.thirdPartyCookiesEnabled, enabled = canApply) { updateCurrentSitePolicy(sitePolicy.copy(thirdPartyCookiesEnabled = it)) }
            SitePolicyToggle("媒体播放需要用户手势", "开启可阻止页面自动播放媒体；默认开启。", sitePolicy.mediaPlaybackRequiresUserGesture, enabled = canApply) { updateCurrentSitePolicy(sitePolicy.copy(mediaPlaybackRequiresUserGesture = it)) }
            Text("摄像头、麦克风和地理位置请求：当前统一拒绝，不因网页脚本提示而自动授权。文件访问、内容访问和混合内容也保持禁用/阻断。", color = Color(0xFFFFC58A), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { refreshPageDiagnostics(target) }) { Text("重新分析页面") }
                OutlinedButton(onClick = { target?.reload() }) { Text("按当前策略重新加载") }
                OutlinedButton(onClick = { updateCurrentSitePolicy(SitePolicy()) }, enabled = canApply) { Text("恢复此站点默认策略") }
                Button(onClick = { exportCurrentPageJson() }, enabled = target?.url?.startsWith("http") == true) { Text("导出页面 JSON") }
            }
            Divider(color = Color.DarkGray)
            Text("静态能力判断（基于当前有界 HTML 快照）", color = Color(0xFFB7C9FF), style = MaterialTheme.typography.titleSmall)
            Text("审查级别：${report.toJson().optString("reviewLevel")}", color = Color(0xFFFFC58A))
            Text("扫描样本：${report.scannedCharacters} 字符 · 快照可用：${report.snapshotAvailable}", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            Text("内联脚本：${report.inlineScripts} · 外部脚本：${report.externalScripts} · 样式表：${report.stylesheets} · 内联样式块：${report.inlineStyleBlocks}")
            Text("事件处理器：${report.inlineEventHandlers} · 表单：${report.forms} · 框架：${report.frames}")
            Text("第三方来源：${report.thirdPartyHosts.joinToString().ifBlank { "未在快照中识别" }}")
            Text("WebSocket：${report.usesWebSocket} · WebAssembly：${report.usesWebAssembly} · Service Worker：${report.referencesServiceWorker} · eval/Function：${report.usesEvalLikeCode}")
            Text("DOM Storage：${report.usesDomStorage} · IndexedDB：${report.usesIndexedDb} · Worker：${report.usesWorkerApis} · BroadcastChannel：${report.usesBroadcastChannel}")
            Text("WebRTC：${report.usesWebRtc} · WebGL：${report.usesWebGl} · 下载链接：${report.downloadLinks}")
            Text("剪贴板：${report.usesClipboard} · 地理位置：${report.usesGeolocation} · 媒体设备：${report.usesMediaDevices} · 通知：${report.usesNotifications} · 支付：${report.usesPaymentRequest} · 其他设备 API：${report.usesDeviceApis}")
            Text("密码输入框：${report.passwordFields} · 内联样式属性：${report.inlineStyleAttributes}")
            Text("敏感权限/设备能力 API 引用：${report.requestsSensitivePermissions}")
            report.warnings.forEach { Text("• $it", color = Color(0xFFFFC58A), style = MaterialTheme.typography.bodySmall) }
            Text("注意：这是静态能力识别，不是恶意代码检测，也不能证明页面安全。动态脚本、跨域 iframe、Worker、混淆代码和运行时加载内容可能无法完整识别。", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
        }
    }

    @Composable private fun SitePolicyToggle(title: String, detail: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Color(0xFFE8ECF5))
                Text(detail, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            }
            Checkbox(checked = checked, onCheckedChange = onChange, enabled = enabled)
        }
        Divider(color = Color(0xFF303543))
    }

    @Composable private fun AiToolsPanel(modifier: Modifier = Modifier) {
        Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp)) {
            Text("AI 工具请求处理", color = Color(0xFFB7C9FF), style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = { exportCurrentPageJson() }, enabled = activeWebView()?.url?.startsWith("http") == true) { Text("导出当前页面 JSON（最多 2 MiB HTML）") }
            Text("把 AI 模型输出的工具请求 JSON 粘贴到这里。先校验白名单和参数，再由你点击执行；不执行网页代码、Shell 或任意命令。", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            Text("页面可见文本仍可能包含姓名、订单或账号信息；常见凭据会尽力脱敏，但这不是完整 DLP。将 JSON 或 MCP 上下文交给外部模型前，请先检查内容。", color = Color(0xFFFFC58A), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = includeNetworkPreviews, onCheckedChange = { includeNetworkPreviews = it })
                Column(Modifier.weight(1f)) {
                    Text("允许导出有限响应预览", color = Color(0xFFE8ECF5))
                    Text("默认关闭；开启后，部分 Fetch/XHR 响应片段会进入 AI 上下文，可能含个人数据。", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                }
            }
            OutlinedTextField(
                value = aiToolInput,
                onValueChange = { aiToolInput = it; aiToolError = ""; aiToolRequests = emptyList() },
                enabled = !aiBatchRunning,
                modifier = Modifier.fillMaxWidth(),
                minLines = 5,
                maxLines = 12,
                label = { Text("粘贴 AI 输出的 JSON / tool_calls") },
                placeholder = { Text("""[{"tool":"get_network_events","arguments":{"limit":100}}]""") }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    runCatching { AiToolRequestProcessor.parse(aiToolInput) }
                        .onSuccess { aiToolRequests = it; aiToolError = "" }
                        .onFailure { aiToolRequests = emptyList(); aiToolError = it.message ?: "JSON 解析失败" }
                }, enabled = !aiBatchRunning) { Text("校验请求") }
                OutlinedButton(onClick = { copyToClipboard("WebForge AI 提示词", AiToolRequestProcessor.prompt()) }) { Text("复制预设提示词") }
                OutlinedButton(onClick = { copyAiPromptAndContext() }) { Text("复制提示词 + 当前 JSON") }
                OutlinedButton(onClick = { aiToolInput = ""; aiToolRequests = emptyList(); aiToolError = "" }) { Text("清空") }
            }
            if (aiToolError.isNotBlank()) Text(aiToolError, color = Color(0xFFFF9A9A))
            if (aiToolRequests.isNotEmpty()) {
                Text("已识别 ${aiToolRequests.size} 个只读请求：", color = Color(0xFF9FE3B1))
                aiToolRequests.forEachIndexed { index, request -> Text("${index + 1}. ${request.name} · 参数 ${request.arguments}") }
                Button(onClick = { executeAiToolBatch() }, enabled = !aiBatchRunning) { Text(if (aiBatchRunning) "正在处理…" else "执行已审核的 ${aiToolRequests.size} 个请求") }
                if (aiBatchProgress.isNotBlank()) Text(aiBatchProgress, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            }
            if (aiToolOutput.isNotBlank()) {
                Text("工具执行结果 · ${aiToolOutput.length} 字符", color = Color(0xFFB7C9FF), style = MaterialTheme.typography.titleSmall)
                OutlinedButton(onClick = { copyToClipboard("WebForge AI 工具执行结果", aiToolOutput) }) { Text("复制结果交给 AI") }
                Text(aiToolOutput.take(6000) + if (aiToolOutput.length > 6000) "\n…（界面预览已截断，复制按钮包含完整结果）" else "", color = Color(0xFFE1E4EF), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
            Divider(color = Color.DarkGray)
            Text("MCP 服务", color = Color(0xFFB7C9FF), style = MaterialTheme.typography.titleMedium)
            Text("只读 MCP Streamable HTTP 服务，仅绑定 127.0.0.1；需要用户主动启动，并使用随机 Bearer Token 鉴权。不会向局域网或公网监听。", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            Text(mcpServerStatus, color = if (mcpServerRunning) Color(0xFF9FE3B1) else Color.LightGray)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    if (mcpServerRunning) {
                        mcpServer.stop()
                        mcpServerStatus = mcpServer.status
                        mcpServerRunning = false
                    } else {
                        mcpServerRunning = mcpServer.start()
                        mcpServerStatus = mcpServer.status
                    }
                }) { Text(if (mcpServerRunning) "停止 MCP 服务" else "启动 MCP 服务") }
                if (mcpServerRunning) OutlinedButton(onClick = {
                    val config = JSONObject().put("mcpServers", JSONObject().put("webforge-studio",
                        JSONObject().put("url", "http://127.0.0.1:8765/mcp")
                            .put("headers", JSONObject().put("Authorization", "Bearer ${mcpServer.authToken}")))).toString(2)
                    copyToClipboard("WebForge MCP 客户端配置", "电脑端先执行：adb forward tcp:8765 tcp:8765\n然后将以下配置加入支持 Streamable HTTP 的 MCP 客户端：\n$config")
                }) { Text("复制连接配置") }
            }
            if (mcpServerRunning) {
                Text("Endpoint: http://127.0.0.1:8765/mcp", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                Text("Bearer Token：${mcpServer.authToken}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { copyToClipboard("MCP Bearer Token", mcpServer.authToken) }) { Text("复制令牌") }
            }
            Text("已注册工具：get_page_context、get_page_capabilities、get_network_events、get_console_logs、get_archive_history；资源：当前页面、能力诊断、最近网络事件；提示词：页面审查、安全审查。全部只读。", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            Text("桌面端通过 USB 调试执行 adb forward tcp:8765 tcp:8765 后，可连接 127.0.0.1:8765。令牌等同访问凭据，不要发给不可信模型或网站。", color = Color(0xFFFFC58A), style = MaterialTheme.typography.bodySmall)
        }
    }

    @Composable private fun ToolTab(label: String, selected: String, onSelect: (String) -> Unit) {
        FilterChip(
            selected = selected == label,
            onClick = { onSelect(label) },
            label = { Text(label) },
            colors = FilterChipDefaults.filterChipColors(
                containerColor = Color(0xFF252B38), labelColor = Color(0xFFE0E5F0),
                selectedContainerColor = Color(0xFFB8CCFF), selectedLabelColor = Color(0xFF14213B),
                iconColor = Color(0xFFD5DDED), selectedLeadingIconColor = Color(0xFF14213B)
            ),
            border = FilterChipDefaults.filterChipBorder(
                enabled = true, selected = selected == label,
                borderColor = Color(0xFF657187), selectedBorderColor = Color(0xFFB8CCFF)
            )
        )
    }

    @Composable private fun DevPanel(panel: String, dark: Color, modifier: Modifier = Modifier) {
        var contentPageIndex by remember(panel, sourceQuery) { mutableStateOf(0) }
        var networkPageIndex by remember(panel, networkFilter, networkSearch) { mutableStateOf(0) }
        var nativeRequestPageIndex by remember(panel) { mutableStateOf(0) }
        val lines = when (panel) {
            "Console" -> consoleLines.toList()
            "Network" -> emptyList()
            "Elements" -> listOf("URL: $pageUrl", "Title: $pageTitle", "点击网页元素可查看选中节点", "选择器：$selectedElementSelector") + selectedElementLines.toList() + elementLines.toList()
            "Archives" -> listOf("本地归档历史（最多显示 20 项）", archiveStatus, archiveProgress, "任务记录（最多保留 100 项）") + taskLines.toList() + archiveLines.toList()
            else -> listOf("HTML source snapshot (first 300 lines; read-only)") + sourceLines.toList()
        }
        val filteredNetwork = networkEntries.filter { entry ->
            val typeMatches = when (networkFilter) {
                "FETCH" -> entry.kind.startsWith("FETCH")
                "XHR" -> entry.kind.startsWith("XHR")
                "DISCOVERED" -> entry.kind == "DISCOVERED"
                "FAILED" -> entry.failed
                else -> true
            }
            typeMatches && (networkSearch.isBlank() || entry.url.contains(networkSearch, true) || entry.pageUrl.contains(networkSearch, true) || entry.kind.contains(networkSearch, true) || entry.status.toString().contains(networkSearch))
        }.asReversed()
        LazyColumn(modifier.fillMaxWidth().padding(12.dp)) {
            item {
                Text(panel.uppercase(), color = Color(0xFFB7C9FF), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = {
                    val payload = when (panel) {
                        "Console" -> consoleLines.joinToString("\n") { PageContextBuilder.redact(it) }
                        "Sources" -> PageContextBuilder.redactHtmlSnapshot(sourceLines.joinToString("\n"))
                        "Elements" -> PageContextBuilder.redactHtmlSnapshot((listOf("URL: ${PageContextBuilder.safeUrl(activeWebView()?.url ?: pageUrl)}", "Title: ${PageContextBuilder.redact(activeWebView()?.title ?: pageTitle)}", "选择器：${PageContextBuilder.redact(selectedElementSelector)}") + selectedElementLines + elementLines).joinToString("\n"))
                        "Network" -> buildString {
                            appendLine("# Network（全部保留记录：${networkEntries.size} 条；不受当前筛选/搜索/分页影响）")
                            networkEntries.toList().asReversed().forEach { entry ->
                                appendLine("${entry.kind} | ${entry.status} | ${entry.durationMs}ms | ${PageContextBuilder.safeUrl(entry.url)}")
                                if (entry.pageUrl.isNotBlank()) appendLine("page: ${PageContextBuilder.safeUrl(entry.pageUrl)}")
                                if (entry.headers.isNotBlank()) appendLine("headers: ${PageContextBuilder.redact(entry.headers)}")
                                if (includeNetworkPreviews && entry.preview.isNotBlank()) appendLine("preview: ${PageContextBuilder.redactHtmlSnapshot(entry.preview)}")
                            }
                            appendLine("\n# Native requests（全部保留记录）")
                            requestLines.forEach { appendLine(PageContextBuilder.redact(it)) }
                        }
                        "Archives" -> buildString {
                            appendLine(PageContextBuilder.redact(archiveStatus))
                            appendLine(PageContextBuilder.redact(archiveProgress))
                            appendLine("# 全部任务记录")
                            taskStore.list().forEach { task -> appendLine(PageContextBuilder.redact("${task.updatedAt} | ${task.status} | ${task.saved}/${task.processed} saved | ${task.pageUrl} | ${task.error.orEmpty()}")) }
                            appendLine("\n# 全部归档历史")
                            ArchiveLibrary(this@MainActivity).list().forEach { archive -> appendLine(PageContextBuilder.redact("${archive.fileName} | ${archive.fileBytes} bytes | ${archive.pageUrl}")) }
                        }
                        else -> lines.joinToString("\n") { PageContextBuilder.redact(it) }
                    }
                    copyToClipboard("WebForge $panel", payload)
                }) { Text("复制全部可用内容") }
                if (panel == "Sources") {
                    OutlinedTextField(value = sourceQuery, onValueChange = { sourceQuery = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("在当前 HTML 快照中搜索") })
                    Text("只读快照；最多采集 256 KB / 3000 行。匹配行：${sourceLines.count { sourceQuery.isBlank() || it.contains(sourceQuery, true) }}", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                }
                if (panel == "Network") {
                    Text("运行时事件：${networkEntries.size} 条（含动态资源发现）· 当前筛选：${filteredNetwork.size} 条", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = networkSearch, onValueChange = { networkSearch = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("搜索 URL / 类型 / 状态码") })
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf("ALL" to "全部", "FETCH" to "Fetch", "XHR" to "XHR", "DISCOVERED" to "发现资源", "FAILED" to "失败").forEach { (value, label) ->
                            FilterChip(selected = networkFilter == value, onClick = { networkFilter = value }, label = { Text(label) })
                        }
                    }
                    Text("说明：Fetch/XHR 记录状态和有限预览；PerformanceObserver 与 DOM MutationObserver 发现动态资源 URL。发现记录不代表资源已成功下载，归档时仍会单独验证。不会采集 Cookie、Authorization 值或完整响应体。", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    selectedNetworkEntry?.let { entry ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Column(Modifier.padding(10.dp)) {
                                Text("请求详情 · ${entry.kind} · ${if (entry.status < 0) "已发现" else entry.status.toString()} · ${entry.durationMs} ms", color = Color(0xFFB7C9FF))
                                Text(entry.url, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                                if (entry.pageUrl.isNotBlank()) Text("来源页面：${entry.pageUrl}", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                if (entry.headers.isNotBlank()) Text("响应头：${entry.headers}", style = MaterialTheme.typography.bodySmall)
                                if (entry.preview.isNotBlank()) Text("响应预览：${entry.preview}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { copyToClipboard("Network 请求详情", buildString { appendLine(entry.kind); appendLine("URL: ${PageContextBuilder.safeUrl(entry.url)}"); if (entry.pageUrl.isNotBlank()) appendLine("来源页面: ${PageContextBuilder.safeUrl(entry.pageUrl)}"); appendLine("状态: ${entry.status}"); appendLine("耗时: ${entry.durationMs} ms"); if (entry.headers.isNotBlank()) appendLine("响应头: ${PageContextBuilder.redact(entry.headers)}"); if (includeNetworkPreviews && entry.preview.isNotBlank()) appendLine("响应预览: ${PageContextBuilder.redactHtmlSnapshot(entry.preview)}") }) }) { Text("复制详情") }
                                    TextButton(onClick = { selectedNetworkEntry = null }) { Text("收起详情") }
                                }
                            }
                        }
                    }
                    val networkPage = filteredNetwork.drop(networkPageIndex * 50).take(50)
                    networkPage.forEach { entry ->
                        TextButton(onClick = { selectedNetworkEntry = entry }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Text("${entry.kind}  ${if (entry.status < 0) "已发现" else entry.status.toString()}  ${entry.durationMs} ms", color = if (entry.failed) Color(0xFFFF9A9A) else Color(0xFFE1E4EF))
                                Text(entry.url, color = Color.LightGray, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                if (entry.pageUrl.isNotBlank()) Text("来自：${entry.pageUrl}", color = Color(0xFF9DA8BB), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                        }
                        Divider(color = Color.DarkGray)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("请求记录 ${networkPageIndex + 1}/${maxOf(1, (filteredNetwork.size + 49) / 50)} 页", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(onClick = { networkPageIndex = (networkPageIndex - 1).coerceAtLeast(0) }, enabled = networkPageIndex > 0) { Text("上一页") }
                            TextButton(onClick = { networkPageIndex = (networkPageIndex + 1).coerceAtMost(((filteredNetwork.size - 1).coerceAtLeast(0)) / 50) }, enabled = (networkPageIndex + 1) * 50 < filteredNetwork.size) { Text("下一页") }
                        }
                    }
                    Text("WebView 原生资源请求（仅 URL / method / 请求头名称）", color = Color(0xFFB7C9FF), style = MaterialTheme.typography.titleSmall)
                    requestLines.toList().takeLast(200).asReversed().drop(nativeRequestPageIndex * 50).take(50).forEach { line -> Text(line, color = Color.LightGray, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp)) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { nativeRequestPageIndex = (nativeRequestPageIndex - 1).coerceAtLeast(0) }, enabled = nativeRequestPageIndex > 0) { Text("上一页") }
                        TextButton(onClick = { nativeRequestPageIndex = (nativeRequestPageIndex + 1).coerceAtMost(3) }, enabled = nativeRequestPageIndex < 3 && requestLines.size > (nativeRequestPageIndex + 1) * 50) { Text("下一页") }
                    }
                }
                if (panel == "Elements" && selectedElementSelector.isNotBlank()) {
                    TextButton(onClick = { copyToClipboard("选中 DOM 节点", PageContextBuilder.redactHtmlSnapshot((listOf("Selector: ${PageContextBuilder.redact(selectedElementSelector)}") + selectedElementLines).joinToString("\n"))) }) { Text("复制选中节点") }
                    OutlinedButton(onClick = {
                        val selector = JSONObject.quote(selectedElementSelector)
                        (activeWebView() ?: browser).evaluateJavascript("(function(){document.querySelectorAll('[data-wf-selected]').forEach(e=>{e.style.outline=e.dataset.wfOldOutline||'';delete e.dataset.wfSelected;delete e.dataset.wfOldOutline});const e=document.querySelector($selector);if(e){e.dataset.wfOldOutline=e.style.outline;e.dataset.wfSelected='1';e.style.outline='3px solid #ffb84d';e.scrollIntoView({block:'center',behavior:'smooth'})}})()", null)
                        this@MainActivity.panel = "Browser"
                    }) { Text("在页面中定位并高亮") }
                }
                if (panel == "Archives") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { verifyLastArchive() }, enabled = lastArchiveFile?.isFile == true) { Text("校验") }
                        OutlinedButton(onClick = { diagnoseLastArchive() }, enabled = lastArchiveFile?.isFile == true && !archiveTaskRunning) { Text("资源诊断") }
                        OutlinedButton(onClick = { previewLastArchive() }, enabled = lastArchiveFile?.isFile == true && !archiveTaskRunning) { Text("离线预览") }
                        Button(onClick = { exportLastArchive() }, enabled = lastArchiveFile?.isFile == true) { Text("导出 ZIP") }
                        OutlinedButton(onClick = { exportSingleFileHtml() }, enabled = lastArchiveFile?.isFile == true) { Text("单文件 HTML") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { exportCurrentHtmlSnapshot() }, enabled = sourceLines.isNotEmpty()) { Text("导出 HTML 快照") }
                        OutlinedButton(onClick = { exportCurrentMhtml() }, enabled = offlinePreviewUrl == null && activeWebView()?.url?.startsWith("http") == true) { Text("导出 MHTML") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { enqueueCurrentPage() }, enabled = !archiveTaskRunning && activeWebView()?.url?.startsWith("http") == true) { Text("加入队列") }
                        OutlinedButton(onClick = { runNextQueuedTask() }, enabled = !archiveTaskRunning && taskStore.nextQueued() != null) { Text("运行队列") }
                    }
                    if (taskLines.isNotEmpty()) {
                        OutlinedButton(onClick = { retryLatestFailedTask() }, enabled = !archiveTaskRunning && taskStore.list().any { it.status == "FAILED" || it.status == "INTERRUPTED" }) { Text("重试最近失败/中断任务") }
                    }
                    if (archiveTaskRunning) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                if (archiveTaskPaused) archiveTaskControl?.resume() else archiveTaskControl?.pause()
                                archiveTaskPaused = !archiveTaskPaused
                                activeTaskId?.let { id -> taskStore.update(id) { it.copy(status = if (archiveTaskPaused) "PAUSED" else "RUNNING", updatedAt = System.currentTimeMillis()) } }
                                refreshTaskLines()
                                archiveProgress = if (archiveTaskPaused) "任务已暂停（当前网络请求结束后生效）" else "任务继续运行"
                            }) { Text(if (archiveTaskPaused) "继续" else "暂停") }
                            OutlinedButton(onClick = {
                                archiveTaskControl?.cancel()
                                activeTaskId?.let { id -> taskStore.update(id) { it.copy(status = "CANCELLED", updatedAt = System.currentTimeMillis(), error = "用户取消") } }
                                refreshTaskLines()
                                archiveProgress = "正在取消任务…"
                            }) { Text("取消") }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            val visibleLines = if (panel == "Sources" && sourceQuery.isNotBlank()) lines.filter { it.contains(sourceQuery, true) } else lines
            val pageLines = visibleLines.drop(contentPageIndex * 50).take(50)
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${visibleLines.size} 条 · 第 ${contentPageIndex + 1}/${maxOf(1, (visibleLines.size + 49) / 50)} 页", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    Row {
                        TextButton(onClick = { contentPageIndex = (contentPageIndex - 1).coerceAtLeast(0) }, enabled = contentPageIndex > 0) { Text("上一页") }
                        TextButton(onClick = { contentPageIndex = (contentPageIndex + 1).coerceAtMost(((visibleLines.size - 1).coerceAtLeast(0)) / 50) }, enabled = (contentPageIndex + 1) * 50 < visibleLines.size) { Text("下一页") }
                    }
                }
            }
            items(pageLines) { line -> Text(line, color = Color(0xFFE1E4EF), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) }
        }
    }

    private fun startArchive(existingTaskId: String? = null, sourceView: WebView? = null) {
        if (archiveTaskRunning) return
        val targetView = sourceView ?: activeWebView() ?: browser
        val url = targetView.url?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return
        val queuedTask = existingTaskId?.let { id -> taskStore.list().firstOrNull { it.id == id } }
        if (existingTaskId != null && (queuedTask == null || queuedTask.pageUrl != url)) {
            archiveProgress = "归档目标已变化，已阻止错误页面归档"
            return
        }
        val collector = WebArchiveCollector(this@MainActivity)
        val control = ArchiveTaskControl()
        archiveTaskControl = control
        val task = existingTaskId?.let { id -> taskStore.update(id) { it.copy(status = "RUNNING", updatedAt = System.currentTimeMillis(), error = null) } } ?: taskStore.create(url)
        val taskId = task.id
        activeTaskId = taskId
        refreshTaskLines()
        archiveTaskRunning = true
        archiveTaskPaused = false
        archiveProgress = "正在读取网页并建立资源队列…"
        collector.capture(targetView, url, onProgress = { progress ->
            runOnUiThread {
                if (isFinishing || isDestroyed || activeTaskId != taskId) return@runOnUiThread
                archiveProgress = "已处理 ${progress.processed} · 已保存 ${progress.saved} · 待处理 ${progress.pending} · ${progress.totalBytes / 1024} KB\n${progress.currentUrl.take(140)}"
                taskStore.update(taskId) { it.copy(processed = progress.processed, saved = progress.saved, pending = progress.pending, totalBytes = progress.totalBytes, updatedAt = System.currentTimeMillis()) }
                refreshTaskLines()
            }
        }, control = control) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed || activeTaskId != taskId) return@runOnUiThread
                val archive = result.archive
                archiveTaskRunning = false
                archiveTaskPaused = false
                archiveTaskControl = null
                val finalStatus = if (archive != null) "COMPLETED" else if (result.cancelled) "CANCELLED" else "FAILED"
                taskStore.update(taskId) { it.copy(status = finalStatus, updatedAt = System.currentTimeMillis(), archivePath = archive?.absolutePath, error = if (archive == null && !result.cancelled) result.message else null) }
                activeTaskId = null
                refreshTaskLines()
                archiveProgress = if (archive != null) "归档任务完成" else if (result.cancelled) "归档任务已取消" else "归档任务失败"
                if (archive != null && archive.isFile) {
                    lastArchiveFile = archive
                    archiveStatus = "最近归档：${archive.name} · ${archive.length() / 1024} KB"
                    val entries = ArchiveLibrary(this@MainActivity).list().take(20)
                    archiveLines.clear()
                    archiveLines.addAll(entries.map { "${it.fileName} · ${it.fileBytes / 1024} KB · ${it.pageUrl}" })
                }
                val detail = archive?.absolutePath?.let { "\n$it" }.orEmpty()
                android.widget.Toast.makeText(this@MainActivity, result.message + detail, android.widget.Toast.LENGTH_LONG).show()
                if (!result.cancelled && taskStore.nextQueued() != null) browser.postDelayed({ runNextQueuedTask() }, 800)
            }
        }
    }

    private fun refreshTaskLines() {
        if (!::taskStore.isInitialized) return
        taskLines.clear()
        taskLines.addAll(taskStore.list().take(20).map { task ->
            val time = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(task.updatedAt))
            "$time · ${task.status} · ${task.saved}/${task.processed} 已保存 · ${task.pageUrl.take(100)}${task.error?.let { " · $it" } ?: ""}"
        })
    }

    private fun enqueueCurrentPage() {
        val url = activeWebView()?.url?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return
        taskStore.enqueue(url)
        refreshTaskLines()
        archiveProgress = "已加入归档队列：$url"
    }

    private fun runNextQueuedTask() {
        if (archiveTaskRunning) return
        val task = taskStore.nextQueued() ?: return
        if (browser.url != task.pageUrl) {
            queuedTaskId = task.id
            offlinePreviewUrl = null
            browser.loadUrl(task.pageUrl)
            archiveProgress = "正在加载队列任务：${task.pageUrl}"
        } else {
            startArchive(task.id, browser)
        }
    }

    private fun retryLatestFailedTask() {
        val retryable = taskStore.list().firstOrNull { it.status in setOf("FAILED", "INTERRUPTED") } ?: return
        val target = retryable.pageUrl
        offlinePreviewUrl = null
        archiveProgress = "正在重试原任务：$target"
        if (browser.url == target) {
            startArchive(retryable.id, browser)
        } else {
            queuedTaskId = retryable.id
            browser.loadUrl(target)
        }
    }

    private fun getPreviewWebView(): WebView {
        return previewWebView ?: WebView(this).also { view ->
            view.settings.javaScriptEnabled = true
            view.settings.domStorageEnabled = true
            view.settings.allowFileAccess = true
            view.settings.allowContentAccess = false
            view.settings.allowFileAccessFromFileURLs = false
            view.settings.allowUniversalAccessFromFileURLs = false
            view.settings.blockNetworkLoads = true
            view.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val scheme = request?.url?.scheme?.lowercase() ?: return null
                    if (scheme == "http" || scheme == "https") {
                        return WebResourceResponse("text/plain", "UTF-8", 403, "Offline preview blocks network", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
                    }
                    return null
                }
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val scheme = request?.url?.scheme?.lowercase()
                    return scheme == "http" || scheme == "https"
                }
            }
            previewWebView = view
        }
    }

    private fun previewLastArchive() {
        val archive = lastArchiveFile?.takeIf { it.isFile } ?: return
        archiveProgress = "正在安全解压归档…"
        Thread {
            val result = runCatching {
                val folder = File(cacheDir, "offline-preview-${archive.nameWithoutExtension}")
                val index = OfflineArchivePreview.extract(archive, folder)
                val diagnostics = OfflineResourceDiagnostics.scan(folder)
                val mapping = ArchiveResourceMapDiagnostics.scan(folder)
                val references = ArchiveReferenceIntegrityDiagnostics.scan(folder)
                File(folder, "offline-diagnostics.md").writeText(diagnostics.toMarkdown() + "\n\n" + mapping.toMarkdown() + "\n\n" + references.toMarkdown(), Charsets.UTF_8)
                Triple(index, diagnostics, mapping to references)
            }
            runOnUiThread {
                result.onSuccess { (index, diagnostics, reports) ->
                    val (mapping, references) = reports
                    offlinePreviewUrl = index.toURI().toString()
                    pageTitle = "Offline preview"
                    archiveProgress = "离线预览已打开：${archive.name}；扫描 ${diagnostics.scannedDocuments} 个文档，缺失 ${diagnostics.missingLocal.size} 个本地引用；资源映射缺失 ${mapping.missingMappedFiles.size} 项；引用完整性缺失 ${references.missingLocal.size} 项，报告已写入预览目录。"
                    panel = "Browser"
                }.onFailure { error ->
                    archiveProgress = "离线预览失败：${error.message}"
                    android.widget.Toast.makeText(this, archiveProgress, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun diagnoseLastArchive() {
        val archive = lastArchiveFile?.takeIf { it.isFile } ?: return
        archiveStatus = "正在分析离线资源引用…"
        Thread {
            val result = runCatching {
                val folder = File(cacheDir, "offline-diagnostics-${archive.nameWithoutExtension}")
                OfflineArchivePreview.extract(archive, folder)
                val report = OfflineResourceDiagnostics.scan(folder)
                val mapping = ArchiveResourceMapDiagnostics.scan(folder)
                val references = ArchiveReferenceIntegrityDiagnostics.scan(folder)
                File(folder, "offline-diagnostics.md").writeText(report.toMarkdown() + "\n\n" + mapping.toMarkdown() + "\n\n" + references.toMarkdown(), Charsets.UTF_8)
                Triple(report, mapping, references)
            }
            runOnUiThread {
                result.onSuccess { reports ->
                    val (report, mapping, references) = reports
                    archiveStatus = "离线资源诊断：扫描 ${report.scannedDocuments} 个 HTML/CSS 文档，本地引用 ${report.localReferences} 个，缺失 ${report.missingLocal.size} 个；映射缺失 ${mapping.missingMappedFiles.size} 个；HTML/CSS/JS 引用完整性缺失 ${references.missingLocal.size} 个。"
                    val details = (report.missingLocal + mapping.missingMappedFiles + mapping.unsafePaths + references.missingLocal).take(5).joinToString("\n")
                    android.widget.Toast.makeText(this, archiveStatus + if (details.isNotEmpty()) "\n" + details else "", android.widget.Toast.LENGTH_LONG).show()
                }.onFailure { error ->
                    archiveStatus = "资源诊断失败：${error.message}"
                    android.widget.Toast.makeText(this, archiveStatus, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun verifyLastArchive() {
        val archive = lastArchiveFile ?: return
        archiveStatus = "正在校验 ${archive.name} …"
        Thread {
            val result = ArchiveIntegrityChecker.check(archive)
            runOnUiThread {
                archiveStatus = result.message
                val detail = buildString {
                    if (result.missingAssets.isNotEmpty()) append("\n缺失：").append(result.missingAssets.take(8).joinToString())
                    if (result.hashMismatches.isNotEmpty()) append("\n哈希异常：").append(result.hashMismatches.take(8).joinToString())
                }
                android.widget.Toast.makeText(this, result.message + detail, android.widget.Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun exportLastArchive() {
        val archive = lastArchiveFile?.takeIf { it.isFile } ?: return
        exportArchiveLauncher.launch(archive.name)
    }

    private fun exportSingleFileHtml() {
        val archive = lastArchiveFile?.takeIf { it.isFile } ?: return
        archiveStatus = "正在生成单文件 HTML…"
        Thread {
            val result = runCatching { SingleFileHtmlExporter.build(archive) }
            runOnUiThread {
                result.onSuccess { built ->
                    pendingSingleFileHtml = built.html
                    archiveStatus = "单文件 HTML：嵌入 ${built.embeddedResources} 项，跳过/未解析 ${built.skippedReferences} 项，数据 ${built.embeddedBytes / 1024} KB"
                    exportSingleFileLauncher.launch("webforge-single-${System.currentTimeMillis()}.html")
                }.onFailure { error ->
                    archiveStatus = "单文件 HTML 生成失败：${error.message}"
                    android.widget.Toast.makeText(this, archiveStatus, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun exportCurrentHtmlSnapshot() {
        if (sourceLines.isEmpty()) {
            android.widget.Toast.makeText(this, "当前页面尚无 HTML 快照，请等待页面加载完成", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        pendingHtmlSnapshot = sourceLines.joinToString("\n")
        val name = "webforge-${System.currentTimeMillis()}.html"
        exportHtmlLauncher.launch(name)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun exportCurrentMhtml() {
        if (!::browser.isInitialized || offlinePreviewUrl != null) return
        val targetView = activeWebView() ?: browser
        if (targetView.url?.startsWith("http://") != true && targetView.url?.startsWith("https://") != true) return
        val folder = File(cacheDir, "exports").apply { mkdirs() }
        val target = File(folder, "webforge-${System.currentTimeMillis()}.mhtml")
        archiveStatus = "正在生成 MHTML…"
        targetView.saveWebArchive(target.absolutePath, false) { savedPath ->
            runOnUiThread {
                val saved = savedPath?.let(::File)?.takeIf { it.isFile }
                if (saved == null) {
                    target.delete()
                    archiveStatus = "MHTML 生成失败：WebView 未返回归档文件"
                    android.widget.Toast.makeText(this, archiveStatus, android.widget.Toast.LENGTH_LONG).show()
                } else {
                    pendingMhtmlFile = saved
                    exportMhtmlLauncher.launch(saved.name)
                    archiveStatus = "MHTML 已生成，等待选择保存位置"
                }
            }
        }
    }

    override fun onDestroy() {
        activityTearingDown = true
        activeTaskId?.let { id ->
            taskStore.update(id) {
                if (it.status == "RUNNING" || it.status == "PAUSED") {
                    it.copy(status = "INTERRUPTED", updatedAt = System.currentTimeMillis(), error = "页面关闭或应用退出；需重新加载网页后重试")
                } else it
            }
        }
        activeTaskId = null
        queuedTaskId = null
        archiveTaskControl?.cancel()
        if (::mcpServer.isInitialized) mcpServer.stop()
        pageSnapshotQueue.clear()
        while (popupWindows.isNotEmpty()) closePopupWindow(popupWindows.last())
        if (::browser.isInitialized) { browser.stopLoading(); webViewOrigins.remove(browser); browser.webChromeClient = null; browser.webViewClient = WebViewClient(); browser.destroy() }
        previewWebView?.let { it.stopLoading(); it.destroy() }
        pendingMhtmlFile?.delete()
        pendingMhtmlFile = null
        pendingHtmlSnapshot = null
        pendingSingleFileHtml = null
        super.onDestroy()
    }

    private fun activeWebView(): WebView? =
        popupWindows.lastOrNull() ?: if (offlinePreviewUrl != null) previewWebView else if (::browser.isInitialized) browser else null

    private fun createPopupWindow(isUserGesture: Boolean, resultMsg: android.os.Message?, sourceView: WebView?): Boolean {
        val parentView = sourceView ?: return false
        // about:blank and blob: documents inherit the creator's effective origin.
        val parentOrigin = webViewOrigins[parentView] ?: SiteOrigin.fromUrl(parentView.url)
        val inheritedPolicy = sitePolicyStore.get(parentOrigin ?: parentView.url)
        val transport = resultMsg?.obj as? WebView.WebViewTransport
        if (!PopupWindowLifecycle.canCreate(isUserGesture, inheritedPolicy.popupsEnabled, popupWindows.size, transport != null)) return false
        val popupTransport = transport ?: return false
        val popup = WebView(this).apply {
            settings.javaScriptEnabled = inheritedPolicy.javaScriptEnabled
            settings.domStorageEnabled = inheritedPolicy.domStorageEnabled
            settings.loadsImagesAutomatically = inheritedPolicy.imagesEnabled
            settings.mediaPlaybackRequiresUserGesture = inheritedPolicy.mediaPlaybackRequiresUserGesture
            settings.safeBrowsingEnabled = true
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.javaScriptCanOpenWindowsAutomatically = inheritedPolicy.popupsEnabled
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setSupportMultipleWindows(inheritedPolicy.popupsEnabled)
        }
        popup.addJavascriptInterface(ConsoleBridge(
            logSink = { line -> runOnUiThread { appendBounded(consoleLines, line, 500) } },
            networkSink = { entry -> enqueueNetworkEntry(entry) },
            elementSink = { selector, summary -> runOnUiThread {
                selectedElementSelector = selector
                selectedElementLines.clear()
                selectedElementLines.addAll(summary.lines().take(12))
            } }
        ), "WebForgeBridge")
        popup.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val handledExternally = handleExternalNavigation(uri, view)
                if (!handledExternally && request.isForMainFrame) applySitePolicy(view, uri.toString())
                return handledExternally
            }
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                if (routeGoogleOAuthFromPageStart(view, url)) return
                if (view === activeWebView()) { latestHtmlSnapshot = ""; latestHtmlCharacters = 0; latestHtmlTruncated = false; sourceLines.clear(); elementLines.clear(); selectedElementLines.clear(); selectedElementSelector = "" }
                applySitePolicy(view, url)
                if (popupWindows.lastOrNull() === view) popupUrl = url.orEmpty()
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                if (popupWindows.lastOrNull() === view) popupUrl = url ?: popupUrl
                if (view != null) applyCssPolicy(view, sitePolicyStore.get(url ?: view.url).cssEnabled)
                if ((panel == "Network" || panel == "Elements") && view?.settings?.javaScriptEnabled == true) installPageInstrumentation(view)
                if (view === activeWebView() && (panel == "Site" || panel == "Sources" || panel == "Elements" || panel == "AI Tools")) refreshPageDiagnostics(view)
            }
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (view != null && request != null && shouldBlockSiteResource(view, request)) return blockedResourceResponse()
                if (captureNativeRequests) request?.let {
                    val safeHeaders = it.requestHeaders.keys.filterNot { key -> key.equals("cookie", true) || key.equals("authorization", true) }
                        .take(12).joinToString(",")
                    val pageOrigin = view?.let { webViewOrigins[it] }.orEmpty()
                    val line = "[origin=$pageOrigin] ${it.method} ${it.url} ${if (it.isForMainFrame) "[document]" else "[resource]"} headers=$safeHeaders"
                    enqueueRequestLine(line)
                }
                return null
            }
            override fun onLoadResource(view: WebView?, url: String?) {
                val dedupeKey = "${view?.let { System.identityHashCode(it) } ?: 0}|$url"
                if (captureNativeRequests && url != null && requestUrlSeen.add(dedupeKey)) {
                    if (requestUrlSeen.size > 1000) requestUrlSeen.remove(requestUrlSeen.first())
                    enqueueRequestLine("[origin=${view?.let { webViewOrigins[it] }.orEmpty()}] LOAD $url")
                }
            }
        }
        popup.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean =
                createPopupWindow(isUserGesture, resultMsg, view)
            override fun onPermissionRequest(request: PermissionRequest?) { request?.deny() }
            override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: android.webkit.GeolocationPermissions.Callback?) { callback?.invoke(origin, false, false) }
            override fun onCloseWindow(window: WebView?) {
                window?.let(::closePopupWindow)
            }
            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (popupWindows.lastOrNull() === view) popupTitle = title?.take(160) ?: "新窗口"
            }
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                appendBounded(consoleLines, message.messageLevel().toString() + ": " + message.message() + " (" + message.sourceId() + ":" + message.lineNumber() + ")", 500)
                return true
            }
        }
        popupWindows.add(popup)
        applySitePolicy(popup, parentOrigin ?: parentView.url)
        popupTitle = "新窗口"
        popupUrl = "about:blank"
        popupTransport.webView = popup
        resultMsg?.sendToTarget()
        return true
    }

    private fun closePopupWindow(window: WebView) {
        val index = popupWindows.indexOf(window)
        val closeOrder = PopupWindowLifecycle.closeIndices(popupWindows.size, index) ?: return
        for (i in closeOrder) {
            val closing = popupWindows.removeAt(i)
            runCatching {
                (closing.parent as? android.view.ViewGroup)?.removeView(closing)
                closing.stopLoading()
                webViewOrigins.remove(closing)
                closing.webChromeClient = null
                closing.webViewClient = WebViewClient()
                closing.destroy()
            }
        }
        val parent = popupWindows.lastOrNull()
        val active = parent ?: if (::browser.isInitialized) browser else null
        popupUrl = parent?.url ?: (if (::browser.isInitialized) browser.url else null) ?: pageUrl
        popupTitle = parent?.title ?: pageTitle
        latestHtmlSnapshot = ""
        latestHtmlCharacters = 0
        latestHtmlTruncated = false
        sourceLines.clear()
        elementLines.clear()
        selectedElementLines.clear()
        selectedElementSelector = ""
        if (active != null && !activityTearingDown && !isFinishing && !isDestroyed) {
            applySitePolicy(active, active.url)
            if (panel == "Site" || panel == "Sources" || panel == "Elements" || panel == "AI Tools") refreshPageDiagnostics(active)
        }
    }

    private fun routeGoogleOAuthFromPageStart(view: WebView?, rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return false
        if (!GoogleOAuthUrlPolicy.isGoogleAuthorizationUrl(uri.toString())) return false
        view?.stopLoading()
        openGoogleOAuthInBrowser(uri, view)
        return true
    }

    private fun handleExternalNavigation(uri: Uri, sourceView: WebView?): Boolean {
        if (GoogleOAuthUrlPolicy.isGoogleAuthorizationUrl(uri.toString())) {
            openGoogleOAuthInBrowser(uri, sourceView)
            return true
        }
        return when (uri.scheme?.lowercase(java.util.Locale.ROOT)) {
            "http", "https", "blob", "data" -> false
            "about" -> uri.toString() != "about:blank"
            "intent" -> {
                runCatching {
                    val intent = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME).apply {
                        component = null
                        addCategory(Intent.CATEGORY_BROWSABLE)
                    }
                    try {
                        startActivity(intent)
                    } catch (missing: android.content.ActivityNotFoundException) {
                        val fallback = intent.getStringExtra("browser_fallback_url")
                        if (!fallback.isNullOrBlank()) startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallback)))
                        else throw missing
                    }
                }.onFailure {
                    android.widget.Toast.makeText(this, "无法打开外部应用链接：" + it.message, android.widget.Toast.LENGTH_LONG).show()
                }
                true
            }
            "mailto", "tel", "sms", "smsto", "geo", "market" -> {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    .onFailure { android.widget.Toast.makeText(this, "无法处理此链接：" + it.message, android.widget.Toast.LENGTH_LONG).show() }
                true
            }
            else -> true
        }
    }

    private fun openGoogleOAuthInBrowser(uri: Uri, sourceView: WebView? = null) {
        val opened = runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
            true
        }.getOrElse {
            android.widget.Toast.makeText(this, "无法打开系统浏览器：" + it.message, android.widget.Toast.LENGTH_LONG).show()
            false
        }
        if (opened) {
            if (sourceView != null && popupWindows.contains(sourceView)) closePopupWindow(sourceView)
            android.widget.Toast.makeText(
                this,
                "Google 授权已转到系统浏览器；返回后如原网页未同步登录，请刷新原网页",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun normalizeUrl(value: String): String {
        val input = value.trim()
        if (input.isEmpty()) return pageUrl
        val lower = input.lowercase(java.util.Locale.ROOT)
        return when {
            lower.startsWith("http://") || lower.startsWith("https://") -> input
            input.contains(" ") || !input.contains(".") ->
                "https://www.bing.com/search?q=" + java.net.URLEncoder.encode(input, "UTF-8")
            else -> "https://$input"
        }
    }
}

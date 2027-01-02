package dev.apkworkbench

import android.content.ContextWrapper
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow

import android.net.Uri
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.io.File
import dev.apkworkbench.runtime.engine.RuntimeHostProfile
import dev.apkworkbench.runtime.engine.RuntimeCaptureSelection
import dev.apkworkbench.runtime.engine.LiveViewPolicy
import dev.apkworkbench.runtime.importer.ApkCapabilityProfile
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.collectors.UsageAccess
import dev.apkworkbench.runtime.collectors.UsageStatsUsageCollector
import dev.apkworkbench.runtime.collectors.NetworkStatsUsageCollector
import dev.apkworkbench.runtime.collectors.PcapFileImporter
import dev.apkworkbench.runtime.collectors.LogcatFileImporter
import java.security.MessageDigest
import dev.apkworkbench.runtime.store.DatabaseRuntimeEventSink
import dev.apkworkbench.runtime.store.RuntimeEventDatabase
import dev.apkworkbench.runtime.store.ApkWorkbenchRepository
import dev.apkworkbench.runtime.store.StoredToolBatch
import dev.apkworkbench.agent.ToolCallBatchParser
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import dev.apkworkbench.runtime.engine.RuntimeCompatibility
import dev.apkworkbench.runtime.importer.ApkImportInspector
import dev.apkworkbench.runtime.session.SandboxSessionManager
import dev.apkworkbench.runtime.store.StoredSandboxSession
import dev.apkworkbench.runtime.report.UnifiedReportExporter
import dev.apkworkbench.runtime.report.ExternalToolReport
import dev.apkworkbench.runtime.mcp.McpLocalServer
import dev.apkworkbench.agent.ParsedToolCall
import dev.apkworkbench.AgentToolRegistry
import org.json.JSONArray
import java.io.FileOutputStream

class ToolboxController(
    activity: ComponentActivity,
    /** Packages picked here are handed to the project store so every tool sees them. */
    private val onPackagePicked: (Uri) -> Unit = {}
) : ContextWrapper(activity) {

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun WorkbenchScreen(projectId: String?) {
        var selectedPage by remember { mutableStateOf("analysis") }
        var mcpEndpoint by remember { mutableStateOf<String?>(null) }
        var mcpToken by remember { mutableStateOf<String?>(null) }
        var mcpStatus by remember { mutableStateOf("MCP 服务尚未启动。") }
        var selectedName by remember { mutableStateOf("尚未打开 APK") }
        var currentArtifactSha by remember { mutableStateOf<String?>(null) }
        var reportEvents by remember { mutableStateOf(emptyList<dev.apkworkbench.runtime.model.RuntimeEvent>()) }
        var reportEventTotal by remember { mutableStateOf(0L) }
        var batchHistory by remember { mutableStateOf(emptyList<StoredToolBatch>()) }
        var batchHistoryReady by remember { mutableStateOf(false) }
        var sandboxStatus by remember { mutableStateOf("尚未创建分析会话。") }
        var sandboxSessions by remember { mutableStateOf<List<StoredSandboxSession>>(emptyList()) }
        var activeSandboxConfig by remember { mutableStateOf<SandboxSessionConfig?>(null) }
        var apkProfile by remember { mutableStateOf<ApkCapabilityProfile?>(null) }
        var captureSelection by remember { mutableStateOf(RuntimeCaptureSelection()) }
        val configuration = LocalConfiguration.current
        val liveViewDecision = apkProfile?.let { profile ->
            LiveViewPolicy.evaluate(profile.fileSizeBytes, configuration.smallestScreenWidthDp, guestDisplayAdapterAvailable = false)
        }
        var usageCollectionStatus by remember { mutableStateOf("UsageStats 尚未启动。") }
        var networkCollectionStatus by remember { mutableStateOf("NetworkStats 尚未启动。") }
        var pcapImportStatus by remember { mutableStateOf("尚未导入 PCAP 文件。") }
        var logcatImportStatus by remember { mutableStateOf("尚未导入 ADB Logcat 文件。") }
        var snapshotStatus by remember { mutableStateOf("尚未保存静态分析快照。") }
        var usageEvents by remember { mutableStateOf(emptyList<dev.apkworkbench.runtime.model.RuntimeEvent>()) }
        var entries by remember { mutableStateOf<List<String>>(emptyList()) }
        var report by remember { mutableStateOf("选择一个 APK、DEX、JSON 或 XML 文件开始分析。") }
        var endpoints by remember { mutableStateOf<List<String>>(emptyList()) }
        var busy by remember { mutableStateOf(false) }
        var testing by remember { mutableStateOf(false) }
        var agentTool by remember { mutableStateOf("get_analysis_summary") }
        var agentArgs by remember { mutableStateOf("{}") }
        var agentOutput by remember { mutableStateOf("工具执行结果会显示在这里。") }
        var dictionaryInput by remember { mutableStateOf("") }
        var dictionaryOutput by remember { mutableStateOf("") }
        var dictionaryDirection by remember { mutableStateOf("auto") }
        var importedUri by remember { mutableStateOf<Uri?>(null) }
        var selectedOperation by remember { mutableStateOf("xml_decode") }
        var operationFind by remember { mutableStateOf("") }
        var operationReplace by remember { mutableStateOf("") }
        var operationOutput by remember { mutableStateOf("操作结果会显示在这里。") }
        var operationMenuOpen by remember { mutableStateOf(false) }
        var pendingOutput by remember { mutableStateOf<File?>(null) }
        var keyStoreUri by remember { mutableStateOf<Uri?>(null) }
        var keyStorePassword by remember { mutableStateOf("") }
        var signingKeyPassword by remember { mutableStateOf("") }
        var signingAlias by remember { mutableStateOf("") }
        val operationOptions = listOf(
            "apk_sign" to "APK 签名（JKS / PKCS12）",
            "xml_decode" to "XML 翻译模式（解码 Manifest）",
            "xml_format" to "XML 格式化",
            "xml_batch_replace" to "XML 批量替换（文本 XML）",
            "apk_optimize" to "APK 优化（ZIP 重打包）",
            "apk_coexist" to "APK 共存改包分析",
            "res_obfuscate" to "RES 资源混淆映射",
            "res_shrink" to "RES 资源精简分析",
            "data_reuse" to "数据复用优化分析",
            "res_deobfuscate" to "RES 反资源混淆映射",
            "signature_audit" to "APK 签名审计",
            "signature_bypass" to "签名校验保护说明",
            "dex_strings" to "DEX 字符串静态恢复",
            "dex_obfuscation" to "DEX 混淆对抗审计",
            "dex_repartition" to "DEX 重新划分分析",
            "logging_template" to "注入日志记录（自有源码模板）",
            "provider_template" to "注入 FileProvider（自有源码模板）"
        )
        val endpointStatus = remember { mutableStateMapOf<String, String>() }
        val scope = rememberCoroutineScope()
        val pageStateHolder = rememberSaveableStateHolder()
        val usageCollector = remember { UsageStatsUsageCollector(applicationContext) }
        val networkStatsCollector = remember { NetworkStatsUsageCollector(applicationContext) }
        val repository = remember { ApkWorkbenchRepository(applicationContext) }
        val runtimeEventDatabase = remember(repository) { repository.runtimeEvents }
        val toolBatchHistoryStore = remember(repository) { repository.toolBatches }
        val buildAgentContext: (String?, String?) -> AgentToolRegistry.Context = { artifactSha256, requestedSessionId ->
            val activeSessionId = requestedSessionId
            val snapshot = artifactSha256?.let { runtimeEventDatabase.getAnalysisSnapshot(it) }
            AgentToolRegistry.Context(
                fileName = snapshot?.displayName ?: "未绑定 APK",
                report = snapshot?.report ?: "",
                entries = snapshot?.entries ?: emptyList(),
                endpoints = snapshot?.endpoints ?: emptyList(),
                runtimeSessions = runtimeEventDatabase.listSessions(1000),
                runtimeEvents = emptyList(),
                activeSessionId = activeSessionId,
                runtimeEventSequence = activeSessionId?.let { sessionId ->
                    {
                        sequence {
                            var offset = 0
                            while (true) {
                                val page = runtimeEventDatabase.listEvents(sessionId, 2000, offset)
                                if (page.isEmpty()) break
                                yieldAll(page)
                                offset += page.size
                            }
                        }
                    }
                },
                runtimeEventCount = activeSessionId?.let { runtimeEventDatabase.countEvents(it) } ?: 0L,
                runtimeEventSequenceForSession = { sessionId ->
                    sequence {
                        var offset = 0
                        while (true) {
                            val page = runtimeEventDatabase.listEvents(sessionId, 2000, offset)
                            if (page.isEmpty()) break
                            yieldAll(page)
                            offset += page.size
                        }
                    }
                },
                runtimeEventCountForSession = { sessionId -> runtimeEventDatabase.countEvents(sessionId) }
            )
        }
        val mcpServer = remember {
            McpLocalServer(
                toolsProvider = { AgentToolRegistry.mcpToolsJson() },
                callHandler = { name, args ->
                    if (name == "run_apk_operation") JSONObject().put("ok", false).put("error", "Mutating tools are disabled on the MCP endpoint.")
                    else AgentToolRegistry.execute(name, args.toString(), buildAgentContext(activeSandboxConfig?.target?.apkSha256 ?: currentArtifactSha, activeSandboxConfig?.sessionId))
                }
            )
        }
        val usageEventSink = remember { DatabaseRuntimeEventSink(runtimeEventDatabase) }
        val updateCaptureSelection: (RuntimeCaptureSelection) -> Unit = { updated ->
            captureSelection = updated
            activeSandboxConfig?.let { config ->
                scope.launch { withContext(Dispatchers.IO) { runtimeEventDatabase.saveCaptureSelection(config.sessionId, updated) } }
            }
        }
        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) {
                repository.recoverInterruptedToolBatches()
                toolBatchHistoryStore.listBatches()
            }.also {
                batchHistory = it
                batchHistoryReady = true
            }
        }
        DisposableEffect(usageCollector, networkStatsCollector, mcpServer, repository) {
            onDispose { usageCollector.stop(); networkStatsCollector.stop(); mcpServer.stop(); repository.close() }
        }
        LaunchedEffect(selectedPage, activeSandboxConfig?.sessionId, usageEvents.size, pcapImportStatus, logcatImportStatus) {
            if (selectedPage == "report_mcp") {
                val loaded = withContext(Dispatchers.IO) {
                    sandboxSessions = runtimeEventDatabase.listSessions()
                    val config = activeSandboxConfig
                    val total = config?.let { runtimeEventDatabase.countEvents(it.sessionId) } ?: 0L
                    val preview = config?.let { runtimeEventDatabase.listEvents(it.sessionId, 2000) }.orEmpty()
                    total to preview
                }
                reportEventTotal = loaded.first
                reportEvents = loaded.second
                batchHistory = withContext(Dispatchers.IO) { toolBatchHistoryStore.listBatches() }
            }
        }
        val outputSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { destination: Uri? ->
            val source = pendingOutput
            if (destination != null && source != null) {
                runCatching {
                    contentResolver.openOutputStream(destination)?.use { output -> source.inputStream().use { it.copyTo(output) } }
                }.onSuccess { operationOutput += "\n\n已导出到所选位置。" }
                    .onFailure { operationOutput += "\n\n导出失败：" + it.message }
            }
        }
        val keyStorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                runCatching {
                    contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                keyStoreUri = uri
            }
        }
        val pcapPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            val config = activeSandboxConfig
            if (uri != null) {
                if (config == null) {
                    pcapImportStatus = "请先创建分析会话，再导入 PCAP。"
                } else {
                    pcapImportStatus = "正在解析 PCAP…"
                    scope.launch {
                        val result = runCatching {
                            withContext(Dispatchers.IO) {
                                contentResolver.openInputStream(uri)?.use { input ->
                                    PcapFileImporter.import(input, config, usageEventSink)
                                } ?: error("无法打开所选 PCAP 文件。")
                            }
                        }
                        pcapImportStatus = result.fold(
                            onSuccess = { summary -> "导入完成：读取 ${summary.packetsRead} 个包；网络事件 ${summary.networkEvents}；DNS 查询 ${summary.dnsEvents}；不支持/跳过 ${summary.unsupportedPackets}。" },
                            onFailure = { error -> "导入失败：" + (error.message ?: error.javaClass.simpleName) }
                        )
                    }
                }
            }
        }
        val logcatPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            val config = activeSandboxConfig
            if (uri != null) {
                if (config == null) logcatImportStatus = "请先创建分析会话，再导入 Logcat。"
                else {
                    logcatImportStatus = "正在解析 Logcat…"
                    scope.launch {
                        val result = runCatching {
                            withContext(Dispatchers.IO) {
                                contentResolver.openInputStream(uri)?.use { LogcatFileImporter.import(it, config, usageEventSink) }
                                    ?: error("无法打开所选 Logcat 文件。")
                            }
                        }
                        logcatImportStatus = result.fold(
                            onSuccess = { s -> "导入完成：${s.linesRead} 行；事件 ${s.eventsWritten}；续行 ${s.continuationLines}；忽略 ${s.ignoredLines}。" },
                            onFailure = { e -> "导入失败：" + (e.message ?: e.javaClass.simpleName) }
                        )
                        usageEvents = withContext(Dispatchers.IO) { SandboxSessionManager(this@ToolboxController).listEvents(config.sessionId, 2000) }
                    }
                }
            }
        }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            val picked = uri?.let { dev.apkworkbench.hub.HubData(applicationContext).displayName(it).lowercase() }
            if (uri != null && listOf(".apk", ".apks", ".xapk", ".apkm", ".aab").any { picked!!.endsWith(it) }) {
                onPackagePicked(uri)
            } else if (uri != null) {
                runCatching {
                    contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                importedUri = uri
                busy = true
                endpointStatus.clear()
                scope.launch {
                    val result = withContext(Dispatchers.IO) { ApkAnalyzer.inspect(this@ToolboxController, uri) }
                    selectedName = result.name
                    entries = result.entries
                    report = result.report
                    endpoints = result.endpoints
                    val saved = withContext(Dispatchers.IO) {
                        runCatching {
                            val digest = MessageDigest.getInstance("SHA-256")
                            contentResolver.openInputStream(uri)?.buffered()?.use { input ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
                            } ?: error("无法重新读取文件以计算 SHA-256。")
                            val sha = digest.digest().joinToString("") { "%02x".format(it) }
                            runtimeEventDatabase.saveAnalysisSnapshot(sha, result.name, result.report, result.entries, result.endpoints)
                            sha
                        }
                    }
                    snapshotStatus = saved.fold(
                        onSuccess = {
                            currentArtifactSha = it
                            "静态快照已保存 · SHA-256 ${it.take(16)}…"
                        },
                        onFailure = { "分析完成，但快照保存失败：${it.message}" }
                    )
                    busy = false
                }
            }
        }
        // Opened from the project hub: continue with the same artifact instead of asking for it again.
        LaunchedEffect(projectId) {
            if (projectId == null) return@LaunchedEffect
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val data = dev.apkworkbench.hub.HubData(applicationContext)
                    val sha = data.store.load(projectId).sha256
                    Triple(sha, runtimeEventDatabase.getAnalysisSnapshot(sha), data.baseApk(projectId))
                }.getOrNull()
            } ?: return@LaunchedEffect
            val (sha, snapshot, source) = loaded
            if (snapshot != null) {
                currentArtifactSha = sha
                selectedName = snapshot.displayName
                report = snapshot.report
                entries = snapshot.entries
                endpoints = snapshot.endpoints
                importedUri = source?.let { Uri.fromFile(it) }
                snapshotStatus = "已从项目中心载入 · SHA-256 ${sha.take(16)}…"
            }
        }
        Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), topBar = {
            TabRow(selectedTabIndex = if (selectedPage == "analysis") 0 else 1) {
                Tab(selected = selectedPage == "analysis", onClick = { selectedPage = "analysis" }, text = { Text("分析与改包") })
                Tab(selected = selectedPage == "report_mcp", onClick = { selectedPage = "report_mcp" }, text = { Text("AI 工具 / MCP") })
            }
        }) { padding ->
            // The AI page scrolls itself; the analysis page is a long stack of cards and must scroll here.
            val analysisScroll = rememberScrollState()
            Column(
                Modifier.fillMaxSize().padding(padding)
                    .then(if (selectedPage == "analysis") Modifier.verticalScroll(analysisScroll) else Modifier)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (selectedPage == "report_mcp") {
                    pageStateHolder.SaveableStateProvider("report_mcp") {
                    ReportMcpWorkbench(
                        selectedName = selectedName,
                        staticReport = report,
                        entries = entries,
                        endpoints = endpoints,
                        runtimeEvents = reportEvents,
                        eventTotalCount = reportEventTotal,
                        sessions = sandboxSessions,
                        batchHistory = batchHistory,
                        batchHistoryReady = batchHistoryReady,
                        activeSessionId = activeSandboxConfig?.sessionId,
                        mcpEndpoint = mcpEndpoint,
                        mcpToken = mcpToken,
                        mcpStatus = mcpStatus,
                        toolSchemaJson = AgentToolRegistry.mcpToolsJson().toString(2),
                        onCopy = { value ->
                            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                                .setPrimaryClip(ClipData.newPlainText("APK Workbench", value))
                        },
                        onStartMcp = {
                            runCatching { mcpServer.start() }.onSuccess {
                                mcpEndpoint = it.url
                                mcpToken = it.bearerToken
                                mcpStatus = "本地 MCP 已启动，仅接受 127.0.0.1 连接；授权令牌已生成。"
                            }.onFailure { mcpStatus = "启动失败：" + (it.message ?: it.javaClass.simpleName) }
                        },
                        onStopMcp = {
                            mcpServer.stop()
                            mcpEndpoint = null
                            mcpToken = null
                            mcpStatus = "MCP 服务已停止，旧令牌已失效。"
                        },
                        onExecuteBatch = { calls, rawRequest ->
                            val output = withContext(Dispatchers.IO) {
                                val batchId = UUID.randomUUID().toString()
                                val format = runCatching { ToolCallBatchParser.parse(rawRequest).format }.getOrDefault("External AI")
                                toolBatchHistoryStore.createBatch(batchId, format, rawRequest, calls.mapIndexed { index, call ->
                                    (call.id.ifBlank { "$batchId-$index" }) to (call.name to call.argumentsJson)
                                }, activeSandboxConfig?.target?.apkSha256 ?: currentArtifactSha, activeSandboxConfig?.sessionId)
                                val context = buildAgentContext(activeSandboxConfig?.target?.apkSha256 ?: currentArtifactSha, activeSandboxConfig?.sessionId)
                                val advertisedTools = AgentToolRegistry.mcpToolsJson()
                                val allowedToolNames = (0 until advertisedTools.length())
                                    .mapNotNull { advertisedTools.optJSONObject(it)?.optString("name") }.toSet()
                                val results = JSONArray()
                                try {
                                    calls.forEachIndexed { index, call ->
                                        coroutineContext.ensureActive()
                                        toolBatchHistoryStore.markCallRunning(batchId, index)
                                        try {
                                            val result = if (call.name !in allowedToolNames) JSONObject().put("ok", false).put("error", "工具不在当前只读 MCP 清单中。")
                                                else AgentToolRegistry.execute(call.name, call.argumentsJson, context)
                                            if (result.has("ok") && !result.optBoolean("ok", true)) {
                                                toolBatchHistoryStore.failCall(batchId, index, result.optString("error", "Tool returned ok=false"))
                                            } else {
                                                toolBatchHistoryStore.completeCall(batchId, index, result.toString())
                                            }
                                            results.put(JSONObject().put("tool_call_id", call.id).put("name", call.name)
                                                .put("arguments", JSONObject(call.argumentsJson)).put("result", result))
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (error: Exception) {
                                            toolBatchHistoryStore.failCall(batchId, index, error.message ?: error.javaClass.simpleName)
                                            results.put(JSONObject().put("tool_call_id", call.id).put("name", call.name)
                                                .put("arguments", JSONObject(call.argumentsJson)).put("error", error.message ?: error.javaClass.simpleName))
                                        }
                                    }
                                } catch (cancelled: CancellationException) {
                                    toolBatchHistoryStore.finishBatch(batchId, results.toString())
                                    throw cancelled
                                }
                                val json = results.toString(2)
                                toolBatchHistoryStore.finishBatch(batchId, json)
                                json
                            }
                            batchHistory = withContext(Dispatchers.IO) { toolBatchHistoryStore.listBatches() }
                            output
                        },
                        onResumeBatch = { batchId ->
                            val output = withContext(Dispatchers.IO) {
                                val batch = toolBatchHistoryStore.listBatches(100).firstOrNull { it.batchId == batchId }
                                    ?: error("找不到要恢复的批量调用记录。")
                                val context = buildAgentContext(batch.artifactSha256, batch.sessionId)
                                val advertisedTools = AgentToolRegistry.mcpToolsJson()
                                val allowedToolNames = (0 until advertisedTools.length())
                                    .mapNotNull { advertisedTools.optJSONObject(it)?.optString("name") }.toSet()
                                val results = JSONArray()
                                val calls = toolBatchHistoryStore.listCalls(batchId)
                                calls.forEach { call ->
                                    if (call.status == "PENDING" || call.status == "FAILED") {
                                        coroutineContext.ensureActive()
                                        toolBatchHistoryStore.markCallRunning(batchId, call.ordinal)
                                        try {
                                            val result = if (call.toolName !in allowedToolNames) JSONObject().put("ok", false).put("error", "工具不在当前只读 MCP 清单中。")
                                                else AgentToolRegistry.execute(call.toolName, call.argumentsJson, context)
                                            if (result.has("ok") && !result.optBoolean("ok", true)) {
                                                toolBatchHistoryStore.failCall(batchId, call.ordinal, result.optString("error", "Tool returned ok=false"))
                                            } else {
                                                toolBatchHistoryStore.completeCall(batchId, call.ordinal, result.toString())
                                            }
                                        } catch (cancelled: CancellationException) { throw cancelled }
                                        catch (error: Exception) { toolBatchHistoryStore.failCall(batchId, call.ordinal, error.message ?: error.javaClass.simpleName) }
                                    }
                                }
                                val refreshed = toolBatchHistoryStore.listCalls(batchId)
                                refreshed.forEach { call ->
                                    val item = JSONObject().put("tool_call_id", call.callId).put("name", call.toolName)
                                        .put("arguments", JSONObject(call.argumentsJson)).put("status", call.status)
                                    call.resultJson?.let { item.put("result", JSONObject(it)) }
                                    call.error?.let { item.put("error", it) }
                                    results.put(item)
                                }
                                val json = results.toString(2)
                                toolBatchHistoryStore.finishBatch(batchId, json)
                                json
                            }
                            batchHistory = withContext(Dispatchers.IO) { toolBatchHistoryStore.listBatches() }
                            output
                        },
                        onRefreshBatchHistory = {
                            scope.launch { batchHistory = withContext(Dispatchers.IO) { toolBatchHistoryStore.listBatches() } }
                        },
                        onExport = { format, includeRaw, otherName, otherContent ->
                            scope.launch {
                                val output = withContext(Dispatchers.IO) {
                                    val config = activeSandboxConfig
                                    val session = config?.let { cfg ->
                                        runtimeEventDatabase.listSessions().firstOrNull { it.sessionId == cfg.sessionId }
                                    }
                                    val artifactSha = config?.target?.apkSha256 ?: currentArtifactSha
                                    val snapshot = artifactSha?.let { runtimeEventDatabase.getAnalysisSnapshot(it) }
                                    val eventCount = config?.let { runtimeEventDatabase.countEvents(it.sessionId) } ?: 0L
                                    val eventSequence: () -> Sequence<dev.apkworkbench.runtime.model.RuntimeEvent> = {
                                        sequence {
                                            val sessionId = config?.sessionId ?: return@sequence
                                            var offset = 0
                                            while (true) {
                                                val page = runtimeEventDatabase.listEvents(sessionId, 2000, offset)
                                                if (page.isEmpty()) break
                                                yieldAll(page)
                                                offset += page.size
                                            }
                                        }
                                    }
                                    val extension = if (format == "md") "md" else "json"
                                    val file = File(cacheDir, "apk-workbench-" + System.currentTimeMillis() + "." + extension)
                                    if (format == "tool-results") {
                                        file.writeText(otherContent, Charsets.UTF_8)
                                    } else {
                                        val extras = if (otherContent.isBlank()) emptyList() else listOf(ExternalToolReport(otherName, otherContent))
                                        FileOutputStream(file).use { stream ->
                                            val exporter = UnifiedReportExporter()
                                            if (format == "md") exporter.writeMarkdownPaged(stream, session, snapshot, eventCount, eventSequence, extras)
                                            else exporter.writeJsonPaged(stream, session, snapshot, eventCount, eventSequence, extras, includeRaw)
                                        }
                                    }
                                    file
                                }
                                pendingOutput = output
                                outputSaver.launch(output.name)
                            }
                        }
                    )
                    }
                } else {
                    Text("离线 Android 应用与游戏资源分析器", style = MaterialTheme.typography.titleMedium)
                Button(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy) { Text("打开文件") }
                Text(selectedName, style = MaterialTheme.typography.titleSmall)
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("动态分析沙箱 · 会话准备", style = MaterialTheme.typography.titleMedium)
                        Text("将选中的 APK 复制到应用私有会话目录，校验 SHA-256 并建立事件数据库记录。当前阶段不会执行目标 APK。", style = MaterialTheme.typography.bodySmall)
                        Button(
                            onClick = {
                                val uri = importedUri
                                if (uri == null) {
                                    sandboxStatus = "请先选择一个 APK 文件。"
                                } else {
                                    busy = true
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            runCatching {
                                                val imported = ApkImportInspector(this@ToolboxController).import(uri).getOrThrow()
                                                try {
                                                    val created = SandboxSessionManager(this@ToolboxController).create(
                                                        imported.localApk,
                                                        imported.target,
                                                        networkEnabled = false
                                                    ).getOrThrow()
                                                    created to imported.capabilityProfile
                                                } finally {
                                                    imported.localApk.delete()
                                                }
                                            }
                                        }
                                        val createdConfig = result.getOrNull()?.first?.config
                                        if (createdConfig != null) {
                                            currentArtifactSha = createdConfig.target.apkSha256
                                            val detectedProfile = result.getOrNull()?.second
                                            apkProfile = withContext(Dispatchers.IO) {
                                                detectedProfile?.let { runtimeEventDatabase.saveApkCapabilityProfile(createdConfig.target.apkSha256, it) }
                                                runtimeEventDatabase.getApkCapabilityProfile(createdConfig.target.apkSha256) ?: detectedProfile
                                            }
                                            captureSelection = withContext(Dispatchers.IO) {
                                                runtimeEventDatabase.getCaptureSelection(createdConfig.sessionId) ?: RuntimeCaptureSelection().also {
                                                    runtimeEventDatabase.saveCaptureSelection(createdConfig.sessionId, it)
                                                }
                                            }
                                            val snapshot = withContext(Dispatchers.IO) {
                                                runtimeEventDatabase.getAnalysisSnapshot(createdConfig.target.apkSha256)
                                            }
                                            if (snapshot != null) {
                                                selectedName = snapshot.displayName
                                                report = snapshot.report
                                                entries = snapshot.entries
                                                endpoints = snapshot.endpoints
                                                snapshotStatus = "已从共享工作区恢复静态分析 · SHA-256 ${snapshot.artifactSha256.take(16)}…"
                                            }
                                        }
                                        sandboxStatus = result.fold(
                                            onSuccess = {
                                                activeSandboxConfig = it.first.config
                                                apkProfile = it.second
                                                val host = RuntimeHostProfile.capture(this@ToolboxController)
                                                val abi = RuntimeCompatibility.assess(host, it.first.config.target.supportedAbis)
                                                "会话已创建：${it.first.config.sessionId}\n目标包：${it.first.config.target.packageName}\nSHA-256：${it.first.config.target.apkSha256}\n主机：${host.manufacturer} ${host.model} · API ${host.sdkInt}\n进程：${if (host.is64BitProcess) "64-bit" else "32-bit"} · ABI：${host.supportedAbis.joinToString()}\n目标 ABI 匹配：${abi.abiCompatibility}\n${abi.warnings.joinToString("\n")}\n网络：默认关闭。尚未启动虚拟化引擎。"
                                            },
                                            onFailure = { "创建失败：${it.message ?: it.javaClass.simpleName}" }
                                        )
                                        sandboxSessions = withContext(Dispatchers.IO) {
                                            SandboxSessionManager(this@ToolboxController).listSessions()
                                        }
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy && importedUri != null
                        ) { Text("导入并创建虚拟会话") }
                        Text(sandboxStatus, style = MaterialTheme.typography.bodySmall)
                        Text("APK 能力画像", style = MaterialTheme.typography.titleSmall)
                        Text(apkProfile?.summary() ?: "创建会话后读取安装包组件、SDK、DEX、Native 库与静态权限声明。", style = MaterialTheme.typography.bodySmall)
                        Text("本次采集内容（设置按会话保存）", style = MaterialTheme.typography.titleSmall)
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(checked = captureSelection.appLifecycle, onCheckedChange = { updateCaptureSelection(captureSelection.copy(appLifecycle = it)) })
                            Text("应用前后台活动 · UsageStats")
                        }
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(checked = captureSelection.uidNetworkStats, onCheckedChange = { updateCaptureSelection(captureSelection.copy(uidNetworkStats = it)) })
                            Text("UID 网络流量统计 · NetworkStats")
                        }
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(checked = captureSelection.offlineLogcatImport, onCheckedChange = { updateCaptureSelection(captureSelection.copy(offlineLogcatImport = it)) })
                            Text("导入离线 ADB Logcat")
                        }
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(checked = captureSelection.offlinePcapImport, onCheckedChange = { updateCaptureSelection(captureSelection.copy(offlinePcapImport = it)) })
                            Text("导入离线 PCAP 网络元数据")
                        }
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(checked = false, onCheckedChange = {}, enabled = false)
                            Text("Guest 实时画面 · 当前引擎未接入")
                        }
                        Text(liveViewDecision?.reason ?: "选择 APK 并创建会话后评估实时画面策略。", style = MaterialTheme.typography.bodySmall)
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(checked = false, onCheckedChange = {}, enabled = false)
                            Text("Java 方法 / JNI / 文件访问 Hook · 尚未实现")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                startActivity(UsageAccess.settingsIntent())
                                usageCollectionStatus = "已打开系统 Usage Access 设置；授权后返回并再次点击开始采集。"
                            }) { Text("授权 Usage Access") }
                            Button(
                                onClick = {
                                    val config = activeSandboxConfig
                                    if (config == null) {
                                        usageCollectionStatus = "请先导入 APK 并创建会话。"
                                    } else if (!UsageAccess.hasAccess(this@ToolboxController)) {
                                        startActivity(UsageAccess.settingsIntent())
                                        usageCollectionStatus = "尚未授权 Usage Access；请在系统设置中授权后再次点击。"
                                    } else {
                                        val result = usageCollector.start(config, usageEventSink)
                                        usageCollectionStatus = result.fold(
                                            onSuccess = { "UsageStats 采集已启动：仅观察系统报告的目标包活动可见性事件。" },
                                            onFailure = { "启动失败：${it.message ?: it.javaClass.simpleName}" }
                                        )
                                    }
                                },
                                enabled = activeSandboxConfig != null && captureSelection.appLifecycle
                            ) { Text("开始采集") }
                            OutlinedButton(onClick = {
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) { usageCollector.stop() }
                                    usageCollectionStatus = result.fold(
                                        onSuccess = { "UsageStats 采集已停止。" },
                                        onFailure = { "停止失败：${it.message ?: it.javaClass.simpleName}" }
                                    )
                                }
                            }) { Text("停止") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                val config = activeSandboxConfig
                                if (config != null) scope.launch {
                                    usageEvents = withContext(Dispatchers.IO) {
                                        SandboxSessionManager(this@ToolboxController).listEvents(config.sessionId, 2000)
                                    }
                                }
                            }, enabled = activeSandboxConfig != null) { Text("刷新采集事件") }
                        }
                        Text(usageCollectionStatus, style = MaterialTheme.typography.bodySmall)
                        Divider()
                        Text("NetworkStats · UID 网络流量", style = MaterialTheme.typography.titleSmall)
                        Text("仅统计已安装目标包 UID 的系统聚合流量，不提供域名、连接或载荷信息。", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    val config = activeSandboxConfig
                                    if (config == null) {
                                        networkCollectionStatus = "请先创建会话。"
                                    } else if (!UsageAccess.hasAccess(this@ToolboxController)) {
                                        startActivity(UsageAccess.settingsIntent())
                                        networkCollectionStatus = "尚未授权 Usage Access；授权后再次点击。"
                                    } else {
                                        val result = networkStatsCollector.start(config, usageEventSink)
                                        networkCollectionStatus = result.fold(
                                            onSuccess = { "NetworkStats 采集已启动；按 UID 汇总 Wi-Fi/移动网络计数。" },
                                            onFailure = { "启动失败：" + (it.message ?: it.javaClass.simpleName) }
                                        )
                                    }
                                },
                                enabled = activeSandboxConfig != null && captureSelection.uidNetworkStats
                            ) { Text("开始网络统计") }
                            OutlinedButton(onClick = {
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) { networkStatsCollector.stop() }
                                    networkCollectionStatus = result.fold(
                                        onSuccess = { "NetworkStats 采集已停止。" },
                                        onFailure = { "停止失败：" + (it.message ?: it.javaClass.simpleName) }
                                    )
                                }
                            }) { Text("停止网络统计") }
                        }
                        Text(networkCollectionStatus, style = MaterialTheme.typography.bodySmall)
                        Divider()
                        Text("PCAP 文件导入 · 离线包元数据", style = MaterialTheme.typography.titleSmall)
                        Text("选择已有抓包文件，解析 Ethernet / IPv4 / IPv6 / TCP / UDP 与 DNS 查询元数据；不保留载荷，也不把抓包自动归因给目标 APK。当前仅支持经典 PCAP，不支持 PCAPNG。", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = { pcapPicker.launch(arrayOf("*/*")) }, enabled = activeSandboxConfig != null && captureSelection.offlinePcapImport && !busy) { Text("导入 PCAP 文件") }
                        Text(pcapImportStatus, style = MaterialTheme.typography.bodySmall)
                        Divider()
                        Text("ADB Logcat · 离线日志导入", style = MaterialTheme.typography.titleSmall)
                        Text("选择 adb logcat -v threadtime 文本文件，提取时间、PID/TID、级别、Tag 和消息。年份按当前本地年份估算；PID 不会自动归因给目标 APK。", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = { logcatPicker.launch(arrayOf("text/*", "application/octet-stream", "*/*")) }, enabled = activeSandboxConfig != null && captureSelection.offlineLogcatImport && !busy) { Text("导入 Logcat 文件") }
                        Text(logcatImportStatus, style = MaterialTheme.typography.bodySmall)
                        Text(snapshotStatus, style = MaterialTheme.typography.bodySmall)

                        Text("说明：UsageStats 只记录系统可见的已安装目标包前后台活动事件；NetworkStats 是 UID 级系统历史统计；PCAP 事件来自用户导入的抓包文件。三者均不证明 APK 已在虚拟机中执行。", style = MaterialTheme.typography.bodySmall)
                        usageEvents.takeLast(10).reversed().forEach { event ->
                            Text(
                                "${event.action} · ${event.subject ?: event.packageName ?: "未知目标"}\n${event.timestampEpochMs} · ${event.collector}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (sandboxSessions.isNotEmpty()) {
                            Text("历史会话 · ${sandboxSessions.size}", style = MaterialTheme.typography.titleSmall)
                            sandboxSessions.take(5).forEach { session ->
                                Text(
                                    "${session.packageName} · ${session.state.name}\n${session.sessionId}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
                UnifiedEvidencePanel(context = this@ToolboxController, selectedApkName = selectedName, staticReport = report, endpoints = endpoints)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                // A full report is hundreds of thousands of characters; laying it out here froze the page.
                Card(Modifier.fillMaxWidth()) {
                    val shown = remember(report) { if (report.length <= 1200) report else report.take(1200) + "\n…\n（完整报告共 ${report.length} 字符，请到“项目 → 导出”预览或复制）" }
                    Text(shown, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                }

                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("AI Agent · 本地工具执行器", style = MaterialTheme.typography.titleMedium)
                        Text("已注册 ${AgentToolRegistry.toolNames().size} 个可调用工具；工具定义可导出为 OpenAI-compatible tools JSON。")
                        OutlinedTextField(value = agentTool, onValueChange = { agentTool = it },
                            label = { Text("工具名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(value = agentArgs, onValueChange = { agentArgs = it },
                            label = { Text("JSON 参数") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val activeUri = importedUri
                                agentOutput = "工具执行中…"
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        val context = AgentToolRegistry.Context(
                                            selectedName, report, entries, endpoints,
                                            operationExecutor = { operation, find, replace ->
                                                val uri = activeUri ?: error("请先导入 APK/XML 文件")
                                                val temp = File(cacheDir, "agent-operation-" + System.nanoTime() + "." + selectedName.substringAfterLast(".", "bin").replace(Regex("[^A-Za-z0-9]"), "").ifBlank { "bin" })
                                                try {
                                                    val stream = contentResolver.openInputStream(uri) ?: error("无法读取当前输入文件")
                                                    stream.use { source -> temp.outputStream().use { source.copyTo(it) } }
                                                    val operationResult = ApkTransformEngine.run(
                                                        this@ToolboxController, temp, operation, find, replace
                                                    )
                                                    JSONObject()
                                                        .put("ok", true)
                                                        .put("title", operationResult.title)
                                                        .put("report", operationResult.report)
                                                        .put("outputPath", operationResult.outputFile?.absolutePath ?: JSONObject.NULL)
                                                        .put("outputName", operationResult.outputName ?: JSONObject.NULL)
                                                } finally {
                                                    temp.delete()
                                                }
                                            }
                                        )
                                        AgentToolRegistry.execute(agentTool.trim(), agentArgs, context).toString(2)
                                    }
                                    agentOutput = result
                                    val outputPath = runCatching { JSONObject(result).optString("outputPath") }.getOrDefault("")
                                    if (outputPath.isNotBlank() && outputPath != "null") {
                                        val generated = File(outputPath)
                                        if (generated.isFile) {
                                            pendingOutput = generated
                                            outputSaver.launch(generated.name)
                                        }
                                    }
                                }
                            }) { Text("执行工具") }
                            OutlinedButton(onClick = {
                                agentOutput = AgentToolRegistry.openAiToolsJson().toString(2)
                            }) { Text("查看工具 Schema") }
                        }
                        Text(agentOutput, style = MaterialTheme.typography.bodySmall)
                        Text("可用工具：${AgentToolRegistry.toolNames().joinToString(" · ")}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("离线中英词典 · ${LocalDictionary.termCount()} 个基础词条", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(value = dictionaryInput, onValueChange = { dictionaryInput = it },
                            label = { Text("输入中文或英文术语") }, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { dictionaryDirection = "auto" }) { Text("自动") }
                            OutlinedButton(onClick = { dictionaryDirection = "zh-en" }) { Text("中 → 英") }
                            OutlinedButton(onClick = { dictionaryDirection = "en-zh" }) { Text("英 → 中") }
                            Button(onClick = {
                                val translated = LocalDictionary.translate(dictionaryInput, dictionaryDirection)
                                dictionaryOutput = translated.text + "\n\n方向：" + translated.direction + " · 匹配词条：" + translated.matchedTerms
                            }) { Text("翻译") }
                        }
                        if (dictionaryOutput.isNotBlank()) Text(dictionaryOutput, style = MaterialTheme.typography.bodyMedium)
                        Text("完全离线；适合术语、词汇和短语，不承诺完整长句的自然语言翻译。", style = MaterialTheme.typography.bodySmall)
                    }
                }

                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("APK 工程工具箱 · 本地处理", style = MaterialTheme.typography.titleMedium)
                        Text("当前输入：" + selectedName, style = MaterialTheme.typography.bodySmall)
                        Box {
                            OutlinedButton(onClick = { operationMenuOpen = true }) {
                                Text(operationOptions.firstOrNull { it.first == selectedOperation }?.second ?: selectedOperation)
                            }
                            DropdownMenu(expanded = operationMenuOpen, onDismissRequest = { operationMenuOpen = false }) {
                                operationOptions.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option.second) },
                                        onClick = { selectedOperation = option.first; operationMenuOpen = false }
                                    )
                                }
                            }
                        }

                        if (selectedOperation == "apk_sign") {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = { keyStorePicker.launch(arrayOf("*/*")) }) {
                                    Text(if (keyStoreUri == null) "选择签名密钥库（.jks / .p12）" else "已选择密钥库")
                                }
                                OutlinedTextField(
                                    value = signingAlias,
                                    onValueChange = { signingAlias = it },
                                    label = { Text("密钥别名") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )
                                OutlinedTextField(
                                    value = keyStorePassword,
                                    onValueChange = { keyStorePassword = it },
                                    label = { Text("密钥库密码") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )
                                OutlinedTextField(
                                    value = signingKeyPassword,
                                    onValueChange = { signingKeyPassword = it },
                                    label = { Text("密钥密码") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )
                            }
                        }
                        if (selectedOperation == "xml_batch_replace") {
                            OutlinedTextField(
                                value = operationFind,
                                onValueChange = { operationFind = it },
                                label = { Text("查找内容") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            OutlinedTextField(
                                value = operationReplace,
                                onValueChange = { operationReplace = it },
                                label = { Text("替换为") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                        }
                        Button(
                            onClick = {
                                val uri = importedUri
                                if (uri == null) {
                                    operationOutput = "请先通过顶部“打开文件”选择 APK 或 XML。"
                                } else {
                                    busy = true
                                    val operation = selectedOperation
                                    dev.apkworkbench.diag.Diag.set("工具箱操作", "$operation，输入 $selectedName")
                                    dev.apkworkbench.diag.Diag.log("工具箱执行 $operation，输入 $selectedName")
                                    val findValue = operationFind
                                    val replaceValue = operationReplace
                                    val storeUri = keyStoreUri
                                    val storePassword = keyStorePassword
                                    val keyPassword = signingKeyPassword
                                    val alias = signingAlias
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            val temp = File(cacheDir, "operation-input-" + System.nanoTime() + "." + selectedName.substringAfterLast(".", "bin").replace(Regex("[^A-Za-z0-9]"), "").ifBlank { "bin" })
                                            var keyTemp: File? = null
                                            try {
                                                val source = contentResolver.openInputStream(uri) ?: error("无法读取输入文件")
                                                source.use { stream -> temp.outputStream().use { stream.copyTo(it) } }
                                                if (operation == "apk_sign") {
                                                    val keyUri = storeUri ?: error("请先选择 JKS / PKCS12 密钥库")
                                                    keyTemp = File(cacheDir, "signing-key-" + System.nanoTime())
                                                    val keyInput = contentResolver.openInputStream(keyUri) ?: error("无法读取密钥库")
                                                    keyInput.use { stream -> keyTemp!!.outputStream().use { stream.copyTo(it) } }
                                                    ApkTransformEngine.signApk(temp, keyTemp!!, storePassword, keyPassword, alias)
                                                } else {
                                                    ApkTransformEngine.run(this@ToolboxController, temp, operation, findValue, replaceValue)
                                                }
                                            } catch (e: Exception) {
                                                dev.apkworkbench.diag.Diag.report("工具箱操作失败：$operation", e)
                                                WorkbenchOperationResult("操作失败", "${e.message ?: e.javaClass.simpleName}（详情见“更多 → 运行日志与故障”）")
                                            } finally {
                                                temp.delete()
                                                keyTemp?.delete()
                                            }
                                        }
                                        operationOutput = result.title + "\n" + result.report
                                        pendingOutput = result.outputFile
                                        busy = false
                                        if (operation == "apk_sign") {
                                            keyStorePassword = ""
                                            signingKeyPassword = ""
                                        }
                                        if (result.outputFile != null) {
                                            outputSaver.launch(result.outputName ?: "workbench-output.bin")
                                        }
                                    }
                                }
                            },
                            enabled = !busy
                        ) { Text(if (busy) "处理中…" else "执行本地操作") }
                        Text(operationOutput, style = MaterialTheme.typography.bodySmall)
                        Text(
                            "说明：可执行项会导出处理结果；需要重建 resources.arsc、完整重写 DEX 或改变运行时保护逻辑的项目目前只提供审计/映射计划，不会伪装成已完成修改。",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                if (endpoints.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("网络端点 · ${endpoints.size}", style = MaterialTheme.typography.titleMedium)
                        Button(
                            onClick = {
                                testing = true
                                scope.launch {
                                    endpoints.forEach { host ->
                                        endpointStatus[host] = "检测中"
                                        val ok = withContext(Dispatchers.IO) {
                                            try {
                                                Socket().use { socket ->
                                                    socket.connect(InetSocketAddress(host, 443), 2500)
                                                }
                                                true
                                            } catch (_: Exception) { false }
                                        }
                                        endpointStatus[host] = if (ok) "连接成功" else "连接失败"
                                    }
                                    testing = false
                                }
                            },
                            enabled = !testing
                        ) { Text(if (testing) "检测中…" else "检测连接") }
                    }
                }
                LazyColumn(
                    Modifier.fillMaxWidth().height(320.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (endpoints.isNotEmpty()) {
                        item { Text("网络端点 · ${endpoints.size}", style = MaterialTheme.typography.titleMedium) }
                        items(endpoints) { host ->
                            Text("$host    ${endpointStatus[host] ?: "未检测"}", Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    item { Text("文件目录 · ${entries.size}", style = MaterialTheme.typography.titleMedium) }
                    items(entries) { entry ->
                        Text("• $entry", Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
                    }
            }
        }
    }
}

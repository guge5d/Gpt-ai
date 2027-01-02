package com.apkforge.livetrace

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.apkforge.livetrace.data.EventStore
import com.apkforge.livetrace.data.EvidenceAnnotations
import com.apkforge.livetrace.data.EvidenceAnnotation
import com.apkforge.livetrace.data.EvidenceReviewFilter
import com.apkforge.livetrace.data.EvidenceBundleExporter
import com.apkforge.livetrace.data.InvestigationProjectRepository
import com.apkforge.livetrace.data.InvestigationProject
import com.apkforge.livetrace.data.InvestigationTarget
import com.apkforge.livetrace.data.InvestigationSession
import com.apkforge.livetrace.data.ProjectBundleExporter
import com.apkforge.livetrace.data.ProjectBundleImporter
import com.apkforge.livetrace.data.HtmlInvestigationReport
import com.apkforge.livetrace.model.RuntimeEvent
import com.apkforge.livetrace.monitor.CaptureService
import com.apkforge.livetrace.monitor.PcapImporter
import com.apkforge.livetrace.monitor.LogcatImporter
import com.apkforge.livetrace.monitor.StaticReportAnalyzer
import com.apkforge.livetrace.monitor.ProcessTimelineAnalyzer
import com.apkforge.livetrace.monitor.ProcessIdentityAnalyzer
import com.apkforge.livetrace.monitor.EvidenceAssessmentAnalyzer
import com.apkforge.livetrace.monitor.ReverseEvidenceTrace
import com.apkforge.livetrace.monitor.ProjectComparisonAnalyzer
import com.apkforge.livetrace.monitor.TargetApp
import com.apkforge.livetrace.monitor.TargetAppRepository
import com.apkforge.livetrace.monitor.UsageAccessMonitor
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


private val panel: Color @Composable get() = MaterialTheme.colorScheme.surfaceVariant
private val accent: Color @Composable get() = MaterialTheme.colorScheme.primary

private data class ImportReportResult(
    val content: String,
    val packageName: String?,
    val targets: List<InvestigationTarget>,
    val sessions: List<InvestigationSession>,
    val events: List<RuntimeEvent>,
    val annotations: Map<String, EvidenceAnnotation>,
    val correlation: StaticReportAnalyzer.Correlation
)
private data class PcapImportResult(
    val parsed: PcapImporter.Result,
    val events: List<RuntimeEvent>,
    val annotations: Map<String, EvidenceAnnotation>,
    val sessions: List<InvestigationSession>,
    val correlation: StaticReportAnalyzer.Correlation?
)
private data class LogcatImportResult(
    val parsed: LogcatImporter.Result,
    val events: List<RuntimeEvent>,
    val annotations: Map<String, EvidenceAnnotation>,
    val sessions: List<InvestigationSession>,
    val correlation: StaticReportAnalyzer.Correlation?
)

@Composable fun LiveTraceApp(hubPackage: String? = null, hubReport: String? = null, visible: Boolean = true) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val monitor = remember { UsageAccessMonitor(context) }
    val prefs = remember { context.getSharedPreferences("livetrace", 0) }
    val projectRepository = remember { InvestigationProjectRepository(context.filesDir) }
    val defaultProject = remember { projectRepository.ensureDefaultProject() }
    var projects by remember { mutableStateOf(projectRepository.listProjects()) }
    val initialProjectId = remember {
        prefs.getString("active_project_id", defaultProject.id)?.takeIf { projectRepository.getProject(it) != null } ?: defaultProject.id
    }
    var activeProjectId by remember { mutableStateOf(initialProjectId) }
    val activeProject = remember(projects, activeProjectId) { projects.firstOrNull { it.id == activeProjectId } ?: projectRepository.getProject(activeProjectId) }
    val store = remember(context, activeProjectId) { EventStore(context, activeProjectId) }
    val annotationStore = remember(context, activeProjectId) { EvidenceAnnotations(context, activeProjectId) }
    var annotations by remember(annotationStore) { mutableStateOf(annotationStore.readAll().associateBy { it.eventId }) }
    var projectTargets by remember(activeProjectId) { mutableStateOf(projectRepository.listTargets(activeProjectId)) }
    var projectSessions by remember(activeProjectId) { mutableStateOf(projectRepository.listSessions(activeProjectId)) }
    val appRepo = remember { TargetAppRepository(context) }
    var access by remember { mutableStateOf(monitor.hasAccess()) }
    var running by remember { mutableStateOf(false) }
    var selectedPackage by remember { mutableStateOf(prefs.getString("target_package", "*") ?: "*") }
    var selectedLabel by remember { mutableStateOf(prefs.getString("target_label", "全部可见应用") ?: "全部可见应用") }
    var apps by remember { mutableStateOf(emptyList<TargetApp>()) }
    var showTargets by remember { mutableStateOf(false) }
    var events by remember(store) { mutableStateOf(store.readAll()) }
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var importedReport by remember { mutableStateOf("尚未导入 APKForge 静态报告") }
    var importedPackage by remember { mutableStateOf<String?>(null) }
    var originalStaticReport by remember { mutableStateOf<String?>(null) }
    var correlation by remember { mutableStateOf<StaticReportAnalyzer.Correlation?>(null) }
    var correlationStatus by remember { mutableStateOf("导入报告后生成关联结果") }
    var pcapStatus by remember { mutableStateOf("尚未导入抓包文件") }
    var logcatStatus by remember { mutableStateOf("尚未导入 ADB logcat") }
    var traceQuery by remember { mutableStateOf("") }
    var selectedEventId by remember { mutableStateOf<String?>(null) }
    var projectMessage by remember { mutableStateOf("项目数据保存在本机应用私有目录。") }
    val selectedEvent = remember(selectedEventId, events) { events.firstOrNull { it.id == selectedEventId } }
    val excludedReviewCount = remember(events, annotations) { EvidenceReviewFilter.excludedCount(events, annotations) }
    val analysisEvents = remember(events, annotations) { EvidenceReviewFilter.analysisEvents(events, annotations) }
    // Derived analyses walk up to 2000 events, so they run off the UI thread.
    val activeCorrelation by produceState<StaticReportAnalyzer.Correlation?>(null, correlation, analysisEvents) {
        value = withContext(Dispatchers.Default) { correlation?.let { StaticReportAnalyzer.correlate(it.report, analysisEvents) } }
    }
    val processTimeline by produceState(remember { ProcessTimelineAnalyzer.analyze(emptyList()) }, analysisEvents) {
        value = withContext(Dispatchers.Default) { ProcessTimelineAnalyzer.analyze(analysisEvents) }
    }
    val processIdentity by produceState(remember { ProcessIdentityAnalyzer.analyze(emptyList()) }, analysisEvents) {
        value = withContext(Dispatchers.Default) { ProcessIdentityAnalyzer.analyze(analysisEvents) }
    }
    val evidenceAssessment by produceState(
        remember { EvidenceAssessmentAnalyzer.assess(null, emptyList(), ProcessIdentityAnalyzer.analyze(emptyList()), ProcessTimelineAnalyzer.analyze(emptyList())) },
        activeCorrelation, analysisEvents, processIdentity, processTimeline
    ) {
        value = withContext(Dispatchers.Default) { EvidenceAssessmentAnalyzer.assess(activeCorrelation, analysisEvents, processIdentity, processTimeline) }
    }
    val reverseTrace = remember(traceQuery, activeCorrelation, analysisEvents) { ReverseEvidenceTrace.trace(analysisEvents, traceQuery, activeCorrelation) }
    val parsedProjectTargets by produceState(
        initialValue = emptyList<ProjectComparisonAnalyzer.TargetInput>(), projectTargets
    ) {
        value = withContext(Dispatchers.Default) {
            projectTargets.mapNotNull { target ->
                target.staticReportJson?.let { raw -> runCatching {
                    ProjectComparisonAnalyzer.TargetInput(target, StaticReportAnalyzer.parse(JSONObject(raw)))
                }.getOrNull() }
            }
        }
    }
    val projectComparison by produceState(
        initialValue = ProjectComparisonAnalyzer.analyze(emptyList(), emptyList()),
        parsedProjectTargets, analysisEvents
    ) {
        value = withContext(Dispatchers.Default) { ProjectComparisonAnalyzer.analyze(parsedProjectTargets, analysisEvents) }
    }
    fun makeHtmlReport(): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
        val reportEvents = analysisEvents.takeLast(5000)
        val extraLimits = buildList {
            addAll(evidenceAssessment.limitations)
            add("HTML 报告与当前界面分析基于最近最多 2,000 条事件窗口；完整历史请导出项目级 ZIP，其中包含完整原始事件 JSONL。")
            if (excludedReviewCount > 0) add("人工标记为误匹配/已排除的 $excludedReviewCount 条事件未参与派生分析，但仍保留在原始事件文件中。")
        }
        return HtmlInvestigationReport.render(HtmlInvestigationReport.Data(
            generatedAt = formatter.format(Date()),
            targetPackage = activeCorrelation?.report?.packageName ?: if (selectedPackage == "*") "全部可见应用" else selectedPackage,
            eventCount = analysisEvents.size,
            findingCount = evidenceAssessment.findings.size,
            temporalLinkCount = evidenceAssessment.temporalOnlyLinkCount,
            unattributedNetworkCount = evidenceAssessment.unattributedNetworkCount,
            findings = evidenceAssessment.findings.map { HtmlInvestigationReport.Finding(it.level, it.title, it.count, it.explanation, it.evidenceIds) },
            processes = processIdentity.sessions.map { HtmlInvestigationReport.Process(
                it.packageName ?: "未知包名", it.processName ?: "未知进程", it.pid,
                formatter.format(Date(it.startTime)), it.endTime?.let { end -> formatter.format(Date(end)) } ?: "采集结束时未闭合", it.state
            ) },
            events = reportEvents.map { HtmlInvestigationReport.Event(
                formatter.format(Date(it.timestamp)), it.category, it.packageName ?: "未归属", it.title, it.source, it.confidence
            ) },
            limitations = extraLimits
        ))
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-ndjson")) { uri: Uri? ->
        if (uri != null) runCatching { context.contentResolver.openOutputStream(uri)?.use { out ->
            OutputStreamWriter(out, Charsets.UTF_8).use { writer -> events.forEach { writer.append(it.toJson().toString()).append('\n') } }
        } }
    }
    val manifestLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) runCatching {
            val json = JSONObject().apply {
                put("schema", "apkforge.livetrace.session.v1")
                put("app", "APKForge LiveTrace"); put("version", "1.6.0")
                put("createdAt", System.currentTimeMillis()); put("targetPackage", selectedPackage)
                put("targetLabel", selectedLabel); put("eventCount", events.size)
                put("eventCountScope", "latest loaded event window; max 2000")
                put("projectId", activeProjectId); put("projectName", activeProject?.name ?: "")
                put("collectionSource", "UsageStatsManager + NetworkStatsManager + offline PCAP + offline ADB logcat import with explicit PID lifecycle parsing")
                put("limitations", "应用活动来自 UsageStatsManager；网络流量来自 NetworkStatsManager 的 UID 聚合计数；PCAP 导入可提取 IPv4 TCP/UDP 元数据与 DNS 查询，但无法可靠映射 UID/包名，不解密 HTTPS；不包含其他应用私有方法、DEX 或完整 Binder 链；logcat 仅导入用户提供的系统日志")
            }
            context.contentResolver.openOutputStream(uri)?.use { it.write(json.toString(2).toByteArray()) }
        }
    }
    val bundleExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri != null) runCatching {
            val manifest = JSONObject().apply {
                put("schema", "apkforge.livetrace.bundle.v1"); put("app", "APKForge LiveTrace"); put("version", "1.6.0")
                put("createdAt", System.currentTimeMillis()); put("targetPackage", selectedPackage); put("targetLabel", selectedLabel)
                put("eventCount", events.size); put("eventCountScope", "latest loaded event window; max 2000")
                put("staticReportImported", originalStaticReport != null)
                put("projectId", activeProjectId); put("projectName", activeProject?.name ?: "")
                put("eventCountsBySource", JSONObject().apply { events.groupingBy { it.source }.eachCount().forEach { (source, count) -> put(source, count) } })
                put("collectionSources", "UsageStatsManager, NetworkStatsManager, offline PCAP import, offline ADB logcat import with explicit PID lifecycle parsing")
                put("limitations", "本证据包 events/events.jsonl 仅包含当前界面最近最多 2,000 条事件窗口；完整历史请使用项目级 ZIP。仅包含系统可见活动、UID 聚合流量和用户导入的 PCAP/logcat；不包含其他应用私有内存、HTTPS 明文或完整 Binder 调用链。PCAP 网络流量无法仅凭文件归属到 Android UID/PID；PID 生命周期仅取自 logcat 明确的进程启动/退出负载。时间邻近关联不证明因果关系。")
            }
            val jsonl = events.joinToString(separator = "\n", postfix = if (events.isEmpty()) "" else "\n") { it.toJson().toString() }
            val bytes = EvidenceBundleExporter.create(manifest.toString(2), jsonl,
                activeCorrelation?.let { StaticReportAnalyzer.toJson(it).toString(2) }, originalStaticReport,
                ProcessTimelineAnalyzer.toJson(processTimeline).toString(2),
                ProcessIdentityAnalyzer.toJson(processIdentity).toString(2),
                EvidenceAssessmentAnalyzer.toJson(evidenceAssessment).toString(2),
                makeHtmlReport(), ReverseEvidenceTrace.toJson(reverseTrace).toString(2), annotationStore.toJson())
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入所选文件")
        }
    }
    val projectExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri != null) coroutineScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val project = projectRepository.getProject(activeProjectId) ?: error("调查项目不存在")
                val snapshot = store.snapshotForExport(context.cacheDir)
                try {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        ProjectBundleExporter.writeTo(output, project, projectRepository.listTargets(activeProjectId),
                            projectRepository.listSessions(activeProjectId), snapshot, annotationStore.toJson(), projectComparison)
                    } ?: error("无法写入所选文件")
                } finally { snapshot.delete() }
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { projectMessage = "项目证据包已导出，包含完整事件 JSONL 与哈希清单。" }
                    .onFailure { projectMessage = "项目导出失败：${it.message ?: "未知错误"}" }
            }
        }
    }

    val projectImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            if (running || CaptureServiceState.isRunning(context)) projectMessage = "请先停止实时采集，再导入项目 ZIP。"
            else coroutineScope.launch(Dispatchers.IO) {
                val result = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        ProjectBundleImporter.importFrom(input, context, projectRepository, context.cacheDir)
                    } ?: error("无法打开项目 ZIP")
                }
                withContext(Dispatchers.Main) {
                    result.onSuccess { imported ->
                        projects = projectRepository.listProjects()
                        val stillCapturing = CaptureServiceState.isRunning(context)
                        if (!stillCapturing) {
                            activeProjectId = imported.project.id
                            prefs.edit().putString("active_project_id", imported.project.id).apply()
                            selectedPackage = "*"; selectedLabel = "全部可见应用"
                            persistTarget(prefs, selectedPackage, selectedLabel)
                            projectTargets = projectRepository.listTargets(imported.project.id)
                            projectSessions = projectRepository.listSessions(imported.project.id)
                            projectMessage = "项目恢复并切换成功：${imported.project.name} · ${imported.targetCount} 个目标 · ${imported.sessionCount} 个会话 · ${imported.eventCount} 条事件 · ${imported.annotationCount} 条人工标注。"
                        } else {
                            projectMessage = "项目恢复成功但未切换：当前仍在采集，已将「${imported.project.name}」作为独立项目保存；停止采集后再切换。"
                        }
                    }.onFailure { projectMessage = "项目恢复失败：${it.message ?: "ZIP 校验或内容解析失败"}" }
                }
            }
        }
    }

    val htmlReportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri: Uri? ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(makeHtmlReport().toByteArray(Charsets.UTF_8)) }
                ?: error("无法写入所选文件")
        }
    }
    val correlationExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) activeCorrelation?.let { result -> runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(StaticReportAnalyzer.toJson(result).toString(2).toByteArray()) }
        } }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val projectId = activeProjectId
            coroutineScope.launch(Dispatchers.IO) {
                val result = runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(64 * 1024)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= 32 * 1024 * 1024) { "静态报告超过 32 MiB 限制" }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    } ?: byteArrayOf()
                    val content = String(bytes, Charsets.UTF_8)
                    val parsed = withContext(Dispatchers.Default) { StaticReportAnalyzer.parse(JSONObject(content)) }
                    val target = projectRepository.upsertTarget(projectId, parsed.packageName, parsed.packageName ?: "未识别包名目标", content)
                    projectRepository.recordImportedSession(projectId, "static_report_import", parsed.packageName, target.label, "APKForge 静态 JSON", 0)
                    val targetList = projectRepository.listTargets(projectId)
                    val sessionList = projectRepository.listSessions(projectId)
                    val currentEvents = store.readAll()
                    val currentAnnotations = annotationStore.readAll().associateBy { it.eventId }
                    val linked = withContext(Dispatchers.Default) {
                        StaticReportAnalyzer.correlate(parsed, EvidenceReviewFilter.analysisEvents(currentEvents, currentAnnotations))
                    }
                    ImportReportResult(content, parsed.packageName, targetList, sessionList, currentEvents, currentAnnotations, linked)
                }
                withContext(Dispatchers.Main) {
                    if (activeProjectId == projectId) result.onSuccess { data ->
                        originalStaticReport = data.content
                        importedPackage = data.packageName
                        projectTargets = data.targets
                        projectSessions = data.sessions
                        events = data.events
                        annotations = data.annotations
                        correlation = data.correlation
                        correlationStatus = "已解析并登记静态目标；匹配 ${data.correlation.links.size} 条"
                        importedReport = "已读取并登记目标 · ${data.content.length} 字符" + (data.packageName?.let { " · $it" } ?: " · 未识别包名")
                    }.onFailure {
                        importedReport = "导入失败：${it.message ?: "不是可识别的 JSON 报告"}"
                        correlationStatus = "报告解析失败"
                    }
                }
            }
        }
    }
    val pcapLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val projectId = activeProjectId
            coroutineScope.launch(Dispatchers.IO) {
                val result = runCatching {
                    val parsed = context.contentResolver.openInputStream(uri)?.use { PcapImporter.parse(it) }
                        ?: throw IllegalStateException("无法打开抓包文件")
                    val sourceName = uri.lastPathSegment?.substringAfterLast('/') ?: "PCAP 文件"
                    val session = projectRepository.beginSession(projectId, "pcap_import", null, "项目级网络抓包", sourceName)
                    var written = 0
                    try { parsed.events.chunked(1000).forEach { batch -> written += store.appendAll(batch, session.id) } }
                    finally { projectRepository.finishSession(projectId, session.id, written, if (written == parsed.events.size) "completed" else "partial") }
                    val updatedEvents = store.readAll()
                    val updatedAnnotations = annotationStore.readAll().associateBy { it.eventId }
                    val updatedCorrelation = correlation?.let { previous -> withContext(Dispatchers.Default) {
                        StaticReportAnalyzer.correlate(previous.report, EvidenceReviewFilter.analysisEvents(updatedEvents, updatedAnnotations))
                    } }
                    PcapImportResult(parsed, updatedEvents, updatedAnnotations, projectRepository.listSessions(projectId), updatedCorrelation)
                }
                withContext(Dispatchers.Main) {
                    if (activeProjectId == projectId) result.onSuccess { data ->
                        events = data.events
                        annotations = data.annotations
                        projectSessions = data.sessions
                        data.correlation?.let { correlation = it; correlationStatus = "抓包更新后重新关联：${it.links.size} 条匹配" }
                        pcapStatus = "导入完成：${data.parsed.packetsRead} 个数据包，${data.parsed.events.size} 条元数据事件，跳过 ${data.parsed.skippedPackets} 个不支持或无效数据包。会话已归档。${data.parsed.warning}"
                    }.onFailure { pcapStatus = "导入失败：${it.message ?: "未知错误"}" }
                }
            }
        }
    }
    val logcatLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val projectId = activeProjectId
            coroutineScope.launch(Dispatchers.IO) {
                val result = runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(64 * 1024)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= 16 * 1024 * 1024) { "Logcat 文件超过 16 MiB 限制" }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    } ?: throw IllegalStateException("无法打开日志文件")
                    val parsed = withContext(Dispatchers.Default) { LogcatImporter.parse(String(bytes, Charsets.UTF_8)) }
                    val packages = parsed.events.mapNotNull { it.packageName }.distinct()
                    val sourceName = uri.lastPathSegment?.substringAfterLast('/') ?: "logcat 文本"
                    val session = projectRepository.beginSession(projectId, "logcat_import", packages.singleOrNull(), if (packages.size == 1) packages.single() else "系统日志（多包）", sourceName)
                    var written = 0
                    try { parsed.events.chunked(1000).forEach { batch -> written += store.appendAll(batch, session.id) } }
                    finally { projectRepository.finishSession(projectId, session.id, written, if (written == parsed.events.size) "completed" else "partial") }
                    val updatedEvents = store.readAll()
                    val updatedAnnotations = annotationStore.readAll().associateBy { it.eventId }
                    val updatedCorrelation = correlation?.let { previous -> withContext(Dispatchers.Default) {
                        StaticReportAnalyzer.correlate(previous.report, EvidenceReviewFilter.analysisEvents(updatedEvents, updatedAnnotations))
                    } }
                    LogcatImportResult(parsed, updatedEvents, updatedAnnotations, projectRepository.listSessions(projectId), updatedCorrelation)
                }
                withContext(Dispatchers.Main) {
                    if (activeProjectId == projectId) result.onSuccess { data ->
                        events = data.events
                        annotations = data.annotations
                        projectSessions = data.sessions
                        data.correlation?.let { correlation = it; correlationStatus = "导入 logcat 后重新关联：${it.links.size} 条匹配" }
                        logcatStatus = "读取 ${data.parsed.linesRead} 行 · 识别 ${data.parsed.linesRecognized} 条系统活动 · 写入 ${data.parsed.events.size} 条事件。会话已归档。${data.parsed.warning}"
                    }.onFailure { logcatStatus = "导入失败：${it.message ?: "未知错误"}" }
                }
            }
        }
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Capture works without the notification; a refusal only hides the status notice.
        startCapture(context)
    }

    LaunchedEffect(activeProjectId, store, annotationStore, visible) {
        if (!visible) return@LaunchedEffect
        events = withContext(Dispatchers.IO) { store.readAll() }
        annotations = annotationStore.readAll().associateBy { it.eventId }
        projectTargets = projectRepository.listTargets(activeProjectId)
        projectSessions = projectRepository.listSessions(activeProjectId)
        val selectedSavedTarget = projectTargets.firstOrNull()
        if (selectedSavedTarget != null && selectedSavedTarget.staticReportJson != null) {
            originalStaticReport = selectedSavedTarget.staticReportJson
            importedPackage = selectedSavedTarget.packageName
            val restored = withContext(Dispatchers.Default) { runCatching {
                val parsed = StaticReportAnalyzer.parse(JSONObject(selectedSavedTarget.staticReportJson))
                parsed to StaticReportAnalyzer.correlate(parsed, EvidenceReviewFilter.analysisEvents(events, annotations))
            } }
            restored.onSuccess { (parsed, linked) ->
                correlation = linked
                importedReport = "已加载项目目标 · ${selectedSavedTarget.label}"
                correlationStatus = "已从项目档案恢复 ${parsed.components.size} 个组件、${parsed.domains.size} 个域名"
            }.onFailure { importedReport = "项目目标报告读取失败：${it.message}" }
        } else {
            originalStaticReport = null; importedPackage = null; correlation = null
            importedReport = "当前项目尚未导入 APKForge 静态报告"
        }
        // Polls only while this section is on screen, and reads files off the UI thread.
        while (true) {
            access = monitor.hasAccess()
            running = CaptureServiceState.isRunning(context)
            events = withContext(Dispatchers.IO) { store.readAll() }
            annotations = withContext(Dispatchers.IO) { annotationStore.readAll().associateBy { it.eventId } }
            projectSessions = withContext(Dispatchers.IO) { projectRepository.listSessions(activeProjectId) }
            projects = withContext(Dispatchers.IO) { projectRepository.listProjects() }
            delay(1500)
        }
    }

    // The project open in the hub becomes the capture target and supplies the static report.
    LaunchedEffect(hubPackage, hubReport) {
        val pkg = hubPackage?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        if (CaptureServiceState.isRunning(context)) return@LaunchedEffect
        delay(400)
        selectedPackage = pkg; selectedLabel = pkg; persistTarget(prefs, pkg, pkg)
        val raw = hubReport ?: return@LaunchedEffect
        val snapshot = EvidenceReviewFilter.analysisEvents(events, annotations)
        withContext(Dispatchers.Default) { runCatching {
            val parsed = StaticReportAnalyzer.parse(JSONObject(raw))
            parsed to StaticReportAnalyzer.correlate(parsed, snapshot)
        } }.onSuccess { (parsed, linked) ->
            originalStaticReport = raw; importedPackage = pkg; correlation = linked
            importedReport = "已自动载入项目中心的静态分析"
            correlationStatus = "${parsed.components.size} 个组件、${parsed.domains.size} 个域名"
        }.onFailure { importedReport = "静态分析载入失败：${it.message}" }
    }

    run {
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                listOf("概览", "事件", "证据", "记录组", "设置").forEachIndexed { i, label ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) })
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCard("事件记录", events.size.toString(), Modifier.weight(1f))
                MetricCard("Usage Access", if (access) "已授权" else "待授权", Modifier.weight(1f))
                MetricCard("采集状态", if (running) "运行中" else "已停止", Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            val targetMissing = remember(selectedPackage, visible) {
                selectedPackage != "*" && runCatching { context.packageManager.getApplicationInfo(selectedPackage, 0) }.isFailure
            }
            if (targetMissing) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("目标应用没有装在本机，采集不到它的事件。请先安装它，或监控全部应用。", Modifier.weight(1f), color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                TextButton(onClick = { selectedPackage = "*"; selectedLabel = "全部可见应用"; persistTarget(prefs, "*", "全部可见应用") }) { Text("监控全部") }
            }
            // Event and record lists scroll themselves; the other tabs are plain columns.
            val pageScroll = key(tab) { rememberScrollState() }
            Box(Modifier.weight(1f).then(if (tab == 0 || tab == 2 || tab == 4) Modifier.verticalScroll(pageScroll) else Modifier)) {
            when (tab) {
                0 -> OverviewScreen(selectedLabel, selectedPackage, running, access,
                    onChooseTarget = { showTargets = true; coroutineScope.launch { apps = withContext(Dispatchers.IO) { appRepo.listVisibleApps() } } },
                    onStart = { if (!access) monitor.openSettings() else if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else startCapture(context) },
                    onStop = { stopCapture(context) }, onExport = { exportLauncher.launch("livetrace-events.jsonl") })
                1 -> EventsScreen(events, annotations, query, { query = it }, onSelectEvent = { selectedEventId = it })
                2 -> EvidenceScreen(importedReport, pcapStatus, logcatStatus, correlationStatus, excludedReviewCount, activeCorrelation, processTimeline, processIdentity, evidenceAssessment, traceQuery, { traceQuery = it }, reverseTrace, onSelectEvent = { selectedEventId = it },
                    onImport = { importLauncher.launch(arrayOf("application/json", "text/*")) },
                    onImportPcap = { pcapLauncher.launch(arrayOf("application/vnd.tcpdump.pcap", "application/octet-stream", "*/*")) },
                    onImportLogcat = { logcatLauncher.launch(arrayOf("text/plain", "application/octet-stream", "*/*")) },
                    onExportCorrelation = { correlationExportLauncher.launch("livetrace-correlation.json") },
                    onManifest = { manifestLauncher.launch("livetrace-session.json") },
                    onExportBundle = { bundleExportLauncher.launch("livetrace-evidence-bundle.zip") },
                    onExportHtml = { htmlReportLauncher.launch("livetrace-investigation-report.html") },
                    onClear = { if (running) correlationStatus = "请先停止实时采集，再清空项目事件。" else { store.clear(); events = emptyList(); correlationStatus = "本项目事件已清空；人工标注与静态目标档案保留" } })
                3 -> ProjectsScreen(
                    activeProject = activeProject, projects = projects, targets = projectTargets, sessions = projectSessions,
                    comparison = projectComparison, running = running, message = projectMessage,
                    onSwitchProject = { projectId ->
                        if (running || CaptureServiceState.isRunning(context)) projectMessage = "请先停止当前采集，再切换项目；正在运行的会话不会被拆分。"
                        else if (projectRepository.getProject(projectId) != null) {
                            activeProjectId = projectId; prefs.edit().putString("active_project_id", projectId).apply()
                            selectedPackage = "*"; selectedLabel = "全部可见应用"; persistTarget(prefs, selectedPackage, selectedLabel)
                            projectMessage = "已切换调查项目。"
                        }
                    },
                    onCreateProject = { name -> runCatching {
                        val created = projectRepository.createProject(name)
                        projects = projectRepository.listProjects()
                        if (!running && !CaptureServiceState.isRunning(context)) {
                            activeProjectId = created.id; prefs.edit().putString("active_project_id", created.id).apply()
                            selectedPackage = "*"; selectedLabel = "全部可见应用"; persistTarget(prefs, selectedPackage, selectedLabel)
                        }
                        projectMessage = if (running || CaptureServiceState.isRunning(context)) "已创建项目；停止采集后可切换到它。" else "已创建并切换到新项目。"
                    }.onFailure { projectMessage = "创建失败：${it.message ?: "未知错误"}" } },
                    onRenameProject = { name -> runCatching {
                        val renamed = projectRepository.renameProject(activeProjectId, name)
                        projects = projectRepository.listProjects()
                        projectMessage = "当前项目已重命名为：${renamed.name}"
                    }.onFailure { projectMessage = "重命名失败：${it.message ?: "未知错误"}" } },
                    onImportProject = { if (running || CaptureServiceState.isRunning(context)) projectMessage = "请先停止实时采集，再导入项目 ZIP。" else projectImportLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                    onSelectTarget = { target ->
                        target.staticReportJson?.let { raw -> runCatching {
                            originalStaticReport = raw; importedPackage = target.packageName
                            correlation = StaticReportAnalyzer.correlate(StaticReportAnalyzer.parse(JSONObject(raw)), analysisEvents)
                            importedReport = "已选择项目目标 · ${target.label}"
                            correlationStatus = "已从项目档案加载静态报告"
                            target.packageName?.let { pkg -> selectedPackage = pkg; selectedLabel = target.label; persistTarget(prefs, pkg, target.label) }
                            tab = 2
                        }.onFailure { projectMessage = "目标报告读取失败：${it.message}" } }
                    },
                    onExportProject = { projectExportLauncher.launch("livetrace-project-${activeProject?.id ?: "project"}.zip") }
                )
                else -> SettingsScreen(access, onPermission = { monitor.openSettings() }, onExport = { exportLauncher.launch("livetrace-events.jsonl") })
            }
            }
        }
    }
    if (selectedEvent != null) EventDetailDialog(
        selectedEvent!!,
        annotations[selectedEvent!!.id],
        onSaveReview = { verdict, note ->
            val item = EvidenceAnnotation(selectedEvent!!.id, verdict, note, System.currentTimeMillis())
            annotationStore.upsert(item)
            annotations = annotationStore.readAll().associateBy { it.eventId }
            projectMessage = if (verdict in setOf("误匹配", "已排除")) "人工排除标记已保存，派生分析会自动重新计算；原始记录保留。" else "人工复核已保存。"
        },
        onRemoveReview = {
            annotationStore.remove(selectedEvent!!.id)
            annotations = annotationStore.readAll().associateBy { it.eventId }
            projectMessage = "人工标注已清除，派生分析已恢复包含该事件。"
        },
        onDismiss = { selectedEventId = null }
    )
    if (showTargets) AlertDialog(onDismissRequest = { showTargets = false }, containerColor = panel,
        title = { Text("选择监控目标", color = MaterialTheme.colorScheme.onSurface) },
        text = {
            LazyColumn(Modifier.heightIn(max = 440.dp)) {
                item { TargetRow(TargetApp("*", "全部可见应用", false, false), selectedPackage == "*") { selectedPackage = "*"; selectedLabel = "全部可见应用"; persistTarget(prefs, selectedPackage, selectedLabel); showTargets = false } }
                items(apps) { app -> TargetRow(app, selectedPackage == app.packageName) { selectedPackage = app.packageName; selectedLabel = app.label; persistTarget(prefs, selectedPackage, selectedLabel); showTargets = false } }
            }
        }, confirmButton = { TextButton(onClick = { showTargets = false }) { Text("关闭") } })
}

private fun persistTarget(prefs: android.content.SharedPreferences, pkg: String, label: String) {
    prefs.edit().putString("target_package", pkg).putString("target_label", label).apply()
}
private fun startCapture(context: android.content.Context) {
    val intent = Intent(context, CaptureService::class.java).setAction(CaptureService.ACTION_START)
    ContextCompat.startForegroundService(context, intent)
}
private fun stopCapture(context: android.content.Context) {
    context.startService(Intent(context, CaptureService::class.java).setAction(CaptureService.ACTION_STOP))
}

@Composable private fun OverviewScreen(label: String, pkg: String, running: Boolean, access: Boolean,
    onChooseTarget: () -> Unit, onStart: () -> Unit, onStop: () -> Unit, onExport: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(color = panel, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(17.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("运行时采集", color = MaterialTheme.colorScheme.onSurface, fontSize = 18.sp, fontWeight = FontWeight.SemiBold); Text("前台服务采集应用活动与 UID 流量统计", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp) }
                    Icon(Icons.Default.Radar, null, tint = accent, modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.height(16.dp)); Text("监控目标", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                Row(Modifier.fillMaxWidth().clickable(onClick = onChooseTarget).padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp); Text(pkg, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp) }
                    Icon(Icons.Default.ChevronRight, null, tint = accent)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Button(onClick = if (running) onStop else onStart, modifier = Modifier.weight(1f)) { Icon(if (running) Icons.Default.Stop else Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text(if (running) "停止采集" else "开始采集") }
                    OutlinedButton(onClick = onExport) { Icon(Icons.Default.FileDownload, null); Text(" 导出") }
                }
                if (!access) Text("需要先授予 Usage Access。授权后才能读取系统提供的应用活动记录。", color = MaterialTheme.colorScheme.tertiary, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp))
            }
        }
        Surface(color = panel, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("当前采集能力", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                CapabilityLine("应用前后台活动", "已接入", true)
                CapabilityLine("目标应用筛选", "已接入", true)
                CapabilityLine("后台持续采集", "前台服务", true)
                CapabilityLine("UID 流量统计", "已接入 · 可能延迟", true)
                CapabilityLine("远端 IP / DNS / DEX / Binder", "尚未接入", false)
            }
        }
        Text("系统权限边界：网络统计按 UID 聚合且可能延迟，不包含远端地址、域名或请求内容；UsageStats 也不会读取目标应用私有内存、内部方法调用或 HTTPS 明文。", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
    }
}

@Composable private fun EventsScreen(events: List<RuntimeEvent>, annotations: Map<String, EvidenceAnnotation>, query: String, onQuery: (String) -> Unit, onSelectEvent: (String) -> Unit) {
    var selectedCategory by remember { mutableStateOf("全部类别") }
    var categoryMenu by remember { mutableStateOf(false) }
    val categories = remember(events) { listOf("全部类别") + events.map { it.category }.distinct().sorted() }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text("证据时间线", color = MaterialTheme.colorScheme.onSurface, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        Surface(color = panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 13.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(8.dp))
                BasicTextField(query, onQuery, Modifier.weight(1f), singleLine = true, textStyle = androidx.compose.ui.text.TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp), decorationBox = { inner -> if (query.isEmpty()) Text("搜索包名、事件或来源", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp); inner() })
            }
        }
        Box {
            OutlinedButton(onClick = { categoryMenu = true }) { Icon(Icons.Default.FilterList, null); Text(" $selectedCategory") }
            DropdownMenu(expanded = categoryMenu, onDismissRequest = { categoryMenu = false }) {
                categories.forEach { item -> DropdownMenuItem(text = { Text(item) }, onClick = { selectedCategory = item; categoryMenu = false }) }
            }
        }
        val filtered = events.asReversed().filter { e ->
            (selectedCategory == "全部类别" || e.category == selectedCategory) &&
                (query.isBlank() || listOfNotNull(e.packageName, e.title, e.detail, e.source, e.category, e.processName, e.processId?.toString()).any { v -> v.contains(query, true) })
        }
        Text("显示 ${filtered.size} / ${events.size} 条 · 点击事件可展开原始证据字段", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
        if (filtered.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(if (events.isEmpty()) "尚无真实采集事件" else "没有匹配的事件", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) { items(filtered, key = { it.id }) { EventRow(it, annotations[it.id], onClick = { onSelectEvent(it.id) }) } }
    }
}

@Composable private fun EvidenceScreen(report: String, pcapStatus: String, logcatStatus: String, correlationStatus: String, excludedReviewCount: Int,
    correlation: StaticReportAnalyzer.Correlation?, processTimeline: ProcessTimelineAnalyzer.Result, processIdentity: ProcessIdentityAnalyzer.Result, assessment: EvidenceAssessmentAnalyzer.Result,
    traceQuery: String, onTraceQueryChange: (String) -> Unit, reverseTrace: ReverseEvidenceTrace.Result, onSelectEvent: (String) -> Unit,
    onImport: () -> Unit, onImportPcap: () -> Unit, onImportLogcat: () -> Unit,
    onExportCorrelation: () -> Unit, onManifest: () -> Unit, onExportBundle: () -> Unit, onExportHtml: () -> Unit, onClear: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("证据与关联", color = MaterialTheme.colorScheme.onSurface, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        if (excludedReviewCount > 0) Text("$excludedReviewCount 条被人工标记为误匹配/已排除的事件已从派生分析中剔除；原始证据与导出记录仍完整保留。", color = MaterialTheme.colorScheme.tertiary, fontSize = 10.sp)
        Surface(color = panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("APKForge 静态报告", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text(report, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, modifier = Modifier.padding(vertical = 9.dp))
                OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.UploadFile, null); Text(" 导入 JSON 静态报告") }
                Text("${correlation?.report?.components?.size ?: 0} 个组件 · ${correlation?.report?.domains?.size ?: 0} 个静态域名", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                Text(correlationStatus, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, modifier = Modifier.padding(vertical = 5.dp))
                Text("${correlation?.links?.size ?: 0} 条关联 · ${correlation?.unmatchedDomains?.size ?: 0} 个未匹配域名 · ${correlation?.unmatchedComponents?.size ?: 0} 个未匹配组件", color = MaterialTheme.colorScheme.primary, fontSize = 10.sp)
                if (correlation != null) {
                    OutlinedButton(onClick = onExportCorrelation, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Share, null); Text(" 导出证据关联 JSON") }
                    correlation.report.warnings.forEach { Text("提示：$it", color = MaterialTheme.colorScheme.tertiary, fontSize = 10.sp) }
                    correlation.links.take(5).forEach { link -> Text("✓ ${link.kind} · ${link.subject} · ${link.confidence}", color = MaterialTheme.colorScheme.primary, fontSize = 10.sp) }
                }
                Text("只建立有直接证据的域名匹配和包级活动匹配；不会将组件声明误判为组件执行。", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
            }
        }
        Surface(color = panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("证据反向追踪", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text("输入事件 ID、包名、PID、域名或关键词，查看可追溯的关联事件。", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, modifier = Modifier.padding(vertical = 6.dp))
                OutlinedTextField(value = traceQuery, onValueChange = onTraceQueryChange, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("例如 com.example.app / 1234 / api.example.com") })
                Text("${reverseTrace.seedEventIds.size} 条种子事件 · ${reverseTrace.nodes.size} 个追踪节点 · ${reverseTrace.edges.size} 条关联边 · ${reverseTrace.staticMatches.size} 条静态匹配", color = MaterialTheme.colorScheme.primary, fontSize = 10.sp, modifier = Modifier.padding(vertical = 7.dp))
                reverseTrace.nodes.take(8).forEach { node -> Text("${node.category} · ${node.packageName ?: "未归属"} · ${node.title} · ${node.relation}  ›", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp, modifier = Modifier.fillMaxWidth().clickable { onSelectEvent(node.eventId) }.padding(vertical = 4.dp)) }
                reverseTrace.staticMatches.take(5).forEach { match -> Text("静态匹配：${match.kind} · ${match.subject} · ${match.confidence}", color = MaterialTheme.colorScheme.primary, fontSize = 9.sp) }
                if (reverseTrace.truncated) Text("结果达到节点上限，已截断。", color = MaterialTheme.colorScheme.tertiary, fontSize = 9.sp)
                Text("追踪边仅表达明确 PID、包名上下文、文本域名匹配或时间邻近；不代表因果或完整调用链。", color = MaterialTheme.colorScheme.tertiary, fontSize = 9.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
        Surface(color = panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("进程级时间线", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text("${processTimeline.timelines.size} 个包级时间线 · ${processTimeline.links.size} 条时间邻近关系 · ${processTimeline.unattributedNetworkEvents.size} 条未归属网络事件", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, modifier = Modifier.padding(vertical = 7.dp))
                processTimeline.timelines.take(4).forEach { timeline ->
                    Text("${timeline.packageName} · ${timeline.events.size} 条事件 · ${timeline.categories.entries.joinToString { it.key + ":" + it.value }}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                }
                Text("时间邻近只表示同包名事件的先后关系，不证明因果；PCAP 无包名的网络事件不会被强行归入进程。", color = MaterialTheme.colorScheme.tertiary, fontSize = 10.sp, modifier = Modifier.padding(top = 7.dp))
            }
        }
        Surface(color = panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("交叉证据评估", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text("${assessment.findings.size} 类发现 · ${assessment.observedEventCount} 条事件 · ${assessment.temporalOnlyLinkCount} 条仅时间邻近关系", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, modifier = Modifier.padding(vertical = 7.dp))
                assessment.findings.take(8).forEach { finding ->
                    Text("${finding.title} · ${finding.count} · ${finding.level}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                    Text(finding.explanation, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp, modifier = Modifier.padding(bottom = 5.dp))
                }
                Text("评估只整理证据，不判定恶意性；未观察到不等于未发生，时间邻近不等于因果。", color = MaterialTheme.colorScheme.tertiary, fontSize = 10.sp, modifier = Modifier.padding(top = 5.dp))
            }
        }
        Surface(color = panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("PID 进程身份", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text("${processIdentity.sessions.size} 个 PID 生命周期 · ${processIdentity.lifecycleEventsWithoutPid.size} 条缺少目标 PID · ${processIdentity.unmatchedExitEvents.size} 条未匹配退出", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, modifier = Modifier.padding(vertical = 7.dp))
                processIdentity.sessions.take(6).forEach { session ->
                    Text("PID ${session.pid} · ${session.processName ?: session.packageName ?: "未知进程"} · ${session.state}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                }
                Text("PID 只采用 am_proc_start/am_proc_died 中明确记录的目标 PID；logcat 行首 PID 是日志写入者 PID，不能冒充目标应用 PID。网络流量仍不做 PID 强行归属。", color = MaterialTheme.colorScheme.tertiary, fontSize = 10.sp, modifier = Modifier.padding(top = 7.dp))
            }
        }
        Surface(color = panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("离线网络证据", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text(pcapStatus, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, modifier = Modifier.padding(vertical = 8.dp))
                OutlinedButton(onClick = onImportPcap, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Wifi, null); Text(" 导入 PCAP 抓包文件") }
                Text("支持经典 PCAP 的 IPv4 TCP/UDP 流量元数据与 DNS 查询解析。PCAPNG、IPv6、进程 UID 归属和 HTTPS 明文暂不支持。导入只离线解析，不会重放流量。", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
            }
        }
        Surface(color = panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("ADB 系统日志证据", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text(logcatStatus, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, modifier = Modifier.padding(vertical = 8.dp))
                OutlinedButton(onClick = onImportLogcat, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Terminal, null); Text(" 导入 logcat 文本") }
                Text("从电脑或其他 ADB 工具导出 logcat -v threadtime 文本后导入。仅识别系统活动日志中的进程启动、退出和 Activity 启动；不自动连接 ADB、不读取其他应用私有目录。", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
            }
        }
        Surface(color = panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("会话导出", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text("事件 JSONL 与会话清单 JSON 分开导出，便于后续合并分析。", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, modifier = Modifier.padding(vertical = 8.dp))
                Button(onClick = onExportBundle, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.FolderZip, null); Text(" 导出当前分析窗口证据包 ZIP") }
                Text("此处 ZIP 与 HTML 报告使用最近最多 2,000 条事件窗口；要完整备份全部历史事件，请到「项目」页导出项目 ZIP。", color = MaterialTheme.colorScheme.tertiary, fontSize = 10.sp)
                OutlinedButton(onClick = onExportHtml, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Description, null); Text(" 导出可阅读 HTML 调查报告") }
                OutlinedButton(onClick = onManifest, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Description, null); Text(" 单独导出会话清单") }
                OutlinedButton(onClick = onClear, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.DeleteOutline, null); Text(" 清空本地事件记录") }
            }
        }
    }
}

@Composable private fun ProjectsScreen(
    activeProject: InvestigationProject?,
    projects: List<InvestigationProject>,
    targets: List<InvestigationTarget>,
    sessions: List<InvestigationSession>,
    comparison: ProjectComparisonAnalyzer.Result,
    running: Boolean,
    message: String,
    onSwitchProject: (String) -> Unit,
    onCreateProject: (String) -> Unit,
    onRenameProject: (String) -> Unit,
    onImportProject: () -> Unit,
    onSelectTarget: (InvestigationTarget) -> Unit,
    onExportProject: () -> Unit
) {
    var projectMenu by remember { mutableStateOf(false) }
    var newProjectName by remember { mutableStateOf("") }
    var renameProjectName by remember(activeProject?.id, activeProject?.name) { mutableStateOf(activeProject?.name ?: "") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("调查项目", color = MaterialTheme.colorScheme.onSurface, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Text("把多个 APK、采集会话和证据放进同一个调查空间", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
            }
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(20.dp)) {
                Text("${targets.size} TARGETS", Modifier.padding(horizontal = 10.dp, vertical = 7.dp), color = accent, fontSize = 9.sp)
            }
        }
        Surface(color = panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("当前工作空间", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Box {
                    OutlinedButton(onClick = { projectMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(activeProject?.name ?: "未知项目", modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
                        Icon(Icons.Default.ExpandMore, null)
                    }
                    DropdownMenu(expanded = projectMenu, onDismissRequest = { projectMenu = false }) {
                        projects.forEach { project ->
                            DropdownMenuItem(
                                text = { Column { Text(project.name); Text("${project.id.take(8)} · ${Date(project.updatedAt)}", fontSize = 9.sp, color = Color.Gray) } },
                                onClick = { projectMenu = false; onSwitchProject(project.id) }
                            )
                        }
                    }
                }
                Text(if (running) "正在采集：切换项目前需要先停止采集。" else "可以在不同项目之间切换；每个项目有独立事件、标注和会话档案。", color = if (running) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                OutlinedTextField(
                    value = newProjectName, onValueChange = { if (it.length <= 80) newProjectName = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("新调查项目名称") }, placeholder = { Text("例如：荣耀天气行为调查") }
                )
                Button(onClick = { onCreateProject(newProjectName); newProjectName = "" }, enabled = newProjectName.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, null); Text(" 创建并切换项目")
                }
                OutlinedTextField(
                    value = renameProjectName, onValueChange = { if (it.length <= 80) renameProjectName = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("重命名当前项目") }
                )
                OutlinedButton(onClick = { onRenameProject(renameProjectName) }, enabled = renameProjectName.isNotBlank() && renameProjectName != activeProject?.name, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Edit, null); Text(" 保存项目名称")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onImportProject, enabled = !running, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.FolderOpen, null); Text(" 导入 ZIP")
                    }
                    OutlinedButton(onClick = onExportProject, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.FolderZip, null); Text(" 导出 ZIP")
                    }
                }
                Text(message, color = MaterialTheme.colorScheme.primary, fontSize = 10.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricCard("APK 目标", targets.size.toString(), Modifier.weight(1f))
            MetricCard("采集会话", sessions.size.toString(), Modifier.weight(1f))
            MetricCard("已归档事件", sessions.sumOf { it.eventCount }.toString(), Modifier.weight(1f))
        }
        Surface(color = panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("APK 目标档案", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text("从「证据」页导入更多静态报告", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp)
                }
                if (targets.isEmpty()) Text("尚无 APK 目标。导入 APKForge JSON 静态报告后，会自动登记到当前项目。", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                targets.forEach { target ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onSelectTarget(target) }.padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(color = MaterialTheme.colorScheme.onSurfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.size(38.dp)) {
                            Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Android, null, tint = accent) }
                        }
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(target.label, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Text(target.packageName ?: "未识别包名", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp)
                            Text("报告 ${if (target.staticReportJson == null) "不可读取" else "已保存"} · ${SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(target.importedAt))}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp)
                        }
                        Icon(Icons.Default.ChevronRight, null, tint = accent)
                    }
                    Divider(color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Surface(color = panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("跨目标比较", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text("比较所有已登记静态报告的域名与组件重合，并检查项目级 DNS 观察。", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                Text("${comparison.targetCount} 个可解析目标 · ${comparison.packageActivityObservations.size} 个包级活动匹配 · ${comparison.sharedDomains.size} 个共有域名 · ${comparison.sharedComponents.size} 个同名组件 · ${comparison.domainObservations.size} 个 DNS 观察", color = accent, fontSize = 10.sp)
                comparison.packageActivityObservations.take(10).forEach { item ->
                    Text("包级观察 · ${item.packageName} · ${item.eventIds.size} 条 · ${item.categories.entries.joinToString { it.key + ":" + it.value }}", color = MaterialTheme.colorScheme.primary, fontSize = 9.sp)
                }
                if (comparison.sharedDomains.isEmpty() && comparison.sharedComponents.isEmpty()) {
                    Text("目前没有发现跨目标的静态域名/组件重合。", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                }
                comparison.sharedDomains.take(10).forEach { item ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("域名 · ${item.value}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                        Text("涉及：${item.targetLabels.joinToString("、")}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp)
                    }
                }
                comparison.sharedComponents.take(6).forEach { item ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("同名组件 · ${item.value}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                        Text("涉及：${item.targetLabels.joinToString("、")}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp)
                    }
                }
                comparison.pairOverlaps.take(8).forEach { pair ->
                    Text("${pair.leftTarget} ↔ ${pair.rightTarget} · 域名 ${pair.sharedDomains} · 组件 ${pair.sharedComponents}", color = MaterialTheme.colorScheme.primary, fontSize = 9.sp)
                }
                comparison.domainObservations.take(8).forEach { item ->
                    Text("DNS 观察 · ${item.domain} · ${item.eventIds.size} 条事件", color = MaterialTheme.colorScheme.primary, fontSize = 9.sp)
                }
                comparison.limitations.take(3).forEach { Text("限制：$it", color = MaterialTheme.colorScheme.tertiary, fontSize = 9.sp) }
            }
        }
        Surface(color = panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("采集与导入会话", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                if (sessions.isEmpty()) Text("当前项目还没有会话。实时采集、静态报告、PCAP 和 logcat 导入都会建立会话记录。", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                sessions.take(15).forEach { session ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            when (session.type) {
                                "live_capture" -> Icons.Default.Radar
                                "pcap_import" -> Icons.Default.Wifi
                                "logcat_import" -> Icons.Default.Terminal
                                else -> Icons.Default.Description
                            }, null, tint = accent, modifier = Modifier.size(18.dp)
                        )
                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                            Text(session.targetLabel + " · " + when (session.type) {
                                "live_capture" -> "实时采集"
                                "pcap_import" -> "PCAP 导入"
                                "logcat_import" -> "logcat 导入"
                                "static_report_import" -> "静态报告导入"
                                else -> session.type
                            }, color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
                            Text("${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(session.startedAt))} · ${session.sourceName.ifBlank { "本地采集" }}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp)
                        }
                        Text("${session.eventCount} 条", color = accent, fontSize = 9.sp)
                    }
                }
            }
        }
        Text("项目比较使用当前界面载入的最近事件窗口（默认最多 2,000 条）；完整历史仍纳入项目 ZIP。静态字段重合不代表 APK 之间发生通信；原始事件与人工标注分别保存。", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp)
    }
}

@Composable private fun SettingsScreen(access: Boolean, onPermission: () -> Unit, onExport: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("设置与权限", color = MaterialTheme.colorScheme.onSurface, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        Surface(color = panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CapabilityLine("Usage Access", if (access) "已授权" else "未授权", access)
                OutlinedButton(onClick = onPermission, modifier = Modifier.fillMaxWidth()) { Text("打开 Usage Access 设置") }
                OutlinedButton(onClick = onExport, modifier = Modifier.fillMaxWidth()) { Text("导出当前事件 JSONL") }
            }
        }
        Text("隐私：当前版本的事件保存在应用私有目录，不上传服务器。卸载应用会清除本地数据。", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
    }
}

@Composable private fun CapabilityLine(label: String, value: String, enabled: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) { Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, modifier = Modifier.weight(1f)); Text(value, color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary, fontSize = 11.sp) }
}
@Composable private fun TargetRow(app: TargetApp, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(app.label, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp); Text(app.packageName + (if (app.isSystem) " · 系统应用" else " · 第三方应用") + (if (app.isDebuggable) " · 可调试" else ""), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp) }
        if (selected) Icon(Icons.Default.CheckCircle, null, tint = accent)
    }
}
@Composable private fun MetricCard(label: String, value: String, modifier: Modifier) {
    Surface(modifier, color = panel, shape = RoundedCornerShape(17.dp)) { Column(Modifier.padding(12.dp)) { Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp); Text(value, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 5.dp)) } }
}
@Composable private fun EventRow(e: RuntimeEvent, annotation: EvidenceAnnotation?, onClick: () -> Unit) {
    var expanded by remember(e.id) { mutableStateOf(false) }
    val time = remember(e.timestamp) { SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()).format(Date(e.timestamp)) }
    Surface(color = panel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded; onClick() }) { Column(Modifier.padding(13.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(e.title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f)); Text(e.confidence, color = accent, fontSize = 10.sp) }
        Text(e.packageName ?: "未知包名", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
        Text(e.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        annotation?.let { Text("人工复核：${it.verdict}" + if (it.note.isNotBlank()) " · ${it.note.take(72)}" else "", color = if (it.verdict in setOf("误匹配", "已排除")) MaterialTheme.colorScheme.tertiary else accent, fontSize = 9.sp) }
        Text("$time · ${e.source} · ${e.category}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
        if (expanded) {
            Divider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 8.dp))
            Text("原始证据字段", color = accent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            Text("eventId: ${e.id}", color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
            Text("timestamp: ${e.timestamp}", color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
            Text("source: ${e.source}", color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
            Text("confidence: ${e.confidence}", color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
            Text("processId: ${e.processId ?: "unknown"} · processName: ${e.processName ?: "unknown"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
            Text("loggerPid: ${e.loggerPid ?: "unknown"} · threadId: ${e.threadId ?: "unknown"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
            e.limitation?.let { Text("limitation: $it", color = MaterialTheme.colorScheme.tertiary, fontSize = 10.sp) }
        } else Text("点击展开来源、PID、事件 ID 与限制", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp)
    } }
}
@Composable private fun EventDetailDialog(event: RuntimeEvent, annotation: EvidenceAnnotation?, onSaveReview: (String, String) -> Unit, onRemoveReview: () -> Unit, onDismiss: () -> Unit) {
    val time = remember(event.timestamp) { SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()).format(Date(event.timestamp)) }
    var verdict by remember(event.id, annotation) { mutableStateOf(annotation?.verdict ?: "待确认") }
    var note by remember(event.id, annotation) { mutableStateOf(annotation?.note ?: "") }
    val verdicts = listOf("重要", "误匹配", "待确认", "已排除")
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = panel,
        title = { Text("事件证据详情", color = MaterialTheme.colorScheme.onSurface) },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(event.title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text("${event.category} · $time", color = accent, fontSize = 11.sp)
                Text("事件 ID：${event.id}", color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
                Text("包名：${event.packageName ?: "未归属"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
                Text("会话 ID：${event.sessionId ?: "未归属（旧版记录）"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
                Text("来源：${event.source} · 置信标记：${event.confidence}", color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
                Text("目标 PID：${event.processId ?: "未知"} · 进程名：${event.processName ?: "未知"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
                Text("日志写入者 PID：${event.loggerPid ?: "未知"} · TID：${event.threadId ?: "未知"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
                Text("原始详情", color = accent, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                Text(event.detail, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp)
                event.limitation?.let { Text("限制：$it", color = MaterialTheme.colorScheme.tertiary, fontSize = 10.sp) }
                Text("来源定位：当前事件模型保存来源名称与原始详情，但不保存导入文件的字节偏移或原始行号；不能据此声称已定位到原文件行。", color = MaterialTheme.colorScheme.tertiary, fontSize = 10.sp)
                Divider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 5.dp))
                Text("人工复核（独立于原始证据）", color = accent, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                Text("机器采集记录不会因人工标注而被改写。", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    verdicts.forEach { label ->
                        FilterChip(selected = verdict == label, onClick = { verdict = label }, label = { Text(label, fontSize = 10.sp) })
                    }
                }
                OutlinedTextField(value = note, onValueChange = { if (it.length <= 2000) note = it }, label = { Text("调查备注（最多 2000 字）") }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4)
                annotation?.let { Text("上次复核：${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(it.updatedAt))}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp) }
                Text("规范化事件 JSON", color = accent, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                Text(event.toJson().toString(2), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp)
            }
        },
        confirmButton = {
            Row {
                if (annotation != null) TextButton(onClick = onRemoveReview) { Text("清除标注") }
                TextButton(onClick = { onSaveReview(verdict, note.trim()) }) { Text("保存复核") }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        }
    )
}

private object CaptureServiceState {
    fun isRunning(context: android.content.Context): Boolean = context.getSharedPreferences("livetrace", 0).getBoolean("running_hint", false)
}

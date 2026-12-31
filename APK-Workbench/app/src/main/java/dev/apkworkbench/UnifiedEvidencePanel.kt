package dev.apkworkbench

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.apkworkbench.runtime.model.RuntimeEvent
import dev.apkworkbench.runtime.session.SandboxSessionManager
import dev.apkworkbench.runtime.report.StaticRuntimeCorrelator
import dev.apkworkbench.runtime.store.StoredSandboxSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shared evidence surface. Static indicators are kept distinct from observed runtime events. */
@Composable
internal fun UnifiedEvidencePanel(context: Context, selectedApkName: String, staticReport: String, endpoints: List<String>) {
    val scope = rememberCoroutineScope()
    var sessions by remember { mutableStateOf<List<StoredSandboxSession>>(emptyList()) }
    var selectedSessionId by remember { mutableStateOf<String?>(null) }
    var events by remember { mutableStateOf<List<RuntimeEvent>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("静态分析与动态证据将在同一 APK 工作区关联。") }

    fun reloadSessions() {
        loading = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { SandboxSessionManager(context).listSessions() } }
            result.onSuccess { rows ->
                sessions = rows
                if (selectedSessionId == null || rows.none { it.sessionId == selectedSessionId }) selectedSessionId = rows.firstOrNull()?.sessionId
                message = if (rows.isEmpty()) "尚无运行会话。静态分析可独立使用。" else "已载入 ${rows.size} 个会话。"
            }.onFailure { message = "读取会话失败：${it.message}" }
            loading = false
        }
    }

    fun loadEvents(sessionId: String) {
        selectedSessionId = sessionId
        loading = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { SandboxSessionManager(context).listEvents(sessionId, 500) } }
            result.onSuccess { events = it; message = "已载入 ${it.size} 条运行时证据。" }
                .onFailure { message = "读取运行时证据失败：${it.message}" }
            loading = false
        }
    }

    LaunchedEffect(Unit) { reloadSessions() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("统一分析工作区 · 静态 / 动态证据", style = MaterialTheme.typography.titleMedium)
            Text("当前 APK：$selectedApkName", style = MaterialTheme.typography.bodySmall)
            Text("静态指标：已提取 ${endpoints.size} 个域名/IP 候选。", style = MaterialTheme.typography.bodySmall)
            if (endpoints.isNotEmpty()) Text(endpoints.take(8).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            Text("静态报告摘要：${staticReport.take(220).replace('\n', ' ')}", style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("运行时会话与证据", style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = { reloadSessions() }, enabled = !loading) { Text("刷新") }
            }
            Text(message, style = MaterialTheme.typography.bodySmall)
            sessions.forEach { session ->
                Surface(modifier = Modifier.fillMaxWidth().clickable { loadEvents(session.sessionId) },
                    color = if (session.sessionId == selectedSessionId) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small) {
                    Column(Modifier.padding(8.dp)) {
                        Text("${session.packageName} · ${session.state.name}", style = MaterialTheme.typography.labelLarge)
                        Text("SHA-256 ${session.apkSha256.take(16)}… · ${session.sessionId.take(8)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            val correlations = remember(endpoints, events) { StaticRuntimeCorrelator.correlate(endpoints, events) }
            if (events.isNotEmpty()) {
                HorizontalDivider()
                Text("静态 / 动态交叉证据 · ${correlations.size} 项", style = MaterialTheme.typography.titleSmall)
                if (correlations.isEmpty()) Text("当前会话没有观察到与静态指标匹配的运行时证据；这不代表目标未使用这些指标。", style = MaterialTheme.typography.bodySmall)
                correlations.take(20).forEach { match ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text("${match.kind} · ${match.indicator}", style = MaterialTheme.typography.labelMedium)
                        Text("事件 ${match.event.id} · ${match.event.collector} · ${match.event.timestampEpochMs}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
                Text("事件时间线 · ${events.size} 条（最多显示最近 30 条）", style = MaterialTheme.typography.titleSmall)
                events.takeLast(30).asReversed().forEach { event ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text("${event.category} / ${event.action}", style = MaterialTheme.typography.labelMedium)
                        Text("${event.subject.orEmpty()} · ${event.collector} · ${event.coverage}/${event.confidence}", style = MaterialTheme.typography.bodySmall)
                        Text("${event.timestampEpochMs} · PID ${event.processId ?: "—"}", style = MaterialTheme.typography.labelSmall)
                    }
                    HorizontalDivider()
                }
            }
            Text("能力边界：会话创建和证据浏览已接入；尚未代表 Guest APK 已在虚拟机中执行。未采集到的行为不会显示为已观测。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

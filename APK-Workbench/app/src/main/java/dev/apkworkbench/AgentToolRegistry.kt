package dev.apkworkbench

import org.json.JSONArray
import org.json.JSONObject
import dev.apkworkbench.runtime.model.RuntimeEvent
import dev.apkworkbench.runtime.report.SmartEventAggregator
import dev.apkworkbench.runtime.store.StoredSandboxSession

/**
 * Model-agnostic local tool registry.
 *
 * The exported schema follows the OpenAI-compatible tools/function format.
 * The dispatcher is the single source of truth: every advertised tool has a
 * concrete implementation below and returns a JSON object.
 */
object AgentToolRegistry {
    data class Context(
        val fileName: String = "",
        val report: String = "",
        val entries: List<String> = emptyList(),
        val endpoints: List<String> = emptyList(),
        val operationExecutor: ((String, String, String) -> JSONObject)? = null,
        val runtimeSessions: List<StoredSandboxSession> = emptyList(),
        val runtimeEvents: List<RuntimeEvent> = emptyList(),
        val activeSessionId: String? = null,
        val runtimeEventSequence: (() -> Sequence<RuntimeEvent>)? = null,
        val runtimeEventCount: Long = runtimeEvents.size.toLong(),
        val runtimeEventSequenceForSession: ((String) -> Sequence<RuntimeEvent>)? = null,
        val runtimeEventCountForSession: ((String) -> Long)? = null
    )

    private data class Tool(
        val name: String,
        val description: String,
        val parameters: JSONObject
    )

    private fun schema(properties: JSONObject, required: List<String> = emptyList()) =
        JSONObject()
            .put("type", "object")
            .put("properties", properties)
            .put("required", JSONArray(required))
            .put("additionalProperties", false)

    private val tools: List<Tool> by lazy {
        listOf(
            Tool("get_analysis_summary", "获取当前 APK/文件的分析摘要。", schema(JSONObject())),
            Tool("list_runtime_sessions", "列出本地保存的动态分析会话。", schema(JSONObject())),
            Tool("get_runtime_event_summary", "获取指定或当前动态会话的事件统计与无损聚合数量。", schema(
                JSONObject().put("session_id", JSONObject().put("type", "string").put("description", "可选；省略时使用当前会话。"))
            )),
            Tool("list_runtime_events", "分页读取指定或当前动态会话的事件；相同操作的重复事件按完整参数签名聚合，原始事件 ID 和时间范围保留。", schema(
                JSONObject().put("session_id", JSONObject().put("type", "string").put("description", "可选；省略时使用当前会话。"))
                    .put("offset", JSONObject().put("type", "integer"))
                    .put("limit", JSONObject().put("type", "integer").put("description", "每页最多 200 条，默认 50。")),
                emptyList()
            )),
            Tool("list_analyzed_files", "列出分析得到的 APK 条目或 Smali 文件。可用 limit 限制数量。", schema(
                JSONObject().put("limit", JSONObject().put("type", "integer").put("description", "最多返回多少项，默认 200，最大 2000。"))
            )),
            Tool("search_analysis", "在当前分析报告和文件路径清单中搜索关键词。", schema(
                JSONObject().put("query", JSONObject().put("type", "string").put("description", "要搜索的文本"))
                    .put("limit", JSONObject().put("type", "integer").put("description", "最多返回多少条，默认 100。")),
                listOf("query")
            )),
            Tool("get_declared_permissions", "读取分析报告中的 Android、厂商及应用自定义权限审计结果。", schema(JSONObject())),
            Tool("get_detected_ad_sdks", "读取静态特征扫描识别到的广告或聚合广告 SDK。", schema(JSONObject())),
            Tool("list_network_endpoints", "列出静态扫描发现的域名和 IP 地址；不推测端点用途。", schema(
                JSONObject().put("limit", JSONObject().put("type", "integer").put("description", "最多返回多少项，默认 500。"))
            )),
            Tool("translate_local", "使用 APK 内置离线词典进行中英术语/短语互译。", schema(
                JSONObject().put("text", JSONObject().put("type", "string").put("description", "待翻译文本"))
                    .put("direction", JSONObject().put("type", "string").put("enum", JSONArray(listOf("auto", "zh-en", "en-zh"))).put("description", "自动判断或指定方向"))
            , listOf("text"))),
            Tool("run_apk_operation", "在当前导入的 APK/XML 文件上执行已实现的本地处理或审计。不会执行 APK 代码，也不提供签名校验绕过、第三方代码隐蔽注入或凭据操作。", schema(
                JSONObject()
                    .put("operation", JSONObject().put("type", "string").put("enum", JSONArray(listOf(
                        "xml_decode", "xml_format", "xml_batch_replace", "apk_optimize", "apk_coexist",
                        "res_obfuscate", "res_shrink", "res_deobfuscate", "signature_audit",
                        "dex_strings", "data_reuse", "dex_obfuscation", "dex_repartition",
                        "logging_template", "provider_template"
                    ))))
                    .put("find", JSONObject().put("type", "string"))
                    .put("replace", JSONObject().put("type", "string")),
                listOf("operation")
            )),
            Tool("format_json", "格式化并校验 JSON 对象或数组。", schema(
                JSONObject().put("json", JSONObject().put("type", "string").put("description", "原始 JSON 文本")),
                listOf("json")
            ))
        )
    }

    /** Export directly as the common OpenAI-compatible tools array. */
    fun openAiToolsJson(): JSONArray = JSONArray().also { array ->
        tools.forEach { tool ->
            array.put(JSONObject()
                .put("type", "function")
                .put("function", JSONObject()
                    .put("name", tool.name)
                    .put("description", tool.description)
                    .put("parameters", tool.parameters)))
        }
    }

    /** MCP schema uses name/description/inputSchema and intentionally omits file-mutating operations. */
    fun mcpToolsJson(): JSONArray = JSONArray().also { array ->
        tools.filter { it.name != "run_apk_operation" }.forEach { tool ->
            array.put(JSONObject().put("name", tool.name).put("description", tool.description)
                .put("inputSchema", tool.parameters))
        }
    }

    fun toolNames(): List<String> = tools.map { it.name }
 
    /** Convenience adapter for an OpenAI-style tool_call object. */
    fun handleToolCall(toolCallJson: String, context: Context): JSONObject {
        return try {
            val call = JSONObject(toolCallJson)
            val function = call.optJSONObject("function")
                ?: return error("INVALID_TOOL_CALL", "缺少 function 对象。")
            val name = function.optString("name")
            val arguments = function.optString("arguments", "{}")
            JSONObject()
                .put("tool_call_id", call.optString("id"))
                .put("name", name)
                .put("content", execute(name, arguments, context).toString())
        } catch (e: Exception) {
            error("INVALID_TOOL_CALL", e.message ?: "无法解析工具调用。")
        }
    }

    /**
     * Execute one model tool call. Invalid JSON, unknown names and invalid
     * arguments are returned as structured errors rather than thrown.
     */
    fun execute(name: String, argumentsJson: String, context: Context): JSONObject {
        val args = try { JSONObject(argumentsJson.ifBlank { "{}" }) }
        catch (e: Exception) { return error("INVALID_JSON", "工具参数不是有效 JSON：${e.message}") }

        return try {
            when (name) {
                "get_analysis_summary" -> JSONObject()
                    .put("ok", true)
                    .put("fileName", context.fileName)
                    .put("reportPreview", context.report.take(12000))
                    .put("reportLength", context.report.length)
                    .put("reportTruncated", context.report.length > 12000)
                    .put("fileCount", context.entries.size)
                    .put("endpointCount", context.endpoints.size)
                    .put("runtimeSessionCount", context.runtimeSessions.size)
                    .put("activeSessionId", context.activeSessionId)
                    .put("runtimeEventCount", context.runtimeEventCount)
                "list_runtime_sessions" -> JSONObject().put("ok", true)
                    .put("total", context.runtimeSessions.size)
                    .put("items", JSONArray().apply {
                        context.runtimeSessions.take(100).forEach { session ->
                            put(JSONObject().put("sessionId", session.sessionId)
                                .put("packageName", session.packageName).put("apkSha256", session.apkSha256)
                                .put("state", session.state.name).put("createdAtEpochMs", session.createdAtEpochMs))
                        }
                    })
                "get_runtime_event_summary" -> {
                    val sessionId = args.optString("session_id", context.activeSessionId.orEmpty()).ifBlank { context.activeSessionId.orEmpty() }
                    if (sessionId.isBlank()) return JSONObject().put("ok", true).put("sessionId", JSONObject.NULL)
                        .put("rawEventCount", 0).put("operationGroupCount", 0)
                    if (context.runtimeSessions.none { it.sessionId == sessionId }) return error("UNKNOWN_SESSION", "未找到指定动态会话。")
                    val sequence = context.runtimeEventSequenceForSession?.invoke(sessionId)
                        ?: (if (sessionId == context.activeSessionId) context.runtimeEventSequence?.invoke() else null)
                        ?: context.runtimeEvents.asSequence()
                    val groupCount = SmartEventAggregator.aggregateOrdered(sequence).count()
                    val categoriesSequence = context.runtimeEventSequenceForSession?.invoke(sessionId)
                        ?: (if (sessionId == context.activeSessionId) context.runtimeEventSequence?.invoke() else null)
                        ?: context.runtimeEvents.asSequence()
                    val categories = categoriesSequence.groupingBy { it.category.name }.eachCount()
                    val total = context.runtimeEventCountForSession?.invoke(sessionId)
                        ?: if (sessionId == context.activeSessionId) context.runtimeEventCount else context.runtimeEvents.size.toLong()
                    JSONObject().put("ok", true).put("sessionId", sessionId)
                        .put("rawEventCount", total).put("operationGroupCount", groupCount)
                        .put("categories", JSONObject().apply { categories.forEach { (key, value) -> put(key, value) } })
                }
                "list_runtime_events" -> {
                    val offset = args.optInt("offset", 0).coerceAtLeast(0)
                    val limit = args.optInt("limit", 50).coerceIn(1, 200)
                    val sessionId = args.optString("session_id", context.activeSessionId.orEmpty()).ifBlank { context.activeSessionId.orEmpty() }
                    if (sessionId.isBlank()) return JSONObject().put("ok", true).put("sessionId", JSONObject.NULL).put("items", JSONArray())
                    if (context.runtimeSessions.none { it.sessionId == sessionId }) return error("UNKNOWN_SESSION", "未找到指定动态会话。")
                    val sequence = context.runtimeEventSequenceForSession?.invoke(sessionId)
                        ?: (if (sessionId == context.activeSessionId) context.runtimeEventSequence?.invoke() else null)
                        ?: context.runtimeEvents.asSequence()
                    val pageGroups = SmartEventAggregator.aggregateOrdered(sequence).drop(offset).take(limit + 1).toList()
                    val hasMore = pageGroups.size > limit
                    val groups = pageGroups.take(limit)
                    val total = context.runtimeEventCountForSession?.invoke(sessionId)
                        ?: if (sessionId == context.activeSessionId) context.runtimeEventCount else context.runtimeEvents.size.toLong()
                    JSONObject().put("ok", true).put("sessionId", sessionId)
                        .put("rawEventCount", total)
                        .put("offset", offset).put("limit", limit)
                        .put("nextOffset", offset + groups.size).put("hasMore", hasMore)
                        .put("items", JSONArray().apply {
                            groups.forEach { group ->
                                val e = group.representative
                                put(JSONObject().put("count", group.count)
                                    .put("firstTimestampEpochMs", group.firstTimestampEpochMs)
                                    .put("lastTimestampEpochMs", group.lastTimestampEpochMs)
                                    .put("durationMs", group.durationMs)
                                    .put("eventIds", JSONArray(group.eventIds)).put("eventIdsTruncated", group.eventIdsTruncated)
                                    .put("category", e.category.name).put("action", e.action)
                                    .put("packageName", e.packageName).put("processId", e.processId).put("threadId", e.threadId)
                                    .put("subject", e.subject).put("attributes", JSONObject().apply { e.attributes.forEach { (k, v) -> put(k, v) } })
                                    .put("collector", e.collector).put("coverage", e.coverage.name).put("confidence", e.confidence.name)
                                    .put("note", e.note))
                            }
                        })
                }
                "list_analyzed_files" -> {
                    val limit = args.optInt("limit", 200).coerceIn(1, 2000)
                    JSONObject().put("ok", true).put("total", context.entries.size)
                        .put("items", JSONArray(context.entries.take(limit)))
                }
                "search_analysis" -> {
                    val query = args.optString("query").trim()
                    if (query.isEmpty()) return error("MISSING_ARGUMENT", "query 不能为空。")
                    val limit = args.optInt("limit", 100).coerceIn(1, 500)
                    val matches = (context.report.lines().mapIndexed { i, line -> "报告第 ${i + 1} 行：$line" } +
                        context.entries.map { "文件：$it" })
                        .filter { it.contains(query, ignoreCase = true) }.take(limit).map { it.take(500) }
                    JSONObject().put("ok", true).put("query", query)
                        .put("totalMatches", matches.size).put("matches", JSONArray(matches))
                }
                "get_declared_permissions" -> JSONObject().put("ok", true)
                    .put("permissions", JSONArray(sectionLines(context.report, "【权限审计】", "【广告 SDK 识别】")))
                "get_detected_ad_sdks" -> JSONObject().put("ok", true)
                    .put("items", JSONArray(sectionLines(context.report, "【广告 SDK 识别】", "【DEX 反汇编】")
                        .filter { it.startsWith("• ") }.map { it.removePrefix("• ") }))
                "list_network_endpoints" -> {
                    val limit = args.optInt("limit", 500).coerceIn(1, 5000)
                    JSONObject().put("ok", true).put("total", context.endpoints.size)
                        .put("items", JSONArray(context.endpoints.take(limit)))
                }
                "translate_local" -> {
                    val text = args.optString("text")
                    if (text.isBlank()) return error("MISSING_ARGUMENT", "text 不能为空。")
                    val direction = args.optString("direction", "auto")
                    val result = LocalDictionary.translate(text, direction)
                    JSONObject().put("ok", true).put("source", text)
                        .put("direction", result.direction).put("translation", result.text)
                        .put("matchedTerms", result.matchedTerms)
                        .put("note", "离线词典匹配，不等同于神经机器翻译。")
                }
                "run_apk_operation" -> {
                    val operation = args.optString("operation")
                    val executor = context.operationExecutor
                        ?: return error("NO_OPERATION_CONTEXT", "当前会话没有绑定可执行的输入文件操作器。")
                    val allowed = setOf(
                        "xml_decode", "xml_format", "xml_batch_replace", "apk_optimize", "apk_coexist",
                        "res_obfuscate", "res_shrink", "res_deobfuscate", "signature_audit",
                        "dex_strings", "data_reuse", "dex_obfuscation", "dex_repartition",
                        "logging_template", "provider_template"
                    )
                    if (operation !in allowed) return error("UNSUPPORTED_OPERATION", "该操作不允许通过 Agent 执行。")
                    executor(operation, args.optString("find"), args.optString("replace"))
                }
                "format_json" -> {
                    val raw = args.optString("json")
                    if (raw.isBlank()) return error("MISSING_ARGUMENT", "json 不能为空。")
                    val formatted = when (raw.trimStart().firstOrNull()) {
                        '{' -> JSONObject(raw).toString(2)
                        '[' -> JSONArray(raw).toString(2)
                        else -> return error("INVALID_JSON_ROOT", "仅支持 JSON object 或 array。")
                    }
                    JSONObject().put("ok", true).put("formatted", formatted)
                }
                else -> error("UNKNOWN_TOOL", "未注册工具：$name。请先读取工具清单。")
            }
        } catch (e: Exception) {
            error("TOOL_EXECUTION_FAILED", e.message ?: e.javaClass.simpleName)
        }
    }

    private fun sectionLines(report: String, start: String, end: String): List<String> {
        val lines = report.lines()
        val from = lines.indexOfFirst { it.contains(start) }
        if (from < 0) return emptyList()
        val to = lines.drop(from + 1).indexOfFirst { it.contains(end) }.let { if (it < 0) lines.size else it + from + 1 }
        return lines.subList(from + 1, to).filter { it.isNotBlank() }
    }

    private fun error(code: String, message: String) =
        JSONObject().put("ok", false).put("error", JSONObject().put("code", code).put("message", message))
}

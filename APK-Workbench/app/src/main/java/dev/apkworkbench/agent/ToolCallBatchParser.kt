package dev.apkworkbench.agent

import org.json.JSONArray
import org.json.JSONObject

data class ParsedToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String,
    val sourceIndex: Int
)

data class ToolCallParseResult(val calls: List<ParsedToolCall>, val format: String)

object ToolCallBatchParser {
    fun parse(raw: String): ToolCallParseResult {
        val cleaned = raw.trim()
            .removePrefix("```json").removePrefix("```")
            .removeSuffix("```").trim()
        val root = cleaned.let {
            require(it.isNotEmpty()) { "请输入 AI 生成的工具调用 JSON。" }
            when (it.first()) {
                '{' -> JSONObject(it)
                '[' -> JSONArray(it)
                else -> error("仅支持 JSON object 或 array。")
            }
        }
        val calls = when (root) {
            is JSONArray -> (0 until root.length()).map { parseOne(root.getJSONObject(it), it) }
            is JSONObject -> {
                val choices = root.optJSONArray("choices")
                val wrappedCalls = choices?.optJSONObject(0)?.optJSONObject("message")?.optJSONArray("tool_calls")
                val messageCalls = root.optJSONObject("message")?.optJSONArray("tool_calls")
                val array = root.optJSONArray("tool_calls")
                    ?: root.optJSONArray("toolCalls")
                    ?: root.optJSONArray("calls")
                    ?: wrappedCalls
                    ?: messageCalls
                if (array != null) {
                    (0 until array.length()).map { parseOne(array.getJSONObject(it), it) }
                } else if (root.optString("method") == "tools/call") {
                    val params = root.optJSONObject("params") ?: error("MCP tools/call 缺少 params。")
                    listOf(ParsedToolCall(root.optString("id", "call-0"),
                        params.optString("name"), params.optJSONObject("arguments")?.toString() ?: "{}", 0))
                } else {
                    listOf(parseOne(root, 0))
                }
            }
            else -> error("不支持的 JSON 根节点。")
        }
        require(calls.isNotEmpty()) { "没有找到工具调用。" }
        require(calls.size <= 100) { "单批最多解析 100 个工具调用。" }
        calls.forEach { require(it.name.isNotBlank()) { "第 ${it.sourceIndex + 1} 项缺少工具名称。" } }
        return ToolCallParseResult(calls, when (root) {
            is JSONArray -> "JSON array"
            is JSONObject -> if (root.has("tool_calls") || root.has("toolCalls") || root.has("calls")) "OpenAI-compatible batch" else if (root.optString("method") == "tools/call") "MCP tools/call" else "single tool call"
            else -> "unknown"
        })
    }

    private fun parseOne(item: JSONObject, index: Int): ParsedToolCall {
        if (item.optString("method") == "tools/call") {
            val params = item.optJSONObject("params") ?: error("第 ${index + 1} 项 MCP tools/call 缺少 params。")
            val args = params.optJSONObject("arguments") ?: JSONObject()
            return ParsedToolCall(item.optString("id", "call-$index"), params.optString("name"), args.toString(), index)
        }
        val function = item.optJSONObject("function")
        val name = function?.optString("name").orEmpty().ifBlank { item.optString("name") }
        val args = function?.opt("arguments") ?: item.opt("arguments")
        val argumentsJson = when (args) {
            is JSONObject -> args.toString()
            is String -> args.ifBlank { "{}" }.also { JSONObject(it) }
            null -> "{}"
            else -> error("第 ${index + 1} 项 arguments 必须是 JSON object 或 JSON 字符串。")
        }
        return ParsedToolCall(item.optString("id", "call-$index"), name, argumentsJson, index)
    }
}

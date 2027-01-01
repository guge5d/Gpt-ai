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

/**
 * Accepts common tool-call envelopes emitted by OpenAI-compatible, Anthropic,
 * Gemini and MCP clients. Parsing is deliberately separate from execution:
 * callers must review and authorize every parsed call before dispatch.
 */
object ToolCallBatchParser {
    private const val MAX_CALLS = 100
    private const val MAX_INPUT_BYTES = 2 * 1024 * 1024
    private const val MAX_ARGUMENT_CHARS = 256 * 1024

    fun parse(raw: String): ToolCallParseResult {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_INPUT_BYTES) { "输入超过 2 MiB，请分批粘贴。" }
        val cleaned = raw.trim()
            .removePrefix("```json").removePrefix("```")
            .removeSuffix("```").trim()
        require(cleaned.isNotEmpty()) { "请输入 AI 生成的工具调用 JSON。" }
        val root: Any = when (cleaned.first()) {
            '{' -> JSONObject(cleaned)
            '[' -> JSONArray(cleaned)
            else -> error("仅支持 JSON object 或 array。")
        }

        val calls = when (root) {
            is JSONArray -> parseArray(root)
            is JSONObject -> parseObject(root)
            else -> error("不支持的 JSON 根节点。")
        }
        require(calls.isNotEmpty()) { "没有找到工具调用。请粘贴模型返回的工具调用结构，而不是普通文字。" }
        calls.forEachIndexed { index, call ->
            require(call.name.isNotBlank()) { "第 ${index + 1} 项缺少工具名称。" }
            require(call.argumentsJson.length <= MAX_ARGUMENT_CHARS) { "第 ${index + 1} 项参数超过 256 KiB。" }
        }
        val format = when (root) {
            is JSONArray -> "JSON array / MCP batch"
            is JSONObject -> when {
                root.has("tool_calls") || root.has("toolCalls") || root.has("calls") -> "OpenAI-compatible batch"
                root.has("choices") -> "Chat Completions"
                root.has("content") -> "Anthropic tool_use"
                root.has("functionCalls") || root.has("functionCall") -> "Gemini function call"
                root.optString("method") == "tools/call" -> "MCP tools/call"
                root.has("function_call") -> "OpenAI function_call"
                else -> "single tool call"
            }
            else -> "unknown"
        }
        return ToolCallParseResult(calls, format)
    }

    private fun parseObject(root: JSONObject): List<ParsedToolCall> {
        val choices = root.optJSONArray("choices")
        val choiceMessage = choices?.optJSONObject(0)?.optJSONObject("message")
        val message = root.optJSONObject("message")
        val output = root.optJSONObject("output")
        val arrays = listOfNotNull(
            root.optJSONArray("tool_calls"),
            root.optJSONArray("toolCalls"),
            root.optJSONArray("calls"),
            choiceMessage?.optJSONArray("tool_calls"),
            message?.optJSONArray("tool_calls"),
            root.optJSONArray("functionCalls"),
            root.optJSONArray("content"),
            message?.optJSONArray("content"),
            output?.optJSONArray("content")
        )
        if (arrays.isNotEmpty()) {
            require(arrays.sumOf { it.length() } <= MAX_CALLS) { "单批最多解析 $MAX_CALLS 个工具调用。" }
            val calls = mutableListOf<ParsedToolCall>()
            arrays.forEach { array ->
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    when {
                        item.optString("type") == "tool_use" -> calls += parseAnthropic(item, calls.size)
                        item.has("functionCall") -> calls += parseGemini(item.optJSONObject("functionCall") ?: JSONObject(), calls.size)
                        item.optString("type") == "function_call" -> calls += parseGemini(item, calls.size)
                        item.optString("type") == "function" -> calls += parseOne(item, calls.size)
                        item.optString("type") == "text" -> Unit
                        else -> calls += parseOne(item, calls.size)
                    }
                }
            }
            return calls
        }

        val functionCall = root.optJSONObject("function_call")
        if (functionCall != null) return listOf(parseGemini(functionCall, 0))
        val geminiCall = root.optJSONObject("functionCall")
        if (geminiCall != null) return listOf(parseGemini(geminiCall, 0))
        if (root.optString("method") == "tools/call") return listOf(parseMcp(root, 0))
        if (root.has("function") || root.has("name")) return listOf(parseOne(root, 0))
        return emptyList()
    }

    private fun parseArray(array: JSONArray): List<ParsedToolCall> {
        require(array.length() <= MAX_CALLS) { "单批最多解析 $MAX_CALLS 个工具调用。" }
        return (0 until array.length()).map { index ->
            val item = array.optJSONObject(index) ?: error("第 ${index + 1} 项必须是 JSON object。")
            when {
                item.optString("method") == "tools/call" -> parseMcp(item, index)
                item.optString("type") == "tool_use" -> parseAnthropic(item, index)
                item.has("functionCall") -> parseGemini(item.optJSONObject("functionCall") ?: JSONObject(), index)
                else -> parseOne(item, index)
            }
        }
    }

    /** Handles OpenAI function envelopes and Gemini top-level args. */
    private fun parseOne(item: JSONObject, index: Int): ParsedToolCall {
        if (item.optString("method") == "tools/call") return parseMcp(item, index)
        val function = item.optJSONObject("function")
        val name = function?.optString("name").orEmpty().ifBlank { item.optString("name") }
        val args = function?.opt("arguments")
            ?: item.opt("arguments")
            ?: item.opt("args")
            ?: item.opt("input")
        return ParsedToolCall(item.optString("id", "call-$index"), name, normalizeArguments(args, index), index)
    }

    private fun parseMcp(item: JSONObject, index: Int): ParsedToolCall {
        val params = item.optJSONObject("params") ?: error("第 ${index + 1} 项 MCP tools/call 缺少 params。")
        return ParsedToolCall(item.optString("id", "call-$index"), params.optString("name"),
            normalizeArguments(params.opt("arguments"), index), index)
    }

    private fun parseAnthropic(item: JSONObject, index: Int): ParsedToolCall =
        ParsedToolCall(item.optString("id", "call-$index"), item.optString("name"),
            normalizeArguments(item.opt("input"), index), index)

    private fun parseGemini(item: JSONObject, index: Int): ParsedToolCall =
        ParsedToolCall(item.optString("id", "call-$index"), item.optString("name"),
            normalizeArguments(item.opt("args") ?: item.opt("arguments"), index), index)

    private fun normalizeArguments(value: Any?, index: Int): String = when (value) {
        is JSONObject -> value.toString()
        is String -> value.ifBlank { "{}" }.also { JSONObject(it) }
        null, JSONObject.NULL -> "{}"
        else -> error("第 ${index + 1} 项 arguments/input 必须是 JSON object 或 JSON 字符串。")
    }
}

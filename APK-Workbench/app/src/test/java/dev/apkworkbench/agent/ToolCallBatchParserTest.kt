package dev.apkworkbench.agent

import org.junit.Assert.*
import org.junit.Test

class ToolCallBatchParserTest {
    @Test fun parsesOpenAiToolCallsBatch() {
        val parsed = ToolCallBatchParser.parse("""{"tool_calls":[{"id":"1","type":"function","function":{"name":"get_analysis_summary","arguments":"{}"}},{"id":"2","function":{"name":"list_analyzed_files","arguments":"{\"limit\":10}"}}]}""")
        assertEquals(2, parsed.calls.size)
        assertEquals("list_analyzed_files", parsed.calls[1].name)
    }

    @Test fun parsesMcpToolsCall() {
        val parsed = ToolCallBatchParser.parse("""{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"get_analysis_summary","arguments":{}}}""")
        assertEquals("get_analysis_summary", parsed.calls.single().name)
    }

    @Test fun parsesFencedJsonAndChatCompletionWrapper() {
        val parsed = ToolCallBatchParser.parse("""```json
{"choices":[{"message":{"tool_calls":[{"id":"x","function":{"name":"get_analysis_summary","arguments":{}}}]}}]}
```""")
        assertEquals("get_analysis_summary", parsed.calls.single().name)
    }

    @Test fun parsesMcpCallsInsideBatchArray() {
        val parsed = ToolCallBatchParser.parse("""[{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"list_runtime_events","arguments":{"limit":10}}}]""")
        assertEquals("list_runtime_events", parsed.calls.single().name)
        assertEquals("""{"limit":10}""", parsed.calls.single().argumentsJson)
    }

    @Test fun rejectsMalformedArguments() {
        try {
            ToolCallBatchParser.parse("""{"name":"x","arguments":"not-json"}""")
            fail("expected parse error")
        } catch (_: Exception) { }
    }
}

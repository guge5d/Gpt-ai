package dev.webforge.studio

import org.junit.Assert.*
import org.junit.Test

class AiToolRequestProcessorTest {
    @Test fun parsesSimpleReadonlyRequests() {
        val requests = AiToolRequestProcessor.parse("""[{"tool":"get_network_events","arguments":{"limit":500}}]""")
        assertEquals(1, requests.size)
        assertEquals("get_network_events", requests.single().name)
        assertEquals(500, requests.single().arguments.optInt("limit"))
    }

    @Test fun parsesOpenAiToolCalls() {
        val requests = AiToolRequestProcessor.parse("""{"tool_calls":[{"id":"call-1","type":"function","function":{"name":"get_console_logs","arguments":"{\"limit\":12}"}}]}""")
        assertEquals("get_console_logs", requests.single().name)
        assertEquals(12, requests.single().arguments.optInt("limit"))
    }

    @Test fun rejectsToolsOutsideReadonlyAllowlist() {
        try {
            AiToolRequestProcessor.parse("""[{"tool":"execute_javascript","arguments":{"code":"alert(1)"}}]""")
            fail("Unlisted tools must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("白名单"))
        }
    }

    @Test fun rejectsMoreThanFiftyRequests() {
        val input = (1..51).joinToString(prefix = "[", postfix = "]") {
            """{"tool":"get_console_logs","arguments":{}}"""
        }
        try {
            AiToolRequestProcessor.parse(input)
            fail("More than 50 requests must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("50"))
        }
    }

    @Test fun rejectsUtf8PayloadAbove256KiB() {
        val input = "界".repeat(90_000)
        try {
            AiToolRequestProcessor.parse(input)
            fail("Oversized UTF-8 input must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("256 KiB"))
        }
    }
    @Test fun rejectsTrailingNonJsonContent() {
        try {
            AiToolRequestProcessor.parse("""[{"tool":"get_console_logs","arguments":{}}] ignore-this""")
            fail("Trailing content must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("尾随"))
        }
    }

}

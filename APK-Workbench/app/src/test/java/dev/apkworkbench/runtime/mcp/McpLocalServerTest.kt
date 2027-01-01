package dev.apkworkbench.runtime.mcp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.Socket

class McpLocalServerTest {
    private fun request(endpoint: McpServerEndpoint, token: String, body: String): String {
        Socket(endpoint.host, endpoint.port).use { socket ->
            val bytes = body.toByteArray(Charsets.UTF_8)
            val headers = "POST /mcp HTTP/1.1\r\nHost: ${endpoint.host}\r\nAuthorization: Bearer $token\r\nContent-Type: application/json\r\nAccept: application/json, text/event-stream\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().apply { write(headers.toByteArray(Charsets.US_ASCII)); write(bytes); flush() }
            return socket.getInputStream().readBytes().toString(Charsets.UTF_8)
        }
    }

    @Test fun initializeAndToolsListAreAvailableWithToken() {
        val server = McpLocalServer(
            toolsProvider = { JSONArray().put(JSONObject().put("name", "get_analysis_summary")) },
            callHandler = { _, _ -> JSONObject().put("ok", true) }
        )
        val endpoint = server.start()
        try {
            val response = request(endpoint, endpoint.bearerToken,
                """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}""")
            assertTrue(response.contains("200 OK"))
            assertTrue(response.contains("apk-workbench"))
            val tools = request(endpoint, endpoint.bearerToken,
                """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}""")
            assertTrue(tools.contains("get_analysis_summary"))
        } finally {
            server.stop()
        }
    }

    @Test fun rejectsInvalidBearerToken() {
        val server = McpLocalServer({ JSONArray() }, { _, _ -> JSONObject() })
        val endpoint = server.start()
        try {
            val response = request(endpoint, "wrong-token",
                """{"jsonrpc":"2.0","id":1,"method":"ping"}""")
            assertTrue(response.contains("401 Unauthorized"))
        } finally {
            server.stop()
        }
    }

    @Test fun rejectsUnsupportedProtocolVersion() {
        val server = McpLocalServer({ JSONArray() }, { _, _ -> JSONObject() })
        val endpoint = server.start()
        try {
            val response = request(endpoint, endpoint.bearerToken,
                """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"1900-01-01"}}""")
            assertTrue(response.contains("Unsupported protocol version"))
        } finally {
            server.stop()
        }
    }

    @Test fun rejectsNonJsonRpcRequests() {
        val server = McpLocalServer({ JSONArray() }, { _, _ -> JSONObject() })
        val endpoint = server.start()
        try {
            val response = request(endpoint, endpoint.bearerToken,
                """{"id":1,"method":"ping"}""")
            assertTrue(response.contains("400 Bad Request"))
            assertTrue(response.contains("jsonrpc must be 2.0"))
        } finally {
            server.stop()
        }
    }
}

package dev.webforge.studio

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.Socket

class LocalMcpServerTest {
    private data class HttpResult(val status: Int, val headers: String, val body: String) {
        fun header(name: String): String? = Regex("(?im)^" + Regex.escape(name) + ":\\s*(.+)$")
            .find(headers)?.groupValues?.get(1)?.trim()
    }

    private fun post(server: LocalMcpServer, body: JSONObject, session: String? = null): HttpResult {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        Socket("127.0.0.1", server.boundPort).use { socket ->
            val headers = buildString {
                append("POST /mcp HTTP/1.1\r\n")
                append("Host: 127.0.0.1:${server.boundPort}\r\n")
                append("Authorization: Bearer ${server.authToken}\r\n")
                append("Content-Type: application/json\r\n")
                append("Accept: application/json, text/event-stream\r\n")
                append("Content-Length: ${bytes.size}\r\n")
                if (session != null) {
                    append("MCP-Session-Id: $session\r\n")
                    append("MCP-Protocol-Version: 2025-11-25\r\n")
                }
                append("Connection: close\r\n\r\n")
            }
            socket.getOutputStream().apply {
                write(headers.toByteArray(Charsets.ISO_8859_1))
                write(bytes)
                flush()
            }
            val response = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
            val split = response.indexOf("\r\n\r\n")
            assertTrue("HTTP response must contain header separator", split >= 0)
            val responseHeaders = response.substring(0, split)
            val status = responseHeaders.lineSequence().first().split(" ").getOrNull(1)?.toInt()
                ?: error("Invalid HTTP status line")
            return HttpResult(status, responseHeaders, response.substring(split + 4))
        }
    }

    private fun postWithExtraHeaders(server: LocalMcpServer, body: JSONObject, extraHeaders: String): HttpResult {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        Socket("127.0.0.1", server.boundPort).use { socket ->
            val headers = buildString {
                append("POST /mcp HTTP/1.1\r\n")
                if (extraHeaders.lineSequence().none { it.substringBefore(':').equals("Host", true) }) {
                    append("Host: 127.0.0.1:${server.boundPort}\r\n")
                }
                if (extraHeaders.lineSequence().none { it.substringBefore(':').equals("Authorization", true) }) {
                    append("Authorization: Bearer ${server.authToken}\r\n")
                }
                if (extraHeaders.lineSequence().none { it.substringBefore(':').equals("Content-Type", true) }) {
                    append("Content-Type: application/json\r\n")
                }
                if (extraHeaders.lineSequence().none { it.substringBefore(':').equals("Accept", true) }) {
                    append("Accept: application/json, text/event-stream\r\n")
                }
                append(extraHeaders)
                append("Content-Length: ${bytes.size}\r\n")
                append("Connection: close\r\n\r\n")
            }
            socket.getOutputStream().apply {
                write(headers.toByteArray(Charsets.ISO_8859_1))
                write(bytes)
                flush()
            }
            val response = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
            val split = response.indexOf("\r\n\r\n")
            assertTrue(split >= 0)
            val responseHeaders = response.substring(0, split)
            val status = responseHeaders.lineSequence().first().split(" ").getOrNull(1)?.toInt()
                ?: error("Invalid HTTP status line")
            return HttpResult(status, responseHeaders, response.substring(split + 4))
        }
    }

    private fun initializeRequest(id: Int) = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id)
        .put("method", "initialize")
        .put("params", JSONObject()
            .put("protocolVersion", "2025-11-25")
            .put("capabilities", JSONObject())
            .put("clientInfo", JSONObject().put("name", "unit-test").put("version", "1")))

    @Test fun preservesExistingSessionsWhenCapacityIsReached() {
        val server = LocalMcpServer(McpSnapshotProvider { _, _ -> JSONObject() }, port = 0)
        assertTrue(server.start())
        try {
            val sessions = (1..16).map { index ->
                val response = post(server, initializeRequest(index))
                assertEquals(200, response.status)
                response.header("MCP-Session-Id") ?: error("Missing session header")
            }
            val overflow = post(server, initializeRequest(17))
            assertEquals(503, overflow.status)

            val ping = post(
                server,
                JSONObject().put("jsonrpc", "2.0").put("id", 99).put("method", "ping"),
                sessions.first()
            )
            assertEquals(200, ping.status)
            assertTrue(JSONObject(ping.body).has("result"))
        } finally {
            server.stop()
        }
    }

    @Test fun requiresNegotiatedProtocolVersionForSessionRequests() {
        val server = LocalMcpServer(McpSnapshotProvider { _, _ -> JSONObject() }, port = 0)
        assertTrue(server.start())
        try {
            val initialized = post(server, initializeRequest(1))
            val session = initialized.header("MCP-Session-Id") ?: error("Missing session header")
            // Deliberately omit MCP-Protocol-Version after initialization.
            val response = Socket("127.0.0.1", server.boundPort).use { socket ->
                val body = JSONObject().put("jsonrpc", "2.0").put("id", 2).put("method", "ping")
                    .toString().toByteArray(Charsets.UTF_8)
                val headers = "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:${server.boundPort}\r\n" +
                    "Authorization: Bearer ${server.authToken}\r\nContent-Type: application/json\r\n" +
                    "Accept: application/json, text/event-stream\r\nMCP-Session-Id: $session\r\n" +
                    "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                socket.getOutputStream().apply {
                    write(headers.toByteArray(Charsets.ISO_8859_1)); write(body); flush()
                }
                socket.getInputStream().readBytes().toString(Charsets.UTF_8)
            }
            assertTrue(response.startsWith("HTTP/1.1 400"))
        } finally {
            server.stop()
        }
    }    
    @Test fun servesIndependentClientsConcurrentlyWithinConfiguredLimit() {
        val active = java.util.concurrent.atomic.AtomicInteger(0)
        val maximum = java.util.concurrent.atomic.AtomicInteger(0)
        val entered = java.util.concurrent.CountDownLatch(4)
        val server = LocalMcpServer(McpSnapshotProvider { _, _ ->
            val now = active.incrementAndGet()
            maximum.updateAndGet { previous -> maxOf(previous, now) }
            entered.countDown()
            entered.await(2, java.util.concurrent.TimeUnit.SECONDS)
            active.decrementAndGet()
            JSONObject().put("ok", true)
        }, port = 0)
        assertTrue(server.start())
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val initialized = post(server, initializeRequest(1))
            val session = initialized.header("MCP-Session-Id") ?: error("Missing session header")
            val calls = (1..4).map { index ->
                java.util.concurrent.Callable {
                    post(server, JSONObject()
                        .put("jsonrpc", "2.0")
                        .put("id", index)
                        .put("method", "tools/call")
                        .put("params", JSONObject()
                            .put("name", "get_console_logs")
                            .put("arguments", JSONObject())), session)
                }
            }
            val results = pool.invokeAll(calls).map { it.get() }
            assertTrue(results.all { it.status == 200 })
            assertTrue("Requests should overlap across client workers", maximum.get() >= 2)
            assertTrue("Concurrency must not exceed four worker slots", maximum.get() <= 4)
        } finally {
            pool.shutdownNow()
            server.stop()
        }
    }

    @Test fun rejectsTransferEncodingAndDuplicateHttpHeaders() {
        val server = LocalMcpServer(McpSnapshotProvider { _, _ -> JSONObject() }, port = 0)
        assertTrue(server.start())
        try {
            val transferEncoding = postWithExtraHeaders(
                server, initializeRequest(1), "Transfer-Encoding: chunked\r\n"
            )
            assertEquals(400, transferEncoding.status)

            val duplicateLength = postWithExtraHeaders(
                server, initializeRequest(2), "Content-Length: 1\r\n"
            )
            assertEquals(400, duplicateLength.status)
        } finally {
            server.stop()
        }
    }

    @Test fun rejectsNonLoopbackHostAndOrigin() {
        val server = LocalMcpServer(McpSnapshotProvider { _, _ -> JSONObject() }, port = 0)
        assertTrue(server.start())
        try {
            val invalidHost = postWithExtraHeaders(
                server, initializeRequest(1), "Host: 127.0.0.1.evil\r\n"
            )
            assertEquals(403, invalidHost.status)

            val invalidOrigin = postWithExtraHeaders(
                server, initializeRequest(2), "Origin: https://attacker.example\r\n"
            )
            assertEquals(403, invalidOrigin.status)

            val wrongPortHost = postWithExtraHeaders(
                server, initializeRequest(3), "Host: 127.0.0.1:1\r\n"
            )
            assertEquals(403, wrongPortHost.status)

            val wrongPortOrigin = postWithExtraHeaders(
                server, initializeRequest(4), "Origin: http://localhost:1\r\n"
            )
            assertEquals(403, wrongPortOrigin.status)
        } finally {
            server.stop()
        }
    }

    @Test fun stopRevokesTokenAndClearsSessions() {
        val server = LocalMcpServer(McpSnapshotProvider { _, _ -> JSONObject() }, port = 0)
        assertTrue(server.start())
        val oldToken = server.authToken
        val initialized = post(server, initializeRequest(1))
        assertEquals(200, initialized.status)
        server.stop()
        assertFalse(server.isRunning())
        assertTrue(server.authToken.isBlank())
        assertFalse(oldToken.isBlank())
        assertEquals("已停止", server.status)
    }

    @Test fun rejectsFifthSimultaneousClientWhenFourSlotsAreOccupied() {
        val entered = java.util.concurrent.CountDownLatch(4)
        val release = java.util.concurrent.CountDownLatch(1)
        val server = LocalMcpServer(McpSnapshotProvider { _, _ ->
            entered.countDown()
            release.await(3, java.util.concurrent.TimeUnit.SECONDS)
            JSONObject().put("ok", true)
        }, port = 0)
        assertTrue(server.start())
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val initialized = post(server, initializeRequest(1))
            val session = initialized.header("MCP-Session-Id") ?: error("Missing session header")
            val pending = (1..4).map { id ->
                pool.submit<HttpResult> {
                    post(server, JSONObject().put("jsonrpc", "2.0").put("id", id)
                        .put("method", "tools/call").put("params", JSONObject()
                            .put("name", "get_console_logs").put("arguments", JSONObject())), session)
                }
            }
            assertTrue("Four clients should occupy all worker slots", entered.await(2, java.util.concurrent.TimeUnit.SECONDS))
            val overflow = post(server, JSONObject().put("jsonrpc", "2.0").put("id", 5)
                .put("method", "tools/call").put("params", JSONObject()
                    .put("name", "get_console_logs").put("arguments", JSONObject())), session)
            assertEquals(503, overflow.status)
            release.countDown()
            assertTrue(pending.all { it.get().status == 200 })
        } finally {
            release.countDown()
            pool.shutdownNow()
            server.stop()
        }
    }

    @Test fun rejectsInvalidMediaTypes() {
        val server = LocalMcpServer(McpSnapshotProvider { _, _ -> JSONObject() }, port = 0)
        assertTrue(server.start())
        try {
            val invalidContentType = postWithExtraHeaders(
                server, initializeRequest(1), "Content-Type: application/jsonp\r\n"
            )
            assertEquals(415, invalidContentType.status)

            val invalidAccept = postWithExtraHeaders(
                server, initializeRequest(2), "Accept: application/jsonp, text/event-streaming\r\n"
            )
            assertEquals(406, invalidAccept.status)
        } finally {
            server.stop()
        }
    }

    @Test fun avoidsDuplicatingLargeResultsInStructuredContent() {
        val server = LocalMcpServer(McpSnapshotProvider { name, _ ->
            if (name == "get_page_context") JSONObject().put("html", "x".repeat(300_000))
            else JSONObject().put("ok", true)
        }, port = 0)
        assertTrue(server.start())
        try {
            val initialized = post(server, initializeRequest(1))
            val session = initialized.header("MCP-Session-Id") ?: error("Missing session header")
            fun call(id: Int, name: String) = JSONObject().put("jsonrpc", "2.0").put("id", id)
                .put("method", "tools/call").put("params", JSONObject()
                    .put("name", name).put("arguments", JSONObject()))

            val small = JSONObject(post(server, call(2, "get_console_logs"), session).body)
                .getJSONObject("result")
            assertTrue(small.has("structuredContent"))

            val large = JSONObject(post(server, call(3, "get_page_context"), session).body)
                .getJSONObject("result")
            assertFalse(large.has("structuredContent"))
            assertTrue(large.getJSONArray("content").getJSONObject(0).getString("text").contains("html"))
        } finally {
            server.stop()
        }
    }

    @Test fun rejectsInvalidBearerTokens() {
        val server = LocalMcpServer(McpSnapshotProvider { _, _ -> JSONObject() }, port = 0)
        assertTrue(server.start())
        try {
            val unauthorized = postWithExtraHeaders(
                server, initializeRequest(1), "Authorization: Bearer incorrect-token\r\n"
            )
            assertEquals(401, unauthorized.status)
        } finally {
            server.stop()
        }
    }

}

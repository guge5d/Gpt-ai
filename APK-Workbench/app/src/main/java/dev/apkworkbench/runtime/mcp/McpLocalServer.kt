package dev.apkworkbench.runtime.mcp

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

data class McpServerEndpoint(val host: String, val port: Int, val bearerToken: String) {
    val url: String get() = "http://$host:$port/mcp"
}

/**
 * Stateless, same-device MCP Streamable HTTP endpoint.
 *
 * Security boundary: loopback bind, random bearer token, bounded request size
 * and concurrency, short socket timeout, and caller-supplied read-only tools.
 * This intentionally does not expose the server to the LAN or the public web.
 */
class McpLocalServer(
    private val toolsProvider: () -> JSONArray,
    private val callHandler: (String, JSONObject) -> JSONObject
) {
    companion object {
        private const val PROTOCOL_VERSION = "2025-03-26"
        private const val MAX_BODY_BYTES = 1_048_576
        private const val MAX_HEADER_BYTES = 16_384
    }

    private val running = AtomicBoolean(false)
    private val clientSlots = Semaphore(4)
    @Volatile private var socket: ServerSocket? = null
    @Volatile private var worker: Thread? = null
    @Volatile private var endpoint: McpServerEndpoint? = null

    @Synchronized
    fun start(): McpServerEndpoint {
        endpoint?.takeIf { running.get() }?.let { return it }
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val tokenBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes)
        val result = McpServerEndpoint("127.0.0.1", server.localPort, token)
        socket = server
        endpoint = result
        running.set(true)
        worker = Thread({ acceptLoop(server, token) }, "apk-workbench-mcp").apply { isDaemon = true; start() }
        return result
    }

    @Synchronized
    fun stop() {
        running.set(false)
        runCatching { socket?.close() }
        socket = null
        worker = null
        endpoint = null
    }

    fun isRunning(): Boolean = running.get()
    fun currentEndpoint(): McpServerEndpoint? = endpoint

    private fun acceptLoop(server: ServerSocket, token: String) {
        while (running.get()) {
            try {
                val client = server.accept()
                if (!clientSlots.tryAcquire()) {
                    client.close()
                } else {
                    Thread({
                        try { client.use { handle(it, token) } }
                        finally { clientSlots.release() }
                    }, "apk-mcp-client").apply { isDaemon = true; start() }
                }
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun handle(client: Socket, token: String) {
        client.soTimeout = 5_000
        val input = client.getInputStream()
        val headerBytes = readHeaders(input) ?: run { respond(client, 400, errorBody("BAD_HEADERS", "Invalid or oversized HTTP headers")); return }
        val headerText = String(headerBytes, Charsets.US_ASCII)
        val lines = headerText.split("\r\n")
        val request = lines.firstOrNull().orEmpty().split(' ')
        val method = request.getOrNull(0).orEmpty()
        val path = request.getOrNull(1).orEmpty()
        val headers = lines.drop(1).mapNotNull { line ->
            val i = line.indexOf(':')
            if (i <= 0) null else line.substring(0, i).trim().lowercase() to line.substring(i + 1).trim()
        }.toMap()
        if (method != "POST" || path != "/mcp") { respond(client, 404, errorBody("NOT_FOUND", "POST /mcp only")); return }

        val expectedAuth = "Bearer $token".toByteArray(Charsets.UTF_8)
        val actualAuth = headers["authorization"].orEmpty().toByteArray(Charsets.UTF_8)
        if (!MessageDigest.isEqual(expectedAuth, actualAuth)) { respond(client, 401, errorBody("UNAUTHORIZED", "Invalid bearer token")); return }
        if (!headers["content-type"].orEmpty().lowercase().startsWith("application/json")) {
            respond(client, 400, errorBody("CONTENT_TYPE", "application/json required")); return
        }
        val accept = headers["accept"].orEmpty()
        if (accept.isNotBlank() && !accept.contains("application/json") && !accept.contains("text/event-stream")) {
            respond(client, 400, errorBody("ACCEPT", "Accept must include application/json or text/event-stream")); return
        }
        if (headers.containsKey("transfer-encoding")) { respond(client, 400, errorBody("TRANSFER_ENCODING", "Chunked transfer is unsupported")); return }
        val length = headers["content-length"]?.toIntOrNull() ?: run { respond(client, 411, errorBody("LENGTH_REQUIRED", "Content-Length required")); return }
        if (length !in 1..MAX_BODY_BYTES) { respond(client, 413, errorBody("PAYLOAD_TOO_LARGE", "Request body exceeds 1 MiB")); return }

        val body = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val n = input.read(body, offset, length - offset)
            if (n < 0) { respond(client, 400, errorBody("TRUNCATED_BODY", "Request body ended early")); return }
            offset += n
        }
        val json = runCatching { JSONObject(String(body, Charsets.UTF_8)) }.getOrElse {
            respond(client, 400, errorBody("INVALID_JSON", "Expected one JSON-RPC object")); return
        }
        if (json.optString("jsonrpc") != "2.0") {
            respond(client, 400, errorBody("INVALID_JSONRPC", "jsonrpc must be 2.0")); return
        }
        val id = json.opt("id")
        val methodName = json.optString("method")
        if (methodName.isBlank()) { respond(client, 400, errorBody("MISSING_METHOD", "JSON-RPC method is required")); return }
        if (methodName.startsWith("notifications/")) {
            respond(client, 202, null)
            return
        }

        val response = when (methodName) {
            "initialize" -> {
                val params = json.optJSONObject("params") ?: JSONObject()
                val requestedVersion = params.optString("protocolVersion", PROTOCOL_VERSION)
                if (requestedVersion != PROTOCOL_VERSION) {
                    JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL)
                        .put("error", JSONObject().put("code", -32602)
                            .put("message", "Unsupported protocol version; supported: $PROTOCOL_VERSION"))
                } else {
                    JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL)
                        .put("result", JSONObject()
                            .put("protocolVersion", PROTOCOL_VERSION)
                            .put("capabilities", JSONObject().put("tools", JSONObject()))
                            .put("serverInfo", JSONObject().put("name", "apk-workbench").put("version", "0.5.0")))
                }
            }
            "ping" -> success(id, JSONObject())
            "tools/list" -> success(id, JSONObject().put("tools", toolsProvider()))
            "tools/call" -> {
                val params = json.optJSONObject("params") ?: JSONObject()
                val name = params.optString("name")
                if (name.isBlank()) {
                    JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL)
                        .put("error", JSONObject().put("code", -32602).put("message", "Tool name is required"))
                } else {
                    val argsValue = params.opt("arguments")
                    val args = when (argsValue) {
                        is JSONObject -> argsValue
                        null, JSONObject.NULL -> JSONObject()
                        else -> null
                    }
                    if (args == null) {
                        JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL)
                            .put("error", JSONObject().put("code", -32602).put("message", "Tool arguments must be a JSON object"))
                    } else {
                        val result = runCatching { callHandler(name, args) }
                            .getOrElse { JSONObject().put("ok", false).put("error", it.message ?: "tool failed") }
                        success(id, JSONObject()
                            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", result.toString(2))))
                            .put("isError", result.optBoolean("ok").not()))
                    }
                }
            }
            else -> JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL)
                .put("error", JSONObject().put("code", -32601).put("message", "Method not found: $methodName"))
        }
        respond(client, 200, response)
    }

    private fun readHeaders(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var matched = 0
        val marker = byteArrayOf(13, 10, 13, 10)
        while (out.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b < 0) return null
            out.write(b)
            if (b.toByte() == marker[matched]) matched++ else matched = if (b.toByte() == marker[0]) 1 else 0
            if (matched == marker.size) return out.toByteArray().copyOf(out.size() - marker.size)
        }
        return null
    }

    private fun success(id: Any?, result: JSONObject) =
        JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL).put("result", result)

    private fun errorBody(code: String, message: String) =
        JSONObject().put("error", JSONObject().put("code", code).put("message", message))

    private fun respond(client: Socket, status: Int, body: JSONObject?) {
        val bytes = body?.toString()?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        val reason = when (status) {
            200 -> "OK"; 202 -> "Accepted"; 400 -> "Bad Request"; 401 -> "Unauthorized"
            404 -> "Not Found"; 411 -> "Length Required"; 413 -> "Payload Too Large"; else -> "Error"
        }
        val headers = "HTTP/1.1 $status $reason\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\nMCP-Protocol-Version: $PROTOCOL_VERSION\r\n\r\n"
        runCatching {
            client.getOutputStream().apply { write(headers.toByteArray(Charsets.US_ASCII)); write(bytes); flush() }
        }
    }
}

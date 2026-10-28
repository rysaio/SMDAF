package com.smdaf.app.agent.gateway

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import com.smdaf.app.agent.tools.AgentToolProvider
import com.smdaf.app.agent.tools.ToolException
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

data class AgentGatewayStatus(
    val running: Boolean = false,
    val port: Int = 8747,
    val error: String? = null,
)

data class AgentAuditEntry(
    val at: String,
    val path: String,
    val tool: String,
    val success: Boolean,
)

class AgentGateway(
    private val scope: CoroutineScope,
    private val tools: AgentToolProvider,
    private val json: Json,
    private val tokenProvider: () -> String?,
) {
    private val mutableStatus = MutableStateFlow(AgentGatewayStatus())
    val status: StateFlow<AgentGatewayStatus> = mutableStatus.asStateFlow()

    private val mutableAudit = MutableStateFlow<List<AgentAuditEntry>>(emptyList())
    val audit: StateFlow<List<AgentAuditEntry>> = mutableAudit.asStateFlow()

    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    @Synchronized
    fun start(port: Int) {
        if (serverSocket?.isClosed == false && mutableStatus.value.port == port) return
        stop()

        runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 16)
            }
        }.onSuccess { socket ->
            serverSocket = socket
            mutableStatus.value = AgentGatewayStatus(running = true, port = port)
            acceptJob = scope.launch(Dispatchers.IO) {
                acceptLoop(socket)
            }
        }.onFailure { error ->
            mutableStatus.value = AgentGatewayStatus(
                running = false,
                port = port,
                error = error.message ?: "无法启动 Agent Gateway",
            )
        }
    }

    @Synchronized
    fun stop() {
        val previousPort = mutableStatus.value.port
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeSockets.forEach { socket -> runCatching { socket.close() } }
        activeSockets.clear()
        mutableStatus.value = AgentGatewayStatus(running = false, port = previousPort)
    }

    fun snapshotAudit(): List<AgentAuditEntry> = mutableAudit.value

    private suspend fun acceptLoop(server: ServerSocket) {
        while (!server.isClosed) {
            val socket = try {
                server.accept()
            } catch (_: Exception) {
                break
            }
            activeSockets += socket
            scope.launch(Dispatchers.IO) {
                try {
                    handleSocket(socket)
                } finally {
                    activeSockets -= socket
                    runCatching { socket.close() }
                }
            }
        }
    }

    private suspend fun handleSocket(socket: Socket) {
        socket.soTimeout = 15_000
        val request = try {
            readRequest(socket.getInputStream())
        } catch (_: Exception) {
            writeResponse(socket, HttpResponse(400, errorBody("bad_request", "无法读取请求")))
            return
        }

        val origin = request.headers["origin"]
        if (origin != null && !ALLOWED_ORIGIN.matches(origin)) {
            writeResponse(socket, HttpResponse(403, errorBody("forbidden_origin", "Origin 不受信任")))
            return
        }
        val expected = tokenProvider().orEmpty()
        val provided = request.headers["authorization"]
            ?.removePrefix("Bearer ")
            ?.trim()
            .orEmpty()
        if (expected.isBlank() || !constantTimeEquals(expected, provided)) {
            writeResponse(
                socket,
                HttpResponse(
                    401,
                    errorBody("unauthorized", "需要有效的 Bearer Token"),
                    headers = mapOf("WWW-Authenticate" to "Bearer"),
                ),
            )
            return
        }

        val path = request.path.substringBefore('?')
        val response = try {
            when {
                request.method == "GET" && path == "/health" -> healthResponse(path)
                request.method == "GET" && path == "/v1/tools" -> toolsResponse(path)
                request.method == "GET" && path == "/v1/context" ->
                    successResponse(tools.getContext(), auditPath = path)
                request.method == "POST" && path == "/v1/tools/call" ->
                    handleGenericToolCall(request.body, path)
                request.method == "POST" && path == "/v1/search" ->
                    handleToolRequest("search_videos", request.body, path)
                request.method == "POST" && path == "/v1/following/refresh" ->
                    handleToolRequest("refresh_following", request.body, path)
                request.method == "POST" && path == "/v1/video/open" ->
                    handleToolRequest("open_video", request.body, path)
                request.method == "POST" && path == "/v1/comments/filtered" ->
                    handleToolRequest("get_filtered_comments", request.body, path)
                request.method == "POST" && path == "/v1/comments/summarize" ->
                    handleToolRequest("summarize_comments", request.body, path)
                request.method == "POST" && path == "/v1/navigate" ->
                    handleToolRequest("navigate", request.body, path)
                path == "/mcp" && request.method == "POST" -> handleMcp(request.body)
                path == "/mcp" && request.method == "GET" -> HttpResponse(
                    405,
                    "",
                    headers = mapOf("Allow" to "POST"),
                )
                else -> HttpResponse(404, errorBody("not_found", "接口不存在"))
            }
        } catch (error: ToolException) {
            HttpResponse(
                400,
                errorBody(error.errorCode, error.message),
            )
        } catch (error: Exception) {
            HttpResponse(
                500,
                errorBody("internal_error", error.message ?: "Agent Gateway 内部错误"),
            )
        }
        writeResponse(socket, response)
    }

    private suspend fun handleGenericToolCall(body: String, path: String): HttpResponse {
        val root = parseObject(body)
        val name = root.string("name")
        if (name.isBlank()) throw ToolException("invalid_argument", "缺少工具名 name")
        val arguments = root["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        return successResponse(tools.call(name, arguments), toolName = name, auditPath = path)
    }

    private suspend fun handleToolRequest(
        name: String,
        body: String,
        path: String,
    ): HttpResponse {
        val arguments = if (body.isBlank()) JsonObject(emptyMap()) else parseObject(body)
        return successResponse(tools.call(name, arguments), toolName = name, auditPath = path)
    }

    private suspend fun handleMcp(body: String): HttpResponse {
        val request = try {
            parseObject(body)
        } catch (error: Exception) {
            return HttpResponse(200, mcpError(JsonNull, -32700, "Parse error"))
        }
        val id = request["id"]
        val method = request.string("method")
        if (id == null) return HttpResponse(202, "")

        return when (method) {
            "initialize" -> HttpResponse(
                200,
                mcpResult(
                    id,
                    buildJsonObject {
                        put("protocolVersion", "2025-06-18")
                        put(
                            "capabilities",
                            buildJsonObject {
                                put(
                                    "tools",
                                    buildJsonObject { put("listChanged", false) },
                                )
                            },
                        )
                        put(
                            "serverInfo",
                            buildJsonObject {
                                put("name", "smdaf")
                                put("version", "0.1.0")
                            },
                        )
                        put(
                            "instructions",
                            "SMDAF 只提供关注更新与按需搜索。评论必须通过显式工具调用读取，" +
                                "返回内容已经过本地质量筛选。不要尝试绕过页面、登录或权限边界。",
                        )
                    },
                ),
            )
            "ping" -> HttpResponse(200, mcpResult(id, buildJsonObject { }))
            "tools/list" -> HttpResponse(
                200,
                mcpResult(
                    id,
                    buildJsonObject { put("tools", tools.definitions()) },
                ),
            )
            "tools/call" -> {
                val params = request["params"] as? JsonObject ?: JsonObject(emptyMap())
                val name = params.string("name")
                val arguments = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
                val response = try {
                    val data = tools.call(name, arguments)
                    buildJsonObject {
                        put(
                            "content",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("type", "text")
                                        put("text", json.encodeToString(data))
                                    },
                                )
                            },
                        )
                        if (data is JsonObject) put("structuredContent", data)
                        put("isError", false)
                    }
                } catch (error: Exception) {
                    buildJsonObject {
                        put(
                            "content",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("type", "text")
                                        put("text", error.message ?: "工具调用失败")
                                    },
                                )
                            },
                        )
                        put("isError", true)
                    }
                }
                HttpResponse(200, mcpResult(id, response))
            }
            else -> HttpResponse(
                200,
                mcpError(id, -32601, "Method not found"),
            )
        }
    }

    private fun healthResponse(path: String): HttpResponse {
        val status = mutableStatus.value
        return successResponse(
            buildJsonObject {
                put("status", if (status.running) "ok" else "stopped")
                put("port", status.port)
                put("protocol", "MCP 2025-06-18 + SMDAF REST v1")
                put("time", Instant.now().toString())
            },
            auditPath = path,
        )
    }

    private suspend fun toolsResponse(path: String): HttpResponse = successResponse(
        buildJsonObject {
            put("tools", tools.definitions())
            put("mcpEndpoint", "/mcp")
        },
        auditPath = path,
    )

    private fun successResponse(
        data: JsonElement,
        toolName: String? = null,
        auditPath: String = "/v1",
    ): HttpResponse {
        recordAudit(auditPath, toolName ?: "read", success = true)
        return HttpResponse(
            200,
            buildJsonObject {
                put("ok", true)
                put("data", data)
            }.toString(),
        )
    }

    private fun errorBody(code: String, message: String): String = buildJsonObject {
        put("ok", false)
        put(
            "error",
            buildJsonObject {
                put("code", code)
                put("message", message)
            },
        )
    }.toString()

    private fun mcpResult(id: JsonElement?, result: JsonElement): String = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id ?: JsonNull)
        put("result", result)
    }.toString()

    private fun mcpError(id: JsonElement?, code: Int, message: String): String = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id ?: JsonNull)
        put(
            "error",
            buildJsonObject {
                put("code", code)
                put("message", message)
            },
        )
    }.toString()

    private fun parseObject(body: String): JsonObject =
        json.parseToJsonElement(body.ifBlank { "{}" }).jsonObject

    private fun JsonObject.string(key: String): String =
        this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

    private fun recordAudit(path: String, tool: String, success: Boolean) {
        val entry = AgentAuditEntry(
            at = Instant.now().toString(),
            path = path,
            tool = tool,
            success = success,
        )
        mutableAudit.value = (listOf(entry) + mutableAudit.value).take(50)
    }

    private fun constantTimeEquals(expected: String, provided: String): Boolean =
        MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            provided.toByteArray(Charsets.UTF_8),
        )

    private fun readRequest(input: InputStream): HttpRequest {
        val headerBytes = ByteArrayOutputStream()
        var matched = 0
        while (matched < 4 && headerBytes.size() < MAX_HEADER_BYTES) {
            val value = input.read()
            if (value == -1) break
            headerBytes.write(value)
            matched = when {
                matched == 0 && value == '\r'.code -> 1
                matched == 1 && value == '\n'.code -> 2
                matched == 2 && value == '\r'.code -> 3
                matched == 3 && value == '\n'.code -> 4
                value == '\r'.code -> 1
                else -> 0
            }
        }
        val headerText = headerBytes.toString(Charsets.UTF_8.name())
        val lines = headerText.split("\r\n")
        val requestLine = lines.firstOrNull()?.split(' ') ?: error("Missing request line")
        if (requestLine.size < 2) error("Invalid request line")
        val method = requestLine[0].uppercase(Locale.ROOT)
        val path = requestLine[1]
        val headers = lines.drop(1)
            .mapNotNull { line ->
                val index = line.indexOf(':')
                if (index <= 0) null
                else line.substring(0, index).trim().lowercase(Locale.ROOT) to
                    line.substring(index + 1).trim()
            }
            .toMap()
        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        if (contentLength > MAX_BODY_BYTES) error("Request body too large")
        val bodyBytes = ByteArray(contentLength)
        var offset = 0
        while (offset < contentLength) {
            val read = input.read(bodyBytes, offset, contentLength - offset)
            if (read == -1) break
            offset += read
        }
        return HttpRequest(
            method = method,
            path = path,
            headers = headers,
            body = bodyBytes.copyOf(offset).toString(Charsets.UTF_8),
        )
    }

    private fun writeResponse(socket: Socket, response: HttpResponse) {
        val bodyBytes = response.body.toByteArray(Charsets.UTF_8)
        val reason = when (response.status) {
            200 -> "OK"
            202 -> "Accepted"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            else -> "Internal Server Error"
        }
        val headers = buildString {
            append("HTTP/1.1 ${response.status} $reason\r\n")
            append("Content-Type: ${response.contentType}\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Connection: close\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            response.headers.forEach { (key, value) -> append("$key: $value\r\n") }
            append("\r\n")
        }.toByteArray(Charsets.UTF_8)
        socket.getOutputStream().apply {
            write(headers)
            write(bodyBytes)
            flush()
        }
    }

    private data class HttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private data class HttpResponse(
        val status: Int,
        val body: String,
        val contentType: String = "application/json; charset=utf-8",
        val headers: Map<String, String> = emptyMap(),
    )

    companion object {
        private const val MAX_HEADER_BYTES = 32 * 1024
        private const val MAX_BODY_BYTES = 1024 * 1024
        private val ALLOWED_ORIGIN = Regex(
            "^http://(127\\.0\\.0\\.1|localhost)(:\\d{1,5})?$",
            RegexOption.IGNORE_CASE,
        )
    }
}


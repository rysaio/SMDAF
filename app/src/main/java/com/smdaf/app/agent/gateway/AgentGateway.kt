package com.smdaf.app.agent.gateway

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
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
    private val appVersion: String,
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
                    contextResponse(path)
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
        var name = "unknown"
        var success = false
        return try {
            val root = parseObject(body)
            val unexpected = root.keys - GENERIC_CALL_FIELDS
            if (unexpected.isNotEmpty()) {
                throw ToolException(
                    "invalid_argument",
                    "不支持的工具调用字段：${unexpected.joinToString()}",
                )
            }
            name = root.string("name")
            if (name.isBlank()) throw ToolException("invalid_argument", "缺少工具名 name")
            val arguments = when (val value = root["arguments"]) {
                null -> JsonObject(emptyMap())
                is JsonObject -> value
                else -> throw ToolException("invalid_argument", "arguments 必须是对象")
            }
            successResponse(validatedCall(name, arguments))
                .also { success = true }
        } finally {
            recordAudit(path, name, success)
        }
    }

    private suspend fun handleToolRequest(
        name: String,
        body: String,
        path: String,
    ): HttpResponse {
        var success = false
        return try {
            val arguments = if (body.isBlank()) JsonObject(emptyMap()) else parseObject(body)
            successResponse(validatedCall(name, arguments))
                .also { success = true }
        } finally {
            recordAudit(path, name, success)
        }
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
            "initialize" -> {
                val params = request["params"] as? JsonObject ?: JsonObject(emptyMap())
                val requestedVersion = params.string("protocolVersion")
                    .ifBlank { LATEST_MCP_VERSION }
                if (requestedVersion !in SUPPORTED_MCP_VERSIONS) {
                    HttpResponse(
                        200,
                        mcpError(
                            id,
                            -32602,
                            "不支持的 MCP 协议版本：$requestedVersion",
                        ),
                    )
                } else {
                    HttpResponse(
                        200,
                        mcpResult(
                            id,
                            buildJsonObject {
                                put("protocolVersion", requestedVersion)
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
                                        put("version", appVersion)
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
                }
            }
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
                val response = try {
                    val arguments = when (val value = params["arguments"]) {
                        null -> JsonObject(emptyMap())
                        is JsonObject -> value
                        else -> throw ToolException("invalid_argument", "arguments 必须是对象")
                    }
                    val data = validatedCall(name, arguments)
                    recordAudit("/mcp", name, success = true)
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
                    val code = toolErrorCode(error)
                    val message = error.message ?: "工具调用失败"
                    recordAudit("/mcp", name.ifBlank { "unknown" }, success = false)
                    buildJsonObject {
                        put(
                            "content",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("type", "text")
                                        put("text", "$code: $message")
                                    },
                                )
                            },
                        )
                        put(
                            "structuredContent",
                            buildJsonObject {
                                put("code", code)
                                put("message", message)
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

    private suspend fun contextResponse(path: String): HttpResponse {
        var success = false
        return try {
            successResponse(tools.getContext())
                .also { success = true }
        } finally {
            recordAudit(path, "get_app_context", success)
        }
    }

    private fun healthResponse(path: String): HttpResponse {
        val status = mutableStatus.value
        return buildJsonObject {
                put("status", if (status.running) "ok" else "stopped")
                put("port", status.port)
                put("protocol", "MCP 2025-06-18 + SMDAF REST v1")
                put("time", Instant.now().toString())
            }
            .let(::successResponse)
            .also { recordAudit(path, "health", success = true) }
    }

    private suspend fun toolsResponse(path: String): HttpResponse =
        buildJsonObject {
            put("tools", tools.definitions())
            put("mcpEndpoint", "/mcp")
        }
            .let(::successResponse)
            .also { recordAudit(path, "tools/list", success = true) }

    private fun successResponse(data: JsonElement): HttpResponse =
        HttpResponse(
            200,
            buildJsonObject {
                put("ok", true)
                put("data", data)
            }.toString(),
        )

    private suspend fun validatedCall(name: String, arguments: JsonObject): JsonElement {
        if (name.isBlank()) throw ToolException("invalid_argument", "缺少工具名 name")
        val definitions = tools.definitions()
        val definition = definitions
            .firstOrNull { (it as? JsonObject)?.string("name") == name }
            as? JsonObject
            ?: throw ToolException("unknown_tool", "未知工具：$name")
        val schema = definition["inputSchema"] as? JsonObject
            ?: throw ToolException("invalid_argument", "工具缺少输入契约：$name")
        val properties = schema["properties"] as? JsonObject ?: JsonObject(emptyMap())
        val unexpected = arguments.keys - properties.keys
        if (unexpected.isNotEmpty()) {
            throw ToolException(
                "invalid_argument",
                "参数不受支持：${unexpected.joinToString()}",
            )
        }
        val required = (schema["required"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .orEmpty()
        val missing = required.filter { key -> arguments[key] == null || arguments[key] == JsonNull }
        if (missing.isNotEmpty()) {
            throw ToolException(
                "invalid_argument",
                "缺少必填参数：${missing.joinToString()}",
            )
        }
        arguments.forEach { (key, value) ->
            val property = properties[key] as? JsonObject ?: return@forEach
            val expectedType = property.string("type")
            val validType = when (expectedType) {
                "string" -> value is JsonPrimitive && value.isString
                "integer" -> value is JsonPrimitive && value.longOrNull != null
                "boolean" -> value is JsonPrimitive && value.booleanOrNull != null
                else -> true
            }
            if (!validType) {
                throw ToolException("invalid_argument", "参数 $key 类型必须为 $expectedType")
            }
            when (expectedType) {
                "string" -> {
                    val text = (value as JsonPrimitive).content
                    val minLength = property["minLength"]?.jsonPrimitive?.intOrNull
                    val maxLength = property["maxLength"]?.jsonPrimitive?.intOrNull
                    val pattern = property["pattern"]?.jsonPrimitive?.contentOrNull
                    if (minLength != null && text.length < minLength) {
                        throw ToolException("invalid_argument", "参数 $key 长度不能小于 $minLength")
                    }
                    if (maxLength != null && text.length > maxLength) {
                        throw ToolException("invalid_argument", "参数 $key 长度不能大于 $maxLength")
                    }
                    if (!pattern.isNullOrBlank() && !Regex(pattern).matches(text)) {
                        throw ToolException("invalid_argument", "参数 $key 格式无效")
                    }
                }
                "integer" -> {
                    val number = (value as JsonPrimitive).longOrNull
                        ?: throw ToolException("invalid_argument", "参数 $key 必须是整数")
                    val minimum = property["minimum"]?.jsonPrimitive?.longOrNull
                    val maximum = property["maximum"]?.jsonPrimitive?.longOrNull
                    if (minimum != null && number < minimum) {
                        throw ToolException("invalid_argument", "参数 $key 不能小于 $minimum")
                    }
                    if (maximum != null && number > maximum) {
                        throw ToolException("invalid_argument", "参数 $key 不能大于 $maximum")
                    }
                }
            }
            val allowed = (property["enum"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                .orEmpty()
            if (allowed.isNotEmpty() && (value as? JsonPrimitive)?.contentOrNull !in allowed) {
                throw ToolException(
                    "invalid_argument",
                    "参数 $key 只允许：${allowed.joinToString()}",
                )
            }
        }
        return tools.call(name, arguments)
    }

    private fun toolErrorCode(error: Throwable): String =
        (error as? ToolException)?.errorCode ?: "internal_error"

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
            path = path.take(256),
            tool = tool.take(128),
            success = success,
        )
        mutableAudit.update { current -> (listOf(entry) + current).take(50) }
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
        if (matched < 4) error("Request headers too large")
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
        private val GENERIC_CALL_FIELDS = setOf("name", "arguments")
        private const val LATEST_MCP_VERSION = "2025-06-18"
        private val SUPPORTED_MCP_VERSIONS = setOf(LATEST_MCP_VERSION, "2025-03-26")
        private val ALLOWED_ORIGIN = Regex(
            "^http://(127\\.0\\.0\\.1|localhost)(:\\d{1,5})?$",
            RegexOption.IGNORE_CASE,
        )
    }
}


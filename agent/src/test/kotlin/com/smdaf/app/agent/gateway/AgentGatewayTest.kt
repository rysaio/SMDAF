package com.smdaf.app.agent.gateway

import com.smdaf.app.agent.tools.AgentToolProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL

class AgentGatewayTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var gateway: AgentGateway
    private var port: Int = 0
    private var currentToken = TOKEN

    @Before
    fun setUp() {
        port = ServerSocket(0).use { it.localPort }
        gateway = AgentGateway(
            scope = scope,
            tools = FakeTools(),
            json = json,
            tokenProvider = { currentToken },
            appVersion = "test-version",
        )
        gateway.start(port)
        check(gateway.status.value.running)
    }

    @After
    fun tearDown() {
        gateway.stop()
        scope.cancel()
    }

    @Test
    fun `initializes MCP and invokes a tool`() {
        val initialize = post(
            """
            {"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}
            """.trimIndent(),
        )
        assertEquals(200, initialize.status)
        val initializeBody = json.parseToJsonElement(initialize.body).jsonObject
        assertEquals(
            "2025-06-18",
            initializeBody["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content,
        )
        assertEquals(
            "test-version",
            initializeBody["result"]!!.jsonObject["serverInfo"]!!
                .jsonObject["version"]!!.jsonPrimitive.content,
        )

        val toolsList = post(
            """{"jsonrpc":"2.0","id":3,"method":"tools/list"}""",
        )
        val listedTool = json.parseToJsonElement(toolsList.body)
            .jsonObject["result"]!!.jsonObject["tools"]!!
            .jsonArray.single().jsonObject
        assertEquals("echo", listedTool["name"]!!.jsonPrimitive.content)

        val call = post(
            """
            {"jsonrpc":"2.0","id":2,"method":"tools/call",
             "params":{"name":"echo","arguments":{"value":"hello"}}}
            """.trimIndent(),
        )
        assertEquals(200, call.status)
        val result = json.parseToJsonElement(call.body)
            .jsonObject["result"]!!
            .jsonObject
        assertEquals("hello", result["structuredContent"]!!.jsonObject["value"]!!.jsonPrimitive.content)
        assertTrue(result["isError"]!!.jsonPrimitive.content == "false")
        assertEquals("echo", gateway.snapshotAudit().single().tool)
        assertTrue(gateway.snapshotAudit().single().success)
    }

    @Test
    fun `rejects missing token and untrusted origin`() {
        val unauthorized = post(
            """{"jsonrpc":"2.0","id":1,"method":"ping"}""",
            token = null,
        )
        assertEquals(401, unauthorized.status)

        assertEquals(403, rawStatus("""{"jsonrpc":"2.0","id":2,"method":"ping"}"""))
    }

    @Test
    fun `negotiates supported MCP protocol versions`() {
        val supported = post(
            """
            {"jsonrpc":"2.0","id":1,"method":"initialize",
             "params":{"protocolVersion":"2025-03-26"}}
            """.trimIndent(),
        )
        assertEquals(
            "2025-03-26",
            json.parseToJsonElement(supported.body)
                .jsonObject["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content,
        )

        val unsupported = post(
            """
            {"jsonrpc":"2.0","id":2,"method":"initialize",
             "params":{"protocolVersion":"1999-01-01"}}
            """.trimIndent(),
        )
        assertEquals(
            -32602,
            json.parseToJsonElement(unsupported.body)
                .jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt(),
        )
    }

    @Test
    fun `requires token on all HTTP routes`() {
        val getPaths = listOf("/health", "/v1/tools", "/v1/context")
        getPaths.forEach { path ->
            val response = get(path, token = null)
            assertEquals(path, 401, response.status)
            assertEquals("Bearer", response.wwwAuthenticate)
        }

        val postPaths = listOf(
            "/v1/tools/call",
            "/v1/search",
            "/v1/following/refresh",
            "/v1/video/open",
            "/v1/comments/filtered",
            "/v1/comments/summarize",
            "/v1/navigate",
            "/mcp",
        )
        postPaths.forEach { path ->
            val response = post("{}", token = null, path = path)
            assertEquals(path, 401, response.status)
            assertEquals("Bearer", response.wwwAuthenticate)
        }
    }

    @Test
    fun `rejects extra arguments and audits failed REST and MCP calls`() {
        val mcp = post(
            """
            {"jsonrpc":"2.0","id":1,"method":"tools/call",
             "params":{"name":"echo","arguments":{"value":"hello","extra":true}}}
            """.trimIndent(),
        )
        assertEquals(200, mcp.status)
        val mcpResult = json.parseToJsonElement(mcp.body)
            .jsonObject["result"]!!.jsonObject
        assertTrue(mcpResult["isError"]!!.jsonPrimitive.content == "true")
        assertEquals(
            "invalid_argument",
            mcpResult["structuredContent"]!!.jsonObject["code"]!!.jsonPrimitive.content,
        )
        assertTrue(!gateway.snapshotAudit().single().success)

        val rest = post(
            """{"name":"echo","arguments":{"value":"hello","extra":true}}""",
            path = "/v1/tools/call",
        )
        assertEquals(400, rest.status)
        assertTrue(rest.body.contains("invalid_argument"))
        assertEquals(2, gateway.snapshotAudit().size)
        assertTrue(!gateway.snapshotAudit().first().success)

        val wrongType = post(
            """
            {"jsonrpc":"2.0","id":2,"method":"tools/call",
             "params":{"name":"echo","arguments":{"value":1}}}
            """.trimIndent(),
        )
        val wrongTypeCode = json.parseToJsonElement(wrongType.body)
            .jsonObject["result"]!!.jsonObject["structuredContent"]!!
            .jsonObject["code"]!!.jsonPrimitive.content
        assertEquals("invalid_argument", wrongTypeCode)

        val missing = post(
            """
            {"jsonrpc":"2.0","id":3,"method":"tools/call",
             "params":{"name":"echo","arguments":{}}}
            """.trimIndent(),
        )
        val missingCode = json.parseToJsonElement(missing.body)
            .jsonObject["result"]!!.jsonObject["structuredContent"]!!
            .jsonObject["code"]!!.jsonPrimitive.content
        assertEquals("invalid_argument", missingCode)
        assertEquals(4, gateway.snapshotAudit().size)
    }

    @Test
    fun `audits successful REST tool call`() {
        val rest = post(
            """{"name":"echo","arguments":{"value":"hello"}}""",
            path = "/v1/tools/call",
        )

        assertEquals(200, rest.status)
        val audit = gateway.snapshotAudit().single()
        assertEquals("/v1/tools/call", audit.path)
        assertEquals("echo", audit.tool)
        assertTrue(audit.success)
    }

    @Test
    fun `rejects and audits unknown MCP tool`() {
        val response = post(
            """
            {"jsonrpc":"2.0","id":1,"method":"tools/call",
             "params":{"name":"missing","arguments":{}}}
            """.trimIndent(),
        )
        val result = json.parseToJsonElement(response.body)
            .jsonObject["result"]!!.jsonObject

        assertEquals(
            "unknown_tool",
            result["structuredContent"]!!.jsonObject["code"]!!.jsonPrimitive.content,
        )
        assertEquals("missing", gateway.snapshotAudit().single().tool)
        assertTrue(!gateway.snapshotAudit().single().success)
    }

    @Test
    fun `REST and MCP expose identical tools`() {
        val restTools = json.parseToJsonElement(get("/v1/tools").body)
            .jsonObject["data"]!!.jsonObject["tools"]!!
            .jsonArray
        val mcpTools = json.parseToJsonElement(
            post("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""").body,
        ).jsonObject["result"]!!.jsonObject["tools"]!!
            .jsonArray

        assertEquals(restTools, mcpTools)
    }

    @Test
    fun `rotating token invalidates previous value`() {
        assertEquals(200, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""").status)
        val oldToken = currentToken
        currentToken = "rotated-token"

        assertEquals(
            401,
            post("""{"jsonrpc":"2.0","id":2,"method":"ping"}""", token = oldToken).status,
        )
        assertEquals(
            200,
            post("""{"jsonrpc":"2.0","id":3,"method":"ping"}""").status,
        )
    }

    @Test
    fun `stopped gateway rejects new connections`() {
        gateway.stop()

        assertTrue(!gateway.status.value.running)
        // 显式绑定独立本地端口，规避 Linux 临时端口区间的 TCP 自连接与 HttpURLConnection 返回 -1 不抛异常的偶发竞态
        val rejected = try {
            Socket().use { client ->
                client.bind(InetSocketAddress("127.0.0.1", 0))
                if (client.localPort == port) {
                    // 客户端成功占用原端口本身即可确定性证明网关已关闭监听
                    true
                } else {
                    client.connect(InetSocketAddress("127.0.0.1", port), 1_000)
                    false
                }
            }
        } catch (_: IOException) {
            true
        }
        assertTrue(rejected)
    }

    @Test
    fun `rejects oversized headers and body declaration`() {
        val oversizedHeader = buildString {
            append("POST /mcp HTTP/1.1\r\n")
            append("Host: 127.0.0.1:$port\r\n")
            append("Authorization: Bearer $currentToken\r\n")
            append("X-Large: ${"a".repeat(33 * 1024)}\r\n")
            append("Content-Length: 0\r\n")
            append("Connection: close\r\n\r\n")
        }
        val headerResponse = rawResponse(oversizedHeader)
        assertEquals(400, headerResponse.status)
        assertTrue(headerResponse.body.contains("bad_request"))

        val oversizedBody = buildString {
            append("POST /mcp HTTP/1.1\r\n")
            append("Host: 127.0.0.1:$port\r\n")
            append("Authorization: Bearer $currentToken\r\n")
            append("Content-Length: ${1024 * 1024 + 1}\r\n")
            append("Connection: close\r\n\r\n")
        }
        val bodyResponse = rawResponse(oversizedBody)
        assertEquals(400, bodyResponse.status)
        assertTrue(bodyResponse.body.contains("bad_request"))
    }

    @Test
    fun `audit keeps latest fifty without request payload`() {
        repeat(55) { index ->
            val response = post(
                """{"name":"echo","arguments":{"value":"payload-$index-SECRET"}}""",
                path = "/v1/tools/call",
            )
            assertEquals(200, response.status)
        }

        val audit = gateway.snapshotAudit()
        assertEquals(50, audit.size)
        assertTrue(audit.all { it.success && it.tool == "echo" })
        assertFalse(audit.toString().contains("SECRET"))
    }

    private fun post(
        body: String,
        token: String? = currentToken,
        origin: String? = null,
        path: String = "/mcp",
    ): TestResponse {
        val connection = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = 2_000
        connection.readTimeout = 2_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Accept", "application/json, text/event-stream")
        token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
        origin?.let { connection.setRequestProperty("Origin", it) }
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val responseBody = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        val wwwAuthenticate = connection.getHeaderField("WWW-Authenticate")
        connection.disconnect()
        return TestResponse(status, responseBody, wwwAuthenticate)
    }

    private fun get(
        path: String,
        token: String? = currentToken,
    ): TestResponse {
        val connection = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = 2_000
        connection.readTimeout = 2_000
        token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val responseBody = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        val wwwAuthenticate = connection.getHeaderField("WWW-Authenticate")
        connection.disconnect()
        return TestResponse(status, responseBody, wwwAuthenticate)
    }

    private fun rawStatus(body: String): Int {
        Socket("127.0.0.1", port).use { socket ->
            val bytes = body.toByteArray(Charsets.UTF_8)
            val request = buildString {
                append("POST /mcp HTTP/1.1\r\n")
                append("Host: 127.0.0.1:$port\r\n")
                append("Authorization: Bearer $TOKEN\r\n")
                append("Origin: https://example.com\r\n")
                append("Content-Type: application/json\r\n")
                append("Content-Length: ${bytes.size}\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }
            socket.getOutputStream().apply {
                write(request.toByteArray(Charsets.UTF_8))
                write(bytes)
                flush()
            }
            val statusLine = socket.getInputStream().bufferedReader().readLine().orEmpty()
            return statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
        }
    }

    private fun rawResponse(request: String): TestResponse {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 2_000
            socket.getOutputStream().apply {
                write(request.toByteArray(Charsets.UTF_8))
                flush()
            }
            val response = socket.getInputStream().bufferedReader().readText()
            val statusLine = response.substringBefore("\r\n")
            val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            val body = response.substringAfter("\r\n\r\n", "")
            return TestResponse(status, body)
        }
    }

    private class FakeTools : AgentToolProvider {
        override suspend fun definitions(): JsonArray = buildJsonArray {
            add(
                buildJsonObject {
                    put("name", "echo")
                    put(
                        "inputSchema",
                        buildJsonObject {
                            put("type", "object")
                            put(
                                "properties",
                                buildJsonObject {
                                    put(
                                        "value",
                                        buildJsonObject { put("type", "string") },
                                    )
                                },
                            )
                            put(
                                "required",
                                buildJsonArray { add(JsonPrimitive("value")) },
                            )
                            put("additionalProperties", false)
                        },
                    )
                    put(
                        "outputSchema",
                        buildJsonObject {
                            put("type", "object")
                            put(
                                "properties",
                                buildJsonObject {
                                    put(
                                        "value",
                                        buildJsonObject { put("type", "string") },
                                    )
                                },
                            )
                            put(
                                "required",
                                buildJsonArray { add(JsonPrimitive("value")) },
                            )
                            put("additionalProperties", false)
                        },
                    )
                },
            )
        }

        override suspend fun call(name: String, arguments: JsonObject): JsonElement =
            if (name == "echo") arguments else buildJsonObject { put("error", "unknown") }

        override suspend fun getContext(): JsonObject = buildJsonObject {
            put("screen", "following")
        }
    }

    private data class TestResponse(
        val status: Int,
        val body: String,
        val wwwAuthenticate: String? = null,
    )

    companion object {
        private const val TOKEN = "test-token"
    }
}


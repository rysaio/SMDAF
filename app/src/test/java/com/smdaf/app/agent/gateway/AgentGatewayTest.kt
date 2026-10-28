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
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL

class AgentGatewayTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var gateway: AgentGateway
    private var port: Int = 0

    @Before
    fun setUp() {
        port = ServerSocket(0).use { it.localPort }
        gateway = AgentGateway(
            scope = scope,
            tools = FakeTools(),
            json = json,
            tokenProvider = { TOKEN },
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

    private fun post(
        body: String,
        token: String? = TOKEN,
        origin: String? = null,
    ): TestResponse {
        val connection = URL("http://127.0.0.1:$port/mcp").openConnection() as HttpURLConnection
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
        connection.disconnect()
        return TestResponse(status, responseBody)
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

    private class FakeTools : AgentToolProvider {
        override suspend fun definitions(): JsonArray = buildJsonArray { }

        override suspend fun call(name: String, arguments: JsonObject): JsonElement =
            if (name == "echo") arguments else buildJsonObject { put("error", "unknown") }

        override suspend fun getContext(): JsonObject = buildJsonObject {
            put("screen", "following")
        }
    }

    private data class TestResponse(val status: Int, val body: String)

    companion object {
        private const val TOKEN = "test-token"
    }
}


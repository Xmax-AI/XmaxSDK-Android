//
//  ApiServiceTest.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.service.network

import ai.xmax.sdk.RealtimeStartup
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.XmaxConfiguration
import ai.xmax.sdk.XmaxEnvironment
import ai.xmax.sdk.XmaxSdk
import ai.xmax.sdk.XmaxLogger
import ai.xmax.sdk.XmaxLoggerOption
import ai.xmax.sdk.foundation.runtime.RuntimeInfo
import java.io.IOException
import java.util.concurrent.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

public class ApiServiceTest {
    @Test
    public fun `session logs show the sent JSON before the successful rejected or missing response`() = runTest {
        val logs = mutableListOf<String>()
        XmaxLogger.configure(XmaxLoggerOption.business)
        XmaxLogger.setSinkForTesting { _, _, message -> logs += message }
        try {
            val responses = listOf(
                response(200, successEnvelope().put("data", JSONObject().put("room_token", "private-room-token"))),
                response(200, JSONObject().put("success", false).put("message", "Session unavailable")),
                null,
            )
            for (result in responses) {
                logs.clear()
                val body = JSONObject().put("model", "x2.1").put("provider", "vertc")
                val service = ApiService(
                    apiKey = "private-api-key",
                    baseUrl = "https://api.example.test/v1",
                    transport = RecordingTransport {
                        body.put("model", "changed-after-serialization")
                        result ?: throw IOException("offline")
                    },
                )

                runCatching { service.post("/session", body) }

                val message = logs.single()
                assertTrue(message.contains("POST /session"))
                assertTrue(message.contains("│  {\n"))
                assertTrue(message.contains("│    \"model\": \"x2.1\""))
                assertTrue(message.contains("│    \"provider\": \"vertc\""))
                assertTrue(message.contains("│  }\n"))
                val durationStart = message.indexOf(XmaxLogger.localized("耗时：", "Duration: "))
                val requestStart = message.indexOf(XmaxLogger.localized("请求：", "Request: "))
                val responseStart = message.indexOf(XmaxLogger.localized("响应：", "Response: "))
                assertTrue(durationStart >= 0 && requestStart > durationStart)
                assertTrue(responseStart > message.indexOf("│  }\n"))
                val responseLog = message.substring(responseStart)
                when (result) {
                    responses[0] -> {
                        assertTrue(responseLog.contains("\"success\": true"))
                        assertTrue(responseLog.contains("\"room_token\": \"***\""))
                    }
                    responses[1] -> {
                        assertTrue(responseLog.contains("\"success\": false"))
                        assertTrue(responseLog.contains("\"message\": \"Session unavailable\""))
                    }
                    else -> assertTrue(responseLog.contains("offline"))
                }
                assertFalse(message.contains("changed-after-serialization"))
                assertFalse(message.contains("private-api-key"))
                assertFalse(message.contains("private-room-token"))
            }
        } finally {
            XmaxLogger.configure(XmaxLoggerOption.none)
            XmaxLogger.setSinkForTesting(null)
        }
    }

    @Test
    public fun `heartbeat logs show sent parameters before both HTTP and network failure responses`() = runTest {
        val logs = mutableListOf<String>()
        XmaxLogger.configure(XmaxLoggerOption.business)
        XmaxLogger.setSinkForTesting { _, _, message -> logs += message }
        try {
            for (status in listOf(200, 403, null)) {
                logs.clear()
                val body = JSONObject().put("firstHeartbeatGraceSeconds", 10)
                val service = ApiService(
                    apiKey = "private-api-key",
                    baseUrl = "https://api.example.test/v1",
                    transport = RecordingTransport {
                        body.put("firstHeartbeatGraceSeconds", 99)
                        if (status == null) throw IOException("offline")
                        response(status, successEnvelope())
                    },
                )

                runCatching { service.put("/session/id/heartbeat", body) }

                val message = logs.single()
                assertTrue(message.contains("PUT /session/id/heartbeat"))
                val requestPosition = message.indexOf("\"firstHeartbeatGraceSeconds\": 10")
                assertTrue(requestPosition >= 0)
                assertTrue(message.indexOf(XmaxLogger.localized("响应：", "Response: ")) > requestPosition)
                assertFalse(message.contains("\"firstHeartbeatGraceSeconds\": 99"))
                assertFalse(message.contains("private-api-key"))
                assertFalse(message.contains("X-Api-Key"))
                assertFalse(message.contains("Authorization"))
            }
        } finally {
            XmaxLogger.configure(XmaxLoggerOption.none)
            XmaxLogger.setSinkForTesting(null)
        }
    }

    @Test
    public fun `China and global services keep realtime and storage requests in their configured environment`() = runTest {
        val transport = RecordingTransport { response(200, successEnvelope()) }
        val configurations = listOf(
            XmaxConfiguration("china-key"),
            XmaxConfiguration("global-key", environment = XmaxEnvironment.GLOBAL),
        )
        val services = configurations.map { configuration ->
            ApiService(
                apiKey = configuration.apiKey,
                baseUrl = configuration.environment.apiBaseUrl,
                transport = transport,
            )
        }

        services.forEach { it.post("/session", JSONObject().put("model", "x2.1")) }
        services.forEach { it.get("/cos/sts") }

        assertEquals(
            listOf(
                "https://cloud.xmax.22duck.cn/open/api/v1/session",
                "https://api.xmax.cloud/open/api/v1/session",
                "https://cloud.xmax.22duck.cn/open/api/v1/cos/sts",
                "https://api.xmax.cloud/open/api/v1/cos/sts",
            ),
            transport.requests.map { it.url.toString() },
        )
        assertEquals(
            listOf("china-key", "global-key", "china-key", "global-key"),
            transport.requests.map { it.headers["X-Api-Key"] },
        )
        transport.requests.forEach(::assertRuntimeHeaders)
    }

    @Test
    public fun `GET sends normalized authenticated request and decodes payload`() = runTest {
        val transport = RecordingTransport {
            response(
                status = 200,
                envelope = JSONObject()
                    .put("success", true)
                    .put("data", JSONObject().put("value", "ok")),
            )
        }
        val service = ApiService(
            apiKey = "  secret-key  ",
            baseUrl = "https://api.example.test/v1/",
            timeoutMs = 2_500,
            transport = transport,
        )

        val value = service.get("status") { it.getString("value") }

        assertEquals("ok", value)
        val request = transport.requests.single()
        assertEquals(ApiMethod.GET, request.method)
        assertEquals("https://api.example.test/v1/status", request.url.toString())
        assertEquals("secret-key", request.headers["X-Api-Key"])
        assertEquals("application/json", request.headers["Accept"])
        assertRuntimeHeaders(request)
        assertEquals(2_500, request.connectTimeoutMs)
        assertEquals(2_500, request.readTimeoutMs)
        assertNull(request.body)
    }

    @Test
    public fun `HTTP transport safeguard permits the full startup deadline`() = runTest {
        val transport = RecordingTransport { response(200, successEnvelope()) }
        val service = ApiService(
            apiKey = "test-key",
            baseUrl = "https://api.example.test/v1/",
            timeoutMs = 2_500,
            transport = transport,
        )

        withContext(RealtimeStartup()) { service.get("session") { it } }

        val request = transport.requests.single()
        assertEquals(30_000, request.connectTimeoutMs)
        assertEquals(30_000, request.readTimeoutMs)
    }

    @Test
    public fun `POST PUT and DELETE preserve methods and request bodies`() = runTest {
        val transport = RecordingTransport {
            response(200, successEnvelope())
        }
        val service = ApiService("key", baseUrl = "https://api.example.test/v1", transport = transport)
        val body = JSONObject().put("prompt", "hello")

        service.post("/session", body)
        service.put("/session/id/heartbeat")
        service.delete("/session/id")

        assertEquals(
            listOf(ApiMethod.POST, ApiMethod.PUT, ApiMethod.DELETE),
            transport.requests.map(ApiHttpRequest::method),
        )
        assertEquals("hello", JSONObject(transport.requests[0].body!!.toString(Charsets.UTF_8)).getString("prompt"))
        assertNull(transport.requests[1].body)
        assertNull(transport.requests[2].body)
        transport.requests.forEach(::assertRuntimeHeaders)
    }

    @Test
    public fun `invalid API key fails before transport`() = runTest {
        val transport = RecordingTransport { response(200, successEnvelope()) }
        val service = ApiService("  ", baseUrl = "https://api.example.test/v1", transport = transport)

        val error = expectXmaxError { service.get("/status") }

        assertEquals(XmaxErrorCode.INVALID_API_KEY, error.code)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    public fun `invalid base URL and absolute request paths are rejected`() = runTest {
        val transport = RecordingTransport { response(200, successEnvelope()) }
        val invalidBase = ApiService(
            apiKey = "key",
            baseUrl = "http://api.example.test",
            transport = transport,
        )
        val validService = ApiService("key", baseUrl = "https://api.example.test/v1", transport = transport)

        val configurationError = expectXmaxError { invalidBase.get("/status") }
        val pathError = expectXmaxError { validService.get("https://other.example/status") }

        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, configurationError.code)
        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, pathError.code)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    public fun `API failure preserves business and HTTP status`() = runTest {
        val transport = RecordingTransport {
            response(
                status = 403,
                envelope = JSONObject()
                    .put("success", false)
                    .put("code", 10_403)
                    .put("message", "Access denied"),
            )
        }
        val service = ApiService("key", baseUrl = "https://api.example.test/v1", transport = transport)

        val error = expectXmaxError { service.get("/protected") }

        assertEquals(XmaxErrorCode.API_ERROR, error.code)
        assertEquals("Access denied", error.message)
        assertEquals(10_403, error.apiCode)
        assertEquals(403, error.httpStatus)
    }

    @Test
    public fun `invalid JSON and missing data are API errors`() = runTest {
        val responses = ArrayDeque(
            listOf(
                ApiHttpResponse(200, "not-json".toByteArray()),
                response(
                    200,
                    JSONObject().put("success", true),
                ),
            ),
        )
        val service = ApiService(
            apiKey = "key",
            baseUrl = "https://api.example.test/v1",
            transport = RecordingTransport { responses.removeFirst() },
        )

        val jsonError = expectXmaxError { service.get("/first") }
        val dataError = expectXmaxError { service.get("/second") }

        assertEquals(XmaxErrorCode.API_ERROR, jsonError.code)
        assertEquals("Server returned invalid JSON", jsonError.message)
        assertEquals(XmaxErrorCode.API_ERROR, dataError.code)
        assertEquals("Server returned invalid response data", dataError.message)
    }

    @Test
    public fun `transport failures are business errors and cancellation is preserved`() = runTest {
        val networkService = ApiService(
            apiKey = "key",
            baseUrl = "https://api.example.test/v1",
            transport = RecordingTransport { throw IOException("offline") },
        )
        val cancelledService = ApiService(
            apiKey = "key",
            baseUrl = "https://api.example.test/v1",
            transport = RecordingTransport { throw CancellationException("cancelled") },
        )

        val networkError = expectXmaxError { networkService.get("/status") }
        val cancelledError = try {
            cancelledService.get("/status")
            throw AssertionError("Expected CancellationException")
        } catch (error: CancellationException) { error }

        assertEquals(XmaxErrorCode.NETWORK_ERROR, networkError.code)
        assertTrue(networkError.message!!.contains("offline"))
        assertFalse(cancelledError.message.isNullOrBlank())
    }

    @Test
    public fun `typed decoder failures become API errors`() = runTest {
        val service = ApiService(
            apiKey = "key",
            baseUrl = "https://api.example.test/v1",
            transport = RecordingTransport { response(200, successEnvelope()) },
        )

        val error = expectXmaxError {
            service.get("/status") { it.getString("missing") }
        }

        assertEquals(XmaxErrorCode.API_ERROR, error.code)
        assertTrue(error.message!!.startsWith("Server returned invalid response data"))
    }

    @Test
    public fun `API logs expand both bodies and close the tree on the last response line`() {
        val response = response(201, JSONObject().put("success", true))
        val message = ApiLogger.responseMessage(
            method = ApiMethod.POST,
            path = "/session",
            requestBody = """{"model":"x2.1"}""",
            response = response,
            durationMs = 42,
        )

        assertTrue(message.contains("POST /session"))
        assertTrue(message.contains("201"))
        assertTrue(message.contains("42 ms"))
        assertTrue(message.contains("│  {\n│    \"model\": \"x2.1\"\n│  }\n"))
        val responseLabel = XmaxLogger.localized("响应：", "Response: ")
        assertTrue(message.endsWith("├─ $responseLabel${response.body.size} bytes\n│  {\n│    \"success\": true\n└─ }"))
        assertFalse(message.contains("X-Api-Key"))
        assertFalse(message.contains("Authorization"))
    }

    @Test
    public fun `API logs redact nested storage credentials and signed URLs`() {
        val message = ApiLogger.responseMessage(
            method = ApiMethod.GET,
            path = "/cos/sts",
            requestBody = null,
            response = response(
                200,
                JSONObject(
                    """
                    {
                      "data": {
                        "credentials": {
                          "accessKeyId": "private-access-id",
                          "secretAccessKey": "private-secret-key",
                          "sessionToken": "private-session-token"
                        },
                        "files": [{"url": "https://example.test/file?q-signature=private-signature&name=avatar"}]
                      }
                    }
                    """.trimIndent(),
                ),
            ),
            durationMs = 42,
        )

        assertTrue(message.contains(XmaxLogger.localized("请求：无请求体", "Request: no body")))
        assertTrue(message.contains("\"accessKeyId\": \"***\""))
        assertTrue(message.contains("\"secretAccessKey\": \"***\""))
        assertTrue(message.contains("\"sessionToken\": \"***\""))
        assertTrue(message.contains("?q-signature=***&name=avatar"))
        assertFalse(message.contains("private-"))
    }

    @Test
    public fun `API logs redact the room token in a JSON encoded model extension`() {
        val modelExtra = """{"provider":"vertc","room_token":"private-room-token"}"""
        val message = ApiLogger.responseMessage(
            method = ApiMethod.POST,
            path = "/session",
            requestBody = """{"provider":"vertc"}""",
            response = response(200, JSONObject().put("modelExtra", modelExtra)),
            durationMs = 42,
        )

        assertTrue(message.contains("""\"room_token\":\"***\""""))
        assertTrue(message.contains("""\"provider\":\"vertc\""""))
        assertFalse(message.contains("private-room-token"))
    }

    @Test
    public fun `API logs redact both TRTC room credentials`() {
        val response = response(
            200,
            JSONObject().put(
                "modelExtra",
                JSONObject()
                    .put("provider", "trtc")
                    .put("user_sig", "private-user-sig")
                    .put("private_map_key_with_string_room_id", "private-room-key"),
            ),
        )
        val message = ApiLogger.responseMessage(ApiMethod.POST, "/session", null, response, 42)

        assertTrue(message.contains("\"provider\": \"trtc\""))
        assertTrue(message.contains("\"user_sig\": \"***\""))
        assertTrue(message.contains("\"private_map_key_with_string_room_id\": \"***\""))
        assertFalse(message.contains("private-user-sig"))
        assertFalse(message.contains("private-room-key"))
    }

    private fun assertRuntimeHeaders(request: ApiHttpRequest) {
        assertEquals("android", request.headers["X-Platform"])
        assertEquals(RuntimeInfo.current.osVersion, request.headers["X-OS-Version"])
        assertEquals(XmaxSdk.VERSION, request.headers["X-SDK-Version"])
        assertEquals(RuntimeInfo.current.deviceModel, request.headers["X-Device-Model"])
        assertFalse(request.headers["X-OS-Version"].isNullOrBlank())
        assertFalse(request.headers["X-Device-Model"].isNullOrBlank())
    }

    private suspend fun expectXmaxError(block: suspend () -> Unit): XmaxError {
        return try {
            block()
            throw AssertionError("Expected XmaxError")
        } catch (error: XmaxError) {
            error
        }
    }

    private fun successEnvelope(): JSONObject = JSONObject()
        .put("success", true)
        .put("data", JSONObject())

    private fun response(status: Int, envelope: JSONObject): ApiHttpResponse =
        ApiHttpResponse(status, envelope.toString().toByteArray(Charsets.UTF_8))
}

private class RecordingTransport(
    private val response: suspend (ApiHttpRequest) -> ApiHttpResponse,
) : ApiTransport {
    val requests = mutableListOf<ApiHttpRequest>()

    override suspend fun execute(request: ApiHttpRequest): ApiHttpResponse {
        requests += request
        return response(request)
    }
}

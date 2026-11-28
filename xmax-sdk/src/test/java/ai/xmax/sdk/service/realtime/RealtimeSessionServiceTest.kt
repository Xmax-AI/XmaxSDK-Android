//
//  RealtimeSessionServiceTest.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.service.realtime

import ai.xmax.sdk.support.agoraRoomJoinConfiguration
import ai.xmax.sdk.RtcProvider
import ai.xmax.sdk.RealtimeModel
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.foundation.rtc.room.RoomJoinConfiguration
import ai.xmax.sdk.foundation.rtc.room.RtcJoinCredentials
import ai.xmax.sdk.service.network.ApiMethod
import ai.xmax.sdk.service.network.ApiServicing
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
public class RealtimeSessionServiceTest {
    @Test
    public fun `heartbeat starts immediately and repeats periodically`() = runTest {
        for (graceSeconds in listOf(0, 9)) {
            val payload = JSONObject().put("sessionUid", "session").put("status", "ACTIVE")
            val api = RealtimeApiServiceStub(
                ApiBehavior.Success(payload),
                ApiBehavior.Success(payload),
                ApiBehavior.Success(payload),
            )
            val sleeper = ManualHeartbeatSleeper()
            val service = RealtimeSessionService(
                apiService = api,
                heartbeatSleeper = sleeper,
                heartbeatScope = backgroundScope,
            )

            service.startHeartbeat("session", graceSeconds) { _, error -> throw error }
            runCurrent()
            assertEquals(1, api.requests.size)
            assertEquals(ApiMethod.PUT, api.requests.single().method)
            assertEquals("/session/session/heartbeat", api.requests.single().path)
            val firstBody = JSONObject(api.requests.single().body!!)
            assertEquals(1, firstBody.length())
            assertEquals(graceSeconds, firstBody.getInt("firstHeartbeatGraceSeconds"))

            repeat(2) {
                sleeper.resume()
                runCurrent()
            }
            assertEquals(3, api.requests.size)
            assertTrue(api.requests.drop(1).all { it.body == null })
            service.stopHeartbeat()
        }
    }

    @Test
    public fun `stop before first heartbeat runs prevents sending`() = runTest {
        val api = RealtimeApiServiceStub()
        val service = RealtimeSessionService(
            apiService = api,
            heartbeatScope = backgroundScope,
        )

        service.startHeartbeat("cancelled", 1) { _, error -> throw error }
        service.stopHeartbeat()
        runCurrent()
        assertTrue(api.requests.isEmpty())
    }

    @Test
    public fun `replacing a heartbeat cycle renews the current session`() = runTest {
        val payload = JSONObject().put("sessionUid", "session").put("status", "ACTIVE")
        val api = RealtimeApiServiceStub(
            ApiBehavior.Success(payload),
            ApiBehavior.Success(payload),
            ApiBehavior.Success(payload),
        )
        val sleeper = ManualHeartbeatSleeper()
        val service = RealtimeSessionService(
            apiService = api,
            heartbeatSleeper = sleeper,
            heartbeatScope = backgroundScope,
        )

        service.startHeartbeat("old", 1) { _, error -> throw error }
        runCurrent()
        service.startHeartbeat("new", 2) { _, error -> throw error }
        runCurrent()
        sleeper.resume()
        runCurrent()

        assertEquals(
            listOf("/session/old/heartbeat", "/session/new/heartbeat", "/session/new/heartbeat"),
            api.requests.map { it.path },
        )
        assertEquals(1, JSONObject(api.requests[0].body!!).getInt("firstHeartbeatGraceSeconds"))
        assertEquals(2, JSONObject(api.requests[1].body!!).getInt("firstHeartbeatGraceSeconds"))
        assertEquals(null, api.requests[2].body)
        service.stopHeartbeat()
    }

    @Test
    public fun `missing or wrong Agora credentials close the allocated session`() = runTest {
        listOf("rtc_user_id", "rtc_app_id", "rtc_bot_id", "room_token").forEach { field ->
            val extra = JSONObject().put("room_id", "000123").put("rtc_user_id", "rtc-user")
                .put("rtc_app_id", "5588dfe2e7874bd08ea28f4968ec2d40")
                .put("rtc_bot_id", "bot").put("room_token", "token")
            if (field == "rtc_app_id") extra.put(field, "other-app") else extra.remove(field)
            val api = RealtimeApiServiceStub(
                ApiBehavior.Success(JSONObject().put("sessionUid", "allocated").put("userUid", "business-user").put("modelExtra", extra)),
                ApiBehavior.Success(JSONObject()),
            )
            val error = expectXmaxError { RealtimeSessionService(api).createSession(RealtimeModel.X2_1.id) }
            assertEquals(XmaxErrorCode.SESSION_ERROR, error.code)
            assertEquals(ApiMethod.DELETE, api.requests.last().method)
            assertEquals("/session/allocated", api.requests.last().path)
            assertEquals("x2.1", JSONObject(api.requests.first().body!!).getString("model"))
        }
    }

    @Test
    public fun `create session parses object connection and normalizes values`() = runTest {
        val apiService = RealtimeApiServiceStub(
            ApiBehavior.Success(
                JSONObject()
                    .put("sessionUid", " session-1 ")
                    .put("modelUid", " model-instance-1 ")
                    .put("modelTypeUid", "model-type-1")
                    .put("userUid", " user-1 ")
                    .put("status", " ACTIVE ")
                    .put(
                        "modelExtra",
                        JSONObject()
                            .put("room_id", " room-1 ")
                            .put("room_token", " token-1 ")
                            .put("rtc_user_id", " rtc-user-1 ")
                            .put("rtc_bot_id", " bot-1 ")
                            .put("rtc_app_id", "5588dfe2e7874bd08ea28f4968ec2d40"),
                    ),
            ),
        )
        val service = RealtimeSessionService(apiService)

        val session = service.createSession(RealtimeModel.X2_1.id)

        assertEquals(
            RealtimeSession(
                id = "session-1",
                modelId = "model-instance-1",
                userId = "user-1",
                status = "ACTIVE",
                connection = RealtimeSessionConnection(
                    room = agoraRoomJoinConfiguration("room-1", "rtc-user-1", "token-1"),
                    botName = "bot-1",
                ),
                closeReason = null,
            ),
            session,
        )
        val request = apiService.requests.single()
        assertEquals(ApiMethod.POST, request.method)
        assertEquals("/session", request.path)
        assertEquals("x2.1", JSONObject(request.body!!).getString("model"))
    }

    @Test
    public fun `automatic provider uses the response and leaves the request field absent`() = runTest {
        for (modelId in RealtimeModel.entries.map { it.id } + "future-model") {
            val api = RealtimeApiServiceStub(
                ApiBehavior.Success(
                    JSONObject()
                        .put("sessionUid", "session")
                        .put("userUid", "business-user")
                        .put("modelExtra", providerCredentials(RtcProvider.AGORA.id)),
                ),
            )

            val session = RealtimeSessionService(api).createSession(modelId)

            assertEquals(RtcProvider.AGORA, session.connection?.room?.provider)
            assertEquals("rtc-app", session.connection?.room?.appId)
            assertEquals("agora-user", session.connection?.room?.userId)
            assertEquals("agora-bot", session.connection?.botName)
            val body = JSONObject(api.requests.single().body!!)
            assertEquals(modelId, body.getString("model"))
            assertEquals(false, body.has("provider"))
        }
    }

    @Test
    public fun `selected provider is sent and validated before using its credentials`() = runTest {
        for (provider in RtcProvider.entries) {
            val api = RealtimeApiServiceStub(
                ApiBehavior.Success(
                    JSONObject()
                        .put("sessionUid", "session")
                        .put("modelExtra", providerCredentials(provider.id).toString()),
                ),
            )

            val session = RealtimeSessionService(api, requestedProvider = provider)
                .createSession(RealtimeModel.X2_1.id)

            val room = checkNotNull(session.connection?.room)
            assertEquals(provider, room.provider)
            assertEquals("room", room.roomId)
            val credentials = when (provider) {
                RtcProvider.AGORA -> RtcJoinCredentials.Agora("token")
                RtcProvider.VERTC -> RtcJoinCredentials.VeRtc("token")
                RtcProvider.TRTC -> RtcJoinCredentials.Trtc("trtc-sig", "trtc-map-key", "business-user")
            }
            assertEquals(credentials, room.credentials)
            val (expectedUser, expectedBot) = when (provider) {
                RtcProvider.AGORA -> "agora-user" to "agora-bot"
                RtcProvider.VERTC -> "business-user" to "business-bot"
                RtcProvider.TRTC -> "trtc-user" to "trtc-bot"
            }
            assertEquals(expectedUser, room.userId)
            assertEquals(expectedBot, session.connection?.botName)
            val body = JSONObject(api.requests.single().body!!)
            assertEquals(RealtimeModel.X2_1.id, body.getString("model"))
            assertEquals(provider.id, body.getString("provider"))
        }
    }

    @Test
    public fun `TRTC credentials are accepted for server-selected providers and require a private map key`() = runTest {
        val credentials = providerCredentials(RtcProvider.TRTC.id)
        val sessionData = JSONObject().put("sessionUid", "session").put("modelExtra", credentials)
        val api = RealtimeApiServiceStub(
            ApiBehavior.Success(sessionData),
            ApiBehavior.Success(sessionData),
            ApiBehavior.Success(JSONObject()),
        )
        val service = RealtimeSessionService(api)
        val modelId = RealtimeModel.X2_1.id
        val session = service.createSession(modelId)

        val room = checkNotNull(session.connection?.room)
        assertEquals(RtcProvider.TRTC, room.provider)
        assertEquals("trtc-user", room.userId)
        assertEquals(RtcJoinCredentials.Trtc("trtc-sig", "trtc-map-key", "business-user"), room.credentials)
        assertEquals(false, JSONObject(api.requests.single().body!!).has("provider"))

        credentials.remove("private_map_key_with_string_room_id")
        val error = expectXmaxError { service.createSession(modelId) }
        assertEquals(XmaxErrorCode.SESSION_ERROR, error.code)
        assertEquals("/session/session", api.requests.last().path)
        assertEquals(ApiMethod.DELETE, api.requests.last().method)
    }

    @Test
    public fun `missing or mismatched provider rejects and closes the allocated session`() = runTest {
        val cases = listOf(
            "agora" to "RTC provider mismatch: requested vertc, received agora",
            "trtc" to "RTC provider mismatch: requested vertc, received trtc",
            null to "Session is missing the requested RTC provider: vertc",
        )
        for ((returnedProvider, expectedError) in cases) {
            val api = RealtimeApiServiceStub(
                ApiBehavior.Success(
                    JSONObject()
                        .put("sessionUid", "allocated")
                        .put("modelExtra", providerCredentials(returnedProvider)),
                ),
                ApiBehavior.Success(JSONObject()),
            )

            val error = expectXmaxError {
                RealtimeSessionService(api, requestedProvider = RtcProvider.VERTC)
                    .createSession(RealtimeModel.X2_1.id)
            }

            assertEquals(XmaxErrorCode.SESSION_ERROR, error.code)
            assertEquals(expectedError, error.message)
            assertEquals(listOf(ApiMethod.POST, ApiMethod.DELETE), api.requests.map { it.method })
            assertEquals("/session/allocated", api.requests.last().path)
        }
    }

    private fun providerCredentials(
        provider: String?,
    ): JSONObject = JSONObject()
        .put("provider", provider)
        .put("rtc_app_id", "rtc-app")
        .put("room_id", "room")
        .put("room_token", "token")
        .put("user_id", "business-user")
        .put("bot_name", "business-bot")
        .apply {
            if (provider == RtcProvider.AGORA.id) {
                put("rtc_user_id", "agora-user")
                put("rtc_bot_id", "agora-bot")
            }
            if (provider == RtcProvider.TRTC.id) {
                remove("room_token")
                put("rtc_app_id", "1600126360")
                put("rtc_user_id", "trtc-user")
                put("rtc_bot_id", "trtc-bot")
                put("user_sig", "trtc-sig")
                put("private_map_key_with_string_room_id", "trtc-map-key")
            }
        }

    @Test
    public fun `VeRTC credentials select the session provider and RTC business user`() = runTest {
        for ((useSessionUser, botName) in listOf(false to "volc-bot", true to "volc-bot", true to null)) {
            val credentials = JSONObject()
                .put("room_id", "volc-room")
                .put("room_token", "volc-token")
                .put("rtc_app_id", "volc-app")
                .put("bot_name", botName)
            if (!useSessionUser || botName == null) {
                credentials.put("rtc_provider", "vertc")
            }
            if (!useSessionUser) {
                credentials.put("user_id", "volc-user")
            }
            val apiService = RealtimeApiServiceStub(
                ApiBehavior.Success(
                    JSONObject()
                        .put("sessionUid", "volc-session")
                        .put("userUid", "session-user")
                        .put("modelExtra", credentials),
                ),
            )

            val session = RealtimeSessionService(apiService).createSession(RealtimeModel.X2_1.id)

            assertEquals(
                RealtimeSessionConnection(
                    room = RoomJoinConfiguration(
                        roomId = "volc-room",
                        userId = if (useSessionUser) "session-user" else "volc-user",
                        credentials = RtcJoinCredentials.VeRtc("volc-token"),
                        appId = "volc-app",
                    ),
                    botName = botName,
                ),
                session.connection,
            )
        }
    }

    @Test
    public fun `create session parses JSON credentials and uses RTC user rather than business user`() = runTest {
        val apiService = RealtimeApiServiceStub(
            ApiBehavior.Success(
                JSONObject()
                    .put("sessionUid", "session-2")
                    .put("userUid", "user-2")
                    .put(
                        "modelExtra",
                        """{"room_id":"room-2","room_token":"token-2","rtc_user_id":"rtc-user-2","rtc_bot_id":"bot-2","rtc_app_id":"5588dfe2e7874bd08ea28f4968ec2d40"}""",
                    ),
            ),
        )
        val service = RealtimeSessionService(apiService)

        val session = service.createSession(RealtimeModel.X2_1.id)

        assertEquals(
            RealtimeSessionConnection(
                room = agoraRoomJoinConfiguration("room-2", "rtc-user-2", "token-2"),
                botName = "bot-2",
            ),
            session.connection,
        )
    }

    @Test
    public fun `create session rejects missing identifier`() = runTest {
        val service = RealtimeSessionService(
            RealtimeApiServiceStub(ApiBehavior.Success(JSONObject())),
        )

        val error = expectXmaxError {
            service.createSession(RealtimeModel.X2_1.id)
        }

        assertEquals(XmaxErrorCode.SESSION_ERROR, error.code)
        assertEquals("Invalid session response", error.message)
    }

    @Test
    public fun `create session rejects incomplete connection`() = runTest {
        val service = RealtimeSessionService(
            RealtimeApiServiceStub(
                ApiBehavior.Success(
                    JSONObject()
                        .put("sessionUid", "session-3")
                        .put("modelExtra", JSONObject().put("room_id", "room-3")),
                ),
            ),
        )

        val error = expectXmaxError {
            service.createSession(RealtimeModel.X2_1.id)
        }

        assertEquals(XmaxErrorCode.SESSION_ERROR, error.code)
        assertEquals(
            "Session does not contain complete RTC join information",
            error.message,
        )
    }

    @Test
    public fun `close session uses delete endpoint`() = runTest {
        val apiService = RealtimeApiServiceStub(
            ApiBehavior.Success(JSONObject()),
        )
        val service = RealtimeSessionService(apiService)

        service.closeSession("session-4")

        assertEquals(
            RealtimeApiRequest(
                method = ApiMethod.DELETE,
                path = "/session/session-4",
                body = null,
            ),
            apiService.requests.single(),
        )
    }

    @Test
    public fun `heartbeat reports inactive session and stops cycle`() = runTest {
        val apiService = RealtimeApiServiceStub(
            ApiBehavior.Success(
                JSONObject()
                    .put("sessionUid", "session-5")
                    .put("status", "CLOSED")
                    .put("closeReason", "generation ended"),
            ),
        )
        val sleeper = ManualHeartbeatSleeper()
        val failure = CompletableDeferred<Pair<String, XmaxError>>()
        val service = RealtimeSessionService(
            apiService = apiService,
            heartbeatSleeper = sleeper,
            heartbeatScope = this,
        )

        service.startHeartbeat("session-5", firstHeartbeatGraceSeconds = 0) { sessionId, error ->
            failure.complete(sessionId to error)
        }
        sleeper.resume()
        advanceUntilIdle()

        val (sessionId, error) = failure.await()
        assertEquals("session-5", sessionId)
        assertEquals(XmaxErrorCode.SESSION_ERROR, error.code)
        assertEquals("generation ended", error.message)
        assertEquals(ApiMethod.PUT, apiService.requests.single().method)
        assertEquals(
            "/session/session-5/heartbeat",
            apiService.requests.single().path,
        )
        service.stopHeartbeat()
    }

    @Test
    public fun `active heartbeat continues into next cycle`() = runTest {
        val apiService = RealtimeApiServiceStub(
            ApiBehavior.Success(
                JSONObject().put("sessionUid", "session-active").put("status", "ACTIVE"),
            ),
            ApiBehavior.Success(
                JSONObject().put("sessionUid", "session-active"),
            ),
        )
        val sleeper = ManualHeartbeatSleeper()
        val reportedFailure = AtomicBoolean(false)
        val service = RealtimeSessionService(
            apiService = apiService,
            heartbeatSleeper = sleeper,
            heartbeatScope = this,
        )

        service.startHeartbeat("session-active", firstHeartbeatGraceSeconds = 0) { _, _ ->
            reportedFailure.set(true)
        }
        runCurrent()
        sleeper.resume()
        runCurrent()

        assertEquals(2, apiService.requests.size)
        assertFalse(reportedFailure.get())
        service.stopHeartbeat()
        advanceUntilIdle()
    }

    @Test
    public fun `heartbeat forwards API failure and stops cycle`() = runTest {
        val expectedError = XmaxError(
            code = XmaxErrorCode.NETWORK_ERROR,
            message = "offline",
        )
        val apiService = RealtimeApiServiceStub(
            ApiBehavior.Failure(expectedError),
        )
        val sleeper = ManualHeartbeatSleeper()
        val failure = CompletableDeferred<Pair<String, XmaxError>>()
        val service = RealtimeSessionService(
            apiService = apiService,
            heartbeatSleeper = sleeper,
            heartbeatScope = this,
        )

        service.startHeartbeat("session-network", firstHeartbeatGraceSeconds = 0) { sessionId, error ->
            failure.complete(sessionId to error)
        }
        sleeper.resume()
        advanceUntilIdle()

        val (sessionId, error) = failure.await()
        assertEquals("session-network", sessionId)
        assertTrue(error === expectedError)
        assertEquals(1, apiService.requests.size)
        service.stopHeartbeat()
    }

    @Test
    public fun `stopped heartbeat ignores late request failure`() = runTest {
        val pendingResponse = PendingApiResponse()
        val apiService = RealtimeApiServiceStub(
            ApiBehavior.Pending(pendingResponse),
        )
        val sleeper = ManualHeartbeatSleeper()
        val reportedFailure = AtomicBoolean(false)
        val service = RealtimeSessionService(
            apiService = apiService,
            heartbeatSleeper = sleeper,
            heartbeatScope = this,
        )

        service.startHeartbeat("session-6", firstHeartbeatGraceSeconds = 0) { _, _ ->
            reportedFailure.set(true)
        }
        sleeper.resume()
        runCurrent()
        assertTrue(pendingResponse.started.isCompleted)

        val stopped = async { service.stopHeartbeat() }
        runCurrent()
        assertFalse(stopped.isCompleted)
        pendingResponse.resolve(
            Result.failure(
                XmaxError(XmaxErrorCode.NETWORK_ERROR, "late failure"),
            ),
        )
        advanceUntilIdle()

        stopped.await()
        assertFalse(reportedFailure.get())
        assertEquals(1, apiService.requests.size)
    }

    private suspend fun expectXmaxError(block: suspend () -> Unit): XmaxError = try {
        block()
        throw AssertionError("Expected XmaxError")
    } catch (error: XmaxError) {
        error
    }
}

private data class RealtimeApiRequest(
    val method: ApiMethod,
    val path: String,
    val body: String?,
)

private class RealtimeApiServiceStub(
    vararg behaviors: ApiBehavior,
) : ApiServicing {
    private val lock = Any()
    private val storedBehaviors = ArrayDeque(behaviors.toList())
    private val storedRequests = mutableListOf<RealtimeApiRequest>()

    val requests: List<RealtimeApiRequest>
        get() = synchronized(lock) { storedRequests.toList() }

    override suspend fun request(
        method: ApiMethod,
        path: String,
        body: JSONObject?,
    ): JSONObject {
        val behavior = synchronized(lock) {
            storedRequests += RealtimeApiRequest(method, path, body?.toString())
            check(storedBehaviors.isNotEmpty()) { "Missing test API response" }
            storedBehaviors.removeFirst()
        }
        return when (behavior) {
            is ApiBehavior.Success -> behavior.payload
            is ApiBehavior.Failure -> throw behavior.error
            is ApiBehavior.Pending -> behavior.response.value()
        }
    }
}

private sealed interface ApiBehavior {
    data class Success(val payload: JSONObject) : ApiBehavior
    data class Failure(val error: XmaxError) : ApiBehavior
    data class Pending(val response: PendingApiResponse) : ApiBehavior
}

private class PendingApiResponse {
    val started = CompletableDeferred<Unit>()
    private val result = CompletableDeferred<Result<JSONObject>>()

    suspend fun value(): JSONObject {
        started.complete(Unit)
        return withContext(NonCancellable) {
            result.await().getOrThrow()
        }
    }

    fun resolve(value: Result<JSONObject>) {
        result.complete(value)
    }
}

private class ManualHeartbeatSleeper : RealtimeHeartbeatSleeper {
    private val resumes = Channel<Unit>(Channel.UNLIMITED)

    override suspend fun sleep() {
        resumes.receive()
    }

    fun resume() {
        resumes.trySend(Unit).getOrThrow()
    }
}

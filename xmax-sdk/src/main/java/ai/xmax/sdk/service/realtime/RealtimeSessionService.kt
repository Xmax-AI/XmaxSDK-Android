//
//  RealtimeSessionService.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.service.realtime

import ai.xmax.sdk.RealtimeModel
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.service.network.ApiServicing
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import ai.xmax.sdk.foundation.rtc.RtcEngineManager
import ai.xmax.sdk.foundation.rtc.room.RoomJoinConfiguration
import ai.xmax.sdk.foundation.rtc.room.RtcJoinCredentials
import ai.xmax.sdk.RtcProvider
import org.json.JSONObject

/**
 * Manages session creation, heartbeat, and closure.
 *
 * @property apiService The server API client.
 * @property heartbeatSleeper The suspending heartbeat interval controller; defaults to `RealtimeHeartbeatSleeper.live`.
 * @property heartbeatScope The scope running session heartbeats.
 * @property requestedProvider The RTC provider requested for new sessions, or null for service selection.
 */
internal class RealtimeSessionService(
    private val apiService: ApiServicing,
    private val heartbeatSleeper: RealtimeHeartbeatSleeper = RealtimeHeartbeatSleeper.live,
    private val heartbeatScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val requestedProvider: RtcProvider? = null,
) : RealtimeSessionServicing {

    /**
     * The lock protecting session heartbeat ownership.
     */
    private val heartbeatLock = Any()

    /**
     * The current heartbeat lifecycle context.
     */
    private val heartbeatVersion = AtomicLong(0L)

    /**
     * The coroutine renewing the server session periodically.
     */
    private var heartbeatJob: Job? = null

    /**
     * Creates a realtime session for the requested model.
     *
     * @param model The model defining server capabilities and input constraints.
     * @return The server session identifier, state, and available RTC connection details.
     */
    override suspend fun createSession(
        model: RealtimeModel,
    ): RealtimeSession {
        val body = JSONObject().put("model", model.id)
        requestedProvider?.let { body.put("provider", it.id) }
        val payload = apiService.post(
            path = "/session",
            body = body,
        )

        try {
            return makeSession(
                payload,
                requiresConnection = true,
                expectedProvider = requestedProvider,
                defaultProvider = RtcProvider.VERTC.takeIf { model == RealtimeModel.X2_0 },
            ).also(::ensureSessionActive)
        } catch (
            error: Throwable,
        ) {
            payload.nonEmptyString("sessionUid")?.let { id ->
                withContext(NonCancellable) {
                    try {
                        withTimeout(5_000L) { closeSession(id) }
                    } catch (
                        cleanup: Throwable,
                    ) {
                        if (cleanup !== error) error.addSuppressed(cleanup)
                    }
                }
            }
            throw error
        }
    }

    /**
     * Sends an immediate first heartbeat, then repeats periodically, replacing the previous task.
     *
     * @param sessionId The server session identifier.
     * @param firstHeartbeatGraceSeconds The grace period sent with the first heartbeat, in seconds.
     * @param onRenewed Receives the session snapshot when a heartbeat succeeds.
     * @param onFailure Receives the session identifier and error when renewal fails.
     */
    override fun startHeartbeat(
        sessionId: String,
        firstHeartbeatGraceSeconds: Int,
        onRenewed: (RealtimeSession) -> Unit,
        onFailure: RealtimeSessionHeartbeatFailureHandler,
    ) {
        synchronized(heartbeatLock) {
            val version = heartbeatVersion.incrementAndGet()
            heartbeatJob?.cancel()
            heartbeatJob = heartbeatScope.launch {
                runHeartbeat(
                    HeartbeatContext(
                        version = version,
                        sessionId = sessionId,
                        firstHeartbeatGraceSeconds = firstHeartbeatGraceSeconds,
                        onRenewed = onRenewed,
                        onFailure = onFailure,
                    ),
                )
            }
        }
    }

    /**
     * Stops the heartbeat and invalidates pending failure notifications.
     */
    override suspend fun stopHeartbeat() {
        val job = synchronized(heartbeatLock) {
            heartbeatVersion.incrementAndGet()
            heartbeatJob.also { heartbeatJob = null }
        }

        job?.cancelAndJoin()
    }

    /**
     * Closes a server session.
     *
     * @param sessionId The server session identifier.
     */
    override suspend fun closeSession(
        sessionId: String,
    ) {
        apiService.delete("/session/$sessionId")
    }

    /**
     * Renews the active session periodically, reporting a session failure if renewal fails.
     *
     * @param context The heartbeat lifecycle identity and failure callback.
     */
    private suspend fun runHeartbeat(
        context: HeartbeatContext,
    ) {
        var firstHeartbeatGraceSeconds: Int? = context.firstHeartbeatGraceSeconds
        while (isCurrent(context.version)) {
            try {
                if (firstHeartbeatGraceSeconds == null) heartbeatSleeper.sleep()
                currentCoroutineContext().ensureActive()
                if (!isCurrent(context.version)) return

                val session = heartbeatSession(
                    context.sessionId,
                    firstHeartbeatGraceSeconds,
                )
                firstHeartbeatGraceSeconds = null
                if (!isCurrent(context.version)) return

                ensureSessionActive(session)
                context.onRenewed(session)
            } catch (
                error: CancellationException,
            ) {
                throw error
            } catch (
                error: Throwable,
            ) {
                if (!invalidate(context.version)) return

                context.onFailure(
                    context.sessionId,
                    XmaxError.from(error),
                )

                return
            }
        }
    }

    /**
     * Renews a server session and returns its updated metadata.
     *
     * @param sessionId The server session identifier.
     * @return The server session identifier, state, and available RTC connection details.
     */
    private suspend fun heartbeatSession(
        sessionId: String,
        firstHeartbeatGraceSeconds: Int?,
    ): RealtimeSession =
        apiService.put(
            path = "/session/$sessionId/heartbeat",
            body = firstHeartbeatGraceSeconds?.let {
                JSONObject().put(
                    "firstHeartbeatGraceSeconds",
                    it,
                )
            },
        ) { payload ->
            makeSession(
                payload,
                requiresConnection = false,
            )
        }

    /**
     * Checks that the server session remains usable, throwing a session error otherwise.
     *
     * @param session The server session and connection details.
     */
    private fun ensureSessionActive(
        session: RealtimeSession,
    ) {
        val status = session.status ?: return
        if (status == ACTIVE_STATUS) return

        throw XmaxError(
            code = XmaxErrorCode.SESSION_ERROR,
            message = session.closeReason ?: "Session is no longer active: $status",
        )
    }

    /**
     * Parses server session data and optionally validates connection details.
     *
     * @param payload The server business JSON to decode.
     * @param requiresConnection Whether complete RTC connection details are required.
     * @param expectedProvider The selected provider to validate against the creation response.
     * @param defaultProvider The model's provider for legacy credentials without a provider or bot.
     * @return The server session identifier, state, and available RTC connection details.
     */
    private fun makeSession(
        payload: JSONObject,
        requiresConnection: Boolean,
        expectedProvider: RtcProvider? = null,
        defaultProvider: RtcProvider? = null,
    ): RealtimeSession {
        val sessionId = payload.nonEmptyString("sessionUid") ?: throw XmaxError(
            code = XmaxErrorCode.SESSION_ERROR,
            message = "Invalid session response",
        )
        val userId = payload.nonEmptyString("userUid")
        val connection = makeConnection(
            payload.opt("modelExtra"),
            userId,
            expectedProvider,
            defaultProvider,
        )
        if (requiresConnection && connection == null) {
            throw XmaxError(
                code = XmaxErrorCode.SESSION_ERROR,
                message = "Session does not contain complete RTC join information",
            )
        }

        return RealtimeSession(
            id = sessionId,
            userId = userId,
            status = payload.nonEmptyString("status"),
            connection = connection,
            closeReason = payload.nonEmptyString("closeReason"),
            modelId = payload.nonEmptyString("modelUid"),
        )
    }

    /**
     * Parses RTC join configuration from model extension data.
     *
     * @param modelExtra The model extension containing RTC join details.
     * @param sessionUserId The fallback VeRTC user identifier from the session.
     * @param expectedProvider The selected provider to validate against the returned provider.
     * @param defaultProvider The model's provider for legacy credentials without a provider or bot.
     * @return Complete RTC connection details, or null when extension fields are unavailable.
     * @throws XmaxError If the response cannot confirm the requested provider.
     */
    private fun makeConnection(
        modelExtra: Any?,
        sessionUserId: String?,
        expectedProvider: RtcProvider?,
        defaultProvider: RtcProvider?,
    ): RealtimeSessionConnection? {
        val payload = when (modelExtra) {
            is JSONObject -> modelExtra
            is String -> try {
                JSONObject(modelExtra)
            } catch (
                _: Exception,
            ) {
                return null
            }
            else -> return null
        }

        val hasProvider = payload.has("provider")
        val providerId = if (hasProvider || expectedProvider != null) {
            payload.nonEmptyString("provider")
        } else {
            payload.nonEmptyString("rtc_provider")
        }
        if (expectedProvider != null && !expectedProvider.id.equals(providerId, ignoreCase = true)) {
            throw XmaxError(
                code = XmaxErrorCode.SESSION_ERROR,
                message = if (providerId == null) {
                    "Session is missing the requested RTC provider: ${expectedProvider.id}"
                } else {
                    "RTC provider mismatch: requested ${expectedProvider.id}, received $providerId"
                },
            )
        }
        if (hasProvider && providerId == null) return null

        val roomId = payload.nonEmptyString("room_id") ?: return null
        val appId = payload.nonEmptyString("rtc_app_id") ?: if (RtcProvider.TRTC.id.equals(providerId, ignoreCase = true)) {
            (payload.opt("rtc_app_id") as? Int)?.toString() ?: return null
        } else {
            return null
        }
        val provider = expectedProvider ?: when {
            providerId != null -> RtcProvider.entries.firstOrNull {
                it.id.equals(providerId, ignoreCase = true)
            } ?: return null
            appId == RtcEngineManager.DEFAULT_APP_ID -> RtcProvider.AGORA
            payload.has("rtc_user_id") || payload.has("rtc_bot_id") -> return null
            payload.nonEmptyString("bot_name") != null || payload.nonEmptyString("user_id") != null ->
                RtcProvider.VERTC
            else -> defaultProvider ?: return null
        }

        return when (provider) {
            RtcProvider.AGORA -> {
                val userId = payload.nonEmptyString("rtc_user_id") ?: return null
                val botName = payload.nonEmptyString("rtc_bot_id") ?: return null
                val token = payload.nonEmptyString("room_token") ?: return null
                RealtimeSessionConnection(
                    room = RoomJoinConfiguration(roomId, userId, RtcJoinCredentials.Agora(token), appId),
                    botName = botName,
                )
            }

            RtcProvider.VERTC -> {
                val userId = payload.nonEmptyString("user_id") ?: sessionUserId ?: return null
                val token = payload.nonEmptyString("room_token") ?: return null
                RealtimeSessionConnection(
                    room = RoomJoinConfiguration(roomId, userId, RtcJoinCredentials.VeRtc(token), appId),
                    botName = payload.nonEmptyString("bot_name"),
                )
            }

            RtcProvider.TRTC -> {
                if (appId.toIntOrNull()?.let { it > 0 } != true) return null
                val userId = payload.nonEmptyString("rtc_user_id") ?: return null
                val credentials = RtcJoinCredentials.Trtc(
                    userSig = payload.nonEmptyString("user_sig") ?: return null,
                    privateMapKey = payload.nonEmptyString("private_map_key_with_string_room_id") ?: return null,
                    businessUserId = payload.nonEmptyString("user_id") ?: sessionUserId,
                )
                RealtimeSessionConnection(
                    room = RoomJoinConfiguration(roomId, userId, credentials, appId),
                    botName = payload.nonEmptyString("rtc_bot_id") ?: payload.nonEmptyString("bot_name"),
                )
            }
        }
    }

    /**
     * Reads a nonblank string, returning null if missing or blank.
     *
     * @param key The JSON field name.
     * @return The nonblank field value, or null if missing or blank.
     */
    private fun JSONObject.nonEmptyString(
        key: String,
    ): String? =
        (opt(key) as? String)?.trim()?.takeIf(String::isNotEmpty)

    /**
     * Checks whether a heartbeat result belongs to the current lifecycle.
     *
     * @param version The revision identifying the owning task or callback.
     * @return True if the task or room remains valid.
     */
    private fun isCurrent(
        version: Long,
    ): Boolean = heartbeatVersion.get() == version

    /**
     * Invalidates a heartbeat so it cannot update the session or report failures.
     *
     * @param version The revision identifying the owning task or callback.
     * @return True if this call invalidated the requested heartbeat lifecycle.
     */
    private fun invalidate(
        version: Long,
    ): Boolean =
        heartbeatVersion.compareAndSet(
            version,
            version + 1L,
        )

    /**
     * The session identifier, revision, and callbacks for one heartbeat lifecycle.
     *
     * @property version The revision identifying the owning task or callback.
     * @property sessionId The server session identifier.
     * @property firstHeartbeatGraceSeconds The grace period sent with the first heartbeat, in seconds.
     * @property onRenewed The callback receiving the renewed session snapshot.
     * @property onFailure The callback receiving a session identifier and renewal failure.
     */
    private data class HeartbeatContext(
        val version: Long,
        val sessionId: String,
        val firstHeartbeatGraceSeconds: Int,
        val onRenewed: (RealtimeSession) -> Unit,
        val onFailure: RealtimeSessionHeartbeatFailureHandler,
    )

    /**
     * The protocol values for server session state.
     */
    private companion object {

        /**
         * The server's active session state value.
         */
        const val ACTIVE_STATUS = "ACTIVE"
    }
}

/**
 * An asynchronous wait between heartbeats.
 */
internal fun interface RealtimeHeartbeatSleeper {

    /**
     * Suspends until the next heartbeat time.
     */
    suspend fun sleep()

    /**
     * The default session heartbeat wait strategy.
     */
    companion object {

        /**
         * The strategy waiting ten seconds between heartbeats.
         */
        val live: RealtimeHeartbeatSleeper = RealtimeHeartbeatSleeper {
            delay(10_000L)
        }
    }
}

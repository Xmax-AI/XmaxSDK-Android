//
//  XmaxRealtimeConnectionManagerTest.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

import ai.xmax.sdk.support.agoraRoomJoinConfiguration
import ai.xmax.sdk.foundation.rtc.RtcManaging
import ai.xmax.sdk.foundation.rtc.room.RtcJoinCredentials
import ai.xmax.sdk.render.RenderControlling
import ai.xmax.sdk.media.interaction.InteractionControlling
import ai.xmax.sdk.media.interaction.InteractionFrame
import ai.xmax.sdk.service.realtime.RealtimeSession
import ai.xmax.sdk.service.realtime.RealtimeSessionConnection
import ai.xmax.sdk.service.realtime.RealtimeSessionHeartbeatFailureHandler
import ai.xmax.sdk.service.realtime.RealtimeSessionServicing
import ai.xmax.sdk.stream.StreamControlling
import ai.xmax.sdk.stream.room.RtcManagingCall
import ai.xmax.sdk.stream.room.RtcManagingStub
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class XmaxRealtimeConnectionManagerTest {
    @Test
    fun `camera warmup overlaps session setup and finishes before publication`() = runTest {
        var sessionElapsedMs = 0L
        val service = SessionServiceStub { sessionElapsedMs = 120L }
        val manager = XmaxRealtimeConnectionManager(
            service,
            InteractionControllerStub(),
            RenderControllerStub(),
            StreamControllerStub(),
            RtcManagingStub(),
            nowNanos = { (sessionElapsedMs + testScheduler.currentTime) * 1_000_000L },
        )
        manager.connect(
            modelId = RealtimeModel.X2_1.id,
            videoFormat = RealtimeVideoFormat(704, 1280, 24),
            includeLocalAudio = false,
            cameraWarmupMs = 250L,
            isCurrent = { true },
            onHeartbeatFailure = { _, _ -> },
        )

        assertEquals(130L, testScheduler.currentTime)
        manager.disconnect()
    }

    @Test
    fun `timeout during RTC initialization identifies the pending step and closes the session`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val lifecycle = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) {}
        val session = SessionServiceStub()
        val rtc = object : RtcManaging by RtcManagingStub() {
            override suspend fun initialize(
                provider: RtcProvider,
                appId: String,
            ) {
                awaitCancellation()
            }
        }
        val manager = XmaxRealtimeConnectionManager(
            session,
            InteractionControllerStub(),
            RenderControllerStub(),
            StreamControllerStub(),
            rtc,
        )

        val failure = runCatching {
            lifecycle.runWithStartupTimeout(RealtimeTiming({ testScheduler.currentTime * 1_000_000 })) {
                manager.connect(
                    modelId = RealtimeModel.X2_1.id,
                    videoFormat = RealtimeVideoFormat(704, 1280, 24),
                    includeLocalAudio = false,
                    isCurrent = { true },
                    onHeartbeatFailure = { _, _ -> },
                )
            }
        }.exceptionOrNull() as XmaxError

        assertEquals(XmaxErrorCode.TIMEOUT, failure.code)
        assertEquals("Realtime generation startup timed out while initializing RTC.", failure.message)
        assertEquals(30_000L, testScheduler.currentTime)
        runCurrent()
        assertEquals(listOf("session-id"), session.closedSessionIds)
    }

    @Test
    fun `committed generating starts one heartbeat for the current session`() = runTest {
        var now = 0L
        val service = SessionServiceStub { now += 1_200_000_000L }
        val manager = XmaxRealtimeConnectionManager(
            service,
            InteractionControllerStub(),
            RenderControllerStub(),
            StreamControllerStub(),
            RtcManagingStub(),
            nowNanos = { now },
        )
        suspend fun connect() {
            manager.connect(
                modelId = RealtimeModel.X2_1.id,
                videoFormat = RealtimeVideoFormat(704, 1280, 24),
                includeLocalAudio = false,
                isCurrent = { true },
                onHeartbeatFailure = { _, _ -> },
            )
        }
        connect()
        assertEquals("model-instance-1", manager.currentSession?.modelId)
        assertTrue(service.heartbeatCalls.isEmpty())
        manager.startHeartbeat("wrong-session")
        assertTrue(service.heartbeatCalls.isEmpty())

        now += 200_000_000L
        val dispatcher = StandardTestDispatcher(testScheduler)
        val lifecycle = XmaxRealtimeLifecycleManager(
            callbacks = RealtimeCallbacks(dispatcher),
            dispatcher = dispatcher,
            onStateChanged = { state ->
                if (state.connectionState == RealtimeConnectionState.GENERATING) {
                    state.sessionId?.let(manager::startHeartbeat)
                }
            },
            cleanup = {},
        )
        lifecycle.run(XmaxRealtimeLifecycleManager.OperationKind.GENERATION) { token ->
            token.complete(RealtimeState(
                connectionState = RealtimeConnectionState.GENERATING,
                sessionId = "session-id",
                taskId = "task",
            ))
            assertTrue(service.heartbeatCalls.isEmpty())
        }
        assertEquals(listOf("session-id" to 2), service.heartbeatCalls)

        manager.startHeartbeat("session-id")
        assertEquals(1, service.heartbeatCalls.size)
        manager.disconnect()
        assertNull(manager.currentSession)
        manager.startHeartbeat("session-id")
        assertEquals(1, service.heartbeatCalls.size)

        now = 20_000_000_000L
        service.modelInstanceId = "model-instance-2"
        connect()
        assertEquals("model-instance-2", manager.currentSession?.modelId)
        now += 800_000_000L
        manager.startHeartbeat("session-id")
        assertEquals(listOf("session-id" to 2, "session-id" to 2), service.heartbeatCalls)
        manager.disconnect()
    }

    @Test
    fun `heartbeat replaces matching TRTC credentials without reopening the room`() = runTest {
        val credentials = RtcJoinCredentials.Trtc("user-sig", "map-key", "business-user")
        val service = SessionServiceStub().apply {
            room = room.copy(credentials = credentials, appId = "1600126360")
        }
        val stream = StreamControllerStub()
        val manager = XmaxRealtimeConnectionManager(service, InteractionControllerStub(), RenderControllerStub(), stream, RtcManagingStub())
        manager.connect(
            modelId = RealtimeModel.X2_1.id,
            videoFormat = RealtimeVideoFormat(1080, 1920, 24),
            includeLocalAudio = false,
            isCurrent = { true },
            onHeartbeatFailure = { _, _ -> },
        )
        val session = checkNotNull(manager.currentSession)
        val original = checkNotNull(session.connection)
        manager.startHeartbeat(session.id)

        val renew = checkNotNull(service.onRenewed)
        val renewedCredentials = credentials.copy(userSig = "renewed-sig", privateMapKey = "renewed-key")
        val updated = original.copy(room = original.room.copy(credentials = renewedCredentials))
        val otherRooms = listOf(
            updated.room.copy(roomId = "another-room"),
            updated.room.copy(userId = "another-user"),
            updated.room.copy(appId = "2"),
            updated.room.copy(credentials = RtcJoinCredentials.Agora("agora-token")),
        )
        for (room in otherRooms) renew(session.copy(connection = updated.copy(room = room)))
        renew(session.copy(id = "another-session", connection = updated))
        assertEquals(original, manager.currentSession?.connection)

        renew(session.copy(connection = updated.copy(
            room = updated.room.copy(credentials = renewedCredentials.copy(businessUserId = "another-recipient")),
            botName = "another-bot",
        )))
        assertEquals(updated, manager.currentSession?.connection)
        assertFalse(stream.disconnected)
        manager.disconnect()
    }

    @Test
    fun `heartbeat starts across clock boundary cases`() = runTest {
        for ((elapsed, expected) in listOf(0L to 0, 1L to 1, 1_000_000_000L to 1, 1_000_000_001L to 2)) {
            var now = 0L
            val service = SessionServiceStub()
            val manager = XmaxRealtimeConnectionManager(
                service,
                InteractionControllerStub(),
                RenderControllerStub(),
                StreamControllerStub(),
                RtcManagingStub(),
                nowNanos = { now },
            )
            manager.connect(
                modelId = RealtimeModel.X2_1.id,
                videoFormat = RealtimeVideoFormat(704, 1280, 24),
                includeLocalAudio = false,
                isCurrent = { true },
                onHeartbeatFailure = { _, _ -> },
            )
            now = elapsed
            manager.startHeartbeat("session-id")
            assertEquals(listOf("session-id" to expected), service.heartbeatCalls)
            manager.disconnect()
        }
    }

    @Test
    fun `connect activates session and remote track then disconnect releases all resources`() = runTest {
        val sessionService = SessionServiceStub()
        val streamController = StreamControllerStub()
        val renderController = RenderControllerStub()
        val manager = XmaxRealtimeConnectionManager(
            sessionService,
            InteractionControllerStub(),
            renderController,
            streamController,
            RtcManagingStub(),
        )

        val remoteStream = manager.connect(
            modelId = RealtimeModel.X2_1.id,
            videoFormat = RealtimeVideoFormat(704, 1280, 24),
            includeLocalAudio = false,
            isCurrent = { true },
            onHeartbeatFailure = { _, _ -> },
        )

        assertEquals("session-id", manager.currentSessionId)
        assertEquals("stream-remote", remoteStream.id)
        assertEquals("bot-id", remoteStream.videoTrack?.id)
        assertSame(remoteStream.videoTrack, manager.currentRemoteStream?.videoTrack)
        assertFalse(sessionService.heartbeatStarted)
        assertSame(remoteStream.videoTrack, renderController.registeredTrack)
        assertEquals(VideoSize(704, 1280), renderController.resolvedMediaSize)

        manager.updateRemoteVideoFormat(RealtimeVideoFormat(528, 960, 24))
        assertEquals(RealtimeVideoFormat(528, 960, 24), remoteStream.videoTrack?.videoFormat)
        assertEquals(VideoSize(704, 1280), renderController.resolvedMediaSize)
        assertEquals(1, renderController.registrationCount)

        assertEquals("session-id", manager.disconnect())
        assertEquals("", manager.currentSessionId)
        assertNull(manager.currentRemoteStream)
        assertTrue(streamController.disconnected)
        assertEquals(listOf("session-id"), sessionService.closedSessionIds)
        assertSame(remoteStream.videoTrack, renderController.resetTrack)
    }

    @Test
    fun `failed RTC connection closes the newly created session`() = runTest {
        val sessionService = SessionServiceStub()
        val streamController = StreamControllerStub(
            connectError = XmaxError(XmaxErrorCode.RTC_ERROR, "join failed"),
        )
        val rtc = RtcManagingStub()
        val manager = XmaxRealtimeConnectionManager(
            sessionService,
            InteractionControllerStub(),
            RenderControllerStub(),
            streamController,
            rtc,
        )

        val error = try {
            manager.connect(
                modelId = RealtimeModel.X2_1.id,
                videoFormat = RealtimeVideoFormat(704, 1280, 24),
                includeLocalAudio = false,
                isCurrent = { true },
                onHeartbeatFailure = { _, _ -> },
            )
            throw AssertionError("Expected XmaxError")
        } catch (error: XmaxError) {
            error
        }

        assertEquals(XmaxErrorCode.RTC_ERROR, error.code)
        assertEquals(listOf("session-id"), sessionService.closedSessionIds)
        assertTrue(streamController.disconnected)
        manager.disconnect()
        assertEquals(
            listOf(
                RtcManagingCall.Initialize,
                RtcManagingCall.UseExternalVideoSource,
                RtcManagingCall.Destroy,
            ),
            rtc.calls,
        )
    }
}

private class SessionServiceStub(
    private val onCreate: () -> Unit = {},
) : RealtimeSessionServicing {
    var heartbeatStarted = false
    val heartbeatCalls = mutableListOf<Pair<String, Int>>()
    val closedSessionIds = mutableListOf<String>()
    var modelInstanceId = "model-instance-1"
    var room = agoraRoomJoinConfiguration("room-id", "user-id", "room-token")
    var onRenewed: ((RealtimeSession) -> Unit)? = null

    override suspend fun createSession(modelId: String): RealtimeSession = RealtimeSession(
        id = "session-id",
        modelId = modelInstanceId,
        userId = "user-id",
        status = "ACTIVE",
        connection = RealtimeSessionConnection(
            room = room,
            botName = "bot-id",
        ),
        closeReason = null,
    ).also { onCreate() }

    override fun startHeartbeat(
        sessionId: String,
        firstHeartbeatGraceSeconds: Int,
        onRenewed: (RealtimeSession) -> Unit,
        onFailure: RealtimeSessionHeartbeatFailureHandler,
    ) {
        heartbeatStarted = true
        this.onRenewed = onRenewed
        heartbeatCalls += sessionId to firstHeartbeatGraceSeconds
    }

    override suspend fun stopHeartbeat() {
        heartbeatStarted = false
    }

    override suspend fun closeSession(sessionId: String) {
        closedSessionIds += sessionId
    }
}

private class RenderControllerStub : RenderControlling {
    override fun setRemoteMediaFrameListener(listener: RealtimeMediaFrameListener?) = Unit
    var registeredTrack: RealtimeVideoTrack? = null
    var resetTrack: RealtimeVideoTrack? = null
    var resolvedMediaSize: VideoSize? = null
    var registrationCount = 0

    override fun setRemoteStream(stream: ai.xmax.sdk.foundation.rtc.RemoteStream?) = Unit

    override fun registerRemoteTrack(
        track: RealtimeVideoTrack,
        resolvedMediaSize: VideoSize,
        interactionListener: (InteractionFrame) -> Unit,
    ) {
        registeredTrack = track
        this.resolvedMediaSize = resolvedMediaSize
        registrationCount++
    }

    override suspend fun waitUntilRemoteFrameReady() = Unit

    override suspend fun resetRemoteTrack(track: RealtimeVideoTrack?) {
        resetTrack = track
    }
}

private class InteractionControllerStub : InteractionControlling {
    override suspend fun startInteraction(taskId: String, videoFormat: RealtimeVideoFormat) = Unit
    override suspend fun stopInteraction() = Unit
    override fun submitInteraction(frame: InteractionFrame) = Unit
}

private class StreamControllerStub(
    private val connectError: Throwable? = null,
) : StreamControllingStub() {
    var disconnected = false

    override fun setVideoEncoderConfig(videoFormat: RealtimeVideoFormat) = Unit
    override fun setAdaptiveQualityListener(listener: ((RealtimeNetworkQuality) -> Unit)?) = Unit
    override fun setUplinkVideoStatisticsListener(listener: UplinkVideoStatisticsListener?) = Unit
    override fun setDownlinkVideoStatisticsListener(listener: DownlinkVideoStatisticsListener?) = Unit
    override fun setNetworkQualityListener(listener: RealtimeNetworkQualityListener?) = Unit
    override fun setPerformanceAlarmListener(listener: RealtimePerformanceAlarmListener?) = Unit
    override fun setRemoteAudioVolume(volume: Float) = Unit
    override suspend fun connect(
        connection: RealtimeSessionConnection,
        includeLocalAudio: Boolean,
        publishLocalMedia: Boolean,
        beforePublish: suspend () -> Unit,
        ensureActive: () -> Unit,
    ) {
        connectError?.let { throw it }
        if (publishLocalMedia) beforePublish()
        ensureActive()
    }
    override suspend fun disconnect() {
        disconnected = true
    }
    override fun pushLocalVideoFrame(frame: VideoFrame) = Unit
    override fun pushLocalAudioFrame(frame: AudioFrame) = Unit
    override suspend fun updateDownlinkVideoResolution(
        taskId: String,
        targetVideoFormat: RealtimeVideoFormat,
        ensureActive: () -> Unit,
    ) { ensureActive() }

    override suspend fun beginGeneration(
        taskId: String,
        videoFormat: RealtimeVideoFormat,
        context: RealtimeContext,
        faceRestoration: Boolean,
        targetVideoFormat: RealtimeVideoFormat?,
        paddingContain: Boolean,
    ): Deferred<Unit> = CompletableDeferred(Unit)
    override fun activateNetworkVideoCompletion(onFinish: (() -> Unit)?) = Unit
    override fun activateRemoteAudio() = Unit
    override suspend fun updateGeneration(
        taskId: String,
        videoFormat: RealtimeVideoFormat,
        context: RealtimeContext,
        faceRestoration: Boolean,
        paddingContain: Boolean,
    ) = Unit
    override suspend fun stopGeneration(taskId: String) = Unit
    override suspend fun sendTracks(taskId: String, points: List<RealtimePoint>) = Unit
}

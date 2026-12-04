//
//  RtcManagerTest.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc

import ai.xmax.sdk.foundation.rtc.room.RtcRoom
import ai.xmax.sdk.foundation.rtc.room.RtcRoomState
import ai.xmax.sdk.foundation.rtc.room.RoomJoinConfiguration
import ai.xmax.sdk.support.agoraRoomJoinConfiguration
import ai.xmax.sdk.RtcProvider
import org.junit.Assert.assertNull

import ai.xmax.sdk.UplinkVideoStatistics
import ai.xmax.sdk.DownlinkVideoStatistics

import ai.xmax.sdk.AudioFrame
import ai.xmax.sdk.VideoFormat
import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.VideoFramePlane
import ai.xmax.sdk.VideoPixelFormat
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.RealtimeStartup
import ai.xmax.sdk.support.initializeAgoraForTest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import org.junit.Before
import org.junit.After
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
public class RtcManagerTest {
    @Test
    public fun `room sends preserve cancellable completion and failure reporting policy`() = runTest {
        val room = FakeRtcRoom()
        val manager = RtcManager(FakeRtcEngineManager(FakeRtcPlatform(room)))
        manager.initializeAgoraForTest()
        val joining = async { manager.joinRoom(validConfiguration()) }
        runCurrent()
        room.emit(roomId = "room-1", joined = true)
        joining.await()

        val completion = kotlinx.coroutines.CompletableDeferred<Unit>()
        room.sendCompletion = completion
        val sending = manager.sendRoomMessage("command", reportFailure = false)
        org.junit.Assert.assertSame(completion, sending)
        assertFalse(sending.isCompleted)
        assertEquals(listOf(false), room.failureReporting)
        sending.cancel()
        assertTrue(completion.isCancelled)
        manager.destroy()
    }

    @Test
    fun `remote PCM registration rejects replaced listeners and rooms and propagates native failure`() = runTest {
        val room = FakeRtcRoom()
        room.remoteStreamIds["bot"] = "bot-native"
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(FakeRtcEngineManager(engine), callbackScope = backgroundScope)
        manager.initializeAgoraForTest()
        join(manager, room)
        val stream = RemoteStream("room", "bot")
        val received = mutableListOf<String>()
        val packet = RtcRemoteAudioFrame(ByteArray(960), 48_000, 1, 480, 1_000)
        manager.setRemoteAudioFrameListener(stream) { received += "old" }
        assertEquals("bot-native", engine.remoteAudioFrames.last().first)
        val old = engine.remoteAudioFrames.last().second!!
        manager.setRemoteAudioFrameListener(stream) { received += "current" }
        old.onFrame(packet)
        engine.remoteAudioFrames.last().second!!.onFrame(packet)
        assertEquals(listOf("current"), received)
        val beforeLeave = engine.remoteAudioFrames.last().second!!
        manager.leaveRoom()
        assertNull(engine.remoteAudioFrames.last().second)
        join(manager, room)
        manager.setRemoteAudioFrameListener(stream) { received += "new-room" }
        beforeLeave.onFrame(packet)
        engine.remoteAudioFrames.last().second!!.onFrame(packet)
        assertEquals(listOf("current", "new-room"), received)
        manager.setRemoteAudioFrameListener(stream, null)
        engine.remoteAudioFrameResult = -2
        assertTrue(runCatching { manager.setRemoteAudioFrameListener(stream) {} }.isFailure)
        engine.remoteAudioFrameResult = 0
        manager.destroy()
    }

    @Before fun setupMain() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @After fun resetMain() { Dispatchers.resetMain() }
    @Test
    public fun `initialize and destroy are idempotent`() = runTest {
        val room = FakeRtcRoom()
        val engineManager = FakeRtcEngineManager(FakeRtcPlatform(room))
        val manager = RtcManager(engineManager)

        manager.initializeAgoraForTest()
        manager.initializeAgoraForTest()
        manager.destroy()
        manager.destroy()

        assertEquals(1, engineManager.acquireCount)
        assertEquals(1, engineManager.releasedLeases.size)
        assertEquals(0, room.leaveCount)
        assertEquals(0, room.destroyCount)
    }

    @Test
    public fun `initialize preserves RTC engine failure`() = runTest {
        val expected = XmaxError(XmaxErrorCode.RTC_ERROR, "engine unavailable")
        val engineManager = FakeRtcEngineManager(
            engine = FakeRtcPlatform(FakeRtcRoom()),
            acquireError = expected,
        )
        val manager = RtcManager(engineManager)

        val error = expectXmaxError { manager.initializeAgoraForTest() }

        assertTrue(error === expected)
    }

    @Test
    public fun `configure video encoding validates and forwards configuration`() = runTest {
        val engine = FakeRtcPlatform(FakeRtcRoom())
        val manager = RtcManager(FakeRtcEngineManager(engine))
        manager.initializeAgoraForTest()
        val configuration = VideoEncodingConfiguration(
            width = 1_024,
            height = 768,
            frameRate = 30,
        )

        manager.configureVideoEncoding(configuration)

        assertEquals(listOf(configuration), engine.encodingConfigurations)
    }

    @Test
    public fun `configure video encoding requires engine and valid dimensions`() = runTest {
        val engine = FakeRtcPlatform(FakeRtcRoom())
        val manager = RtcManager(FakeRtcEngineManager(engine))
        val configuration = VideoEncodingConfiguration(1_024, 768, 30)

        val inactiveError = expectXmaxError {
            manager.configureVideoEncoding(configuration)
        }
        assertEquals(XmaxErrorCode.RTC_ERROR, inactiveError.code)

        manager.initializeAgoraForTest()
        val invalidError = expectXmaxError {
            manager.configureVideoEncoding(configuration.copy(width = 1_023))
        }
        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, invalidError.code)
        assertTrue(engine.encodingConfigurations.isEmpty())
    }

    @Test
    public fun `configure video encoding maps vendor failure`() = runTest {
        val engine = FakeRtcPlatform(
            room = FakeRtcRoom(),
            encodingResult = -4,
        )
        val manager = RtcManager(FakeRtcEngineManager(engine))
        manager.initializeAgoraForTest()

        val error = expectXmaxError {
            manager.configureVideoEncoding(VideoEncodingConfiguration(1_024, 768, 30))
        }

        assertEquals(XmaxErrorCode.RTC_ERROR, error.code)
        assertEquals("RTC setVideoEncoderConfig failed: -4", error.message)
    }

    @Test
    public fun `external video source is forwarded and vendor failures are mapped`() = runTest {
        val engine = FakeRtcPlatform(FakeRtcRoom())
        val manager = RtcManager(FakeRtcEngineManager(engine))
        manager.initializeAgoraForTest()

        manager.useExternalVideoSource()

        assertEquals(1, engine.externalVideoSourceCount)

        val failingManager = RtcManager(
            FakeRtcEngineManager(
                FakeRtcPlatform(
                    room = FakeRtcRoom(),
                    externalVideoSourceResult = -5,
                ),
            ),
        )
        failingManager.initializeAgoraForTest()
        val error = expectXmaxError { failingManager.useExternalVideoSource() }
        assertEquals(XmaxErrorCode.RTC_ERROR, error.code)
        assertEquals("RTC setVideoSourceType failed: -5", error.message)
    }

    @Test
    public fun `external audio source lifecycle is forwarded`() = runTest {
        val engine = FakeRtcPlatform(FakeRtcRoom())
        val manager = RtcManager(FakeRtcEngineManager(engine))
        manager.initializeAgoraForTest()

        manager.startExternalAudioSource()
        manager.stopExternalAudioSource()

        assertEquals(1, engine.externalAudioStartCount)
        assertEquals(1, engine.externalAudioStopCount)
    }

    @Test
    public fun `quality listener is retained across initialization and cleared on destroy`() = runTest {
        val engine = FakeRtcPlatform(FakeRtcRoom())
        val manager = RtcManager(FakeRtcEngineManager(engine))
        val listener = QualityListenerStub()

        manager.setQualityListener(listener)
        manager.initializeAgoraForTest()
        assertTrue(engine.qualityListener === listener)

        manager.destroy()
        assertEquals(null, engine.qualityListener)
    }

    @Test
    public fun `join requires initialized engine`() = runTest {
        val manager = RtcManager(
            FakeRtcEngineManager(FakeRtcPlatform(FakeRtcRoom())),
        )

        val error = expectXmaxError {
            manager.joinRoom(validConfiguration())
        }

        assertEquals(XmaxErrorCode.RTC_ERROR, error.code)
        assertEquals("RTC Engine is not initialized", error.message)
    }

    @Test
    public fun `join normalizes configuration and waits for matching success`() = runTest {
        val room = FakeRtcRoom()
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(FakeRtcEngineManager(engine))
        manager.initializeAgoraForTest()

        val joining = async {
            manager.joinRoom(
                agoraRoomJoinConfiguration(
                    roomId = " room-1 ",
                    userId = " user-1 ",
                    token = " token-1 ",
                ),
            )
        }
        runCurrent()

        assertFalse(joining.isCompleted)
        assertEquals(listOf("room-1"), engine.createdRoomIds)
        assertEquals(validConfiguration(), room.joinedConfiguration)

        room.emit(roomId = "another-room", joined = true)
        runCurrent()
        assertFalse(joining.isCompleted)

        room.emit(roomId = "room-1", joined = true)
        joining.await()

        assertEquals(0, room.leaveCount)
        assertEquals(0, room.destroyCount)
    }

    @Test
    public fun `join rejects a second active operation`() = runTest {
        val room = FakeRtcRoom()
        val manager = RtcManager(
            FakeRtcEngineManager(FakeRtcPlatform(room)),
        )
        manager.initializeAgoraForTest()
        val firstJoin = async { runCatching { manager.joinRoom(validConfiguration()) } }
        runCurrent()

        val error = expectXmaxError {
            manager.joinRoom(validConfiguration(roomId = "room-2"))
        }

        assertEquals(XmaxErrorCode.RTC_ERROR, error.code)
        assertEquals("RTC room is already active", error.message)
        manager.leaveRoom()
        assertTrue(firstJoin.await().exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }

    @Test
    public fun `negative join result rolls room back`() = runTest {
        val room = FakeRtcRoom(joinResult = -3)
        val manager = RtcManager(
            FakeRtcEngineManager(FakeRtcPlatform(room)),
        )
        manager.initializeAgoraForTest()

        val error = expectXmaxError {
            manager.joinRoom(validConfiguration())
        }

        assertEquals(XmaxErrorCode.RTC_ERROR, error.code)
        assertEquals("RTC joinRoom failed: -3", error.message)
        assertEquals(0, room.leaveCount)
        assertEquals(1, room.destroyCount)
    }

    @Test
    public fun `thrown join failure is mapped and rolls room back`() = runTest {
        val room = FakeRtcRoom(
            joinError = IllegalStateException("native failure"),
        )
        val manager = RtcManager(
            FakeRtcEngineManager(FakeRtcPlatform(room)),
        )
        manager.initializeAgoraForTest()

        val error = expectXmaxError {
            manager.joinRoom(validConfiguration())
        }

        assertEquals(XmaxErrorCode.RTC_ERROR, error.code)
        assertEquals("RTC joinRoom failed: native failure", error.message)
        assertEquals(0, room.leaveCount)
        assertEquals(1, room.destroyCount)
    }

    @Test
    public fun `room failure callback includes vendor reason and rolls back`() = runTest {
        val room = FakeRtcRoom()
        val manager = RtcManager(
            FakeRtcEngineManager(FakeRtcPlatform(room)),
        )
        manager.initializeAgoraForTest()
        val joining = async { runCatching { manager.joinRoom(validConfiguration()) } }
        runCurrent()

        room.emit(roomId = "room-1", joined = false, reason = "INVALID_TOKEN")

        val error = expectXmaxError { joining.await().getOrThrow() }
        assertEquals(XmaxErrorCode.RTC_ERROR, error.code)
        assertEquals("RTC join room failed: INVALID_TOKEN", error.message)
        assertEquals(0, room.leaveCount)
        assertEquals(1, room.destroyCount)
    }

    @Test
    public fun `join timeout rolls room back`() = runTest {
        val room = FakeRtcRoom()
        val manager = RtcManager(
            engineManager = FakeRtcEngineManager(FakeRtcPlatform(room)),
            joinTimeoutMillis = 1_000L,
        )
        manager.initializeAgoraForTest()
        val joining = async { runCatching { manager.joinRoom(validConfiguration()) } }
        runCurrent()

        advanceTimeBy(1_001L)
        runCurrent()

        val error = expectXmaxError { joining.await().getOrThrow() }
        assertEquals(XmaxErrorCode.TIMEOUT, error.code)
        assertEquals("RTC join room timed out", error.message)
        assertEquals(0, room.leaveCount)
        assertEquals(1, room.destroyCount)
    }

    @Test
    public fun `join uses the shared deadline during generation startup`() = runTest {
        val room = FakeRtcRoom()
        val manager = RtcManager(
            engineManager = FakeRtcEngineManager(FakeRtcPlatform(room)),
            joinTimeoutMillis = 1_000L,
        )
        manager.initializeAgoraForTest()
        val joining = async(RealtimeStartup()) { manager.joinRoom(validConfiguration()) }

        advanceTimeBy(1_001L)
        runCurrent()
        assertFalse(joining.isCompleted)
        assertEquals(0, room.destroyCount)
        room.emit(roomId = "room-1", joined = true)
        joining.await()
        manager.leaveRoom()
    }

    @Test
    public fun `leave cancels pending join and ignores late callback`() = runTest {
        val room = FakeRtcRoom()
        val manager = RtcManager(
            FakeRtcEngineManager(FakeRtcPlatform(room)),
        )
        manager.initializeAgoraForTest()
        val joining = async { runCatching { manager.joinRoom(validConfiguration()) } }
        runCurrent()

        manager.leaveRoom()
        room.emit(roomId = "room-1", joined = true)

        assertTrue(joining.await().exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(0, room.leaveCount)
        assertEquals(1, room.destroyCount)
    }

    @Test
    public fun `destroy leaves active room before releasing engine`() = runTest {
        val room = FakeRtcRoom()
        val engineManager = FakeRtcEngineManager(FakeRtcPlatform(room))
        val manager = RtcManager(engineManager)
        manager.initializeAgoraForTest()
        val joining = async { manager.joinRoom(validConfiguration()) }
        runCurrent()
        room.emit(roomId = "room-1", joined = true)
        joining.await()

        manager.destroy()

        assertEquals(1, room.leaveCount)
        assertEquals(1, room.destroyCount)
        assertEquals(1, engineManager.releasedLeases.size)
    }

    @Test
    public fun `send room message requires active room and forwards message`() = runTest {
        val room = FakeRtcRoom()
        val manager = RtcManager(
            FakeRtcEngineManager(FakeRtcPlatform(room)),
        )
        manager.initializeAgoraForTest()

        val inactiveError = expectXmaxError {
            manager.sendRoomMessage("hello")
        }
        assertEquals(XmaxErrorCode.RTC_ERROR, inactiveError.code)
        assertEquals("RTC room is not joined", inactiveError.message)

        val joining = async { manager.joinRoom(validConfiguration()) }
        runCurrent()
        room.emit(roomId = "room-1", joined = true)
        joining.await()

        manager.sendRoomMessage("hello")
        manager.sendRoomMessage("position", replacingPendingMessage = "tracks:task")
        manager.discardPendingMessages("tracks:task")
        manager.discardPendingMessages()

        assertEquals(listOf("hello", "position"), room.sentMessages)
        assertEquals(listOf(null, "tracks:task"), room.replacementKeys)
        assertEquals(listOf("tracks:task", null), room.discardedKeys)
    }

    @Test
    public fun `send room message validates payload and vendor result`() = runTest {
        val room = FakeRtcRoom(sendMessageResult = -8L)
        val manager = RtcManager(
            FakeRtcEngineManager(FakeRtcPlatform(room)),
        )
        manager.initializeAgoraForTest()

        val emptyError = expectXmaxError {
            manager.sendRoomMessage("")
        }
        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, emptyError.code)

        val joining = async { manager.joinRoom(validConfiguration()) }
        runCurrent()
        room.emit(roomId = "room-1", joined = true)
        joining.await()

        val sendError = expectXmaxError {
            manager.sendRoomMessage("hello")
        }
        assertEquals(XmaxErrorCode.RTC_ERROR, sendError.code)
        assertEquals("RTC sendRoomMessage failed: -8", sendError.message)
    }

    @Test
    public fun `external frames require engine and are forwarded`() = runTest {
        val engine = FakeRtcPlatform(FakeRtcRoom())
        val manager = RtcManager(FakeRtcEngineManager(engine))
        val videoFrame = sampleVideoFrame()
        val audioFrame = AudioFrame(ByteArray(960), timestampUs = 10_000)

        assertEquals(
            XmaxErrorCode.RTC_ERROR,
            expectXmaxError {
                manager.pushExternalVideoFrame(videoFrame, seiData = null)
            }.code,
        )

        manager.initializeAgoraForTest()
        manager.pushExternalVideoFrame(videoFrame, "task-id".encodeToByteArray())
        manager.pushExternalAudioFrame(audioFrame)

        assertEquals(
            listOf(videoFrame to "task-id".encodeToByteArray().toList()),
            engine.pushedVideoFrames,
        )
        assertEquals(listOf(audioFrame), engine.pushedAudioFrames)
    }

    @Test
    public fun `local media publication requires room and forwards state`() = runTest {
        val room = FakeRtcRoom()
        val manager = RtcManager(FakeRtcEngineManager(FakeRtcPlatform(room)))
        manager.initializeAgoraForTest()

        assertEquals(
            XmaxErrorCode.RTC_ERROR,
            expectXmaxError { manager.publishLocalVideo() }.code,
        )
        manager.unpublishLocalVideo()
        manager.unpublishLocalAudio()
        assertTrue(room.publishedVideoStates.isEmpty())
        assertTrue(room.publishedAudioStates.isEmpty())

        val joining = async { manager.joinRoom(validConfiguration()) }
        runCurrent()
        room.emit(roomId = "room-1", joined = true)
        joining.await()

        manager.publishLocalVideo()
        manager.publishLocalAudio()
        manager.unpublishLocalAudio()
        manager.unpublishLocalVideo()

        assertEquals(listOf(true, false), room.publishedVideoStates)
        assertEquals(listOf(true, false), room.publishedAudioStates)
    }

    @Test
    public fun `local publication maps vendor failure`() = runTest {
        val room = FakeRtcRoom(publishVideoResult = -5)
        val manager = RtcManager(FakeRtcEngineManager(FakeRtcPlatform(room)))
        manager.initializeAgoraForTest()
        val joining = async { manager.joinRoom(validConfiguration()) }
        runCurrent()
        room.emit(roomId = "room-1", joined = true)
        joining.await()

        val error = expectXmaxError { manager.publishLocalVideo() }

        assertEquals(XmaxErrorCode.RTC_ERROR, error.code)
        assertEquals("RTC publishStreamVideo failed: -5", error.message)
    }

    @Test
    public fun `remote subscriptions normalize user and forward state`() = runTest {
        val room = FakeRtcRoom()
        val manager = RtcManager(FakeRtcEngineManager(FakeRtcPlatform(room)))
        manager.initializeAgoraForTest()
        val joining = async { manager.joinRoom(validConfiguration()) }
        runCurrent()
        room.emit(roomId = "room-1", joined = true)
        joining.await()

        manager.subscribeRemoteVideo(" bot-user ", subscribe = true)
        manager.subscribeRemoteVideo("bot-user", subscribe = false)
        manager.subscribeRemoteAudio(" bot-user ", subscribe = true)
        manager.subscribeRemoteAudio("bot-user", subscribe = false)

        assertEquals(
            listOf("bot-user" to true, "bot-user" to false),
            room.remoteVideoSubscriptions,
        )
        assertEquals(
            listOf("bot-user" to true, "bot-user" to false),
            room.remoteAudioSubscriptions,
        )
        assertEquals(
            XmaxErrorCode.INVALID_CONFIGURATION,
            expectXmaxError {
                manager.subscribeRemoteVideo("  ", subscribe = true)
            }.code,
        )
    }

    @Test
    public fun `remote audio volume validates and resolves stream ID`() = runTest {
        val room = FakeRtcRoom().apply {
            remoteStreamIds["bot-user"] = "bot-stream"
        }
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(FakeRtcEngineManager(engine))
        manager.initializeAgoraForTest()

        assertEquals(
            XmaxErrorCode.RTC_ERROR,
            expectXmaxError { manager.setRemoteAudioVolume(volume = 25, userId = " bot-user ") }.code,
        )
        assertTrue(engine.remoteAudioVolumes.isEmpty())

        val joining = async { manager.joinRoom(validConfiguration()) }
        runCurrent()
        room.emit(roomId = "room-1", joined = true)
        joining.await()
        manager.setRemoteAudioVolume(volume = 35, userId = "bot-user")

        assertEquals(
            listOf("bot-stream" to 35),
            engine.remoteAudioVolumes,
        )
        assertEquals(
            XmaxErrorCode.INVALID_CONFIGURATION,
            expectXmaxError {
                manager.setRemoteAudioVolume(volume = 101, userId = "bot-user")
            }.code,
        )
    }

    /**
     * Cleans the previous publication with its original native ID when the same user republishes.
     */
    @Test
    fun `remote media cleanup retains the old publication until the new subscription`() = runTest {
        val room = FakeRtcRoom()
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(
            FakeRtcEngineManager(engine),
            callbackScope = this,
        )
        manager.initializeAgoraForTest()
        join(
            manager,
            room,
        )
        val stream = RemoteStream(
            "room",
            "bot",
        )
        val frames = mutableListOf<Int>()
        room.remoteStreamIds["bot"] = "first"
        manager.subscribeRemoteVideo(
            "bot",
            true,
        )
        manager.setRemoteVideoFrameListener(stream) { width, _ -> frames += width }
        val oldReceiver = checkNotNull(engine.remoteFrameSinks.last())

        room.remoteStreamIds["bot"] = "second"
        manager.unbindRemoteVideo(stream)
        manager.setRemoteVideoFrameListener(
            stream,
            null,
        )
        manager.subscribeRemoteVideo(
            "bot",
            false,
        )
        manager.subscribeRemoteVideo(
            "bot",
            true,
        )
        manager.setRemoteVideoFrameListener(stream) { width, _ -> frames += width }
        oldReceiver.onFirstFrame(
            320,
            240,
        )
        engine.remoteFrameSinks.last()?.onFirstFrame(
            640,
            480,
        )
        runCurrent()

        assertEquals(
            listOf("first"),
            engine.unboundStreams,
        )
        assertEquals(
            listOf(
                "first" to true,
                "first" to false,
                "second" to true,
            ),
            room.remoteVideoSubscriptions,
        )
        assertEquals(
            listOf(
                "first" to true,
                "first" to false,
                "second" to true,
            ),
            engine.remoteFrameListeners.map { (id, receiver) -> id to (receiver != null) },
        )
        assertEquals(
            listOf(640),
            frames,
        )
        manager.destroy()
    }

    @Test
    public fun `RTC events reach listener only for active room`() = runTest {
        val room = FakeRtcRoom()
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(
            engineManager = FakeRtcEngineManager(engine),
            callbackScope = this,
        )
        val listener = EventListenerStub()
        manager.setEventListener(listener)
        manager.initializeAgoraForTest()
        val joining = async { manager.joinRoom(validConfiguration()) }
        runCurrent()
        room.emit(roomId = "room-1", joined = true)
        joining.await()

        engine.eventListener?.onRemoteVideoPublished(RemoteStream("room-1", "bot-user"), true)
        engine.eventListener?.onSeiMessageReceived(
            RemoteStream(roomId = "another-room", userId = "bot-user"),
            "ignored",
        )
        engine.eventListener?.onSeiMessageReceived(
            RemoteStream(roomId = "room-1", userId = "bot-user"),
            "task-id",
        )
        runCurrent()

        assertEquals(listOf("bot-user" to true), listener.remoteVideoEvents)
        assertEquals(listOf("room-1:bot-user" to "task-id"), listener.seiEvents)
        engine.eventListener?.onUserMessageReceived(RemoteStream("old-room", "bot-user"), "ignored")
        val receipts = mutableListOf<String>()
        manager.setRoomMessageListener { _, message -> receipts += message }
        engine.eventListener?.onUserMessageReceived(RemoteStream("room-1", "bot-user"), "video_stopped")
        runCurrent()
        assertEquals(listOf("room-1:bot-user" to "video_stopped"), listener.userMessages)
        assertEquals(listOf("video_stopped"), receipts)
        engine.eventListener?.onUserMessageReceived(RemoteStream("room-1", "bot-user"), "queued-before-leave")
        manager.leaveRoom()
        engine.eventListener?.onUserMessageReceived(RemoteStream("room-1", "bot-user"), "late")
        runCurrent()
        assertEquals(1, listener.userMessages.size)
        assertEquals(listOf("video_stopped"), receipts)
        engine.eventListener?.onRemoteVideoPublished(RemoteStream("room-1", "bot-user"), false)
        engine.eventListener?.onSeiMessageReceived(
            RemoteStream(roomId = "room-1", userId = "bot-user"),
            "late",
        )
        runCurrent()

        assertEquals(1, listener.remoteVideoEvents.size)
        assertEquals(1, listener.seiEvents.size)
    }

    /**
     * Delivers a subscription rejection only while its originating room is still active.
     */
    @Test
    public fun `subscription failures from a stale room are dropped`() = runTest {
        val room = FakeRtcRoom()
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(
            FakeRtcEngineManager(engine),
            callbackScope = this,
        )
        val listener = EventListenerStub()
        manager.setEventListener(listener)
        manager.initializeAgoraForTest()
        val joining = async { manager.joinRoom(validConfiguration()) }
        runCurrent()
        room.emit(
            "room-1",
            true,
        )
        joining.await()

        val stream = RemoteStream(
            "room-1",
            "bot-user",
        )
        val failure = XmaxError(
            XmaxErrorCode.RTC_ERROR,
            "Subscription denied",
        )
        val events = checkNotNull(engine.eventListener)
        events.onRemoteVideoSubscriptionFailed(
            stream.copy(roomId = "other-room"),
            failure,
        )
        events.onRemoteVideoSubscriptionFailed(
            stream,
            failure,
        )
        runCurrent()
        assertEquals(
            listOf(stream to failure),
            listener.subscriptionFailures,
        )

        events.onRemoteVideoSubscriptionFailed(
            stream,
            failure,
        )
        manager.leaveRoom()
        runCurrent()
        assertEquals(
            1,
            listener.subscriptionFailures.size,
        )
        manager.destroy()
    }

    @Test
    public fun `remote publication survives queued join success`() = runTest {
        val room = FakeRtcRoom()
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(FakeRtcEngineManager(engine), callbackScope = this)
        val listener = EventListenerStub()
        manager.setEventListener(listener)
        manager.initializeAgoraForTest()
        val joining = async { manager.joinRoom(validConfiguration()) }
        runCurrent()

        room.emit("room-1", true)
        engine.eventListener?.onRemoteVideoPublished(RemoteStream("room-1", "bot-user"), true)
        joining.await()
        runCurrent()

        assertEquals(listOf("bot-user" to true), listener.remoteVideoEvents)
        manager.destroy()
    }

    @Test
    public fun `remote publication waits for pending room to join`() = runTest {
        val room = FakeRtcRoom()
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(FakeRtcEngineManager(engine), callbackScope = this)
        val listener = EventListenerStub()
        manager.setEventListener(listener)
        manager.initializeAgoraForTest()
        val joining = async { manager.joinRoom(validConfiguration()) }
        runCurrent()

        engine.eventListener?.onRemoteVideoPublished(RemoteStream("room-1", "bot-user"), true)
        runCurrent()
        assertTrue(listener.remoteVideoEvents.isEmpty())

        room.emit("room-1", true)
        joining.await()
        runCurrent()
        assertEquals(listOf("bot-user" to true), listener.remoteVideoEvents)
        manager.destroy()
    }

    @Test
    public fun `cancelled join cannot deliver publication into replacement room`() = runTest {
        val room = FakeRtcRoom()
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(FakeRtcEngineManager(engine), callbackScope = this)
        val listener = EventListenerStub()
        manager.setEventListener(listener)
        manager.initializeAgoraForTest()
        val first = async { runCatching { manager.joinRoom(validConfiguration()) } }
        runCurrent()
        engine.eventListener?.onRemoteVideoPublished(RemoteStream("room-1", "old-bot"), true)
        runCurrent()
        manager.leaveRoom()
        assertTrue(first.await().isFailure)

        val replacement = async { manager.joinRoom(validConfiguration()) }
        runCurrent()
        room.emit("room-1", true)
        replacement.await()
        engine.eventListener?.onRemoteVideoPublished(RemoteStream("wrong-room", "wrong-bot"), true)
        engine.eventListener?.onRemoteVideoPublished(RemoteStream("room-1", "new-bot"), true)
        runCurrent()

        assertEquals(listOf("new-bot" to true), listener.remoteVideoEvents)
        manager.destroy()
    }

    @Test
    public fun `pending publication retains latest state before active events`() = runTest {
        val room = FakeRtcRoom()
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(FakeRtcEngineManager(engine), callbackScope = this)
        val listener = EventListenerStub()
        manager.setEventListener(listener)
        manager.initializeAgoraForTest()
        val joining = async { manager.joinRoom(validConfiguration()) }
        runCurrent()
        val stream = RemoteStream("room-1", "bot-user")

        engine.eventListener?.onRemoteVideoPublished(stream, true)
        engine.eventListener?.onRemoteVideoPublished(stream, false)
        room.emit("room-1", true)
        joining.await()
        engine.eventListener?.onRemoteVideoPublished(stream, true)
        runCurrent()

        assertEquals(listOf("bot-user" to false, "bot-user" to true), listener.remoteVideoEvents)
        manager.destroy()
    }

    @Test
    public fun `failed join discards pending publication`() = runTest {
        val room = FakeRtcRoom()
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(FakeRtcEngineManager(engine), callbackScope = this)
        val listener = EventListenerStub()
        manager.setEventListener(listener)
        manager.initializeAgoraForTest()
        val joining = async { runCatching { manager.joinRoom(validConfiguration()) } }
        runCurrent()
        engine.eventListener?.onRemoteVideoPublished(RemoteStream("room-1", "bot-user"), true)

        room.emit("room-1", false, "INVALID_TOKEN")
        assertTrue(joining.await().isFailure)
        runCurrent()
        assertTrue(listener.remoteVideoEvents.isEmpty())
        manager.destroy()
    }

    @Test
    public fun `cleared event listener ignores queued callback`() = runTest {
        val room = FakeRtcRoom()
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(
            engineManager = FakeRtcEngineManager(engine),
            callbackScope = this,
        )
        val listener = EventListenerStub()
        manager.setEventListener(listener)
        manager.initializeAgoraForTest()
        val joining = async { manager.joinRoom(validConfiguration()) }
        runCurrent()
        room.emit(roomId = "room-1", joined = true)
        joining.await()

        engine.eventListener?.onRemoteVideoPublished(RemoteStream("room-1", "bot-user"), true)
        manager.setEventListener(null)
        runCurrent()

        assertTrue(listener.remoteVideoEvents.isEmpty())
    }

    @Test
    public fun `join rejects blank connection values`() = runTest {
        val manager = RtcManager(
            FakeRtcEngineManager(FakeRtcPlatform(FakeRtcRoom())),
        )
        manager.initializeAgoraForTest()

        val error = expectXmaxError {
            manager.joinRoom(validConfiguration(token = "  "))
        }

        assertEquals(XmaxErrorCode.RTC_ERROR, error.code)
        assertEquals("RTC room token cannot be empty", error.message)
    }

    private fun validConfiguration(
        roomId: String = "room-1",
        userId: String = "user-1",
        token: String = "token-1",
    ): RoomJoinConfiguration = agoraRoomJoinConfiguration(roomId, userId, token)

    private fun sampleVideoFrame(): VideoFrame = VideoFrame(
        format = VideoFormat(1, 1, VideoPixelFormat.RGBA),
        timestampUs = 0,
        planes = listOf(VideoFramePlane(ByteArray(4), stride = 4)),
    )

    @Test fun `live room termination is reported while reconnect warning is ignored`() = runTest {
        val room = FakeRtcRoom()
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(FakeRtcEngineManager(engine), callbackScope = this)
        val errors = mutableListOf<XmaxError>()
        val listener = object : RtcEventListener {
            override fun onRemoteVideoPublished(stream: RemoteStream, published: Boolean) = Unit
            override fun onSeiMessageReceived(stream: RemoteStream, message: String) = Unit
            override fun onRoomTerminated(roomId: String, error: XmaxError) { errors += error }
        }
        manager.setEventListener(listener)
        manager.initializeAgoraForTest()
        val join = async { manager.joinRoom(validConfiguration()) }
        runCurrent(); room.emit("room-1", true); join.await()
        room.emit(RtcRoomState.Reconnecting)
        runCurrent()
        assertTrue(errors.isEmpty())
        room.emit(RtcRoomState.Failed("Room access revoked"))
        runCurrent()
        assertEquals(1, errors.size)
        assertEquals("RTC room terminated: Room access revoked", errors.single().message)
        manager.leaveRoom()
        room.emit("room-1", false, "AGORA_CONNECTION_FAILED"); runCurrent()
        assertEquals(1, errors.size)
        manager.destroy()
    }

    private suspend fun expectXmaxError(block: suspend () -> Unit): XmaxError = try {
        block()
        throw AssertionError("Expected XmaxError")
    } catch (error: XmaxError) {
        error
    }

    @Test
    public fun `queued frames cannot cross receiver registrations or room lifetimes`() = runTest {
        val room = FakeRtcRoom()
        room.remoteStreamIds["bot"] = "bot-video-stream"
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(FakeRtcEngineManager(engine), callbackScope = backgroundScope)
        manager.initializeAgoraForTest()
        join(manager, room)
        val stream = RemoteStream("room", "bot")
        val received = mutableListOf<String>()
        manager.setRemoteVideoFrameListener(stream) { _, _ -> received += "old" }
        assertEquals("bot-video-stream", engine.remoteFrameListeners.last().first)
        val oldFrame = engine.remoteFrameListeners.last().second!!
        oldFrame(704, 1280) // Queued on the dispatcher before the listener is replaced.
        manager.setRemoteVideoFrameListener(stream) { _, _ -> received += "current" }
        val currentFrame = engine.remoteFrameListeners.last().second!!
        oldFrame(704, 1280)
        runCurrent()
        assertTrue(received.isEmpty())
        currentFrame(0, 1280)
        repeat(5) { currentFrame(704, 1280) }
        runCurrent()
        assertEquals(listOf("current"), received)

        manager.setRemoteVideoFrameListener(stream) { _, _ -> received += "before-leave" }
        val beforeLeave = engine.remoteFrameListeners.last().second!!
        beforeLeave(704, 1280)
        manager.leaveRoom()
        runCurrent()
        assertEquals(listOf("current"), received)
        assertEquals(null, engine.remoteFrameListeners.last().second)
        join(manager, room)
        manager.setRemoteVideoFrameListener(stream) { _, _ -> received += "new-room" }
        beforeLeave(704, 1280)
        runCurrent()
        assertEquals(listOf("current"), received)
        engine.remoteFrameListeners.last().second!!(704, 1280)
        runCurrent()
        assertEquals(listOf("current", "new-room"), received)
        manager.destroy()
        assertEquals(null, engine.remoteFrameListeners.last().second)
    }

    @Test
    public fun `continuous borrowed frames and queued failures stay within their registration`() = runTest {
        val room = FakeRtcRoom()
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(FakeRtcEngineManager(engine), callbackScope = backgroundScope)
        manager.initializeAgoraForTest()
        join(manager, room)
        val stream = RemoteStream("room", "bot")
        var frames = 0
        var errors = 0
        val receiver = object : RtcRemoteVideoSink {
            override fun onFirstFrame(width: Int, height: Int) = Unit
            override fun onFrame(frame: RtcRemoteVideoFrame) { frames++ }
            override fun onError(error: XmaxError) { errors++ }
        }
        val frame = object : RtcRemoteVideoFrame {
            override val width = 2
            override val height = 2
            override fun copy(): ai.xmax.sdk.RealtimeVideoFrame = error("Metadata access does not copy")
        }
        manager.setRemoteVideoFrameListener(stream, receiver)
        val old = engine.remoteFrameSinks.last()!!
        repeat(3) { old.onFrame(frame) }
        old.onError(XmaxError(XmaxErrorCode.RTC_ERROR, "old failure"))
        manager.setRemoteVideoFrameListener(stream, receiver)
        old.onFrame(frame)
        runCurrent()
        assertEquals(3, frames)
        assertEquals(0, errors)
        val current = engine.remoteFrameSinks.last()!!
        current.onFrame(frame)
        assertEquals(4, frames)
        manager.leaveRoom()
        current.onFrame(frame)
        current.onError(XmaxError(XmaxErrorCode.RTC_ERROR, "late failure"))
        runCurrent()
        assertEquals(4, frames)
        assertEquals(0, errors)
        manager.destroy()
    }

    @Test
    public fun `failed sink registration invalidates callbacks and cleanup can retry`() = runTest {
        val room = FakeRtcRoom()
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(FakeRtcEngineManager(engine), callbackScope = backgroundScope)
        manager.initializeAgoraForTest()
        join(manager, room)
        val stream = RemoteStream("room", "bot")
        var received = false
        engine.remoteFrameListenerResult = -1
        val failure = expectXmaxError {
            manager.setRemoteVideoFrameListener(stream) { _, _ -> received = true }
        }
        assertEquals(XmaxErrorCode.RTC_ERROR, failure.code)
        engine.remoteFrameListeners.first().second!!(704, 1280)
        runCurrent()
        assertFalse(received)
        engine.remoteFrameListenerResult = 0
        manager.setRemoteVideoFrameListener(stream, null)
        manager.setRemoteVideoFrameListener(stream) { _, _ -> received = true }
        engine.remoteFrameListeners.last().second!!(704, 1280)
        runCurrent()
        assertTrue(received)
        manager.destroy()
    }

    private suspend fun TestScope.join(manager: RtcManager, room: FakeRtcRoom) {
        val joining = async { manager.joinRoom(validConfiguration(roomId = "room", userId = "local")) }
        runCurrent()
        room.emit("room", joined = true)
        joining.await()
    }

    @Test
    public fun `sink setup cancellation remains unchanged and failed sink cleanup still destroys room`() = runTest {
        val room = FakeRtcRoom()
        val engine = FakeRtcPlatform(room)
        val manager = RtcManager(FakeRtcEngineManager(engine), callbackScope = backgroundScope)
        manager.initializeAgoraForTest()
        join(manager, room)
        val stream = RemoteStream("room", "bot")
        val cancelled = CancellationException("cancelled sink setup")
        engine.remoteFrameListenerError = cancelled
        val failure = runCatching { manager.setRemoteVideoFrameListener(stream) { _, _ -> } }.exceptionOrNull()
        assertTrue(failure === cancelled)
        assertEquals(null, engine.remoteFrameListeners.last().second)

        engine.remoteFrameListenerError = null
        manager.setRemoteVideoFrameListener(stream) { _, _ -> }
        engine.remoteFrameListenerResult = -1
        expectXmaxError { manager.leaveRoom() }
        assertEquals(1, room.leaveCount)
        assertEquals(1, room.destroyCount)
        engine.remoteFrameListenerResult = 0
        manager.destroy()
    }
}

private class FakeRtcEngineManager(
    engine: RtcPlatform,
    private val acquireError: Throwable? = null,
) : RtcEngineManager(
    makeEngine = { _, _ -> engine },
    destroyEngine = {},
) {
    private val lease = RtcEngineLease(id = UUID.randomUUID(), engine = engine)

    var acquireCount: Int = 0
        private set
    val releasedLeases = mutableListOf<RtcEngineLease>()

    override suspend fun acquire(provider: RtcProvider, appId: String): RtcEngineLease {
        acquireCount += 1
        acquireError?.let { throw it }
        return lease
    }

    override fun release(lease: RtcEngineLease) {
        releasedLeases += lease
    }
}

private class FakeRtcPlatform(
    private val room: FakeRtcRoom,
    private val encodingResult: Int = 0,
    private val externalVideoSourceResult: Int = 0,
    private val remoteAudioVolumeResult: Int = 0,
) : RtcPlatform {
    init {
        room.platform = this
    }

    val createdRoomIds = mutableListOf<String>()
    val encodingConfigurations = mutableListOf<VideoEncodingConfiguration>()
    val pushedVideoFrames = mutableListOf<Pair<VideoFrame, List<Byte>?>>()
    val pushedAudioFrames = mutableListOf<AudioFrame>()
    var externalVideoSourceCount = 0
    var externalAudioStartCount = 0
    var externalAudioStopCount = 0
    val remoteAudioVolumes = mutableListOf<Pair<String, Int>>()
    val unboundStreams = mutableListOf<String>()
    val remoteFrameListeners = mutableListOf<Pair<String, ((Int, Int) -> Unit)?>>()
    val remoteFrameSinks = mutableListOf<RtcRemoteVideoSink?>()
    var remoteFrameListenerResult = 0
    var remoteFrameListenerError: Throwable? = null
    var eventListener: RtcEventListener? = null
        private set
    var qualityListener: RtcQualityListener? = null
        private set

    override fun configureVideoEncoding(configuration: VideoEncodingConfiguration): Int {
        encodingConfigurations += configuration
        return encodingResult
    }

    override fun pushExternalVideoFrame(frame: VideoFrame, seiData: ByteArray?) {
        pushedVideoFrames += frame to seiData?.toList()
    }

    override fun pushExternalAudioFrame(frame: AudioFrame) {
        pushedAudioFrames += frame
    }

    override fun useExternalVideoSource(): Int {
        externalVideoSourceCount += 1
        return externalVideoSourceResult
    }

    override fun startExternalAudioSource(): Int {
        externalAudioStartCount += 1
        return 0
    }

    override fun stopExternalAudioSource(): Int {
        externalAudioStopCount += 1
        return 0
    }

    fun bindRemoteVideo(
        userId: String,
        view: android.view.View,
        contentMode: ai.xmax.sdk.VideoContentMode,
    ): Int = 0

    fun unbindRemoteVideo(userId: String): Int {
        unboundStreams += userId
        return 0
    }


    val remoteAudioFrames = mutableListOf<Pair<String, RtcRemoteAudioFrameListener?>>()
    var remoteAudioFrameResult = 0

    fun setRemoteAudioFrameListener(
        streamId: String,
        listener: ai.xmax.sdk.foundation.rtc.RtcRemoteAudioFrameListener?,
    ): Int {
        remoteAudioFrames += streamId to listener
        return remoteAudioFrameResult
    }

    fun setRemoteVideoFrameListener(
        streamId: String,
        listener: ai.xmax.sdk.foundation.rtc.RtcRemoteVideoSink?,
    ): Int {
        remoteFrameSinks += listener
        remoteFrameListeners += streamId to listener?.let { it::onFirstFrame }
        if (listener != null) remoteFrameListenerError?.let { throw it }
        return remoteFrameListenerResult
    }

    fun setRemoteAudioVolume(streamId: String, volume: Int): Int {
        remoteAudioVolumes += streamId to volume
        return remoteAudioVolumeResult
    }

    override fun setEventListener(listener: RtcEventListener?) {
        eventListener = listener
    }

    override fun setQualityListener(listener: RtcQualityListener?) {
        qualityListener = listener
    }

    override fun createRoom(roomId: String): RtcRoom {
        createdRoomIds += roomId
        return room
    }
}

private class QualityListenerStub : RtcQualityListener {
    override fun onUplinkVideoStatistics(statistics: UplinkVideoStatistics?) = Unit
    override fun onDownlinkVideoStatistics(statistics: DownlinkVideoStatistics?) = Unit
    override fun onNetworkQuality(
        uplink: RtcQualityLevel,
        downlink: RtcQualityLevel,
    ) = Unit

    override fun onPerformanceAlarm(
        limited: Boolean,
        suggestedWidth: Int,
        suggestedHeight: Int,
        suggestedFrameRate: Int,
    ) = Unit
}

private class EventListenerStub : RtcEventListener {
    val remoteVideoEvents = mutableListOf<Pair<String, Boolean>>()
    val subscriptionFailures = mutableListOf<Pair<RemoteStream, XmaxError>>()
    val userMessages = mutableListOf<Pair<String, String>>()
    override fun onUserMessageReceived(stream: RemoteStream, message: String) { userMessages += stream.key to message }
    val seiEvents = mutableListOf<Pair<String, String>>()

    override fun onRemoteVideoPublished(
        stream: RemoteStream,
        published: Boolean,
    ) {
        remoteVideoEvents += stream.userId to published
    }

    override fun onRemoteVideoSubscriptionFailed(
        stream: RemoteStream,
        error: XmaxError,
    ) {
        subscriptionFailures += stream to error
    }

    override fun onSeiMessageReceived(
        stream: RemoteStream,
        message: String,
    ) {
        seiEvents += stream.key to message
    }
}

private class FakeRtcRoom(
    private val listenerResult: Int = 0,
    private val joinResult: Int = 0,
    private val joinError: Throwable? = null,
    private val sendMessageResult: Long = 1L,
    private val publishVideoResult: Int = 0,
    private val publishAudioResult: Int = 0,
    private val subscribeVideoResult: Int = 0,
    private val subscribeAudioResult: Int = 0,
) : RtcRoom {
    private var listener: ((RtcRoomState) -> Unit)? = null
    lateinit var platform: FakeRtcPlatform

    var joinedConfiguration: RoomJoinConfiguration? = null
        private set
    var leaveCount: Int = 0
        private set
    var destroyCount: Int = 0
        private set
    val sentMessages = mutableListOf<String>()
    val replacementKeys = mutableListOf<String?>()
    val discardedKeys = mutableListOf<String?>()
    val failureReporting = mutableListOf<Boolean>()
    var sendCompletion: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    val publishedVideoStates = mutableListOf<Boolean>()
    val publishedAudioStates = mutableListOf<Boolean>()
    val remoteVideoSubscriptions = mutableListOf<Pair<String, Boolean>>()
    val remoteAudioSubscriptions = mutableListOf<Pair<String, Boolean>>()
    val remoteStreamIds = mutableMapOf<String, String>()

    override fun setEventListener(
        listener: (RtcRoomState) -> Unit,
    ): Int {
        this.listener = listener
        return listenerResult
    }

    override fun join(configuration: RoomJoinConfiguration): Int {
        joinedConfiguration = configuration
        joinError?.let { throw it }
        return joinResult
    }

    override fun leave(): Int {
        leaveCount += 1
        return 0
    }

    override fun publishLocalVideo(publish: Boolean): Int {
        publishedVideoStates += publish
        return publishVideoResult
    }

    override fun publishLocalAudio(publish: Boolean): Int {
        publishedAudioStates += publish
        return publishAudioResult
    }

    override fun remoteStream(
        userId: String,
    ): RtcRemoteStream {
        val streamId = remoteStreamIds[userId] ?: userId
        return object : RtcRemoteStream {
            override fun subscribeVideo(subscribe: Boolean): Int {
                remoteVideoSubscriptions += streamId to subscribe
                return subscribeVideoResult
            }

            override fun subscribeAudio(subscribe: Boolean): Int {
                remoteAudioSubscriptions += streamId to subscribe
                return subscribeAudioResult
            }

            override fun bindRemoteVideo(
                view: android.view.View,
                contentMode: ai.xmax.sdk.VideoContentMode,
            ): Int = platform.bindRemoteVideo(streamId, view, contentMode)

            override fun unbindRemoteVideo(): Int = platform.unbindRemoteVideo(streamId)

            override fun setRemoteVideoFrameListener(listener: RtcRemoteVideoSink?): Int =
                platform.setRemoteVideoFrameListener(streamId, listener)

            override fun setRemoteAudioFrameListener(listener: RtcRemoteAudioFrameListener?): Int =
                platform.setRemoteAudioFrameListener(streamId, listener)

            override fun setRemoteAudioVolume(volume: Int): Int =
                platform.setRemoteAudioVolume(streamId, volume)
        }
    }

    override fun discardPendingMessages(key: String?) {
        discardedKeys.add(key)
    }

    override fun sendRoomMessage(message: String, replacingPendingMessage: String?, reportFailure: Boolean): kotlinx.coroutines.Deferred<Unit> {
        sentMessages += message
        replacementKeys.add(replacingPendingMessage)
        failureReporting += reportFailure
        if (sendMessageResult < 0) throw XmaxError(XmaxErrorCode.RTC_ERROR, "RTC sendRoomMessage failed: $sendMessageResult")
        return sendCompletion ?: kotlinx.coroutines.CompletableDeferred(Unit)
    }

    override fun destroy() {
        destroyCount += 1
    }

    fun emit(
        roomId: String,
        joined: Boolean,
        reason: String? = null,
    ) {
        if (joinedConfiguration?.roomId != roomId) return
        emit(
            when {
                joined -> RtcRoomState.Joined
                reason == "RECONNECT" -> RtcRoomState.Reconnecting
                else -> RtcRoomState.Failed(reason)
            },
        )
    }

    fun emit(state: RtcRoomState) {
        listener?.invoke(state)
    }
}

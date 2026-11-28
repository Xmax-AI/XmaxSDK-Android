//
//  RoomControllerTest.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.stream.room

import ai.xmax.sdk.support.agoraRoomJoinConfiguration
import ai.xmax.sdk.RealtimeConfiguration
import ai.xmax.sdk.RealtimeContext
import ai.xmax.sdk.RealtimeModel
import ai.xmax.sdk.RealtimePoint
import ai.xmax.sdk.RealtimeVideoFormat
import ai.xmax.sdk.RtcProvider
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.XmaxLogger
import ai.xmax.sdk.XmaxLoggerOption
import ai.xmax.sdk.foundation.rtc.room.RoomJoinConfiguration
import ai.xmax.sdk.foundation.rtc.room.RtcJoinCredentials
import ai.xmax.sdk.foundation.rtc.RemoteStream
import kotlinx.coroutines.test.advanceTimeBy
import ai.xmax.sdk.service.realtime.RealtimeSessionConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
public class RoomControllerTest {
    @Test
    public fun `join forwards connection and leave releases room once`() = runTest {
        val rtcManager = RtcManagingStub()
        val heartbeat = RoomHeartbeat(
            rtcManager,
            sleeper = { awaitCancellation() },
            scope = this,
        )
        val controller = RoomController(rtcManager, heartbeat)

        controller.join(connection()) {}
        controller.leave()
        controller.leave()

        assertEquals(
            listOf(
                RtcManagingCall.JoinRoom(
                    agoraRoomJoinConfiguration("room-id", "user-id", "room-token"),
                ),
                RtcManagingCall.LeaveRoom,
            ),
            rtcManager.calls.filterNot { it is RtcManagingCall.SendRoomMessage },
        )
    }

    @Test
    public fun `join rejects another room until leave`() = runTest {
        val rtcManager = RtcManagingStub()
        val controller = RoomController(
            rtcManager,
            RoomHeartbeat(rtcManager, sleeper = { awaitCancellation() }, scope = this),
        )
        controller.join(connection()) {}

        val error = expectXmaxError {
            controller.join(connection()) {}
        }

        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, error.code)
        assertEquals(
            "Leave the current RTC room before joining another one",
            error.message,
        )
        controller.leave()
    }

    @Test
    public fun `join failure rolls back room resources`() = runTest {
        val expected = XmaxError(XmaxErrorCode.RTC_ERROR, "join failed")
        val rtcManager = RtcManagingStub(joinRoomError = expected)
        val controller = RoomController(
            rtcManager,
            RoomHeartbeat(rtcManager, sleeper = { awaitCancellation() }, scope = this),
        )

        val error = expectXmaxError {
            controller.join(connection()) {}
        }

        assertTrue(error === expected)
        assertEquals(RtcManagingCall.LeaveRoom, rtcManager.calls.last())
    }

    @Test
    public fun `inactive join after async boundary preserves cancellation and leaves room`() = runTest {
        val rtcManager = RtcManagingStub()
        val controller = RoomController(
            rtcManager,
            RoomHeartbeat(rtcManager, sleeper = { awaitCancellation() }, scope = this),
        )
        var invocationCount = 0
        val expected = CancellationException("connection replaced")

        val error = runCatching {
            controller.join(connection()) {
                invocationCount += 1
                if (invocationCount == 2) throw expected
            }
        }.exceptionOrNull()

        assertSame(expected, error)
        assertEquals(2, invocationCount)
        assertEquals(RtcManagingCall.LeaveRoom, rtcManager.calls.last())
    }

    @Test
    public fun `generation signals use joined user and room protocol`() = runTest {
        val rtcManager = RtcManagingStub()
        val controller = RoomController(
            rtcManager,
            RoomHeartbeat(
                rtcManager,
                sleeper = { awaitCancellation() },
                scope = this,
            ),
        )
        controller.join(connection()) {}
        val format = RealtimeVideoFormat(720, 1280, 24)

        controller.startGeneration("task-id", format, RealtimeContext("first"))
        controller.changeGenerationCondition(
            "task-id",
            format,
            RealtimeContext("second"),
        )
        controller.sendTracks("task-id", listOf(RealtimePoint(0.1, 0.2)))
        controller.stopGeneration("task-id")

        assertEquals(
            listOf("start", "change_condition", "tracks", "stop"),
            rtcManager.roomMessages.map { JSONObject(it).getString("event") },
        )
        assertEquals(listOf(null, null, "tracks:task-id", null), rtcManager.replacementKeys)
        assertEquals(listOf(null, null, null), rtcManager.discardedKeys)
        assertTrue(
            rtcManager.roomMessages.all {
                JSONObject(it).getString("user_id") == "user-id"
            },
        )
        controller.leave()
    }

    @Test
    public fun `generation signal requires joined room`() = runTest {
        val rtcManager = RtcManagingStub()
        val controller = RoomController(
            rtcManager,
            RoomHeartbeat(rtcManager, sleeper = { awaitCancellation() }, scope = this),
        )

        val error = expectXmaxError {
            controller.startGeneration(
                "task-id",
                RealtimeVideoFormat(720, 1280, 24),
                RealtimeContext("prompt"),
            )
        }

        assertEquals(XmaxErrorCode.RTC_ERROR, error.code)
        assertEquals("RTC room is not joined", error.message)
        assertTrue(rtcManager.roomMessages.isEmpty())
    }

    @Test
    public fun `empty optional signals are ignored`() = runTest {
        val rtcManager = RtcManagingStub()
        val controller = RoomController(
            rtcManager,
            RoomHeartbeat(rtcManager, sleeper = { awaitCancellation() }, scope = this),
        )
        controller.join(connection()) {}

        controller.stopGeneration("")
        controller.sendTracks("task-id", emptyList())
        runCurrent()

        assertTrue(rtcManager.roomMessages.isEmpty())
        controller.leave()
    }

    @Test
    public fun `room signal log identifies the event and closes the tree on the last JSON line`() {
        val controller = RoomController(RtcManagingStub())

        val message = controller.formatSignalLog(
            JSONObject()
                .put("event", "start")
                .put("user_id", "user-id")
                .toString(),
        )

        assertTrue(message.contains("Outbound Room Signaling"))
        assertTrue(message.contains("类型：start"))
        assertTrue(message.contains("├─ 内容：\n│  {\n"))
        assertTrue(message.contains("│    \"user_id\": \"user-id\""))
        assertTrue(message.endsWith("\n└─ }"))
    }

    @Test
    public fun `incoming signals share the room log format and Agora fragments are logged after assembly`() = runTest {
        val logs = mutableListOf<String>()
        XmaxLogger.configure(XmaxLoggerOption.business)
        XmaxLogger.setSinkForTesting { _, _, message ->
            if (message.contains("Inbound Room Signaling")) logs += message
        }
        try {
            val signal = JSONObject()
                .put("event", "video_started")
                .put("uid", "task-id")
                .put("url", "https://example.test/video?signature=private-signature")
                .put("extra", "x".repeat(1_500))
                .toString()
            val remote = RemoteStream("room-id", "bot-user")

            for (provider in RtcProvider.entries) {
                logs.clear()
                val rtc = RtcManagingStub()
                val controller = RoomController(
                    rtc,
                    RoomHeartbeat(rtc, sleeper = { awaitCancellation() }, scope = backgroundScope),
                    commandScope = backgroundScope,
                )
                controller.join(connection(provider)) {}
                try {
                    val receive = checkNotNull(rtc.roomMessageListener)
                    receive(RemoteStream("room-id", "other-user"), signal)
                    val packets = if (provider == RtcProvider.AGORA) {
                        RoomMessageCodec().encode(signal).reversed()
                    } else {
                        listOf(signal)
                    }
                    packets.dropLast(1).forEach { receive(remote, it) }
                    assertTrue(logs.isEmpty())
                    receive(remote, packets.last())

                    val message = logs.single()
                    assertTrue(message.contains("├─ 类型：video_started"))
                    assertTrue(message.contains("├─ 内容："))
                    assertTrue(message.contains("\"uid\": \"task-id\""))
                    assertTrue(message.contains("signature=***"))
                    assertTrue(message.trimEnd().endsWith("└─ }"))
                } finally {
                    controller.leave()
                }
            }
        } finally {
            XmaxLogger.setSinkForTesting(null)
            XmaxLogger.configure(XmaxLoggerOption.none)
        }
    }

    @Test
    public fun `HTTP relay includes only complete generation controls`() = runTest {
        val rtc = RtcManagingStub()
        val relays = mutableListOf<String>()
        val controller = RoomController(
            rtcManager = rtc,
            heartbeat = RoomHeartbeat(rtc, sleeper = { awaitCancellation() }, scope = backgroundScope),
            commandScope = backgroundScope,
            relayMessage = { relays += it },
        )
        controller.join(connection()) {}
        val format = RealtimeVideoFormat(720, 1280, 24)
        controller.startGeneration("task", format, RealtimeContext("long prompt".repeat(1_000))).await()
        runCurrent()
        controller.changeGenerationCondition("task", format, RealtimeContext("updated")).await()
        runCurrent()
        controller.changeTargetSize("task", format) {}.await()
        runCurrent()
        assertEquals(listOf("start", "change_condition", "change_target_size"), relays.map { JSONObject(it).getString("event") })
        assertEquals("long prompt".repeat(1_000), JSONObject(relays.first()).getJSONObject("params").getString("prompt"))
        assertTrue(relays.all { it in rtc.roomMessages })

        controller.sendTracks("task", listOf(RealtimePoint(0.1, 0.2)))
        advanceTimeBy(4_001)
        runCurrent()
        controller.stopGeneration("task")
        controller.leave()
        assertEquals(3, relays.size)
    }

    @Test
    public fun `X21 Flash and unknown models send commands once over RTC on every provider`() = runTest {
        val cases = listOf(
            RealtimeConfiguration(model = RealtimeModel.X2_1_FLASH),
            RealtimeConfiguration(model = "x2.1.1-preview-cn"),
        ).flatMap { configuration -> RtcProvider.entries.map { provider -> configuration to provider } }
        for ((configuration, provider) in cases) {
            val rtc = RtcManagingStub()
            val relays = mutableListOf<String>()
            val controller = RoomController(
                rtcManager = rtc,
                heartbeat = RoomHeartbeat(rtc, sleeper = { awaitCancellation() }, scope = backgroundScope),
                commandScope = backgroundScope,
                relayMessage = { relays += it },
                redundantSignalingEnabled = configuration.redundantSignalingEnabled,
            )
            controller.join(connection(provider)) {}
            val format = RealtimeVideoFormat(704, 1280, 30)
            controller.startGeneration("task", format, RealtimeContext("start")).await()
            controller.changeGenerationCondition("task", format, RealtimeContext("updated")).await()
            controller.changeTargetSize("task", format) {}.await()
            advanceTimeBy(6_001)
            runCurrent()

            val messages = rtc.roomMessages.map(::JSONObject)
            assertEquals(
                listOf("start", "change_condition", "change_target_size"),
                messages.map { it.getString("event") },
            )
            assertTrue(messages.all { it.getString("xid").isNotBlank() })
            assertTrue(relays.isEmpty())
            controller.leave()
        }
    }

    @Test
    public fun `X21 relays and retries commands on every provider until acknowledged`() = runTest {
        for (provider in RtcProvider.entries) {
            val rtc = RtcManagingStub()
            val relays = mutableListOf<String>()
            val controller = RoomController(
                rtcManager = rtc,
                heartbeat = RoomHeartbeat(rtc, sleeper = { awaitCancellation() }, scope = backgroundScope),
                commandScope = backgroundScope,
                relayMessage = { relays += it },
                redundantSignalingEnabled = RealtimeConfiguration(model = "x2.1").redundantSignalingEnabled,
            )
            controller.join(connection(provider)) {}
            try {
                val format = RealtimeVideoFormat(1080, 1920, 30)
                controller.startGeneration("task", format, RealtimeContext("start")).await()
                runCurrent()

                val command = rtc.roomMessages.single()
                val xid = JSONObject(command).getString("xid")
                assertTrue(xid.isNotBlank())
                assertEquals(listOf(command), relays)

                advanceTimeBy(301)
                runCurrent()
                assertEquals(listOf(command, command), rtc.roomMessages)

                checkNotNull(rtc.roomMessageListener)(
                    RemoteStream("room-id", "bot-user"),
                    """{"event":"xid_ack","xid":"$xid","count":1}""",
                )
                advanceTimeBy(6_000)
                runCurrent()
                assertEquals(listOf(command, command), rtc.roomMessages)
                assertEquals(listOf(command), relays)
            } finally {
                controller.leave()
            }
        }
    }

    private fun connection(provider: RtcProvider = RtcProvider.AGORA): RealtimeSessionConnection {
        val room = when (provider) {
            RtcProvider.AGORA -> agoraRoomJoinConfiguration("room-id", "user-id", "room-token")
            RtcProvider.VERTC -> RoomJoinConfiguration(
                "room-id", "user-id", RtcJoinCredentials.VeRtc("room-token"), "volc-app",
            )
            RtcProvider.TRTC -> RoomJoinConfiguration(
                "room-id", "user-id", RtcJoinCredentials.Trtc("user-sig", "map-key", null), "1600126360",
            )
        }
        return RealtimeSessionConnection(room, botName = "bot-user")
    }

    @Test
    public fun `receipts reject invalid senders recipients counts and stale room callbacks`() = runTest {
        val rtc = RtcManagingStub()
        val controller = RoomController(
            rtc,
            RoomHeartbeat(rtc, sleeper = { awaitCancellation() }, scope = backgroundScope),
            commandScope = backgroundScope,
        )
        controller.join(connection()) {}
        controller.startGeneration("task", RealtimeVideoFormat(720, 1280, 24), RealtimeContext("test")).await()
        runCurrent()
        val oldListener = rtc.roomMessageListener!!
        val xid = JSONObject(rtc.roomMessages.single()).getString("xid")

        for ((room, sender, recipient, count) in listOf(
            listOf("room-id", "intruder", "user-id", "1"),
            listOf("room-id", "user-id", "user-id", "1"),
            listOf("other-room", "bot-user", "user-id", "1"),
            listOf("room-id", "bot-user", "other-user", "1"),
            listOf("room-id", "bot-user", "user-id", "0"),
            listOf("room-id", "bot-user", "user-id", "1.5"),
            listOf("room-id", "bot-user", "user-id", "\"1\""),
            listOf("room-id", "bot-user", "user-id", "9007199254740992"),
        )) {
            oldListener(
                RemoteStream(room, sender),
                """{"event":"xid_ack","xid":"$xid","user_id":"$recipient","count":$count}""",
            )
        }
        advanceTimeBy(301)
        runCurrent()
        assertEquals(2, rtc.roomMessages.size)

        val receipt = JSONObject()
            .put("event", "xid_ack")
            .put("xid", xid)
            .put("count", 1)
            .put("unused", "x".repeat(2_000))
            .toString()
        val fragments = RoomMessageCodec().encode(receipt)
        assertTrue(fragments.size > 1)
        fragments.reversed().forEach {
            oldListener(RemoteStream("room-id", "bot-user"), it)
        }
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(2, rtc.roomMessages.size)

        controller.leave()
        assertEquals(null, rtc.roomMessageListener)
        controller.join(connection()) {}
        controller.startGeneration("new-task", RealtimeVideoFormat(720, 1280, 24), RealtimeContext("test")).await()
        runCurrent()
        val newXid = JSONObject(rtc.roomMessages.last()).getString("xid")
        oldListener(
            RemoteStream("room-id", "bot-user"),
            """{"event":"xid_ack","xid":"$newXid","count":1}""",
        )
        rtc.roomMessageListener!!(
            RemoteStream("room-id", "bot-user"),
            """{"event":"xid_ack","xid":"$xid","count":1}""",
        )
        advanceTimeBy(301)
        runCurrent()
        assertEquals(4, rtc.roomMessages.size)

        controller.leave()
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(4, rtc.roomMessages.size)
    }

    private suspend fun expectXmaxError(block: suspend () -> Unit): XmaxError = try {
        block()
        throw AssertionError("Expected XmaxError")
    } catch (error: XmaxError) {
        error
    }
}

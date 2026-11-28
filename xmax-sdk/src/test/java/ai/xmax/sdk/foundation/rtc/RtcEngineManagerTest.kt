//
//  RtcEngineManagerTest.kt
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
import ai.xmax.sdk.AudioFrame
import ai.xmax.sdk.RtcProvider
import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.support.initializeAgoraForTest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
public class RtcEngineManagerTest {
    @Test
    public fun `engine leases are exclusive and queued in order`() = runTest {
        val requests = mutableListOf<Pair<RtcProvider, String>>()
        var destroyCount = 0
        val manager = RtcEngineManager(
            makeEngine = { provider, appId ->
                requests += provider to appId
                EngineStub
            },
            destroyEngine = { destroyCount += 1 },
        )
        val first = manager.acquireAgoraForTest()
        val secondRequest = async {
            manager.acquire(
                RtcProvider.TRTC,
                "123456789",
            )
        }
        runCurrent()

        assertFalse(secondRequest.isCompleted)
        assertEquals(
            listOf(RtcProvider.AGORA to RtcEngineManager.DEFAULT_APP_ID),
            requests,
        )

        manager.release(first)
        val second = secondRequest.await()

        assertNotEquals(first.id, second.id)
        assertEquals(
            listOf(
                RtcProvider.AGORA to RtcEngineManager.DEFAULT_APP_ID,
                RtcProvider.TRTC to "123456789",
            ),
            requests,
        )
        assertEquals(1, destroyCount)

        manager.release(second)
        assertEquals(2, destroyCount)
    }

    @Test
    public fun `cancelled queued request does not create engine`() = runTest {
        var createCount = 0
        var destroyCount = 0
        val manager = RtcEngineManager(
            makeEngine = { _, _ ->
                createCount += 1
                EngineStub
            },
            destroyEngine = { destroyCount += 1 },
        )
        val first = manager.acquireAgoraForTest()
        val queued = async { manager.acquireAgoraForTest() }
        runCurrent()

        queued.cancel()
        runCurrent()
        manager.release(first)

        assertTrue(queued.isCancelled)
        assertEquals(1, createCount)
        assertEquals(1, destroyCount)
    }

    @Test
    public fun `failed creation unlocks manager for retry`() = runTest {
        var attempt = 0
        var destroyCount = 0
        val manager = RtcEngineManager(
            makeEngine = { _, _ ->
                attempt += 1
                if (attempt == 1) null else EngineStub
            },
            destroyEngine = { destroyCount += 1 },
        )

        val error = expectXmaxError { manager.acquireAgoraForTest() }
        val lease = manager.acquireAgoraForTest()

        assertEquals(XmaxErrorCode.RTC_ERROR, error.code)
        assertEquals("Failed to create RTC Engine", error.message)
        assertEquals(2, attempt)
        assertEquals(0, destroyCount)

        manager.release(lease)
        assertEquals(1, destroyCount)
    }

    @Test
    public fun `thrown creation failure is mapped and unlocks manager`() = runTest {
        var attempt = 0
        val manager = RtcEngineManager(
            makeEngine = { _, _ ->
                attempt += 1
                if (attempt == 1) error("native failure") else EngineStub
            },
            destroyEngine = {},
        )

        val error = expectXmaxError { manager.acquireAgoraForTest() }
        val lease = manager.acquireAgoraForTest()

        assertEquals(XmaxErrorCode.RTC_ERROR, error.code)
        assertEquals("Failed to create RTC Engine: native failure", error.message)
        assertEquals("native failure", error.cause?.message)
        manager.release(lease)
    }

    @Test
    public fun `stale release does not destroy active engine`() = runTest {
        var destroyCount = 0
        val manager = RtcEngineManager(
            makeEngine = { _, _ -> EngineStub },
            destroyEngine = { destroyCount += 1 },
        )
        val lease = manager.acquireAgoraForTest()
        val staleLease = RtcEngineLease(engine = EngineStub)

        manager.release(staleLease)

        assertEquals(0, destroyCount)
        manager.release(lease)
        assertEquals(1, destroyCount)
    }

    @Test fun `native destruction failure rejects future leases without leaking mutex`() = runTest {
        var creations = 0
        val manager = RtcEngineManager({ _, _ -> creations++; EngineStub }, { error("native destroy failed") })
        val lease = manager.acquireAgoraForTest()
        val failure = expectXmaxError { manager.release(lease) }
        val retry = expectXmaxError { manager.acquireAgoraForTest() }
        assertEquals(XmaxErrorCode.RTC_ERROR, failure.code)
        assertEquals(XmaxErrorCode.RTC_ERROR, retry.code)
        assertEquals(1, creations)
    }

    @Test fun `destroy waits for an in flight native call to return`() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val destroyed = AtomicInteger()
        val engine = object : RtcPlatform by EngineStub {
            override fun useExternalVideoSource(): Int {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                assertEquals(0, destroyed.get())
                return 0
            }
        }
        val manager = RtcManager(RtcEngineManager({ _, _ -> engine }, { destroyed.incrementAndGet(); Unit }))
        manager.initializeAgoraForTest()
        val push = async(Dispatchers.Default) { manager.useExternalVideoSource() }
        try { assertTrue(entered.await(5, TimeUnit.SECONDS)) }
        catch (error: Throwable) { release.countDown(); throw error }
        val closing = CompletableDeferred<Unit>()
        val close = async(Dispatchers.Default) { closing.complete(Unit); manager.destroy() }
        try {
            closing.await()
            assertFalse(close.isCompleted)
            assertEquals(0, destroyed.get())
        } finally { release.countDown() }
        withTimeout(5_000) { push.await(); close.await() }
        assertEquals(1, destroyed.get())
    }

    /**
     * Acquires a lease for the Agora test room.
     */
    private suspend fun RtcEngineManager.acquireAgoraForTest(): RtcEngineLease = acquire(
        RtcProvider.AGORA,
        RtcEngineManager.DEFAULT_APP_ID,
    )

    private suspend fun expectXmaxError(block: suspend () -> Unit): XmaxError = try {
        block()
        throw AssertionError("Expected XmaxError")
    } catch (error: XmaxError) {
        error
    }
}

private object EngineStub : RtcPlatform {
    override fun configureVideoEncoding(configuration: VideoEncodingConfiguration): Int = 0

    override fun pushExternalVideoFrame(frame: VideoFrame, seiData: ByteArray?) = Unit

    override fun pushExternalAudioFrame(frame: AudioFrame) = Unit

    override fun useExternalVideoSource(): Int = 0

    override fun startExternalAudioSource(): Int = 0

    override fun stopExternalAudioSource(): Int = 0

    override fun setEventListener(listener: RtcEventListener?) = Unit

    override fun setQualityListener(listener: RtcQualityListener?) = Unit

    override fun createRoom(roomId: String): RtcRoom? = null
}

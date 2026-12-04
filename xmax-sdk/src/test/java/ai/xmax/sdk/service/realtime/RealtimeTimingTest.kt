//
//  RealtimeTimingTest.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

import ai.xmax.sdk.RealtimeTiming.Stage.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class RealtimeTimingTest {
    @Before
    fun setUp() {
        XmaxLogger.configure(XmaxLoggerOption.none)
    }

    @After
    fun tearDown() {
        XmaxLogger.configure(XmaxLoggerOption.none)
    }

    @Test
    fun `cold startup reports separate stages through the first frame`() = runTest {
        val clock = Clock()
        val logs = mutableListOf<String>()
        RealtimeTiming(clock::now, logs::add).measure { attempt ->
            attempt.recordStage(CREATE_SESSION)
            clock.advance(120)
            attempt.recordStage(INITIALIZE_RTC)
            clock.advance(60)
            attempt.recordStage(PREPARE_LOCAL_STREAM)
            clock.advance(60)
            attempt.recordStage(JOIN_ROOM)
            clock.advance(210)
            attempt.recordStage(PREPARE_LOCAL_STREAM)
            clock.advance(10)
            attempt.recordStage(PUBLISH_LOCAL_STREAM)
            clock.advance(10)
            attempt.recordStage(SUBMIT_START)
            clock.advance(40)
            attempt.recordStage(WAIT_REMOTE_STREAM)
            clock.advance(250)
            attempt.recordStage(WAIT_FIRST_FRAME)
            clock.advance(620)
            attempt.stop()
            clock.advance(100)
        }
        assertEquals(
            """实时生成启动耗时
├─ 总耗时：1380.0 ms
├─ 创建会话：120.0 ms
├─ 初始化 RTC：60.0 ms
├─ 准备本地流：70.0 ms
├─ RTC 入房：210.0 ms
├─ 发布本地流：10.0 ms
├─ 提交开始信令：40.0 ms
├─ 等待远端流：250.0 ms
└─ 等待首帧：620.0 ms""",
            logs.single(),
        )
    }

    @Test
    fun `timeout freezes the pending stage and elapsed time for both log and error`() = runTest {
        val clock = Clock()
        val logs = mutableListOf<String>()
        val timing = RealtimeTiming(clock::now, logs::add)
        val failure = runCatching {
            timing.measure { attempt ->
                attempt.recordStage(PREVIOUS_CLEANUP)
                clock.advance(50)
                attempt.recordStage(PREPARE_LOCAL_STREAM)
                clock.advance(10)
                attempt.recordStage(SUBMIT_START)
                clock.advance(40)
                attempt.recordStage(WAIT_REMOTE_STREAM)
                clock.advance(300)
                attempt.recordStage(WAIT_FIRST_FRAME)
                clock.advance(29_600)
                val error = attempt.timeout()
                clock.advance(2_000)
                attempt.recordStage(UPDATE_CONDITIONS)
                throw error
            }
        }.exceptionOrNull() as XmaxError
        assertEquals(XmaxErrorCode.TIMEOUT, failure.code)
        assertEquals("Realtime generation startup timed out while waiting for the first frame.", failure.message)
        assertEquals(
            """实时生成启动未完成耗时
├─ 已耗时：30000.0 ms
├─ 停留阶段：等待首帧
├─ 等待上一轮清理：50.0 ms
├─ 准备本地流：10.0 ms
├─ 提交开始信令：40.0 ms
├─ 等待远端流：300.0 ms
├─ 等待首帧：29600.0 ms
└─ 失败原因：Realtime generation startup timed out while waiting for the first frame.""",
            logs.single(),
        )
    }

    @Test
    fun `global environment uses English details and lists only visited stages`() = runTest {
        XmaxLogger.configure(XmaxLoggerOption.none, XmaxLogger.Language.ENGLISH)
        val clock = Clock()
        val logs = mutableListOf<String>()
        RealtimeTiming(clock::now, logs::add).measure { attempt ->
            attempt.recordStage(SUBMIT_START)
            clock.advance(4)
            attempt.recordStage(WAIT_REMOTE_STREAM)
            clock.advance(10)
            attempt.recordStage(WAIT_FIRST_FRAME)
            clock.advance(5)
        }

        assertEquals(
            """Realtime Generation Startup Timing
├─ Total: 19.0 ms
├─ Start Signal Submission: 4.0 ms
├─ Remote Stream Wait: 10.0 ms
└─ First Frame Wait: 5.0 ms""",
            logs.single(),
        )
    }

    @Test
    fun `cancellation suppresses output from the abandoned attempt`() = runTest {
        val clock = Clock()
        val logs = mutableListOf<String>()
        val timing = RealtimeTiming(clock::now, logs::add)
        val cancelled = CancellationException("cancelled")
        lateinit var old: RealtimeTiming.Attempt
        val result = runCatching {
            timing.measure { attempt ->
                old = attempt
                attempt.recordStage(WAIT_REMOTE_STREAM)
                throw cancelled
            }
        }.exceptionOrNull()
        assertTrue(result is CancellationException)
        assertEquals(cancelled.message, result?.message)
        old.recordStage(WAIT_FIRST_FRAME)
        old.stop()
        old.report()
        assertTrue(logs.isEmpty())
    }

    private class Clock {
        private var nanos = 0L

        fun now(): Long = nanos

        fun advance(
            ms: Long,
        ) {
            nanos += ms * 1_000_000
        }
    }
}

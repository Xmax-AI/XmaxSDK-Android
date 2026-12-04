//
//  XmaxRealtimeLifecycleManagerTest.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

import ai.xmax.sdk.XmaxRealtimeLifecycleManager.OperationKind
import ai.xmax.sdk.XmaxRealtimeLifecycleManager.TerminationScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class XmaxRealtimeLifecycleManagerTest {
    @Test
    fun `confirming the first frame ends the deadline before final state is committed`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val lifecycle = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) {}
        val firstFrame = CompletableDeferred<Unit>()
        val finishStartup = CompletableDeferred<Unit>()
        val logs = mutableListOf<String>()
        val timing = RealtimeTiming({ testScheduler.currentTime * 1_000_000 }, logs::add)
        val start = async {
            lifecycle.runWithStartupTimeout(timing) {
                lifecycle.run(OperationKind.GENERATION) {
                    val attempt = checkNotNull(currentCoroutineContext()[RealtimeTiming.Attempt])
                    attempt.recordStage(RealtimeTiming.Stage.WAIT_FIRST_FRAME)
                    firstFrame.await()
                    attempt.stop()
                    checkNotNull(currentCoroutineContext()[RealtimeStartup]).deadlineDisarmed.complete(Unit)
                    finishStartup.await()
                    it.complete(RealtimeState(RealtimeConnectionState.GENERATING, taskId = "task"))
                }
            }
        }

        advanceTimeBy(29_999)
        firstFrame.complete(Unit)
        runCurrent()
        advanceTimeBy(1_001)
        runCurrent()
        assertFalse(start.isCompleted)

        finishStartup.complete(Unit)
        start.await()
        assertEquals(RealtimeConnectionState.GENERATING, lifecycle.currentState.connectionState)
        assertTrue(logs.single().contains("总耗时：29999.0 ms"))
    }

    @Test
    fun `state effects run only after operation completion is committed`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val changes = mutableListOf<RealtimeState>()
        val lifecycle = XmaxRealtimeLifecycleManager(
            callbacks = RealtimeCallbacks(dispatcher),
            dispatcher = dispatcher,
            onStateChanged = changes::add,
            cleanup = {},
        )
        val generating = RealtimeState(
            connectionState = RealtimeConnectionState.GENERATING,
            sessionId = "session",
            taskId = "task",
        )
        val failure = IllegalStateException("not committed")
        runCatching {
            lifecycle.run(OperationKind.GENERATION, failureScope = null) { token ->
                token.complete(generating)
                assertTrue(changes.isEmpty())
                throw failure
            }
        }
        assertTrue(changes.isEmpty())

        lifecycle.run(OperationKind.GENERATION) { token ->
            token.complete(generating)
            assertTrue(changes.isEmpty())
        }
        assertEquals(listOf(generating), changes)
    }

    @Test
    fun `completion listeners can immediately enter the next operation`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val callbacks = RealtimeCallbacks(UnconfinedTestDispatcher(testScheduler))
        val lifecycle = XmaxRealtimeLifecycleManager(callbacks, dispatcher) {}
        val next = CompletableDeferred<Result<Unit>>()
        callbacks.setStateListener({ state ->
            if (state.connectionState == RealtimeConnectionState.GENERATING) {
                backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    next.complete(runCatching {
                        lifecycle.run(OperationKind.MEDIA, failureScope = null) {
                            it.complete(RealtimeState(RealtimeConnectionState.READY))
                        }
                    })
                }
            }
        }, lifecycle.currentState)
        lifecycle.run(OperationKind.GENERATION) {
            it.complete(RealtimeState(RealtimeConnectionState.GENERATING, taskId = "task"))
        }
        assertTrue(next.await().isSuccess)
        assertEquals(RealtimeConnectionState.READY, lifecycle.currentState.connectionState)
    }

    @Test
    fun `failed unrelated media operations do not roll back an existing preparation state`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val lifecycle = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) {}
        lifecycle.run(OperationKind.MEDIA, failureScope = null) {
            it.commit(RealtimeState(RealtimeConnectionState.PREPARING))
        }
        assertTrue(runCatching {
            lifecycle.run(OperationKind.MEDIA, failureScope = null) { error("Existing media is preparing") }
        }.isFailure)
        assertEquals(RealtimeConnectionState.PREPARING, lifecycle.currentState.connectionState)
    }

    @Test
    fun `foreground operations preempt adaptive configuration without generation cleanup`() = runTest {
        for (kind in listOf(OperationKind.GENERATION, OperationKind.REPLACEMENT, OperationKind.MEDIA, OperationKind.SETTING)) {
            val dispatcher = StandardTestDispatcher(testScheduler)
            var cleanups = 0
            val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) { cleanups++ }
            coordinator.run(OperationKind.GENERATION) {
                it.commit(RealtimeState(RealtimeConnectionState.GENERATING, taskId = "task"))
            }
            val released = CompletableDeferred<Unit>()
            val background = async {
                coordinator.runAdaptiveConfiguration {
                    try { awaitCancellation() }
                    finally { withContext(NonCancellable) { released.await() } }
                }
            }
            runCurrent()
            var foregroundRan = false
            val foreground = async { coordinator.run(kind) { foregroundRan = true } }
            runCurrent()
            assertFalse(foregroundRan)
            assertFalse(coordinator.runAdaptiveConfiguration { fail("Foreground owns admission") })
            released.complete(Unit)
            foreground.await()
            assertFalse(background.await())
            assertTrue(foregroundRan)
            assertEquals(0, cleanups)
            assertEquals("task", coordinator.currentState.taskId)
        }
    }

    @Test
    fun `adaptive work cannot enter while foreground is suspended`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) {}
        val finish = CompletableDeferred<Unit>()
        val foreground = async { coordinator.run(OperationKind.GENERATION) { finish.await() } }
        runCurrent()
        assertFalse(coordinator.runAdaptiveConfiguration { fail("Must not run") })
        finish.complete(Unit)
        foreground.await()
        assertTrue(coordinator.runAdaptiveConfiguration { it.ensureCurrent() })
    }

    @Test
    fun `disconnect cancels adaptive work and configuration errors do not terminate generation`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var cleanups = 0
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) { cleanups++ }
        coordinator.run(OperationKind.GENERATION) {
            it.commit(RealtimeState(RealtimeConnectionState.GENERATING, taskId = "task"))
        }
        try {
            coordinator.runAdaptiveConfiguration { throw IllegalStateException("send failed") }
            fail("Expected send failure")
        } catch (_: XmaxError) {
            assertEquals(0, cleanups)
            assertEquals("task", coordinator.currentState.taskId)
        }
        val background = async { coordinator.runAdaptiveConfiguration { awaitCancellation() } }
        runCurrent()
        coordinator.disconnect()
        assertFalse(background.await())
        assertEquals(1, cleanups)
        assertEquals(RealtimeConnectionState.IDLE, coordinator.currentState.connectionState)
    }

    @Test fun `latest generation skips pending requests and waits for complete rollback`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val rollback = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) { events += "cleanup" }
        val first = async {
            coordinator.run(OperationKind.GENERATION) {
                events += "A"
                try { awaitCancellation() }
                finally { withContext(NonCancellable) { rollback.await(); events += "rollback" } }
            }
        }
        runCurrent()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.run(OperationKind.GENERATION) { events += "B" }
        }
        val third = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.run(OperationKind.GENERATION) { events += "C" }
        }
        runCurrent()
        assertEquals(listOf("A"), events)
        rollback.complete(Unit)
        third.await()
        first.join(); second.join()
        assertTrue(first.isCancelled)
        assertTrue(second.isCancelled)
        assertEquals(listOf("A", "rollback", "cleanup", "C"), events)
    }

    @Test fun `disconnect and close cancel pending replacement without delayed restart`() = runTest {
        for (target in listOf(TerminationScope.CONNECTION, TerminationScope.ALL)) {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val rollback = CompletableDeferred<Unit>()
            var restarted = false
            val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) {}
            val first = async {
                coordinator.run(OperationKind.GENERATION) {
                    try { awaitCancellation() }
                    finally { withContext(NonCancellable) { rollback.await() } }
                }
            }
            runCurrent()
            val next = async(start = CoroutineStart.UNDISPATCHED) {
                coordinator.run(OperationKind.GENERATION) { restarted = true }
            }
            val stop = async {
                if (target == TerminationScope.ALL) coordinator.terminate(target) else coordinator.disconnect()
            }
            runCurrent()
            assertFalse(stop.isCompleted)
            rollback.complete(Unit)
            stop.await(); first.join(); next.join()
            assertTrue(first.isCancelled)
            assertTrue(next.isCancelled)
            assertFalse(restarted)
            assertEquals(RealtimeConnectionState.IDLE, coordinator.currentState.connectionState)
        }
    }

    @Test fun `new generation after disconnect waits for shutdown before starting`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cleanup = CompletableDeferred<Unit>()
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) { cleanup.await() }
        coordinator.run(OperationKind.GENERATION) { it.commit(RealtimeState(RealtimeConnectionState.GENERATING)) }
        val stop = async { coordinator.disconnect() }
        runCurrent()
        var started = false
        val next = async { coordinator.run(OperationKind.GENERATION) { started = true } }
        runCurrent()
        assertFalse(started)
        cleanup.complete(Unit)
        stop.await(); next.await()
        assertTrue(started)
    }

    @Test fun `background failure cancels pending replacement and retains first failure during close`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val rollback = CompletableDeferred<Unit>()
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) {}
        val first = async {
            coordinator.run(OperationKind.GENERATION) {
                try { awaitCancellation() }
                finally { withContext(NonCancellable) { rollback.await() } }
            }
        }
        runCurrent()
        var restarted = false
        val next = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { coordinator.run(OperationKind.GENERATION) { restarted = true } }
        }
        val failure = XmaxError(XmaxErrorCode.SESSION_ERROR, "Session expired")
        coordinator.reportFailure(failure, TerminationScope.CONNECTION)
        val close = async { coordinator.terminate(TerminationScope.ALL) }
        runCurrent()
        rollback.complete(Unit)
        close.await(); first.join()
        assertSame(failure, next.await().exceptionOrNull())
        assertFalse(restarted)
    }

    @Test fun `generation cannot interrupt media configuration or connection operations or enter during close`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        for (kind in listOf(OperationKind.MEDIA, OperationKind.CONFIGURATION, OperationKind.CONNECTION)) {
            val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) {}
            val running = async { coordinator.run(kind) { awaitCancellation() } }
            runCurrent()
            val error = runCatching { coordinator.run(OperationKind.GENERATION) {} }.exceptionOrNull() as XmaxError
            assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, error.code)
            coordinator.terminate(TerminationScope.ALL)
            running.join()
        }
        val cleanup = CompletableDeferred<Unit>()
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) { cleanup.await() }
        val close = async { coordinator.terminate(TerminationScope.ALL) }
        runCurrent()
        val error = runCatching { coordinator.run(OperationKind.GENERATION) {} }.exceptionOrNull() as XmaxError
        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, error.code)
        cleanup.complete(Unit)
        close.await()
    }

    @Test fun `cancelling latest pending generation still waits for predecessor cleanup`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val rollback = CompletableDeferred<Unit>()
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) {}
        val first = async {
            coordinator.run(OperationKind.GENERATION) {
                try { awaitCancellation() }
                finally { withContext(NonCancellable) { rollback.await() } }
            }
        }
        runCurrent()
        var started = false
        val next = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.run(OperationKind.GENERATION) { started = true }
        }
        next.cancel()
        runCurrent()
        assertFalse(next.isCompleted)
        rollback.complete(Unit)
        next.join(); first.join()
        assertFalse(started)
        coordinator.run(OperationKind.MEDIA) {}
    }

    @Test fun `superseded call cannot commit a late result or cancel its caller`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val late = CompletableDeferred<Unit>()
        var rejected = false
        var callerContinued = false
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) {}
        val first = async {
            try {
                coordinator.run(OperationKind.GENERATION, failureScope = null) { token ->
                    withContext(NonCancellable) {
                        late.await()
                        rejected = runCatching {
                            token.commit(RealtimeState(RealtimeConnectionState.GENERATING, taskId = "old"))
                        }.exceptionOrNull() is CancellationException
                    }
                }
            } catch (_: CancellationException) {
                callerContinued = true
            }
            // 替换取消的是 SDK 子作用域，不是调用方的协程。
            currentCoroutineContext().ensureActive()
        }
        runCurrent()
        val next = async { coordinator.run(OperationKind.GENERATION) { it.commit(RealtimeState(RealtimeConnectionState.GENERATING, taskId = "new")) } }
        runCurrent()
        late.complete(Unit)
        first.await(); next.await()
        assertTrue(rejected)
        assertTrue(callerContinued)
        assertEquals("new", coordinator.currentState.taskId)
    }

    @Test fun `media preparation failure without owned resources resets state without cleanup`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cleanups = mutableListOf<TerminationScope>()
        val coordinator = XmaxRealtimeLifecycleManager(
            RealtimeCallbacks(dispatcher),
            dispatcher,
            cleanup = cleanups::add,
        )
        val failure = XmaxError(XmaxErrorCode.MEDIA_ERROR, "Cannot read input")

        val thrown = runCatching {
            coordinator.run(OperationKind.MEDIA, failureScope = null) { token ->
                token.commit(RealtimeState(RealtimeConnectionState.PREPARING))
                throw failure
            }
        }.exceptionOrNull()

        assertSame(failure, thrown)
        assertEquals(RealtimeConnectionState.IDLE, coordinator.currentState.connectionState)
        assertTrue(cleanups.isEmpty())
    }

    @Test fun `connection failure scope cleans up even for configuration error code`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cleanups = mutableListOf<TerminationScope>()
        val coordinator = XmaxRealtimeLifecycleManager(
            RealtimeCallbacks(dispatcher),
            dispatcher,
            cleanup = cleanups::add,
        )
        val failure = XmaxError(XmaxErrorCode.INVALID_CONFIGURATION, "Session rejected")

        val thrown = runCatching {
            coordinator.run(OperationKind.CONNECTION, failureScope = null) { token ->
                token.setFailureScope(TerminationScope.CONNECTION)
                token.commit(RealtimeState(RealtimeConnectionState.CONNECTING))
                throw failure
            }
        }.exceptionOrNull()

        assertSame(failure, thrown)
        assertEquals(listOf(TerminationScope.CONNECTION), cleanups)
        assertEquals(RealtimeReason.Failure(failure), coordinator.currentState.reason)
    }

    @Test fun `camera readiness and reasoned disconnect follow iOS state lifecycle`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var mediaPresent = false
        val coordinator = XmaxRealtimeLifecycleManager(
            callbacks = RealtimeCallbacks(dispatcher),
            dispatcher = dispatcher,
            hasLocalMedia = { mediaPresent },
            cleanup = { target ->
                if (target == TerminationScope.ALL) mediaPresent = false
            },
        )

        coordinator.run(OperationKind.MEDIA) { token ->
            token.commit(RealtimeState(RealtimeConnectionState.PREPARING))
            mediaPresent = true
        }
        assertEquals(RealtimeConnectionState.PREPARING, coordinator.currentState.connectionState)

        coordinator.localPreviewDidBecomeReady()
        coordinator.localPreviewDidBecomeReady()
        assertEquals(RealtimeConnectionState.READY, coordinator.currentState.connectionState)

        coordinator.run(OperationKind.CONNECTION) { token ->
            token.commit(RealtimeState(RealtimeConnectionState.CONNECTED, sessionId = "session-1"))
        }
        coordinator.disconnect(RealtimeReason.OrientationChanged)
        assertEquals(RealtimeConnectionState.READY, coordinator.currentState.connectionState)
        assertEquals("session-1", coordinator.currentState.sessionId)
        assertEquals(RealtimeReason.OrientationChanged, coordinator.currentState.reason)
        assertNull(coordinator.currentState.taskId)

        coordinator.run(OperationKind.CONNECTION) { token ->
            token.commit(RealtimeState(RealtimeConnectionState.CONNECTED, sessionId = "session-2"))
        }
        assertNull(coordinator.currentState.reason)
        coordinator.terminate(TerminationScope.ALL)
        assertEquals(RealtimeConnectionState.IDLE, coordinator.currentState.connectionState)
        assertEquals(RealtimeReason.Normal, coordinator.currentState.reason)
    }

    @Test fun `caller cancellation of configuration preserves generation`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cleanups = mutableListOf<TerminationScope>()
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher, cleanup = cleanups::add)
        coordinator.run(OperationKind.GENERATION) { token ->
            token.commit(
                RealtimeState(
                    RealtimeConnectionState.GENERATING,
                    sessionId = "session",
                    taskId = "task",
                ),
            )
        }
        for (kind in listOf(OperationKind.CONFIGURATION, OperationKind.GENERATION)) {
            val started = CompletableDeferred<Unit>()
            val changing = async {
                coordinator.run(kind, TerminationScope.GENERATION) {
                    started.complete(Unit)
                    awaitCancellation()
                }
            }
            runCurrent()
            assertTrue(started.isCompleted)
            changing.cancel()
            changing.join()

            assertTrue(cleanups.isEmpty())
            assertEquals(RealtimeConnectionState.GENERATING, coordinator.currentState.connectionState)
        }
        coordinator.run(OperationKind.CONFIGURATION) {}
    }

    @Test fun `disconnect cancels and waits for configuration before connection cleanup`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val events = mutableListOf<String>()
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) {
            events += "cleanup:$it"
        }
        val changing = async {
            coordinator.run(OperationKind.CONFIGURATION, TerminationScope.GENERATION) {
                try {
                    awaitCancellation()
                } finally {
                    events += "configuration-finished"
                }
            }
        }
        runCurrent()

        coordinator.disconnect()
        changing.join()

        assertEquals(
            listOf("configuration-finished", "cleanup:CONNECTION"),
            events,
        )
    }

    @Test fun `disconnect sees pending connection before it commits connecting state`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cleanups = mutableListOf<TerminationScope>()
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher, cleanup = cleanups::add)
        val started = CompletableDeferred<Unit>()
        val connecting = async {
            coordinator.run(OperationKind.CONNECTION, TerminationScope.CONNECTION) {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        runCurrent()
        assertTrue(started.isCompleted)
        assertEquals(RealtimeConnectionState.IDLE, coordinator.currentState.connectionState)

        coordinator.disconnect()
        connecting.join()

        assertTrue(connecting.isCancelled)
        assertEquals(listOf(TerminationScope.CONNECTION), cleanups)
        assertEquals(RealtimeConnectionState.IDLE, coordinator.currentState.connectionState)
        assertEquals(RealtimeReason.Normal, coordinator.currentState.reason)
    }

    @Test fun `disconnect is idle safe and does not cancel media preparation`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cleanups = mutableListOf<TerminationScope>()
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher, cleanup = cleanups::add)
        coordinator.disconnect()
        assertEquals(RealtimeConnectionState.IDLE, coordinator.currentState.connectionState)
        assertTrue(cleanups.isEmpty())

        val release = CompletableDeferred<Unit>()
        val media = async {
            coordinator.run(OperationKind.MEDIA) { release.await() }
        }
        runCurrent()
        coordinator.disconnect()
        assertFalse(media.isCompleted)
        assertTrue(cleanups.isEmpty())
        release.complete(Unit)
        media.await()

        coordinator.terminate(TerminationScope.CONNECTION)
        coordinator.disconnect()
        assertEquals(listOf(TerminationScope.CONNECTION), cleanups)
    }

    @Test fun `final notification unregisters old operation before reentrant start`() = runTest {
        val callbacks = RealtimeCallbacks(ImmediateDispatcher)
        val cleanups = mutableListOf<TerminationScope>()
        val coordinator = XmaxRealtimeLifecycleManager(callbacks, ImmediateDispatcher, cleanup = cleanups::add)
        val started = CompletableDeferred<Unit>()
        val running = async {
            runCatching {
                coordinator.run(OperationKind.GENERATION, TerminationScope.CONNECTION) {
                    started.complete(Unit)
                    awaitCancellation()
                }
            }
        }
        started.await()
        val testScope = this
        var restart: kotlinx.coroutines.Deferred<Boolean>? = null
        callbacks.setStateListener({ state ->
            if (state.connectionState == RealtimeConnectionState.IDLE &&
                state.reason == RealtimeReason.Normal && restart == null
            ) {
                restart = testScope.async(start = CoroutineStart.UNDISPATCHED) {
                    runCatching { coordinator.run(OperationKind.CONNECTION) {} }.isSuccess
                }
            }
        }, coordinator.currentState)

        coordinator.disconnect()

        running.await()
        assertTrue(restart?.await() == true)
        assertEquals(listOf(TerminationScope.CONNECTION), cleanups)
    }

    @Test fun `close started by idle notification completes full cleanup`() = runTest {
        val callbacks = RealtimeCallbacks(ImmediateDispatcher)
        val cleanups = mutableListOf<TerminationScope>()
        val coordinator = XmaxRealtimeLifecycleManager(callbacks, ImmediateDispatcher, cleanup = cleanups::add)
        coordinator.run(OperationKind.CONNECTION) { token ->
            token.commit(RealtimeState(RealtimeConnectionState.CONNECTED))
        }
        val testScope = this
        var close: kotlinx.coroutines.Deferred<Unit>? = null
        callbacks.setStateListener({ state ->
            if (state.connectionState == RealtimeConnectionState.IDLE && close == null) {
                close = testScope.async(start = CoroutineStart.UNDISPATCHED) {
                    coordinator.terminate(TerminationScope.ALL)
                }
            }
        }, coordinator.currentState)

        coordinator.disconnect()

        close?.await()
        assertEquals(
            listOf(TerminationScope.CONNECTION, TerminationScope.ALL),
            cleanups,
        )
    }

    @Test fun `close cancels pending startup joins rollback and merges concurrent shutdown`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val events = mutableListOf<String>()
        val rollback = CompletableDeferred<Unit>()
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) { events += "cleanup:$it" }
        val start = async {
            coordinator.run(OperationKind.GENERATION) { token ->
                token.commit(RealtimeState(RealtimeConnectionState.CONNECTING))
                try { awaitCancellation() }
                finally { withContext(NonCancellable) { rollback.await(); events += "rollback" } }
            }
        }
        runCurrent()
        val stop = async { coordinator.terminate(TerminationScope.GENERATION) }
        val disconnect = async { coordinator.terminate(TerminationScope.CONNECTION) }
        val close = async {
            coordinator.terminate(TerminationScope.ALL)
        }
        runCurrent()
        assertFalse(close.isCompleted)
        assertEquals(RealtimeConnectionState.DISCONNECTING, coordinator.currentState.connectionState)
        val busy = runCatching { coordinator.run(OperationKind.CONNECTION) {} }.exceptionOrNull() as XmaxError
        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, busy.code)
        assertTrue(events.isEmpty())
        rollback.complete(Unit)
        close.await(); stop.await(); disconnect.await(); start.join()
        assertTrue(start.isCancelled)
        assertEquals(listOf("rollback", "cleanup:ALL"), events)
        assertEquals(RealtimeConnectionState.IDLE, coordinator.currentState.connectionState)
        coordinator.run(OperationKind.MEDIA) { events += "reuse" }
        assertEquals("reuse", events.last())
    }

    @Test fun `operation failure throws and notifies once after cleanup`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val callbacks = RealtimeCallbacks(dispatcher)
        val events = mutableListOf<String>()
        val errors = mutableListOf<XmaxError>()
        val released = CompletableDeferred<Unit>()
        val coordinator = XmaxRealtimeLifecycleManager(callbacks, dispatcher) {
            released.await(); events += "cleaned"
        }
        callbacks.setStateListener({ state ->
            (state.reason as? RealtimeReason.Failure)?.let {
                errors += it.error
                events += "callback"
            }
        }, coordinator.currentState)
        val failure = XmaxError(XmaxErrorCode.RTC_ERROR, "cannot join")
        val result = async {
            runCatching {
                coordinator.run(OperationKind.CONNECTION, TerminationScope.CONNECTION) {
                    throw failure
                }
            }
        }
        runCurrent()
        assertFalse(result.isCompleted)
        coordinator.reportFailure(failure, TerminationScope.CONNECTION)
        assertTrue(errors.isEmpty())
        released.complete(Unit)
        runCurrent()
        assertSame(failure, result.await().exceptionOrNull())
        coordinator.reportFailure(failure, TerminationScope.CONNECTION)
        runCurrent()
        assertEquals(listOf("cleaned", "callback"), events)
        assertEquals(listOf(failure), errors)
        assertEquals(RealtimeConnectionState.IDLE, coordinator.currentState.connectionState)
        assertEquals(RealtimeReason.Failure(failure), coordinator.currentState.reason)
    }

    @Test fun `caller cancellation reclaims a produced but unobserved media result`() = runTest {
        val workers = QueuedDispatcher()
        var cleaned = false
        var allocated = false
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(StandardTestDispatcher(testScheduler)), workers) { cleaned = true }
        val caller = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.run(OperationKind.MEDIA) { allocated = true; "stream" }
        }
        workers.drain()
        assertTrue(allocated)
        assertFalse(caller.isCompleted)
        caller.cancel()
        runCurrent()
        workers.drain()
        runCurrent()
        caller.join()
        assertTrue(cleaned)
    }

    @Test fun `cancelled close waiter cannot abandon cleanup`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val released = CompletableDeferred<Unit>()
        var cleaned = false
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) { released.await(); cleaned = true }
        val close = async {
            coordinator.terminate(TerminationScope.ALL)
        }
        runCurrent(); close.cancel(); runCurrent()
        assertFalse(close.isCompleted)
        released.complete(Unit); close.join()
        assertTrue(cleaned)
    }

    @Test fun `state listener rejects old registrations and carries failure reason`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val callbacks = RealtimeCallbacks(dispatcher)
        var oldCount = 0
        var newCount = 0
        callbacks.setStateListener({ oldCount++ }, RealtimeState(RealtimeConnectionState.IDLE))
        callbacks.state(RealtimeState(RealtimeConnectionState.READY))
        callbacks.setStateListener({ state ->
            if (state.reason is RealtimeReason.Failure) {
                newCount++
                error("consumer failed")
            }
        }, RealtimeState(RealtimeConnectionState.READY))
        callbacks.state(RealtimeState(
            RealtimeConnectionState.IDLE,
            reason = RealtimeReason.Failure(XmaxError(XmaxErrorCode.RTC_ERROR, "fatal")),
        ))
        runCurrent()
        assertEquals(0, oldCount)
        assertEquals(1, newCount)
        callbacks.state(RealtimeState(RealtimeConnectionState.READY))
        callbacks.setStateListener(null, RealtimeState(RealtimeConnectionState.READY))
        runCurrent()
        assertEquals(1, newCount)
    }

    @Test fun `background failure interrupts pending call with the original error`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val callbacks = RealtimeCallbacks(dispatcher)
        val errors = mutableListOf<XmaxError>()
        val coordinator = XmaxRealtimeLifecycleManager(callbacks, dispatcher) {}
        callbacks.setStateListener({ state ->
            (state.reason as? RealtimeReason.Failure)?.let { errors += it.error }
        }, coordinator.currentState)
        val call = async { runCatching { coordinator.run(OperationKind.GENERATION) { awaitCancellation() } } }
        runCurrent()
        val failure = XmaxError(XmaxErrorCode.SESSION_ERROR, "session expired")
        coordinator.reportFailure(failure, TerminationScope.CONNECTION)
        assertSame(failure, call.await().exceptionOrNull())
        runCurrent()
        assertEquals(listOf(failure), errors)
    }

    @Test fun `settings wait for startup and close cancels queued settings`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var applied = 0
        val coordinator = XmaxRealtimeLifecycleManager(RealtimeCallbacks(dispatcher), dispatcher) {}
        val start = async { coordinator.run(OperationKind.GENERATION) { awaitCancellation() } }
        runCurrent()
        val localVolume = async { coordinator.run(OperationKind.SETTING) { applied++ } }
        val remoteVolume = async { coordinator.run(OperationKind.SETTING) { applied++ } }
        runCurrent()
        assertEquals(0, applied)
        coordinator.terminate(TerminationScope.ALL)
        start.join(); localVolume.join(); remoteVolume.join()
        assertEquals(0, applied)
        val local = async { coordinator.run(OperationKind.SETTING) { applied++ } }
        val remote = async { coordinator.run(OperationKind.SETTING) { applied++ } }
        local.await(); remote.await()
        assertEquals(2, applied)
    }

    @Test fun `cancellation is never converted into a business error`() {
        val cancelled = CancellationException("caller cancelled")
        assertSame(cancelled, runCatching { XmaxError.from(cancelled) }.exceptionOrNull())
    }
}

private class QueuedDispatcher : CoroutineDispatcher() {
    private val queue = ArrayDeque<Runnable>()
    override fun dispatch(context: CoroutineContext, block: Runnable) { queue.add(block) }
    fun drain() { while (queue.isNotEmpty()) queue.removeFirst().run() }
}

private object ImmediateDispatcher : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()
}

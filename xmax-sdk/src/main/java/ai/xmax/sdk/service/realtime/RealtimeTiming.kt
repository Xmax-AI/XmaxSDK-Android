//
//  RealtimeTiming.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

import java.util.Locale
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/**
 * Records realtime generation stages and formats the startup or update outcome.
 *
 * @property clockNanos The monotonic clock returning nanoseconds.
 * @property log The output function receiving formatted log text.
 */
internal class RealtimeTiming(
    private val clockNanos: () -> Long = System::nanoTime,
    private val log: (String) -> Unit = {
        XmaxLogger.timing.info(
            message = { it },
            option = XmaxLoggerOption.performance,
        )
    },
) {

    /**
     * Measures one request and reports its outcome once.
     *
     * @param action The operation receiving its timing record.
     * @return The operation's successful result.
     */
    suspend fun <T> measure(
        action: suspend (Attempt) -> T,
    ): T {
        val attempt = Attempt(
            clockNanos,
            log,
        )
        return try {
            withContext(attempt) { action(attempt) }.also { attempt.report() }
        } catch (
            error: Throwable,
        ) {
            attempt.report(error)
            throw error
        }
    }

    /**
     * The timeline of a single generation request.
     *
     * @property clock The monotonic clock returning nanoseconds.
     * @property log The output function receiving formatted log text.
     */
    internal class Attempt(
        private val clock: () -> Long,
        private val log: (String) -> Unit,
    ) : AbstractCoroutineContextElement(Key) {

        private val lock = Any()
        private val startedAt = clock()

        /** Accumulated time per stage in first-visit order. */
        private val durations = linkedMapOf<Stage, Long>()

        private var activeStage: Stage? = null
        private var stageStartedAt = startedAt
        private var stoppedAt: Long? = null
        private var reported = false

        /**
         * Ends the previous stage and starts the next stage at the same timestamp.
         *
         * @param stage The next stage, or null when the previous stage finishes before the next begins.
         */
        fun recordStage(
            stage: Stage?,
        ) = synchronized(lock) {
            if (stoppedAt != null || activeStage == stage) return@synchronized
            val now = clock()
            accumulate(now)
            activeStage = stage
            stageStartedAt = now
        }

        /**
         * Captures the endpoint when the first generated frame is confirmed.
         */
        fun stop() {
            synchronized(lock) { freeze() }
        }

        /**
         * Freezes the timeline at the deadline and creates an error from its pending stage.
         *
         * @return The timeout error shared by the caller, cleanup, and the timing log.
         */
        fun timeout(): XmaxError = synchronized(lock) {
            val stage = activeStage ?: Stage.PREPARE_LOCAL_STREAM
            if (stoppedAt == null) activeStage = stage
            freeze()
            XmaxError(XmaxErrorCode.TIMEOUT, stage.timeoutMessage())
        }

        /**
         * Logs the measured outcome, excluding requests cancelled by the caller or lifecycle.
         *
         * @param error The operation failure, or null on success.
         */
        fun report(
            error: Throwable? = null,
        ) {
            val message = synchronized(lock) {
                if (reported) return
                reported = true
                val finishedAt = freeze()
                if (error is CancellationException || (error is XmaxError && error.code == XmaxErrorCode.CANCELLED)) return

                format(
                    finishedAt,
                    error,
                )
            }
            log(message)
        }

        /**
         * Captures the endpoint and the current stage's duration while holding the timeline lock.
         *
         * @return The captured endpoint, in nanoseconds.
         */
        private fun freeze(): Long {
            stoppedAt?.let { return it }
            val now = clock()
            accumulate(now)
            stoppedAt = now
            return now
        }

        /**
         * Adds the latest interval to its stage while holding the timeline lock.
         *
         * @param now The monotonic end of the interval, in nanoseconds.
         */
        private fun accumulate(
            now: Long,
        ) {
            activeStage?.let { stage ->
                durations[stage] = (durations[stage] ?: 0L) + (now - stageStartedAt).coerceAtLeast(0L)
            }
        }

        /**
         * Formats the total, stage details, and any error using the frozen timing record.
         *
         * @param finishedAt The captured endpoint, in nanoseconds.
         * @param error The operation failure, or null on success.
         * @return The timing log.
         */
        private fun format(
            finishedAt: Long,
            error: Throwable?,
        ): String {
            val update = Stage.UPDATE_CONDITIONS in durations
            val title = when {
                update && error == null -> XmaxLogger.localized("实时生成条件更新耗时", "Realtime Generation Update Timing")
                update -> XmaxLogger.localized("实时生成条件更新未完成耗时", "Incomplete Realtime Generation Update Timing")
                error == null -> XmaxLogger.localized("实时生成启动耗时", "Realtime Generation Startup Timing")
                else -> XmaxLogger.localized("实时生成启动未完成耗时", "Incomplete Realtime Generation Startup Timing")
            }
            val separator = XmaxLogger.localized("：", ": ")
            val total = if (error == null) XmaxLogger.localized("总耗时", "Total") else XmaxLogger.localized("已耗时", "Elapsed")
            val details = mutableListOf("$total$separator${milliseconds(finishedAt - startedAt)}")
            if (error != null) {
                activeStage?.let { stage ->
                    val pending = XmaxLogger.localized("停留阶段", "Pending Stage")
                    details += "$pending$separator${stage.label()}"
                }
            }
            durations.forEach { (stage, duration) ->
                details += "${stage.label()}$separator${milliseconds(duration)}"
            }
            if (error != null) {
                val reason = if (error is XmaxError && error.code == XmaxErrorCode.TIMEOUT) {
                    error.message.orEmpty()
                } else {
                    ErrorMessageFormatter.format(error)
                }
                val failure = XmaxLogger.localized("失败原因", "Failure Reason")
                details += "$failure$separator$reason"
            }

            return buildList {
                add(title)
                details.forEachIndexed { index, line ->
                    val branch = if (index == details.lastIndex) "└─ " else "├─ "
                    add(branch + line)
                }
            }.joinToString("\n")
        }

        private fun milliseconds(
            nanos: Long,
        ): String = String.format(Locale.ROOT, "%.1f ms", nanos.coerceAtLeast(0L) / 1_000_000.0)

        /** Identifies the timeline in the request's coroutine context. */
        companion object Key : CoroutineContext.Key<Attempt>
    }

    /**
     * The steps reported by startup timings and deadline errors.
     *
     * @property chinese The stage label for Chinese logs.
     * @property english The stage label for English logs.
     * @property action The action described in the timeout error.
     */
    enum class Stage(
        private val chinese: String,
        private val english: String,
        private val action: String,
    ) {
        PREVIOUS_CLEANUP("等待上一轮清理", "Previous Request Cleanup", "waiting for the previous request to finish cleanup"),
        CREATE_SESSION("创建会话", "Session Creation", "creating the session"),
        INITIALIZE_RTC("初始化 RTC", "RTC Initialization", "initializing RTC"),
        PREPARE_LOCAL_STREAM("准备本地流", "Local Stream Preparation", "preparing the local stream"),
        JOIN_ROOM("RTC 入房", "RTC Room Join", "joining the RTC room"),
        PUBLISH_LOCAL_STREAM("发布本地流", "Local Stream Publication", "publishing the local stream"),
        SUBMIT_START("提交开始信令", "Start Signal Submission", "submitting the start command"),
        WAIT_REMOTE_STREAM("等待远端流", "Remote Stream Wait", "waiting for the remote stream"),
        WAIT_FIRST_FRAME("等待首帧", "First Frame Wait", "waiting for the first frame"),
        UPDATE_CONDITIONS("更新生成条件", "Generation Conditions Update", "updating the generation conditions");

        /** Returns the label in the configured log language. */
        fun label(): String = XmaxLogger.localized(chinese, english)

        /** Returns the message reported when the deadline expires at this stage. */
        fun timeoutMessage(): String =
            if (this == UPDATE_CONDITIONS) "Realtime generation timed out while $action."
            else "Realtime generation startup timed out while $action."
    }
}

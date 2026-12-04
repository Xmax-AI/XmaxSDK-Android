//
//  RoomCommandController.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.stream.room

import ai.xmax.sdk.RealtimeStartup
import ai.xmax.sdk.XmaxLogger
import ai.xmax.sdk.XmaxError
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Sends generation commands and manages redundant delivery independently of generation readiness.
 *
 * @property sendMessage Submits one complete, independently cancellable transport attempt.
 * @property scope The scope scheduling command sends and receipt deadlines.
 * @property relayMessage Submits the complete command once through a separately cancellable HTTP request.
 * @property redundantSignalingEnabled Whether to retry RTC sends and submit the command separately over HTTP.
 */
internal class RoomCommandController(
    private val sendMessage: (String) -> Deferred<Unit>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val relayMessage: (suspend (String) -> Unit)? = null,
    private val redundantSignalingEnabled: Boolean = true,
) {

    /**
     * Commands with service receipts and a bounded retry schedule.
     *
     * @property value The room event name.
     */
    enum class Kind(
        val value: String,
    ) {

        /**
         * Starts a generation task.
         */
        START("start"),

        /**
         * Updates generation conditions.
         */
        CHANGE_CONDITION("change_condition"),

        /**
         * Updates returned video dimensions.
         */
        CHANGE_TARGET_SIZE("change_target_size"),
    }

    /**
     * One immutable command and its pending transport attempts.
     *
     * @property kind The generation operation.
     * @property taskId The generation task owning this command.
     * @property xid The identifier shared by the original and every redundant attempt.
     * @property message The serialized payload retained across attempts.
     * @property ensureCurrent Rejects obsolete configuration until the first complete send succeeds.
     * @property startup The shared startup budget used by HTTP relay, if any.
     */
    private class Command(
        val kind: Kind,
        val taskId: String,
        val xid: String,
        val message: String,
        val ensureCurrent: () -> Unit,
        val startup: RealtimeStartup?,
    ) {

        /**
         * Completes on the first successful send, exhausted delivery, or cancellation.
         */
        val result = CompletableDeferred<Unit>()

        /**
         * The scheduled redundant sends and receipt deadline.
         */
        val scheduled = mutableListOf<Job>()

        /**
         * The active attempts and their original-send flags. The handle is null during submission.
         */
        val transports = mutableMapOf<UUID, Pair<Boolean, Deferred<Unit>?>>()

        /**
         * The HTTP submission retained until completion or explicit command cancellation.
         */
        var relayJob: Job? = null

        /**
         * The first RTC failure, preferring a transport error over a cancelled attempt.
         */
        var rtcFailure: Throwable? = null

        /**
         * The failure of the HTTP submission, if one was attempted.
         */
        var relayFailure: Throwable? = null

        /**
         * The number of attempts submitted to the transport.
         */
        var attempts = 0

        /**
         * Whether redundant attempts may still be submitted.
         */
        var retrying = true

        /**
         * Whether any complete attempt has succeeded.
         */
        var sent = false

        /**
         * Whether cancellation invalidated this command.
         */
        var cancelled = false
    }

    /**
     * The lock protecting command submission, receipts, and RTC and HTTP completions.
     */
    private val lock = Any()

    /**
     * Commands with pending RTC or HTTP work, indexed by their shared identifier.
     */
    private val pending = mutableMapOf<String, Command>()

    /**
     * Orders initial sends without waiting for receipts or retry deadlines.
     */
    private var sendTail: Job? = null

    /**
     * Whether the room has permanently stopped accepting commands.
     */
    private var closed = false

    /**
     * Freezes a command and cancels superseded work.
     *
     * @param kind The generation operation.
     * @param taskId The generation task owning the command.
     * @param createMessage Encodes the command with its assigned identifier.
     * @param startup The shared startup budget used by HTTP relay, if any.
     * @param ensureCurrent Checks configuration validity until the first complete send succeeds.
     * @return The first successful send, independent of receipt arrival.
     */
    fun send(
        kind: Kind,
        taskId: String,
        createMessage: (String) -> String,
        startup: RealtimeStartup? = null,
        ensureCurrent: () -> Unit = {},
    ): Deferred<Unit> = synchronized(lock) {
        if (closed) throw CancellationException("RTC command room is closed")
        ensureCurrent()
        val xid = UUID.randomUUID().toString()
        val message = createMessage(xid)
        cancelMatching { kind == Kind.START || (it.taskId == taskId && it.kind == kind) }

        val command = Command(
            kind,
            taskId,
            xid,
            message,
            ensureCurrent,
            startup,
        )
        pending[xid] = command
        command.result.invokeOnCompletion { error ->
            if (error is CancellationException) synchronized(lock) {
                if (!command.cancelled) cancelCommand(command)
            }
        }

        val previous = sendTail
        val ordering = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            previous?.join()
            synchronized(lock) {
                if (!command.cancelled) begin(command)
            }
            command.result.join()
        }
        sendTail = ordering
        command.result
    }

    /**
     * Stops redundant sends for a matching service receipt.
     *
     * @param xid The acknowledged command identifier.
     * @param count The service receipt count; only positive, safe integers are accepted.
     */
    fun acknowledge(
        xid: String,
        count: Long,
    ) {
        synchronized(lock) {
            if (count !in 1..9_007_199_254_740_991L) return
            val command = pending[xid]?.takeIf { it.retrying && it.attempts > 0 } ?: return

            try {
                if (!command.sent) command.ensureCurrent()
                stopRetries(command)
            } catch (error: Throwable) {
                cancelCommand(command, error)
            }
        }
    }

    /**
     * Cancels commands belonging to an ended task.
     *
     * @param taskId The ended task, or null to cancel every room command.
     */
    fun cancel(
        taskId: String? = null,
    ) {
        synchronized(lock) {
            cancelMatching { taskId == null || it.taskId == taskId }
            if (taskId == null) sendTail = null
        }
    }

    /**
     * Cancels room commands and rejects further submissions.
     */
    fun close() {
        synchronized(lock) {
            closed = true
            cancel()
        }
    }

    /**
     * Sends the original command and schedules any redundant attempts.
     *
     * @param command The current logical command.
     */
    private fun begin(
        command: Command,
    ) {
        if (!redundantSignalingEnabled) {
            command.retrying = false
            attempt(command, initial = true)
            return
        }

        for (offset in listOf(300L, 1_000L, 3_000L, 3_300L, 4_000L, 6_000L)) {
            val timer = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                delay(offset)
                synchronized(lock) {
                    if (command.cancelled || !command.retrying) return@launch
                    if (offset == 6_000L) {
                        XmaxLogger.room.warn(message = {
                            "RTC command ACK not received after 6000 ms; retries stopped: " +
                                "${command.kind.value}, xid: ${command.xid}"
                        })
                        stopRetries(command)
                    } else {
                        attempt(command, initial = false)
                    }
                }
            }
            command.scheduled += timer
        }
        val relay = makeRelay(command)
        attempt(command, initial = true)
        relay?.start()
    }

    /**
     * Prepares an HTTP submission whose lifetime remains independent of RTC receipts and retries.
     *
     * @param command The immutable command submitted through both transports.
     * @return The deferred submission job, or null when HTTP relay is unavailable.
     */
    private fun makeRelay(
        command: Command,
    ): Job? {
        val relay = relayMessage ?: return null
        if (command.cancelled) return null

        val job = scope.launch(
            context = command.startup ?: EmptyCoroutineContext,
            start = CoroutineStart.LAZY,
        ) {
            currentCoroutineContext().ensureActive()
            synchronized(lock) {
                try {
                    if (!command.sent) command.ensureCurrent()
                } catch (error: Throwable) {
                    cancelCommand(command, error)
                    return@launch
                }
            }

            val startedAt = System.nanoTime()
            val failure = try {
                relay(command.message)
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                currentCoroutineContext().ensureActive()
                val mapped = XmaxError.from(error)
                XmaxLogger.room.warn(message = {
                    "HTTP 信令转发失败 (HTTP Signaling Relay Failed)\n" +
                        "├─ event: ${command.kind.value}, xid: ${command.xid}\n" +
                        "├─ elapsed: ${(System.nanoTime() - startedAt) / 1_000_000} ms\n" +
                        "└─ code: ${mapped.code}, apiCode: ${mapped.apiCode}, httpStatus: ${mapped.httpStatus}, reason: ${mapped.message}"
                })
                error
            }
            synchronized(lock) {
                if (command.cancelled) return@synchronized
                if (failure == null) completeSend(command) else command.relayFailure = failure
            }
        }
        command.relayJob = job
        job.invokeOnCompletion { error ->
            synchronized(lock) {
                command.relayJob = null
                if (error != null) command.relayFailure = error
                finishIfIdle(command)
            }
        }
        return job
    }

    /**
     * Submits a valid command while retaining its transport cancellation handle.
     *
     * @param command The command to send.
     * @param initial Whether this is the original attempt.
     */
    private fun attempt(
        command: Command,
        initial: Boolean,
    ) {
        if (command.cancelled || (!initial && !command.retrying)) return
        try {
            if (!command.sent) command.ensureCurrent()
        } catch (error: Throwable) {
            cancelCommand(command, error)
            return
        }

        val id = UUID.randomUUID()
        try {
            command.attempts += 1
            command.transports[id] = initial to null
            val transport = sendMessage(command.message)
            if (command.cancelled) {
                command.transports.remove(id)
                transport.cancel()
                return
            }
            command.transports[id] = initial to transport
            transport.invokeOnCompletion { error ->
                if (Thread.holdsLock(lock)) {
                    finishAttempt(
                        command,
                        id,
                        initial,
                        error,
                    )
                } else {
                    // Native completion can hold the RTC lifecycle gate; acquire command state after dispatch.
                    scope.launch {
                        synchronized(lock) {
                            finishAttempt(
                                command,
                                id,
                                initial,
                                error,
                            )
                        }
                    }
                }
            }
            if (!command.retrying && (!initial || command.sent)) transport.cancel()
        } catch (error: Throwable) {
            finishAttempt(
                command,
                id,
                initial,
                error,
            )
        }
    }

    /**
     * Records an RTC outcome without interrupting the HTTP submission or remaining retries.
     *
     * @param command The command owning the completed attempt.
     * @param id The attempt identifier.
     * @param initial Whether this was the original attempt.
     * @param error The transport failure, or null on complete submission.
     */
    private fun finishAttempt(
        command: Command,
        id: UUID,
        initial: Boolean,
        error: Throwable?,
    ) {
        command.transports.remove(id)
        if (command.cancelled) return
        if (error == null) {
            completeSend(command)
        } else {
            if (command.rtcFailure == null || command.rtcFailure is CancellationException) command.rtcFailure = error
            if (!initial && command.retrying && error !is CancellationException) {
                XmaxLogger.room.warn(message = {
                    "RTC command retry send failed: ${command.kind.value}, xid: ${command.xid}"
                })
            }
        }
        finishIfIdle(command)
    }

    /**
     * Releases the caller after either transport submits the command successfully.
     *
     * @param command The command submitted by RTC or HTTP.
     */
    private fun completeSend(
        command: Command,
    ) {
        if (command.sent) return
        command.sent = true
        command.result.complete(Unit)
        if (!command.retrying) stopRetries(command)
    }

    /**
     * Stops redundant work without cancelling an unresolved original send.
     *
     * @param command The acknowledged or expired command.
     */
    private fun stopRetries(
        command: Command,
    ) {
        command.retrying = false
        command.scheduled.forEach { it.cancel() }
        command.transports.values.toList().forEach { (initial, transport) ->
            if (!initial || command.sent) transport?.cancel()
        }
        finishIfIdle(command)
    }

    /**
     * Releases a completed command or reports failure when every send opportunity is exhausted.
     *
     * @param command The command whose transport or retry state changed.
     */
    private fun finishIfIdle(
        command: Command,
    ) {
        if (command.cancelled || command.retrying || command.relayJob != null || command.transports.isNotEmpty()) return
        if (command.sent) {
            pending.remove(command.xid)
            return
        }

        val error = command.rtcFailure?.takeUnless { it is CancellationException }
            ?: command.relayFailure ?: command.rtcFailure ?: return
        if (command.kind == Kind.START) cancelMatching { it !== command && it.taskId == command.taskId }
        cancelCommand(command, error)
    }

    /**
     * Cancels every attempt and completes an unresolved caller with the operation's failure.
     *
     * @param command The command invalidated by its lifecycle or a newer request.
     * @param error The cancellation or terminal failure.
     */
    private fun cancelCommand(
        command: Command,
        error: Throwable = CancellationException("RTC command was cancelled"),
    ) {
        command.cancelled = true
        stopRetries(command)
        command.transports.values.toList().forEach { it.second?.cancel() }
        command.relayJob?.cancel()
        command.result.completeExceptionally(error)
        pending.remove(command.xid)
    }

    /**
     * Cancels a snapshot of commands matching the supplied lifecycle boundary.
     *
     * @param matches Selects commands belonging to the superseded operation.
     */
    private fun cancelMatching(
        matches: (Command) -> Boolean,
    ) {
        pending.values.filter(matches).forEach { cancelCommand(it) }
    }
}

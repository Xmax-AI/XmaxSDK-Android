//
//  RealtimeCallbacks.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

import ai.xmax.sdk.render.video.RealtimeMediaFrameDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Dispatches state notifications on the main thread and media frames on separate serial queues.
 * Queued notifications are discarded if their listener registration has changed before delivery. App callback
 * failures are isolated.
 *
 * @param dispatcher The dispatcher for main-thread notifications; defaults to `Dispatchers.Main`.
 * @property remoteMediaFrames The serial output queue retained for this realtime manager's lifetime.
 * @property localMediaFrames The serial local frame queue retained for this realtime manager's lifetime.
 */
internal class RealtimeCallbacks(
    dispatcher: CoroutineDispatcher = Dispatchers.Main,
    val remoteMediaFrames: RealtimeMediaFrameDispatcher = RealtimeMediaFrameDispatcher(),
    val localMediaFrames: RealtimeMediaFrameDispatcher = RealtimeMediaFrameDispatcher(),
) {

    /**
     * The lock protecting callback registrations.
     */
    private val lock = Any()

    /**
     * The scope for state notifications.
     */
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    /**
     * The state listener and its registration revision.
     */
    private var stateListener: RealtimeStateListener? = null

    /**
     * The revision used to discard outdated state notifications.
     */
    private var stateVersion = 0L

    /**
     * Replaces the listener and queues the current snapshot; null unregisters it.
     *
     * @param listener The event listener, or null to unregister it.
     * @param state The current state snapshot.
     */
    fun setStateListener(
        listener: RealtimeStateListener?,
        state: RealtimeState,
    ) = synchronized(lock) {
        stateVersion++
        stateListener = listener
        state(state)
    }

    /**
     * Delivers a snapshot only if its captured listener registration is still current.
     *
     * @param state The current state snapshot.
     */
    fun state(
        state: RealtimeState,
    ) = synchronized(lock) {
        val version = stateVersion
        val listener = stateListener ?: return@synchronized
        scope.launch {
            if (synchronized(lock) { version == stateVersion }) protect { listener.onStateChanged(state) }
        }
        Unit
    }

    /**
     * Logs and isolates app callback failures so later notifications remain deliverable.
     *
     * @param action The operation to perform.
     */
    private inline fun protect(
        action: () -> Unit,
    ) {
        try {
            action()
        } catch (
            error: Throwable,
        ) {
            XmaxLogger.realtime.warn(
                message = { "Realtime listener failed: ${ErrorMessageFormatter.format(error)}" },
            )
        }
    }
}

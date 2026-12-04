//
//  RealtimeStartup.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred

/**
 * Carries a public generation request's startup budget across its connection and media operations.
 */
internal class RealtimeStartup : AbstractCoroutineContextElement(Key) {

    /**
     * Ends the timer when the first frame is confirmed or the lifecycle cancels the request.
     */
    val deadlineDisarmed = CompletableDeferred<Unit>()

    /**
     * The public timeout error to report when this request is cancelled by its own deadline.
     */
    @Volatile
    var timeoutError: XmaxError? = null

    /**
     * Identifies startup operations that share one deadline.
     */
    companion object Key : CoroutineContext.Key<RealtimeStartup> {

        /**
         * The total wait for generation startup, in milliseconds.
         */
        const val TIMEOUT_MILLIS = 30_000L
    }
}

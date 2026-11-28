//
//  XmaxBeautyFactory.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.render.video.beauty

import ai.xmax.sdk.RealtimeBeautyOption
import android.content.Context

/**
 * Creates the SDK's realtime beauty processor.
 */
internal object XmaxBeautyFactory {

    /**
     * Creates a processor that binds the beauty service on its first frame.
     *
     * @param context The context used to obtain the application context.
     * @param option The effect strengths sent to the service.
     * @return The processor for one result stream.
     */
    fun create(
        context: Context,
        option: RealtimeBeautyOption,
    ): RealtimeBeautyProcessor = XmaxBeautyProcessor(context.applicationContext, option)
}

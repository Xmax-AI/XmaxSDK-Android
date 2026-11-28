//
//  XmaxBeautyFactory.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.beauty

import ai.xmax.sdk.RealtimeBeautyOption
import ai.xmax.sdk.RealtimeBeautyProcessor
import android.content.Context
import android.os.Build

/**
 * Creates the SDK's realtime beauty processor.
 */
internal object XmaxBeautyFactory {

    /**
     * Checks whether Android supports the component's shared-memory transport.
     *
     * @return True on Android 11 or later.
     */
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /**
     * Creates a processor that binds the beauty service on its first frame.
     *
     * @param context The context used to obtain the application context.
     * @param option The effect strengths sent to the service.
     * @return The processor for one result stream.
     * @throws IllegalStateException If the device runs an Android version older than Android 11.
     */
    fun create(
        context: Context,
        option: RealtimeBeautyOption,
    ): RealtimeBeautyProcessor {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)

        return XmaxBeautyProcessor(
            context.applicationContext,
            option,
        )
    }
}

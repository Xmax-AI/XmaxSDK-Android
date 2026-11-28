//
//  RtcPlatformFactory.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc

import android.content.Context
import androidx.annotation.RestrictTo

/**
 * The entry point supplied by an optional RTC adapter module.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public fun interface RtcPlatformFactory {

    /**
     * Creates the engine used for an RTC connection.
     *
     * @param context The application context.
     * @param appId The RTC application ID from the session.
     * @return The initialized provider engine.
     */
    public fun create(
        context: Context,
        appId: String,
    ): RtcPlatform
}

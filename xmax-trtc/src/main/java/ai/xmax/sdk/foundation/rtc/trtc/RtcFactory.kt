//
//  RtcFactory.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.trtc

import ai.xmax.sdk.foundation.rtc.RtcPlatform
import ai.xmax.sdk.foundation.rtc.RtcPlatformFactory
import android.content.Context
import androidx.annotation.RestrictTo

/**
 * The TRTC engine factory discovered by the core SDK.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public class RtcFactory : RtcPlatformFactory {

    /**
     * Creates the TRTC engine for a session.
     *
     * @param context The application context.
     * @param appId The RTC application ID from the session. TRTC applies it when joining the room.
     * @return The initialized TRTC engine.
     */
    override fun create(
        context: Context,
        appId: String,
    ): RtcPlatform = createTrtcEngine(context)
}

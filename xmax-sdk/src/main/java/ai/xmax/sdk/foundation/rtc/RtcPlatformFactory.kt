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

import ai.xmax.sdk.RtcProvider
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.foundation.rtc.agora.createAgoraRtcEngine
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

/**
 * Loads RTC adapters and creates engines for the selected provider.
 */
internal object RtcPlatformLoader {

    /**
     * Checks that the explicitly selected provider is packaged before a session is requested.
     *
     * @param provider The provider selected by the caller.
     * @throws XmaxError If the required adapter module is missing.
     */
    fun requireInstalled(
        provider: RtcProvider,
    ) {
        if (provider == RtcProvider.AGORA) return

        try {
            optionalFactory(provider)
        } catch (
            error: ClassNotFoundException,
        ) {
            throw XmaxError(
                code = XmaxErrorCode.RTC_UNAVAILABLE,
                message = "RTC provider ${provider.id} is unavailable. Add ai.xmax:xmax-${provider.id} at the same version as xmax-sdk.",
                cause = error,
            )
        }
    }

    /**
     * Initializes the RTC engine for a resolved provider.
     *
     * @param provider The provider selected for the session.
     * @param context The application context.
     * @param appId The RTC application ID from the session.
     * @return The engine for the requested provider, or null when creation fails without an exception.
     */
    fun create(
        provider: RtcProvider,
        context: Context,
        appId: String,
    ): RtcPlatform? = when (provider) {
        RtcProvider.AGORA -> createAgoraRtcEngine(
            context,
            appId,
        )
        RtcProvider.TRTC,
        RtcProvider.VERTC,
        -> optionalFactory(provider).getConstructor().newInstance().create(
            context,
            appId,
        )
    }

    /**
     * Resolves one adapter entry point without starting its engine.
     *
     * @param provider The optional provider to look up.
     * @return The concrete factory class packaged by the adapter.
     */
    private fun optionalFactory(
        provider: RtcProvider,
    ): Class<out RtcPlatformFactory> = Class.forName(
        "ai.xmax.sdk.foundation.rtc.${provider.id}.RtcFactory",
        false,
        RtcPlatformFactory::class.java.classLoader,
    ).asSubclass(RtcPlatformFactory::class.java)
}

//
//  RtcJoinCredentials.kt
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
import androidx.annotation.RestrictTo

/**
 * Provider-specific credentials passed from the session response to the RTC room.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public sealed interface RtcJoinCredentials {

    /**
     * The provider issuing these credentials.
     */
    val provider: RtcProvider

    /**
     * Trims and validates the credential used to authenticate the room join.
     *
     * @return The normalized credentials.
     */
    fun normalized(): RtcJoinCredentials = when (this) {
        is Agora -> copy(token = token.normalizedToken())
        is VeRtc -> copy(token = token.normalizedToken())
        is Trtc -> copy(userSig = userSig.normalizedToken())
    }

    /**
     * Updates cached authentication fields from a heartbeat for the same room and user.
     *
     * @param renewed The credentials returned by the heartbeat.
     * @return The credentials to retain for the current connection.
     */
    fun renewedWith(renewed: RtcJoinCredentials): RtcJoinCredentials = this

    /**
     * Agora room authentication.
     *
     * @property token The room token issued for the RTC user.
     */
    data class Agora(val token: String) : RtcJoinCredentials {
        override val provider: RtcProvider get() = RtcProvider.AGORA
    }

    /**
     * Volcengine room authentication.
     *
     * @property token The room token issued for the RTC user.
     */
    data class VeRtc(val token: String) : RtcJoinCredentials {
        override val provider: RtcProvider get() = RtcProvider.VERTC
    }

    /**
     * Tencent room authentication and signal recipient identity.
     *
     * @property userSig The signature issued for the RTC user.
     * @property privateMapKey The authorization key for a string room ID.
     * @property businessUserId The additional recipient identifier accepted for room messages.
     */
    data class Trtc(
        val userSig: String,
        val privateMapKey: String,
        val businessUserId: String?,
    ) : RtcJoinCredentials {
        override val provider: RtcProvider get() = RtcProvider.TRTC

        /**
         * Keeps the original signaling identity while replacing the credentials used to join.
         */
        override fun renewedWith(renewed: RtcJoinCredentials): RtcJoinCredentials =
            if (renewed is Trtc) copy(userSig = renewed.userSig, privateMapKey = renewed.privateMapKey) else this
    }
}

/**
 * Normalizes the required room authentication value for all providers.
 */
private fun String.normalizedToken(): String = trim().takeIf(String::isNotEmpty)
    ?: throw XmaxError(XmaxErrorCode.RTC_ERROR, "RTC room token cannot be empty")

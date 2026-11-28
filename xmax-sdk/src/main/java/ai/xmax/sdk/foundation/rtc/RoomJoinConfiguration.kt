//
//  RoomJoinConfiguration.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc

import ai.xmax.sdk.RtcProvider
import androidx.annotation.RestrictTo

/**
 * The identities and credentials for joining an RTC room.
 *
 * @property roomId The RTC room identifier.
 * @property userId The local user's RTC identifier.
 * @property credentials The credentials issued by the room's provider.
 * @property appId The provider's RTC application ID.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public data class RoomJoinConfiguration(
    val roomId: String,
    val userId: String,
    val credentials: RtcJoinCredentials,
    val appId: String,
) {

    /**
     * The provider determined by the credentials used to join.
     */
    val provider: RtcProvider get() = credentials.provider

    /**
     * Accepts a credential update only for the existing room identity.
     *
     * @param renewed The room details returned by a session heartbeat.
     * @return The current configuration with any applicable credential update.
     */
    fun renewedWith(renewed: RoomJoinConfiguration): RoomJoinConfiguration {
        if (roomId != renewed.roomId || userId != renewed.userId || appId != renewed.appId ||
            provider != renewed.provider
        ) return this

        return copy(credentials = credentials.renewedWith(renewed.credentials))
    }
}

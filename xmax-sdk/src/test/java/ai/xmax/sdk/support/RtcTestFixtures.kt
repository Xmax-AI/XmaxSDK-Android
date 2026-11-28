//
//  RtcTestFixtures.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.support

import ai.xmax.sdk.RtcProvider
import ai.xmax.sdk.foundation.rtc.room.RoomJoinConfiguration
import ai.xmax.sdk.foundation.rtc.RtcEngineManager
import ai.xmax.sdk.foundation.rtc.room.RtcJoinCredentials
import ai.xmax.sdk.foundation.rtc.RtcManaging

/**
 * Builds an Agora room fixture with the legacy default App ID.
 *
 * @param roomId The room identifier for the test.
 * @param userId The local RTC user for the test.
 * @param token The test room token.
 * @return The room join configuration.
 */
internal fun agoraRoomJoinConfiguration(
    roomId: String,
    userId: String,
    token: String,
): RoomJoinConfiguration = RoomJoinConfiguration(
    roomId = roomId,
    userId = userId,
    credentials = RtcJoinCredentials.Agora(token),
    appId = RtcEngineManager.DEFAULT_APP_ID,
)

/**
 * Initializes the manager with the Agora room fixture's provider and App ID.
 */
internal suspend fun RtcManaging.initializeAgoraForTest() = initialize(
    RtcProvider.AGORA,
    RtcEngineManager.DEFAULT_APP_ID,
)

//
//  RealtimeModelStore.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package com.xmax.xlab

import android.content.Context
import androidx.core.content.edit
import ai.xmax.sdk.RealtimeModel
import ai.xmax.sdk.RtcProvider

/**
 * 持久化 XLab 首页选择的实时模型和 RTC 供应商。
 */
internal class RealtimeModelStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun load(): RealtimeModel {
        val storedModelId = preferences.getString(MODEL_KEY, null)
        return RealtimeModel.entries.firstOrNull { it.id == storedModelId }
            ?: RealtimeModel.X2_1
    }

    fun save(model: RealtimeModel) {
        preferences.edit {
            putString(MODEL_KEY, model.id)
        }
    }

    fun loadProvider(): RtcProvider? {
        val storedProviderId = preferences.getString(PROVIDER_KEY, null)
        return RtcProvider.entries.firstOrNull { it.id == storedProviderId }
    }

    fun saveProvider(provider: RtcProvider?) {
        preferences.edit {
            putString(PROVIDER_KEY, provider?.id)
        }
    }

    private companion object {
        private const val PREFERENCES_NAME = "xlab_preferences"
        private const val MODEL_KEY = "realtime_model"
        private const val PROVIDER_KEY = "realtime_provider"
    }
}

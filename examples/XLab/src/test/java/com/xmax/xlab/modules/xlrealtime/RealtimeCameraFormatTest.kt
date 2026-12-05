//
//  RealtimeCameraFormatTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package com.xmax.xlab.modules.xlrealtime

import ai.xmax.sdk.RealtimeCameraRatio
import ai.xmax.sdk.RealtimeConnectionState
import ai.xmax.sdk.RealtimeModel
import ai.xmax.sdk.RealtimeVideoFormat
import com.xmax.xlab.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RealtimeCameraFormatTest {

    @Test
    fun `model formats display reduced ratios instead of pixel dimensions`() {
        assertEquals(
            listOf("16:9", "9:16", "1:1", "3:4", "4:3"),
            RealtimeModel.X2_1.supportedVideoFormats.mapNotNull(::cameraRatio).map(::cameraAspectRatioLabel),
        )
    }

    @Test
    fun `flash formats map to the SDK ratio options and standard labels`() {
        val ratios = RealtimeModel.X2_1_FLASH.supportedVideoFormats.mapNotNull(::cameraRatio)
        assertEquals(
            listOf(
                RealtimeCameraRatio.RATIO_9_16,
                RealtimeCameraRatio.RATIO_16_9,
                RealtimeCameraRatio.RATIO_1_1,
                RealtimeCameraRatio.RATIO_4_3,
                RealtimeCameraRatio.RATIO_3_4,
            ),
            ratios,
        )
        assertEquals(
            listOf("9:16", "16:9", "1:1", "4:3", "3:4"),
            ratios.map(::cameraAspectRatioLabel),
        )
    }

    @Test
    fun `equivalent sizes resolve to the same ratio option`() {
        assertEquals(RealtimeCameraRatio.RATIO_16_9, cameraRatio(RealtimeVideoFormat(1280, 720, 24)))
        assertEquals(RealtimeCameraRatio.RATIO_9_16, cameraRatio(RealtimeVideoFormat(720, 1280, 30)))
        assertEquals(RealtimeCameraRatio.RATIO_1_1, cameraRatio(RealtimeVideoFormat(800, 800, 30)))
    }

    @Test
    fun `ready disconnected preview permits opening the ratio menu`() {
        assertNull(cameraFormatHint(RealtimeConnectionState.READY))
    }

    @Test
    fun `active connections explain that generation must stop before changing ratio`() {
        for (state in listOf(
            RealtimeConnectionState.CONNECTING,
            RealtimeConnectionState.CONNECTED,
            RealtimeConnectionState.GENERATING,
        )) {
            assertEquals(R.string.realtime_camera_format_stop_hint, cameraFormatHint(state))
        }
    }

    @Test
    fun `generation preparation also requires stopping before changing ratio`() {
        assertEquals(
            R.string.realtime_camera_format_stop_hint,
            cameraFormatHint(RealtimeConnectionState.READY, generationBusy = true),
        )
    }

    @Test
    fun `camera preparation and updates explain that preview must be ready`() {
        for (state in RealtimeConnectionState.entries.filter {
            it != RealtimeConnectionState.READY &&
                it != RealtimeConnectionState.CONNECTING &&
                it != RealtimeConnectionState.CONNECTED &&
                it != RealtimeConnectionState.GENERATING
        }) {
            assertEquals(R.string.realtime_camera_format_wait_hint, cameraFormatHint(state))
        }
        assertEquals(
            R.string.realtime_camera_format_wait_hint,
            cameraFormatHint(RealtimeConnectionState.READY, cameraSwitching = true),
        )
        assertEquals(
            R.string.realtime_camera_format_wait_hint,
            cameraFormatHint(RealtimeConnectionState.READY, cameraFormatUpdating = true),
        )
        assertEquals(
            R.string.realtime_camera_format_wait_hint,
            cameraFormatHint(RealtimeConnectionState.READY, isSuspendedForBackground = true),
        )
    }
}

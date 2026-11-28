//
//  ResultBeautyPanel.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package com.xmax.xlab.modules.xlrealtime

import ai.xmax.sdk.RealtimeBeautyOption
import ai.xmax.sdk.XmaxRealtimeManaging
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xmax.xlab.R
import com.xmax.xlab.xLabText
import kotlinx.coroutines.CancellationException

private val DEFAULT_BEAUTY_OPTIONS = RealtimeBeautyOption()

/**
 * Edits the SDK's generated-result beauty strengths alongside the preview.
 *
 * @param manager The active realtime manager.
 * @param mediaReady Whether the current source is prepared and the manager is open.
 * @param visible Whether the panel is open.
 * @param horizontal Whether to lay out the sliders in two columns.
 * @param onDismiss Closes the panel.
 * @param modifier Positions the panel beside the tools.
 */
@Composable
internal fun ResultBeautyPanel(
    manager: XmaxRealtimeManaging,
    mediaReady: Boolean,
    visible: Boolean,
    horizontal: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier,
) {
    val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    var options by remember(manager) { mutableStateOf(DEFAULT_BEAUTY_OPTIONS) }
    var errorDetail by remember(manager) { mutableStateOf<String?>(null) }

    LaunchedEffect(manager, mediaReady, options) {
        if (!mediaReady || !supported) return@LaunchedEffect
        val requestedOptions = options
        try {
            manager.setRealtimeBeautyErrorListener { error ->
                options = DEFAULT_BEAUTY_OPTIONS
                errorDetail = error.message ?: error.javaClass.simpleName
            }
            manager.setRealtimeBeauty(requestedOptions)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            options = DEFAULT_BEAUTY_OPTIONS
            errorDetail = error.message ?: error.javaClass.simpleName
        }
    }

    BackHandler(enabled = visible && errorDetail == null, onBack = onDismiss)
    if (visible) {
        var draft by remember(options) { mutableStateOf(options) }
        val applyOptions = { options = draft }
        Surface(
            modifier = modifier.width(if (horizontal) 332.dp else 236.dp),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 8.dp,
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = xLabText(R.string.realtime_result_beauty),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (supported) {
                        TextButton(
                            enabled = draft != DEFAULT_BEAUTY_OPTIONS,
                            onClick = {
                                draft = DEFAULT_BEAUTY_OPTIONS
                                applyOptions()
                            },
                        ) {
                            Text(xLabText(R.string.realtime_result_beauty_reset))
                        }
                    }
                    TextButton(onClick = {
                        applyOptions()
                        onDismiss()
                    }) {
                        Text(xLabText(R.string.realtime_result_beauty_done))
                    }
                }
                if (supported) {
                    FlowRow(
                        modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 8.dp),
                        maxItemsInEachRow = if (horizontal) 2 else 1,
                    ) {
                        RealtimeSliderRow(
                            label = xLabText(R.string.realtime_result_beauty_smoothness),
                            value = draft.smoothness,
                            onValueChange = { draft = draft.copy(smoothness = it) },
                            onValueChangeFinished = applyOptions,
                            modifier = Modifier.weight(1f),
                        )
                        RealtimeSliderRow(
                            label = xLabText(R.string.realtime_result_beauty_lightening),
                            value = draft.lightening,
                            onValueChange = { draft = draft.copy(lightening = it) },
                            onValueChangeFinished = applyOptions,
                            modifier = Modifier.weight(1f),
                        )
                        RealtimeSliderRow(
                            label = xLabText(R.string.realtime_result_beauty_sharpness),
                            value = draft.sharpness,
                            onValueChange = { draft = draft.copy(sharpness = it) },
                            onValueChangeFinished = applyOptions,
                            modifier = Modifier.weight(1f),
                        )
                        RealtimeSliderRow(
                            label = xLabText(R.string.realtime_result_beauty_redness),
                            value = draft.redness,
                            onValueChange = { draft = draft.copy(redness = it) },
                            onValueChangeFinished = applyOptions,
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    Text(
                        text = xLabText(R.string.realtime_result_beauty_requires_android),
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }

    errorDetail?.let { detail ->
        AlertDialog(
            onDismissRequest = { errorDetail = null },
            title = { Text(xLabText(R.string.realtime_result_beauty_failed)) },
            text = { SelectionContainer { Text(detail) } },
            confirmButton = {
                TextButton(onClick = { errorDetail = null }) {
                    Text(xLabText(android.R.string.ok))
                }
            },
        )
    }
}

//
//  FrameAlignmentPreview.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package com.xmax.xlab.modules.xlrealtime

import ai.xmax.sdk.VideoContentMode
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.xmax.xlab.R
import com.xmax.xlab.xLabText
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Displays callback-driven frames and samples delivery rates for the camera mode.
 *
 * @param frames The active generation's frame buffer and render queue.
 * @param contentMode The scaling mode used by the camera page.
 */
@Composable
internal fun FrameAlignmentPreview(
    frames: FrameAlignmentFrames,
    contentMode: VideoContentMode,
) {
    var rates by remember(frames) { mutableStateOf<FrameAlignmentRates?>(null) }
    LaunchedEffect(frames) {
        var previous = frames.counters()
        var measuredAt = SystemClock.elapsedRealtime()
        while (true) {
            delay(1_000)
            val now = SystemClock.elapsedRealtime()
            val next = frames.counters()
            val elapsed = (now - measuredAt).coerceAtLeast(1)
            fun rate(value: Long, before: Long): Int = ((value - before) * 1_000.0 / elapsed).roundToInt()
            rates = FrameAlignmentRates(
                local = rate(next.local, previous.local),
                remote = rate(next.remote, previous.remote),
                matched = rate(next.matched, previous.matched),
                drawn = rate(next.drawn, previous.drawn),
                frameId = next.frameId,
            )
            previous = next
            measuredAt = now
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { FrameAlignmentView(it, frames) },
            update = { it.updateContentMode(contentMode) },
            modifier = Modifier.fillMaxSize(),
        )
        rates?.let { sample ->
            val fps = xLabText(R.string.frame_alignment_rates, sample.local, sample.remote, sample.matched, sample.drawn)
            val detail = sample.frameId?.let { xLabText(R.string.frame_alignment_frame_number, it) }
                ?: xLabText(R.string.frame_alignment_missing_frame_number)
            Text(
                text = "$detail\n$fps",
                modifier = Modifier.align(Alignment.BottomStart)
                    .padding(12.dp)
                    .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/**
 * The sampled rates for the frame alignment display.
 *
 * @property local The number of camera frames delivered per second.
 * @property remote The number of result frames delivered per second.
 * @property matched The number of results with a matched camera frame per second.
 * @property drawn The number of result frames drawn per second.
 * @property frameId The last result's frame ID, if available.
 */
private data class FrameAlignmentRates(
    val local: Int,
    val remote: Int,
    val matched: Int,
    val drawn: Int,
    val frameId: Long?,
)

//
//  MediaService.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.service.media

import ai.xmax.sdk.MediaServicing
import ai.xmax.sdk.RealtimeModel
import ai.xmax.sdk.RealtimeMediaSource
import ai.xmax.sdk.VideoSize
import ai.xmax.sdk.VideoSizeBounds
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.sqrt
import kotlin.math.abs
import kotlin.math.ln

/**
 * The sizing rules for local media, generation canvases, and returned media.
 *
 * @property model The model defining input constraints; defaults to `RealtimeModel.X2_1`.
 */
internal class MediaService(
    override val model: RealtimeModel = RealtimeModel.X2_1,
) : MediaServicing {

    /**
     * Selects the closest generation canvas without changing local media dimensions.
     *
     * @param size The media display dimensions, in pixels.
     * @return The model canvas with the closest aspect ratio.
     */
    override fun resolveGenerationSize(
        size: VideoSize,
    ): VideoSize {
        if (size.width <= 0 || size.height <= 0) {
            throw XmaxError(
                XmaxErrorCode.INVALID_CONFIGURATION,
                "Media input dimensions must be positive",
            )
        }

        val aspect = size.width.toDouble() / size.height
        val format = model.supportedVideoFormats.minBy { candidate ->
            abs(ln(aspect / (candidate.width.toDouble() / candidate.height)))
        }
        return VideoSize(format.width, format.height)
    }

    /**
     * Resolves local media dimensions and validates camera resolution buckets.
     *
     * Media is upscaled or downscaled into the model's area limits with four-pixel alignment.
     *
     * @param size The media frame dimensions, in pixels.
     * @param source The source kind; only cameras must exactly match a fixed bucket.
     * @return Media dimensions within the area limits, preserving exact aspect ratio where possible.
     * @throws XmaxError If dimensions are invalid or a camera misses its configured buckets.
     */
    override fun resolveMediaSize(
        size: VideoSize,
        source: RealtimeMediaSource,
    ): VideoSize {
        if (size.width <= 0 || size.height <= 0) {
            throw XmaxError(
                XmaxErrorCode.INVALID_CONFIGURATION,
                "Media dimensions must be positive",
            )
        }

        if (source == RealtimeMediaSource.CAMERA) {
            val buckets = model.supportedVideoFormats.map { VideoSize(it.width, it.height) }
            if (size in buckets) return size

            val supportedSizes = buckets.joinToString { "${it.width}×${it.height}" }
            throw XmaxError(
                code = XmaxErrorCode.INVALID_CONFIGURATION,
                message = "Model ${model.id} does not support camera resolution " +
                    "${size.width}×${size.height}. Supported resolutions: $supportedSizes",
            )
        }

        val pixelLimits = model.minimumInputPixels..model.maximumInputPixels
        val pixels = size.width.toDouble() * size.height
        val targetPixels = pixels.coerceIn(
            pixelLimits.first.toDouble(),
            pixelLimits.last.toDouble(),
        )

        return alignedSize(
            size,
            scale = sqrt(targetPixels / pixels),
            pixelLimits = pixelLimits,
        )
    }

    /**
     * Resolves returned dimensions within quality limits.
     *
     * Dimensions use four-pixel alignment without enlarging local media.
     *
     * @param sourceSize The fixed media baseline dimensions, in pixels.
     * @param maximumSize The downlink dimension bounds, which may include fractional pixels.
     * @return Downlink dimensions within the bounds, preserving exact aspect ratio where possible.
     */
    override fun resolveTargetSize(
        sourceSize: VideoSize,
        maximumSize: VideoSizeBounds,
    ): VideoSize {
        if (sourceSize.width <= 0 || sourceSize.height <= 0 || !maximumSize.width.isFinite() || !maximumSize.height.isFinite() || maximumSize.width <= 0f || maximumSize.height <= 0f) {
            throw XmaxError(
                XmaxErrorCode.INVALID_CONFIGURATION,
                "Source dimensions and target bounds must be positive and finite",
            )
        }

        val scale = minOf(
            1.0,
            maximumSize.width.toDouble() / sourceSize.width,
            maximumSize.height.toDouble() / sourceSize.height,
        )

        return alignedSize(
            sourceSize,
            scale,
        )
    }

    /**
     * Resolves four-pixel-aligned dimensions at a uniform scale, preferring exact aspect ratio.
     *
     * @param size The original integer media dimensions.
     * @param scale The requested uniform dimension scale.
     * @param pixelLimits Optional inclusive area bounds; null only rounds dimensions down.
     * @return Aligned dimensions within the area limits, or the scaled bounds when limits are absent.
     * @throws XmaxError If the scaled bounds cannot fit four by four pixels without area limits.
     */
    private fun alignedSize(
        size: VideoSize,
        scale: Double,
        pixelLimits: IntRange? = null,
    ): VideoSize {
        var divisor = size.width
        var remainder = size.height
        while (remainder != 0) {
            val next = divisor % remainder
            divisor = remainder
            remainder = next
        }

        val ratioWidth = size.width / divisor
        val ratioHeight = size.height / divisor
        var alignedScale = floor(divisor * scale / 4).toInt() * 4
        if (pixelLimits != null) {
            val ratioPixels = ratioWidth.toDouble() * ratioHeight
            val minimumScale = sqrt(pixelLimits.first / ratioPixels)
            val minimumAlignedScale = ceil(minimumScale / 4).toInt() * 4
            alignedScale = maxOf(
                alignedScale,
                minimumAlignedScale,
            )
        }

        val exactWidth = ratioWidth.toDouble() * alignedScale
        val exactHeight = ratioHeight.toDouble() * alignedScale
        val maximumPixels = pixelLimits?.last?.toDouble() ?: Double.POSITIVE_INFINITY
        if (alignedScale >= 4 && exactWidth * exactHeight <= maximumPixels) {
            return VideoSize(
                exactWidth.toInt(),
                exactHeight.toInt(),
            )
        }

        val width = floor(size.width * scale / 4).toInt() * 4
        val height = floor(size.height * scale / 4).toInt() * 4
        val alignedPixels = width.toLong() * height
        if (pixelLimits != null && alignedPixels !in pixelLimits.first.toLong()..pixelLimits.last.toLong()) {
            return boundedAlignedSize(
                width = size.width * scale,
                height = size.height * scale,
                alignment = 4,
                pixelLimits = pixelLimits,
            )
        }

        if (width < 4 || height < 4) {
            throw XmaxError(
                XmaxErrorCode.INVALID_CONFIGURATION,
                "No aligned video size is available within the size limits",
            )
        }

        return VideoSize(
            width,
            height,
        )
    }

    /**
     * Selects the closest dimensions satisfying area and alignment limits.
     *
     * @param width The scaled target width, in pixels.
     * @param height The scaled target height, in pixels.
     * @param alignment The required multiple for each output dimension.
     * @param pixelLimits The inclusive output area bounds, in pixels.
     * @return Valid dimensions with the smallest relative width and height error.
     */
    private fun boundedAlignedSize(
        width: Double,
        height: Double,
        alignment: Int,
        pixelLimits: IntRange,
    ): VideoSize {
        val unitPixels = alignment.toLong() * alignment
        val minimumUnits = (pixelLimits.first.toLong() + unitPixels - 1L) / unitPixels
        val maximumUnits = pixelLimits.last.toLong() / unitPixels
        var bestSize = VideoSize(0, 0)
        var bestDistance = Double.POSITIVE_INFINITY

        for (widthUnits in 1L..maximumUnits) {
            val minimumHeight = (minimumUnits + widthUnits - 1L) / widthUnits
            val maximumHeight = maximumUnits / widthUnits
            if (minimumHeight > maximumHeight) continue

            val preferredHeight = round(height / alignment).toLong()
            val heightUnits = preferredHeight.coerceIn(
                minimumHeight,
                maximumHeight,
            )
            val candidateWidth = widthUnits * alignment
            val candidateHeight = heightUnits * alignment
            val widthDistance = (candidateWidth - width) / width
            val heightDistance = (candidateHeight - height) / height
            val distance = widthDistance * widthDistance + heightDistance * heightDistance
            if (distance < bestDistance) {
                bestDistance = distance
                bestSize = VideoSize(
                    candidateWidth.toInt(),
                    candidateHeight.toInt(),
                )
            }
        }

        return bestSize
    }
}

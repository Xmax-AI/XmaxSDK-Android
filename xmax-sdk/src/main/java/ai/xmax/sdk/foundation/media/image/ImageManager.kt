//
//  ImageManager.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.media.image

import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.sqrt

/**
 * Decodes images and encodes resized JPEGs using Android graphics.
 */
internal class ImageManager : ImageManaging {

    /**
     * Decodes image bytes and normalizes EXIF orientation.
     *
     * @param data The binary data to read, transfer, or retain.
     * @return The decoded image with normalized orientation.
     */
    override fun decode(
        data: ByteArray,
    ): DecodedImage {
        if (data.isEmpty()) throw processingError("Image source data must not be empty")

        val decoded = BitmapFactory.decodeByteArray(
            data,
            0,
            data.size,
        )
            ?: throw processingError("Failed to decode image")

        return try {
            BitmapDecodedImage(
                applyOrientation(
                    decoded,
                    readOrientation { ByteArrayInputStream(data) },
                ),
            )
        } catch (
            error: Throwable,
        ) {
            if (!decoded.isRecycled) decoded.recycle()
            throw XmaxError.from(error)
        }
    }

    /**
     * Converts a Bitmap into an image that can supply video frames.
     *
     * @param bitmap The Android image to process or display.
     * @return The decoded image with normalized orientation.
     */
    override fun decode(
        bitmap: Bitmap,
    ): DecodedImage {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            throw processingError("Bitmap image is unavailable")
        }

        val copy = bitmap.copy(
            Bitmap.Config.ARGB_8888,
            false,
        )
            ?: throw processingError("Failed to copy bitmap image")

        return BitmapDecodedImage(copy)
    }

    /**
     * Encodes an orientation-corrected JPEG within a pixel area limit.
     *
     * @param openStream Opens a fresh stream of the same image for each read.
     * @param maximumPixels The maximum product of the output width and height.
     * @param quality The JPEG encoder quality from 0 to 100.
     * @return The encoded bytes and output dimensions.
     */
    fun encodeJpeg(
        openStream: () -> InputStream,
        maximumPixels: Int,
        quality: Int,
    ): JpegImage {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openStream().use { BitmapFactory.decodeStream(
            it,
            null,
            options,
        ) }
        val width = options.outWidth
        val height = options.outHeight
        if (width <= 0 || height <= 0) throw processingError("Failed to decode image for upload")

        val scale = sqrt(maximumPixels.toDouble() / (width.toLong() * height)).coerceAtMost(1.0)
        val targetWidth = (width * scale).toInt().coerceIn(
            1,
            maximumPixels,
        )
        val targetHeight = (height * scale).toInt().coerceIn(
            1,
            maximumPixels / targetWidth,
        )
        val orientation = readOrientation(openStream)
        val swapDimensions = orientation in ExifInterface.ORIENTATION_TRANSPOSE..ExifInterface.ORIENTATION_ROTATE_270
        val outputWidth = if (swapDimensions) targetHeight else targetWidth
        val outputHeight = if (swapDimensions) targetWidth else targetHeight

        options.inJustDecodeBounds = false
        options.inPreferredConfig = Bitmap.Config.ARGB_8888
        options.inSampleSize = Integer.highestOneBit(minOf(
            width / targetWidth,
            height / targetHeight,
        ))
        val decoded = openStream().use { BitmapFactory.decodeStream(
            it,
            null,
            options,
        ) } ?: throw processingError("Failed to decode image for upload")

        try {
            val transform = orientationMatrix(orientation)
            if (transform.isIdentity && !decoded.hasAlpha() &&
                decoded.width == outputWidth && decoded.height == outputHeight
            ) {
                return encodeJpeg(
                    decoded,
                    quality,
                )
            }

            val target = Bitmap.createBitmap(
                outputWidth,
                outputHeight,
                Bitmap.Config.ARGB_8888,
            )
            try {
                val bounds = RectF(
                    0f,
                    0f,
                    decoded.width.toFloat(),
                    decoded.height.toFloat(),
                )
                transform.mapRect(bounds)
                transform.postTranslate(
                    -bounds.left,
                    -bounds.top,
                )
                transform.postScale(
                    outputWidth / bounds.width(),
                    outputHeight / bounds.height(),
                )
                val canvas = Canvas(target)
                canvas.drawColor(Color.WHITE)
                canvas.drawBitmap(
                    decoded,
                    transform,
                    Paint(Paint.FILTER_BITMAP_FLAG),
                )
                return encodeJpeg(
                    target,
                    quality,
                )
            } finally {
                target.recycle()
            }
        } finally {
            decoded.recycle()
        }
    }

    /**
     * Encodes a prepared bitmap as JPEG.
     *
     * @param bitmap The pixels to encode.
     * @param quality The JPEG encoder quality from 0 to 100.
     * @return The encoded bytes and output dimensions.
     */
    private fun encodeJpeg(
        bitmap: Bitmap,
        quality: Int,
    ): JpegImage {
        val output = ByteArrayOutputStream()
        if (!bitmap.compress(
                Bitmap.CompressFormat.JPEG,
                quality,
                output,
            )) {
            throw processingError("Failed to encode image as JPEG")
        }

        return JpegImage(
            output.toByteArray(),
            bitmap.width,
            bitmap.height,
        )
    }

    /**
     * Reads EXIF orientation for correct image presentation.
     *
     * @param openStream Opens a stream of the encoded image.
     * @return The EXIF orientation, or the default when unavailable.
     */
    private fun readOrientation(
        openStream: () -> InputStream,
    ): Int = runCatching {
        openStream().use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    /**
     * Rotates or flips an image according to EXIF orientation.
     *
     * @param bitmap The Android image to process or display.
     * @param orientation The image's EXIF orientation.
     * @return An image for local display.
     */
    private fun applyOrientation(
        bitmap: Bitmap,
        orientation: Int,
    ): Bitmap {
        val matrix = orientationMatrix(orientation)
        if (matrix.isIdentity) return ensureArgb8888(bitmap)

        val transformed = Bitmap.createBitmap(
            bitmap,
            0,
            0,
            bitmap.width,
            bitmap.height,
            matrix,
            true,
        )
        if (transformed !== bitmap && !bitmap.isRecycled) bitmap.recycle()
        return ensureArgb8888(transformed)
    }

    /**
     * Builds the rotation or reflection for an EXIF orientation.
     *
     * @param orientation The image's EXIF orientation.
     * @return The orientation transform, or an identity matrix for upright images.
     */
    private fun orientationMatrix(
        orientation: Int,
    ): Matrix = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(
                -1f,
                1f,
            )
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(
                1f,
                -1f,
            )
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                setRotate(90f)
                postScale(
                    -1f,
                    1f,
                )
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                setRotate(-90f)
                postScale(
                    -1f,
                    1f,
                )
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
            else -> Unit
        }
    }

    /**
     * Returns an image readable as ARGB_8888 pixels.
     *
     * @param bitmap The Android image to process or display.
     * @return An image for local display.
     */
    private fun ensureArgb8888(
        bitmap: Bitmap,
    ): Bitmap {
        if (bitmap.config == Bitmap.Config.ARGB_8888) return bitmap

        val copy = bitmap.copy(
            Bitmap.Config.ARGB_8888,
            false,
        )
            ?: throw processingError("Failed to normalize image pixels")
        if (!bitmap.isRecycled) bitmap.recycle()
        return copy
    }

    /**
     * Creates an image processing error.
     *
     * @param message The message to send or log.
     */
    private fun processingError(
        message: String,
    ): XmaxError =
        XmaxError(
            XmaxErrorCode.MEDIA_ERROR,
            message,
        )
}

/**
 * The JPEG bytes and dimensions produced by image processing.
 *
 * @property data The encoded JPEG bytes.
 * @property width The JPEG width in pixels.
 * @property height The JPEG height in pixels.
 */
internal data class JpegImage(
    val data: ByteArray,
    val width: Int,
    val height: Int,
)

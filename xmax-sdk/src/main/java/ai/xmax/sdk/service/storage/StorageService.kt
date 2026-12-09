//
//  StorageService.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.service.storage

import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.XmaxLogger
import ai.xmax.sdk.foundation.media.image.ImageManager
import ai.xmax.sdk.foundation.media.image.JpegImage
import ai.xmax.sdk.foundation.storage.DownloadedFile
import ai.xmax.sdk.foundation.storage.StorageConfiguration
import ai.xmax.sdk.foundation.storage.StorageCredential
import ai.xmax.sdk.foundation.storage.StorageManaging
import ai.xmax.sdk.foundation.storage.StorageProgressListener
import ai.xmax.sdk.foundation.storage.StorageSource
import ai.xmax.sdk.foundation.storage.StoredFile
import ai.xmax.sdk.foundation.storage.TemporaryStorageConfiguration
import ai.xmax.sdk.service.network.ApiServicing
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import java.io.File
import java.net.URI
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The maximum pixel area for a compressed image upload.
 */
private const val IMAGE_UPLOAD_MAX_PIXELS = 1_080 * 1_920

/**
 * The Android JPEG encoder quality for image uploads.
 */
private const val IMAGE_UPLOAD_JPEG_QUALITY = 90

/**
 * Coordinates media transfers, temporary credentials, and image safety checks.
 *
 * @property apiService The server API client.
 * @property storageManager The object storage transport.
 */
internal class StorageService(
    private val apiService: ApiServicing,
    private val storageManager: StorageManaging,
) : StorageServicing {

    /**
     * Uploads encoded image data.
     *
     * @param data Encoded image file bytes.
     * @param safetyCheck Whether to check image content after upload.
     * @param compression Whether to resize and encode as JPEG.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    override suspend fun uploadImage(
        data: ByteArray,
        safetyCheck: Boolean,
        compression: Boolean,
        progress: StorageProgressListener?,
    ): StoredFile = upload(
        StorageSource.Bytes(data),
        MediaType.IMAGE,
        safetyCheck,
        progress,
        encodeImageAsJpeg = compression,
    )

    /**
     * Uploads a local image file.
     *
     * @param file A readable local file.
     * @param safetyCheck Whether to check image content after upload.
     * @param compression Whether to resize and encode as JPEG.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    override suspend fun uploadImage(
        file: File,
        safetyCheck: Boolean,
        compression: Boolean,
        progress: StorageProgressListener?,
    ): StoredFile = upload(
        StorageSource.LocalFile(file),
        MediaType.IMAGE,
        safetyCheck,
        progress,
        encodeImageAsJpeg = compression,
    )

    /**
     * Uploads encoded video data.
     *
     * @param data Encoded video file bytes.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    override suspend fun uploadVideo(
        data: ByteArray,
        progress: StorageProgressListener?,
    ): StoredFile = upload(
        StorageSource.Bytes(data),
        MediaType.VIDEO,
        false,
        progress,
    )

    /**
     * Uploads a local video file.
     *
     * @param file A readable local file.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    override suspend fun uploadVideo(
        file: File,
        progress: StorageProgressListener?,
    ): StoredFile = upload(
        StorageSource.LocalFile(file),
        MediaType.VIDEO,
        false,
        progress,
    )

    /**
     * Downloads a remote image to a local file.
     *
     * The existing destination is retained on failure.
     *
     * @param remoteUrl The HTTP or HTTPS URL to download.
     * @param destination The destination file replaced after a successful download.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The downloaded file and actual byte count.
     */
    override suspend fun downloadImage(
        remoteUrl: String,
        destination: File,
        progress: StorageProgressListener?,
    ): DownloadedFile = download(
        remoteUrl,
        destination,
        progress,
    )

    /**
     * Downloads a remote video to a local file.
     *
     * The existing destination is retained on failure.
     *
     * @param remoteUrl The HTTP or HTTPS URL to download.
     * @param destination The destination file replaced after a successful download.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The downloaded file and actual byte count.
     */
    override suspend fun downloadVideo(
        remoteUrl: String,
        destination: File,
        progress: StorageProgressListener?,
    ): DownloadedFile = download(
        remoteUrl,
        destination,
        progress,
    )

    /**
     * Uploads media with a MIME type derived from the selected encoding or source.
     *
     * @param source The local file or bytes to upload.
     * @param mediaType The permitted upload media type.
     * @param checksSafety Whether to check image safety after upload.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @param encodeImageAsJpeg Whether to resize and encode the image before transfer.
     * @return The uploaded URL, object key, and entity tag.
     */
    private suspend fun upload(
        source: StorageSource,
        mediaType: MediaType,
        checksSafety: Boolean,
        progress: StorageProgressListener?,
        encodeImageAsJpeg: Boolean = false,
    ): StoredFile {
        val startedAt = System.nanoTime()
        return try {
            validateUploadSource(
                source,
                mediaType,
            )
            val jpeg = if (encodeImageAsJpeg) prepareImage(source) else null
            val uploadSource = jpeg?.let { StorageSource.Bytes(it.data) } ?: source
            val uploadContentType = if (jpeg != null) "image/jpeg" else withContext(Dispatchers.IO) {
                when (mediaType) {
                    MediaType.IMAGE -> ImageUploadContentType.detect(source)
                    MediaType.VIDEO -> VideoUploadContentType.detect(source)
                }
            }

            val resolution = jpeg?.let { formatResolution(
                it.width,
                it.height,
            ) } ?: readResolution(
                source,
                mediaType,
            )
            XmaxLogger.storage.info(
                message = {
                    "开始上传 (Upload Started)\n" +
                        "├─ ${XmaxLogger.localized(
                            "类型：",
                            "Type: ",
                        )}${mediaType.value}\n" +
                        "├─ ${XmaxLogger.localized(
                            "分辨率：",
                            "Resolution: ",
                        )}$resolution\n" +
                        "├─ ${XmaxLogger.localized(
                            "大小：",
                            "Size: ",
                        )}${formatByteCount(uploadSource.byteCount)}\n" +
                        "└─ ${XmaxLogger.localized(
                            "安全检测：",
                            "Safety Check: ",
                        )}$checksSafety"
                },
            )

            val temporary = fetchStorageConfiguration()
            val objectKey = "${temporary.prefix}${System.currentTimeMillis()}_${UUID.randomUUID()}"
            val stored = storageManager.upload(
                source = uploadSource,
                objectKey = objectKey,
                contentType = uploadContentType,
                configuration = temporary.configuration,
                progress = progress,
            )
            val result = if (checksSafety) {
                stored.copy(url = checkImage(stored.url))
            } else {
                stored
            }
            XmaxLogger.storage.info(
                message = {
                    "上传完成 (Upload Completed)\n" +
                        "├─ ${XmaxLogger.localized(
                            "地址：",
                            "URL: ",
                        )}${result.url}\n" +
                        "└─ ${XmaxLogger.localized(
                            "耗时：",
                            "Duration: ",
                        )}${formatDuration(startedAt)}"
                },
            )
            result
        } catch (
            error: kotlinx.coroutines.CancellationException,
        ) {
            throw error
        } catch (
            error: Throwable,
        ) {
            val resolvedError = if (error is XmaxError) {
                error
            } else {
                XmaxError(
                    XmaxErrorCode.UPLOAD_ERROR,
                    error.message ?: "Storage upload failed",
                    cause = error,
                )
            }
            XmaxLogger.storage.error(
                message = {
                    "上传失败 (Upload Failed)\n" +
                        "├─ ${XmaxLogger.localized(
                            "错误码：",
                            "Error Code: ",
                        )}${resolvedError.code}\n" +
                        "├─ ${XmaxLogger.localized(
                            "原因：",
                            "Reason: ",
                        )}${resolvedError.message}\n" +
                        "└─ ${XmaxLogger.localized(
                            "耗时：",
                            "Duration: ",
                        )}${formatDuration(startedAt)}"
                },
            )
            throw resolvedError
        }
    }

    /**
     * Prepares a JPEG from the original upload input on the I/O dispatcher.
     *
     * @param source The encoded image bytes or local image file.
     * @return The JPEG to upload and its output dimensions.
     */
    private suspend fun prepareImage(
        source: StorageSource,
    ): JpegImage = withContext(Dispatchers.IO) {
        ImageManager().encodeJpeg(
            openStream = {
                when (source) {
                    is StorageSource.Bytes -> source.data.inputStream()
                    is StorageSource.LocalFile -> source.file.inputStream()
                }
            },
            maximumPixels = IMAGE_UPLOAD_MAX_PIXELS,
            quality = IMAGE_UPLOAD_JPEG_QUALITY,
        )
    }

    /**
     * Downloads media of the requested type and returns local file metadata.
     *
     * @param remoteUrl The HTTP or HTTPS URL to download.
     * @param destination The destination file replaced after a successful download.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The downloaded file and actual byte count.
     */
    private suspend fun download(
        remoteUrl: String,
        destination: File,
        progress: StorageProgressListener?,
    ): DownloadedFile {
        if (!isHttpUrl(remoteUrl)) {
            throw XmaxError(
                XmaxErrorCode.INVALID_CONFIGURATION,
                "Invalid download URL",
            )
        }

        if (destination.path.isBlank()) {
            throw XmaxError(
                XmaxErrorCode.INVALID_CONFIGURATION,
                "Download destination path cannot be empty",
            )
        }

        return storageManager.download(
            remoteUrl,
            destination,
            progress,
        )
    }

    /**
     * Requests temporary storage credentials and an object prefix.
     *
     * @return The temporary credentials, storage configuration, and permitted object prefix.
     */
    private suspend fun fetchStorageConfiguration(): TemporaryStorageConfiguration {
        val value = apiService.get("/cos/sts")
        val credentials = value.optJSONObject("credentials")
            ?: throw invalidCredentialPayload()
        val bucket = value.requiredNonEmptyString("bucket")
        val region = value.requiredNonEmptyString("region")
        val endpoint = value.requiredString("endpoint")
        val prefix = value.requiredString("prefix")
        return TemporaryStorageConfiguration(
            prefix = prefix,
            configuration = StorageConfiguration(
                bucket = bucket,
                region = region,
                endpoint = endpoint,
                credential = StorageCredential(
                    accessKeyId = credentials.requiredNonEmptyString("accessKeyId"),
                    secretAccessKey = credentials.requiredNonEmptyString("secretAccessKey"),
                    sessionToken = credentials.requiredNonEmptyString("sessionToken"),
                ),
            ),
        )
    }

    /**
     * Checks image content safety, throwing an unsafe-image error if rejected.
     *
     * @param url The resource or request URL.
     * @return The image URL after successful safety validation.
     */
    private suspend fun checkImage(
        url: String,
    ): String {
        val value = apiService.post(
            "/cos/image/check",
            JSONObject().put(
                "url",
                url,
            ),
        )
        val safe = value.opt("safe")
        if (safe !is Boolean) {
            throw XmaxError(
                XmaxErrorCode.API_ERROR,
                "Invalid image safety check payload",
            )
        }

        if (!safe) {
            throw XmaxError(
                XmaxErrorCode.UNSAFE_IMAGE,
                "The image did not pass the safety check",
            )
        }

        return value.optString("url").takeIf(::isHttpUrl)
            ?: throw XmaxError(
                XmaxErrorCode.API_ERROR,
                "Invalid image safety check payload",
            )
    }

    /**
     * Validates that the upload source has bytes or references an existing file.
     *
     * @param source The local file or bytes to upload.
     * @param mediaType The media type used to describe invalid input.
     */
    private fun validateUploadSource(
        source: StorageSource,
        mediaType: MediaType,
    ) {
        when (source) {
            is StorageSource.Bytes -> if (source.data.isEmpty()) {
                throw XmaxError(
                    XmaxErrorCode.INVALID_CONFIGURATION,
                    "${mediaType.label} data cannot be empty",
                )
            }
            is StorageSource.LocalFile -> if (!source.file.isFile) {
                throw XmaxError(
                    XmaxErrorCode.INVALID_CONFIGURATION,
                    "${mediaType.label} file path must reference an existing file",
                )
            }
        }
    }

    /**
     * Checks whether a URL uses HTTP or HTTPS.
     *
     * @param value The text to normalize, validate, or display.
     * @return True for HTTP or HTTPS URLs.
     */
    private fun isHttpUrl(
        value: String,
    ): Boolean = try {
        val uri = URI(value.trim())
        (uri.scheme.equals(
            "http",
            true,
        ) || uri.scheme.equals(
            "https",
            true,
        )) && !uri.host.isNullOrBlank()
    } catch (
        _: Exception,
    ) {
        false
    }

    /**
     * Reads a required string, throwing a response-data error when absent.
     *
     * @param key The JSON field name.
     * @return The required string value.
     */
    private fun JSONObject.requiredString(
        key: String,
    ): String {
        val value = opt(key)
        if (value !is String) throw invalidCredentialPayload()

        return value.trim()
    }

    /**
     * Reads a required nonempty string.
     *
     * @param key The JSON field name.
     * @return The required nonempty string value.
     */
    private fun JSONObject.requiredNonEmptyString(
        key: String,
    ): String =
        requiredString(key).takeIf { it.isNotEmpty() } ?: throw invalidCredentialPayload()

    /**
     * Creates an error for incomplete temporary storage credentials.
     */
    private fun invalidCredentialPayload(): XmaxError =
        XmaxError(
            XmaxErrorCode.API_ERROR,
            "Invalid storage credential payload",
        )

    /**
     * Reads uploaded media resolution for logging.
     *
     * @param source The local file or bytes to upload.
     * @param mediaType The permitted upload media type.
     * @return The media resolution description.
     */
    private suspend fun readResolution(
        source: StorageSource,
        mediaType: MediaType,
    ): String =
        withContext(Dispatchers.IO) {
            runCatching {
                when (mediaType) {
                    MediaType.IMAGE -> readImageResolution(source)
                    MediaType.VIDEO -> readVideoResolution(source)
                }
            }.getOrDefault("--")
        }

    /**
     * Reads uploaded image resolution for logging.
     *
     * @param source The local file or bytes to upload.
     * @return The image resolution description.
     */
    private fun readImageResolution(
        source: StorageSource,
    ): String {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        when (source) {
            is StorageSource.Bytes -> BitmapFactory.decodeByteArray(
                source.data,
                0,
                source.data.size,
                options,
            )
            is StorageSource.LocalFile -> BitmapFactory.decodeFile(
                source.file.path,
                options,
            )
        }

        return formatResolution(
            options.outWidth,
            options.outHeight,
        )
    }

    /**
     * Reads uploaded video resolution for logging.
     *
     * @param source The local file or bytes to upload.
     * @return The video resolution description.
     */
    private fun readVideoResolution(
        source: StorageSource,
    ): String {
        val file = (source as? StorageSource.LocalFile)?.file ?: return "--"
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.path)
            val width = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH,
            )?.toIntOrNull() ?: return "--"
            val height = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT,
            )?.toIntOrNull() ?: return "--"
            val rotation = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION,
            )?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) {
                formatResolution(
                    height,
                    width,
                )
            } else {
                formatResolution(
                    width,
                    height,
                )
            }
        } finally {
            retriever.release()
        }
    }

    /**
     * Formats width and height as a resolution.
     *
     * @param width The frame width, in pixels.
     * @param height The frame height, in pixels.
     * @return The formatted dimensions.
     */
    private fun formatResolution(
        width: Int,
        height: Int,
    ): String =
        if (width > 0 && height > 0) "$width × $height" else "--"

    /**
     * Formats a byte count in human-readable units.
     *
     * @param byteCount The size, in bytes.
     * @return The byte count with its size unit.
     */
    private fun formatByteCount(
        byteCount: Long,
    ): String {
        val count = byteCount.toDouble()
        return when {
            byteCount < 1_024L -> "$byteCount B"
            byteCount < 1_024L * 1_024L -> String.format(
                Locale.US,
                "%.1f KB",
                count / 1_024.0,
            )
            byteCount < 1_024L * 1_024L * 1_024L ->
                String.format(
                    Locale.US,
                    "%.2f MB",
                    count / (1_024.0 * 1_024.0),
                )
            else -> String.format(
                Locale.US,
                "%.2f GB",
                count / (1_024.0 * 1_024.0 * 1_024.0),
            )
        }
    }

    /**
     * Formats elapsed time from a start timestamp for logging.
     *
     * @param startedAt The monotonic operation start time, in nanoseconds.
     * @return The duration with its time unit.
     */
    private fun formatDuration(
        startedAt: Long,
    ): String {
        val milliseconds = (System.nanoTime() - startedAt) / 1_000_000L
        return if (milliseconds < 1_000L) {
            "$milliseconds ms"
        } else {
            String.format(
                Locale.US,
                "%.2f s",
                milliseconds / 1_000.0,
            )
        }
    }

    /**
     * The image or video types accepted by storage services.
     *
     * @property value The string representation used for configuration or display.
     * @property label The readable name used in logs or errors.
     */
    private enum class MediaType(
        val value: String,
        val label: String,
    ) {

        /**
         * A still image.
         */
        IMAGE(
            "image",
            "Image",
        ),

        /**
         * A local video.
         */
        VIDEO(
            "video",
            "Video",
        ),
    }
}

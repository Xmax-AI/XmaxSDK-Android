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
     * @param fileName The filename, including its extension, used to form the object name.
     * @param contentType The media MIME type.
     * @param safetyCheck Whether to check image content after upload.
     * @param compression Whether to resize and encode as JPEG.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    override suspend fun uploadImage(
        data: ByteArray,
        fileName: String,
        contentType: String,
        safetyCheck: Boolean,
        compression: Boolean,
        progress: StorageProgressListener?,
    ): StoredFile = upload(
        StorageSource.Bytes(data),
        fileName,
        contentType,
        MediaType.IMAGE,
        safetyCheck,
        progress,
        encodeImageAsJpeg = compression,
    )

    /**
     * Uploads a local image file.
     *
     * @param file A readable local file.
     * @param contentType The media MIME type, or null to infer it from the extension.
     * @param safetyCheck Whether to check image content after upload.
     * @param compression Whether to resize and encode as JPEG.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    override suspend fun uploadImage(
        file: File,
        contentType: String?,
        safetyCheck: Boolean,
        compression: Boolean,
        progress: StorageProgressListener?,
    ): StoredFile = upload(
        StorageSource.LocalFile(file),
        file.name,
        contentType ?: inferImageContentType(file.name),
        MediaType.IMAGE,
        safetyCheck,
        progress,
        encodeImageAsJpeg = compression,
    )

    /**
     * Uploads encoded video data.
     *
     * @param data Encoded video file bytes.
     * @param fileName The filename, including its extension, used to form the object name.
     * @param contentType The media MIME type.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    override suspend fun uploadVideo(
        data: ByteArray,
        fileName: String,
        contentType: String,
        progress: StorageProgressListener?,
    ): StoredFile = upload(
        StorageSource.Bytes(data),
        fileName,
        contentType,
        MediaType.VIDEO,
        false,
        progress,
    )

    /**
     * Uploads a local video file.
     *
     * @param file A readable local file.
     * @param contentType The media MIME type, or null to infer it from the extension.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    override suspend fun uploadVideo(
        file: File,
        contentType: String?,
        progress: StorageProgressListener?,
    ): StoredFile = upload(
        StorageSource.LocalFile(file),
        file.name,
        contentType ?: inferVideoContentType(file.name),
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
     * Validates and uploads media, with optional JPEG encoding and content safety checks for images.
     *
     * @param source The local file or bytes to upload.
     * @param fileName The filename, including its extension, used to form the object name.
     * @param contentType The media MIME type.
     * @param mediaType The permitted upload media type.
     * @param checksSafety Whether to check image safety after upload.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @param encodeImageAsJpeg Whether to resize and encode the image before transfer.
     * @return The uploaded URL, object key, and entity tag.
     */
    private suspend fun upload(
        source: StorageSource,
        fileName: String,
        contentType: String,
        mediaType: MediaType,
        checksSafety: Boolean,
        progress: StorageProgressListener?,
        encodeImageAsJpeg: Boolean = false,
    ): StoredFile {
        val startedAt = System.nanoTime()
        return try {
            val safeName = validateUpload(
                source,
                fileName,
                contentType,
                mediaType,
            )
            val jpeg = if (encodeImageAsJpeg) prepareImage(source) else null
            val uploadSource = jpeg?.let { StorageSource.Bytes(it.data) } ?: source
            val uploadName = if (jpeg != null) "${safeName.substringBeforeLast('.')}.jpg" else safeName
            val uploadContentType = if (jpeg != null) "image/jpeg" else contentType.trim()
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
            val objectKey = "${temporary.prefix}${System.currentTimeMillis()}_" +
                "${UUID.randomUUID().toString().lowercase()}_$uploadName"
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
     * Validates upload data, filename, and media type, returning a usable object name.
     *
     * @param source The local file or bytes to upload.
     * @param fileName The filename, including its extension, used to form the object name.
     * @param contentType The media MIME type.
     * @param mediaType The permitted upload media type.
     * @return The validated filename.
     */
    private fun validateUpload(
        source: StorageSource,
        fileName: String,
        contentType: String,
        mediaType: MediaType,
    ): String {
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

        if (!contentType.trim().lowercase().startsWith("${mediaType.value}/")) {
            throw XmaxError(
                XmaxErrorCode.INVALID_CONFIGURATION,
                "${mediaType.label} content type must begin with ${mediaType.value}/",
            )
        }

        val safeName = sanitizeFileName(fileName)
        if (safeName.isEmpty()) {
            throw XmaxError(
                XmaxErrorCode.INVALID_CONFIGURATION,
                "${mediaType.label} file name cannot be empty",
            )
        }

        return safeName
    }

    /**
     * Infers an image MIME type from its extension.
     *
     * @param fileName The filename, including its extension, used to form the object name.
     * @return The MIME type for the image extension.
     */
    private fun inferImageContentType(
        fileName: String,
    ): String = inferContentType(
        fileName,
        mapOf(
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "jpe" to "image/jpeg",
            "png" to "image/png",
            "gif" to "image/gif",
            "webp" to "image/webp",
            "heic" to "image/heic",
            "heif" to "image/heif",
            "bmp" to "image/bmp",
            "svg" to "image/svg+xml",
            "tif" to "image/tiff",
            "tiff" to "image/tiff",
            "avif" to "image/avif",
        ),
        "image",
    )

    /**
     * Infers a video MIME type from its extension.
     *
     * @param fileName The filename, including its extension, used to form the object name.
     * @return The MIME type for the video extension.
     */
    private fun inferVideoContentType(
        fileName: String,
    ): String = inferContentType(
        fileName,
        mapOf(
            "mp4" to "video/mp4",
            "mov" to "video/quicktime",
            "m4v" to "video/x-m4v",
            "webm" to "video/webm",
            "avi" to "video/x-msvideo",
            "mkv" to "video/x-matroska",
            "3gp" to "video/3gpp",
            "3g2" to "video/3gpp2",
            "ts" to "video/mp2t",
        ),
        "video",
    )

    /**
     * Infers a media MIME type using the allowed extension mapping.
     *
     * @param fileName The filename, including its extension, used to form the object name.
     * @param types The permitted filename extensions and MIME types.
     * @param mediaType The permitted upload media type.
     * @return The MIME type corresponding to an allowed extension.
     */
    private fun inferContentType(
        fileName: String,
        types: Map<String, String>,
        mediaType: String,
    ): String {
        val extension = fileName.substringAfterLast(
            '.',
            "",
        ).lowercase()
        return types[extension] ?: throw XmaxError(
            XmaxErrorCode.INVALID_CONFIGURATION,
            "Unable to infer $mediaType content type from file extension",
        )
    }

    /**
     * Replaces invalid filename characters with underscores and strips invalid surrounding separators.
     *
     * @param value The text to normalize, validate, or display.
     * @return A storage filename without directory components.
     */
    private fun sanitizeFileName(
        value: String,
    ): String = value.trim()
        .replace(
            Regex("[^\\p{L}\\p{N}._-]"),
            "_",
        )
        .replace(
            Regex("_+"),
            "_",
        )
        .trim { it == '.' || it == '_' || it == '-' }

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

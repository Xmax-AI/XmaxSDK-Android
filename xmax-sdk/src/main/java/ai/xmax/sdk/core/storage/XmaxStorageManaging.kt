//
//  XmaxStorageManaging.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

import java.io.File

/**
 * An interface for uploading and downloading media files.
 *
 * Suspending calls return transfer results or throw failures. Cancellation propagates to the
 * transfer. Progress arrives on the transfer thread; your app must dispatch UI updates to the main
 * thread. Downloads preserve the existing destination on failure; concurrent writes to the same
 * destination are rejected.
 *
 * Image uploads default to JPEG quality 90 and scale down proportionally when the pixel area exceeds
 * 1080 × 1920. The encoder composites transparency onto white. Set `compression = false` to upload
 * the original image, including its original format and dimensions.
 *
 * Set `safetyCheck` on image uploads to verify content after transfer. The upload call returns
 * the checked URL on success and throws [XmaxErrorCode.UNSAFE_IMAGE] if the image is rejected.
 */
public interface XmaxStorageManaging {

    /**
     * Uploads encoded image data.
     *
     * @param data Encoded image file bytes.
     * @param fileName The filename, including its extension, used to form the object name.
     * @param contentType The media MIME type.
     * @param safetyCheck Whether to check image content after upload. Defaults to false.
     * @param compression Whether to resize and encode as JPEG. Defaults to true.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    public suspend fun uploadImage(
        data: ByteArray,
        fileName: String,
        contentType: String,
        safetyCheck: Boolean = false,
        compression: Boolean = true,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxUploadedFile

    /**
     * Uploads a local image file.
     *
     * @param file A readable local file.
     * @param contentType The media MIME type, or null to infer it from the extension.
     * @param safetyCheck Whether to check image content after upload. Defaults to false.
     * @param compression Whether to resize and encode as JPEG. Defaults to true.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    public suspend fun uploadImage(
        file: File,
        contentType: String? = null,
        safetyCheck: Boolean = false,
        compression: Boolean = true,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxUploadedFile

    /**
     * Uploads an image from a local file path.
     *
     * @param filePath A readable local file path.
     * @param contentType The media MIME type, or null to infer it from the extension.
     * @param safetyCheck Whether to check image content after upload. Defaults to false.
     * @param compression Whether to resize and encode as JPEG. Defaults to true.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    public suspend fun uploadImage(
        filePath: String,
        contentType: String? = null,
        safetyCheck: Boolean = false,
        compression: Boolean = true,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxUploadedFile

    /**
     * Uploads encoded video data.
     *
     * @param data Encoded video file bytes.
     * @param fileName The filename, including its extension, used to form the object name.
     * @param contentType The media MIME type.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    public suspend fun uploadVideo(
        data: ByteArray,
        fileName: String,
        contentType: String,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxUploadedFile

    /**
     * Uploads a local video file.
     *
     * @param file A readable local file.
     * @param contentType The media MIME type, or null to infer it from the extension.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    public suspend fun uploadVideo(
        file: File,
        contentType: String? = null,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxUploadedFile

    /**
     * Uploads a video from a local file path.
     *
     * @param filePath A readable local file path.
     * @param contentType The media MIME type, or null to infer it from the extension.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    public suspend fun uploadVideo(
        filePath: String,
        contentType: String? = null,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxUploadedFile

    /**
     * Downloads an image to the specified local file.
     *
     * @param remoteUrl The HTTP or HTTPS URL to download.
     * @param destination The destination file replaced after a successful download.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The downloaded local path and actual byte count.
     */
    public suspend fun downloadImage(
        remoteUrl: String,
        destination: File,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxDownloadedFile

    /**
     * Downloads an image to the specified local file.
     *
     * @param remoteUrl The HTTP or HTTPS URL to download.
     * @param destinationPath The destination path replaced after a successful download.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The downloaded local path and actual byte count.
     */
    public suspend fun downloadImage(
        remoteUrl: String,
        destinationPath: String,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxDownloadedFile

    /**
     * Downloads a video to the specified local file.
     *
     * @param remoteUrl The HTTP or HTTPS URL to download.
     * @param destination The destination file replaced after a successful download.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The downloaded local path and actual byte count.
     */
    public suspend fun downloadVideo(
        remoteUrl: String,
        destination: File,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxDownloadedFile

    /**
     * Downloads a video to the specified local file.
     *
     * @param remoteUrl The HTTP or HTTPS URL to download.
     * @param destinationPath The destination path replaced after a successful download.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The downloaded local path and actual byte count.
     */
    public suspend fun downloadVideo(
        remoteUrl: String,
        destinationPath: String,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxDownloadedFile
}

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
 */
public interface XmaxStorageManaging {

    /**
     * Uploads encoded image data.
     *
     * JPEG compression caps the pixel area at 1080 × 1920, preserves aspect ratio, and uses
     * quality 90 with transparency composited onto white.
     *
     * @param data Encoded image file bytes. Keep the bytes unchanged until the call completes.
     * @param safetyCheck Whether to verify the uploaded image and return the checked URL.
     * @param compression Whether to encode as JPEG. Set to false to upload the original bytes
     * with the MIME type detected from the image header.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     * @throws XmaxError With [XmaxErrorCode.MEDIA_ERROR] for an unrecognized image format or
     * [XmaxErrorCode.UNSAFE_IMAGE] if the safety check rejects the image.
     */
    public suspend fun uploadImage(
        data: ByteArray,
        safetyCheck: Boolean = false,
        compression: Boolean = true,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxUploadedFile

    /**
     * Uploads a local image file.
     *
     * @param file A readable local file.
     * @param safetyCheck Whether to verify the uploaded image and return the checked URL.
     * @param compression Whether to encode as JPEG. Set to false to upload the original bytes
     * with the MIME type detected from the image header.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    public suspend fun uploadImage(
        file: File,
        safetyCheck: Boolean = false,
        compression: Boolean = true,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxUploadedFile

    /**
     * Uploads an image from a local file path.
     *
     * @param filePath A readable local file path.
     * @param safetyCheck Whether to verify the uploaded image and return the checked URL.
     * @param compression Whether to encode as JPEG. Set to false to upload the original bytes
     * with the MIME type detected from the image header.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    public suspend fun uploadImage(
        filePath: String,
        safetyCheck: Boolean = false,
        compression: Boolean = true,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxUploadedFile

    /**
     * Uploads encoded video data.
     *
     * The MIME type is detected from the video container.
     *
     * @param data Encoded video file bytes. Keep the bytes unchanged until the call completes.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     * @throws XmaxError With [XmaxErrorCode.MEDIA_ERROR] for an unrecognized video container.
     */
    public suspend fun uploadVideo(
        data: ByteArray,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxUploadedFile

    /**
     * Uploads a local video file.
     *
     * @param file A readable local file.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    public suspend fun uploadVideo(
        file: File,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxUploadedFile

    /**
     * Uploads a video from a local file path.
     *
     * @param filePath A readable local file path.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The uploaded URL, object key, and entity tag.
     */
    public suspend fun uploadVideo(
        filePath: String,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxUploadedFile

    /**
     * Downloads an image to the specified local file.
     *
     * @param remoteUrl The HTTP or HTTPS URL to download.
     * @param destination The file replaced after a successful download. Each concurrent download
     * requires a separate destination.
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
     * @param destinationPath The file path replaced after a successful download. Each concurrent
     * download requires a separate destination.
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
     * @param destination The file replaced after a successful download. Each concurrent download
     * requires a separate destination.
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
     * @param destinationPath The file path replaced after a successful download. Each concurrent
     * download requires a separate destination.
     * @param progress The transferred-byte and total-byte callback, or null to omit progress.
     * @return The downloaded local path and actual byte count.
     */
    public suspend fun downloadVideo(
        remoteUrl: String,
        destinationPath: String,
        progress: XmaxStorageProgressListener? = null,
    ): XmaxDownloadedFile
}

//
//  StorageImageUploadTest.kt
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
import ai.xmax.sdk.XmaxStorageManager
import ai.xmax.sdk.foundation.storage.DownloadedFile
import ai.xmax.sdk.foundation.storage.StorageConfiguration
import ai.xmax.sdk.foundation.storage.StorageManaging
import ai.xmax.sdk.foundation.storage.StorageProgressListener
import ai.xmax.sdk.foundation.storage.StorageSource
import ai.xmax.sdk.foundation.storage.StoredFile
import ai.xmax.sdk.service.network.ApiMethod
import ai.xmax.sdk.service.network.ApiServicing
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * Verifies the actual Android image encoder through the public storage upload overloads.
 */
@RunWith(AndroidJUnit4::class)
class StorageImageUploadTest {

    /**
     * The directory for encoded image fixtures.
     */
    @get:Rule
    val files = TemporaryFolder()

    /**
     * Checks that the area cap permits a wide JPEG and that all overloads transfer its encoded bytes.
     */
    @Test
    fun allOverloadsUploadJpegWithinThePixelAreaLimit() = runBlocking {
        val backend = StorageBackend()
        val storage = XmaxStorageManager(StorageService(backend, backend))
        val file = files.newFile("panorama.png")
        writeImage(
            file,
            4_096,
            1_024,
            Bitmap.CompressFormat.PNG,
            Color.TRANSPARENT,
        )
        val original = file.readBytes()

        val uploads = listOf(
            storage.uploadImage(
                original,
                file.name,
                "image/png",
            ),
            storage.uploadImage(file),
            storage.uploadImage(
                file.path,
                safetyCheck = true,
            ),
        )

        assertEquals(3, backend.uploads.size)
        for (upload in backend.uploads) {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(
                upload,
                0,
                upload.size,
                options,
            )
            assertEquals("image/jpeg", options.outMimeType)
            assertEquals(2_880, options.outWidth)
            assertEquals(720, options.outHeight)
        }
        val jpeg = backend.uploads.first()
        val decoded = BitmapFactory.decodeByteArray(
            jpeg,
            0,
            jpeg.size,
        )
        try {
            assertEquals(Color.WHITE, decoded.getPixel(0, 0))
        } finally {
            decoded.recycle()
        }
        assertTrue(uploads.all { it.objectKey.endsWith("_panorama.jpg") })
        assertEquals(listOf("image/jpeg", "image/jpeg", "image/jpeg"), backend.contentTypes)
        assertEquals(listOf("https://storage.example/${uploads.last().objectKey}"), backend.checkedUrls)
        assertEquals("https://checked.example/panorama.jpg", uploads.last().url)
        assertTrue(original.contentEquals(file.readBytes()))
    }

    /**
     * Checks that a small image is re-encoded at its display dimensions.
     */
    @Test
    fun uploadPreservesSmallImageSizeAndAppliesExifRotation() = runBlocking {
        val backend = StorageBackend()
        val storage = XmaxStorageManager(StorageService(backend, backend))
        val file = files.newFile("portrait.jpeg")
        writeImage(
            file,
            64,
            32,
            Bitmap.CompressFormat.JPEG,
            Color.BLUE,
        )
        ExifInterface(file.absolutePath).apply {
            setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_ROTATE_90.toString(),
            )
            saveAttributes()
        }

        storage.uploadImage(file)

        val jpeg = backend.uploads.single()
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(
            jpeg,
            0,
            jpeg.size,
            options,
        )
        assertEquals(32, options.outWidth)
        assertEquals(64, options.outHeight)
        assertEquals("image/jpeg", options.outMimeType)
    }

    /**
     * Checks that undecodable input fails before requesting upload credentials.
     */
    @Test
    fun invalidImageFailsBeforeAnyNetworkRequest() {
        val backend = StorageBackend()
        val storage = XmaxStorageManager(StorageService(backend, backend))

        val failure = assertThrows(XmaxError::class.java) {
            runBlocking {
                storage.uploadImage(
                    byteArrayOf(1, 2, 3),
                    "broken.png",
                    "image/png",
                )
            }
        }

        assertEquals(XmaxErrorCode.MEDIA_ERROR, failure.code)
        assertEquals(0, backend.credentialRequests)
        assertTrue(backend.uploads.isEmpty())
    }

    /**
     * Writes an encoded bitmap fixture.
     *
     * @param file The destination image file.
     * @param width The fixture width in pixels.
     * @param height The fixture height in pixels.
     * @param format The input image format.
     * @param color The fixture's pixel color.
     */
    private fun writeImage(
        file: File,
        width: Int,
        height: Int,
        format: Bitmap.CompressFormat,
        color: Int,
    ) {
        val bitmap = Bitmap.createBitmap(
            width,
            height,
            Bitmap.Config.ARGB_8888,
        )
        try {
            bitmap.eraseColor(color)
            file.outputStream().use { output ->
                check(bitmap.compress(
                    format,
                    100,
                    output,
                ))
            }
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Captures the uploaded bytes and safety checks without contacting the storage service.
     */
    private class StorageBackend : ApiServicing, StorageManaging {

        /**
         * The bytes submitted for each upload.
         */
        val uploads = mutableListOf<ByteArray>()

        /**
         * The MIME types submitted with the uploaded bytes.
         */
        val contentTypes = mutableListOf<String>()

        /**
         * The generated object URLs sent for review.
         */
        val checkedUrls = mutableListOf<String>()

        /**
         * The number of temporary credential requests.
         */
        var credentialRequests = 0
            private set

        /**
         * Fakes credential issuance and image safety responses.
         *
         * @param method The HTTP method.
         * @param path The service endpoint.
         * @param body The request body, when present.
         * @return A response payload for storage or safety.
         */
        override suspend fun request(
            method: ApiMethod,
            path: String,
            body: JSONObject?,
        ): JSONObject = when (path) {
            "/cos/sts" -> {
                check(method == ApiMethod.GET)
                credentialRequests++
                JSONObject(
                    """
                    {
                      "bucket": "test-bucket",
                      "region": "ap-test",
                      "endpoint": "https://storage.example",
                      "prefix": "images/",
                      "credentials": {
                        "accessKeyId": "id",
                        "secretAccessKey": "key",
                        "sessionToken": "token"
                      }
                    }
                    """.trimIndent(),
                )
            }
            "/cos/image/check" -> {
                check(method == ApiMethod.POST)
                checkedUrls += checkNotNull(body).getString("url")
                JSONObject("""{"safe": true, "url": "https://checked.example/panorama.jpg"}""")
            }
            else -> error("Unexpected API path: $path")
        }

        /**
         * Records the encoded image for inspection.
         *
         * @param source The bytes to upload.
         * @param objectKey The generated object key.
         * @param contentType The MIME type supplied for the upload.
         * @param configuration The temporary storage configuration.
         * @param progress The optional transfer progress listener.
         * @return The object URL and key.
         */
        override suspend fun upload(
            source: StorageSource,
            objectKey: String,
            contentType: String,
            configuration: StorageConfiguration,
            progress: StorageProgressListener?,
        ): StoredFile {
            uploads += (source as StorageSource.Bytes).data
            contentTypes += contentType
            return StoredFile(
                "https://storage.example/$objectKey",
                objectKey,
            )
        }

        /**
         * Rejects downloads in the upload fixture.
         *
         * @param remoteUrl The requested URL.
         * @param destination The destination file.
         * @param progress The optional transfer progress listener.
         */
        override suspend fun download(
            remoteUrl: String,
            destination: File,
            progress: StorageProgressListener?,
        ): DownloadedFile = error("Unexpected download")
    }
}

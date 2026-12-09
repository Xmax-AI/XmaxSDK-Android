//
//  StorageServiceTest.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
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
import java.io.File
import java.util.Base64
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

public class StorageServiceTest {

    /**
     * A one-pixel PNG for testing uploads that preserve the original bytes.
     */
    private val png = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a2s8AAAAASUVORK5CYII=",
    )

    /**
     * Matches generated object names under the temporary credential prefix.
     */
    private val objectKeyPattern = Regex(
        "users/test/\\d+_[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}",
    )

    /**
     * The temporary directory for testing uploads from local files.
     */
    @get:Rule
    public val uploadFiles = TemporaryFolder()

    @Test
    public fun `image upload requests temporary credentials and creates prefixed object key`() = runTest {
        val api = FakeApiService()
        val manager = FakeStorageManager()
        val storage = XmaxStorageManager(StorageService(api, manager))
        val result = storage.uploadImage(
            data = png,
            compression = false,
        )

        assertEquals(listOf("/cos/sts"), api.getPaths)
        assertTrue(api.postPaths.isEmpty())
        assertTrue(objectKeyPattern.matches(manager.objectKey))
        assertEquals("image/png", manager.contentType)
        assertSame(png, (manager.source as StorageSource.Bytes).data)
        assertEquals("test-bucket-123", manager.configuration?.bucket)
        assertEquals(manager.objectKey, result.objectKey)
        assertFalse(result.url.isBlank())
    }

    @Test
    public fun `safe image upload returns checked URL`() = runTest {
        val api = FakeApiService()
        val storage = XmaxStorageManager(StorageService(api, FakeStorageManager()))

        val result = storage.uploadImage(
            data = png,
            safetyCheck = true,
            compression = false,
        )

        assertEquals(listOf("/cos/image/check"), api.postPaths)
        assertEquals("https://checked.example/avatar.png", result.url)
    }

    /**
     * Verifies that local image overloads recognize an extensionless file and forward the safety option.
     */
    @Test
    public fun `image file and path uploads share the optional safety check`() = runTest {
        val api = FakeApiService()
        val manager = FakeStorageManager()
        val storage = XmaxStorageManager(StorageService(api, manager))
        val image = uploadFiles.newFile("avatar").apply { writeBytes(png) }

        storage.uploadImage(
            image,
            compression = false,
        )

        assertEquals("image/png", manager.contentType)
        assertEquals(StorageSource.LocalFile(image), manager.source)
        assertTrue(api.postPaths.isEmpty())

        val checked = storage.uploadImage(
            filePath = image.path,
            safetyCheck = true,
            compression = false,
        )

        assertEquals("image/png", manager.contentType)
        assertEquals(listOf("/cos/image/check"), api.postPaths)
        assertEquals("https://checked.example/avatar.png", checked.url)
    }

    /**
     * Verifies that unrecognized image bytes fail before any credentials are requested.
     */
    @Test
    public fun `image upload with compression disabled requires a recognizable header`() {
        val api = FakeApiService()
        val storage = XmaxStorageManager(StorageService(api, FakeStorageManager()))
        val file = uploadFiles.newFile("broken.png").apply { writeBytes(byteArrayOf(1)) }

        val error = assertThrows(XmaxError::class.java) {
            kotlinx.coroutines.test.runTest {
                storage.uploadImage(
                    file,
                    compression = false,
                )
            }
        }

        assertEquals(XmaxErrorCode.MEDIA_ERROR, error.code)
        assertTrue(api.getPaths.isEmpty())
    }

    /**
     * Verifies that uploads with compression disabled can recognize image types without platform codecs.
     */
    @Test
    public fun `image uploads detect SVG and AVIF from encoded bytes`() = runTest {
        val manager = FakeStorageManager()
        val storage = XmaxStorageManager(StorageService(FakeApiService(), manager))
        val cases = listOf(
            "\uFEFF<?xml version=\"1.0\"?><!-- comment --><svg/>" to "image/svg+xml",
            "\u0000\u0000\u0000\u0018ftypmif1\u0000\u0000\u0000\u0000heicavif" to "image/avif",
        )

        for ((header, type) in cases) {
            val data = header.encodeToByteArray()
            storage.uploadImage(
                data,
                compression = false,
            )

            assertEquals(type, manager.contentType)
            assertSame(data, (manager.source as StorageSource.Bytes).data)
        }
    }

    /**
     * Verifies container detection and byte preservation through the in-memory upload overload.
     */
    @Test
    public fun `video uploads detect the container from the original bytes`() = runTest {
        val manager = FakeStorageManager()
        val storage = XmaxStorageManager(StorageService(FakeApiService(), manager))
        val transportStream = ByteArray(188 * 3).apply {
            for (offset in indices step 188) {
                this[offset] = 0x47
                this[offset + 3] = 0x10
            }
        }
        val containers = listOf(
            isoVideoHeader("isom") to "video/mp4",
            isoVideoHeader("qt  ") to "video/quicktime",
            isoVideoHeader("M4V ") to "video/x-m4v",
            isoVideoHeader("3gp6") to "video/3gpp",
            isoVideoHeader("3g2a") to "video/3gpp2",
            "RIFF\u0004\u0000\u0000\u0000AVI ".toByteArray(Charsets.ISO_8859_1) to "video/x-msvideo",
            "\u001aE\u00df\u00a3\u008bB\u0086\u0081\u0001B\u0082\u0084webm"
                .toByteArray(Charsets.ISO_8859_1) to "video/webm",
            "\u001aE\u00df\u00a3\u008fB\u0086\u0081\u0001B\u0082\u0088matroska"
                .toByteArray(Charsets.ISO_8859_1) to "video/x-matroska",
            transportStream to "video/mp2t",
        )

        for ((data, type) in containers) {
            val result = storage.uploadVideo(data)
            assertEquals(type, manager.contentType)
            assertTrue(objectKeyPattern.matches(result.objectKey))
            assertSame(data, (manager.source as StorageSource.Bytes).data)
        }
    }

    /**
     * Verifies container detection without a file extension and progress through both file overloads.
     */
    @Test
    public fun `video file and path uploads share the same transfer behavior`() = runTest {
        val api = FakeApiService()
        val manager = FakeStorageManager()
        val storage = XmaxStorageManager(StorageService(api, manager))
        val video = uploadFiles.newFile("clip").apply { writeBytes(isoVideoHeader("isom")) }
        val progress = mutableListOf<Float>()

        val fileResult = storage.uploadVideo(video) { progress += it.fractionCompleted }
        val pathResult = storage.uploadVideo(video.path) { progress += it.fractionCompleted }

        assertEquals("video/mp4", manager.contentType)
        assertEquals(StorageSource.LocalFile(video), manager.source)
        assertTrue(objectKeyPattern.matches(fileResult.objectKey))
        assertTrue(objectKeyPattern.matches(pathResult.objectKey))
        assertFalse(fileResult.objectKey == pathResult.objectKey)
        assertEquals(listOf(1f, 1f), progress)
        assertTrue(api.postPaths.isEmpty())
    }

    /**
     * Verifies that an ISO image is rejected even when its header also declares a generic media brand.
     */
    @Test
    public fun `video upload rejects non-video containers before requesting credentials`() {
        val api = FakeApiService()
        val storage = XmaxStorageManager(StorageService(api, FakeStorageManager()))
        val file = uploadFiles.newFile("image.mp4").apply { writeBytes(isoVideoHeader("heic")) }

        val error = assertThrows(XmaxError::class.java) {
            kotlinx.coroutines.test.runTest {
                storage.uploadVideo(file)
            }
        }

        assertEquals(XmaxErrorCode.MEDIA_ERROR, error.code)
        assertTrue(api.getPaths.isEmpty())
    }

    /**
     * Builds an ISO media file type box for MIME detection tests.
     *
     * @param brand The major brand to declare.
     * @return The test file type box.
     */
    private fun isoVideoHeader(
        brand: String,
    ): ByteArray = "\u0000\u0000\u0000\u0014ftyp$brand\u0000\u0000\u0000\u0000isom"
        .toByteArray(Charsets.ISO_8859_1)
}

private class FakeApiService : ApiServicing {
    val getPaths = mutableListOf<String>()
    val postPaths = mutableListOf<String>()

    override suspend fun request(
        method: ApiMethod,
        path: String,
        body: JSONObject?,
    ): JSONObject = when (method) {
        ApiMethod.GET -> {
            getPaths += path
            JSONObject()
                .put("bucket", "test-bucket-123")
                .put("region", "ap-test")
                .put("endpoint", "https://cos.ap-test.myqcloud.com")
                .put("prefix", "users/test/")
                .put(
                    "credentials",
                    JSONObject()
                        .put("accessKeyId", "temporary-id")
                        .put("secretAccessKey", "temporary-secret")
                        .put("sessionToken", "temporary-token"),
                )
        }
        ApiMethod.POST -> {
            postPaths += path
            JSONObject()
                .put("safe", true)
                .put("url", "https://checked.example/avatar.png")
        }
        ApiMethod.PUT, ApiMethod.DELETE -> error("Unexpected API method: $method")
    }
}

private class FakeStorageManager : StorageManaging {
    var source: StorageSource? = null
    var objectKey: String = ""
    var contentType: String = ""
    var configuration: StorageConfiguration? = null

    override suspend fun upload(
        source: StorageSource,
        objectKey: String,
        contentType: String,
        configuration: StorageConfiguration,
        progress: StorageProgressListener?,
    ): StoredFile {
        this.source = source
        this.objectKey = objectKey
        this.contentType = contentType
        this.configuration = configuration
        progress?.onProgress(
            1L,
            1L,
        )
        return StoredFile(
            url = "https://storage.example/$objectKey",
            objectKey = objectKey,
            etag = "etag",
        )
    }

    override suspend fun download(
        remoteUrl: String,
        destination: File,
        progress: StorageProgressListener?,
    ): DownloadedFile = DownloadedFile(destination, 0L)
}

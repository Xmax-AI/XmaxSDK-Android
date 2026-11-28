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
     * The temporary directory for testing uploads from local files.
     */
    @get:Rule
    public val uploadFiles = TemporaryFolder()

    @Test
    public fun `image upload requests temporary credentials and creates prefixed object key`() = runTest {
        val api = FakeApiService()
        val manager = FakeStorageManager()
        val storage = XmaxStorageManager(StorageService(api, manager))
        val image = byteArrayOf(1, 2, 3)

        val result = storage.uploadImage(
            data = image,
            fileName = "hello world.jpg",
            contentType = "image/jpeg",
            compression = false,
        )

        assertEquals(listOf("/cos/sts"), api.getPaths)
        assertTrue(api.postPaths.isEmpty())
        assertTrue(manager.objectKey.startsWith("users/test/"))
        assertTrue(manager.objectKey.endsWith("_hello_world.jpg"))
        assertEquals("image/jpeg", manager.contentType)
        assertSame(image, (manager.source as StorageSource.Bytes).data)
        assertEquals("test-bucket-123", manager.configuration?.bucket)
        assertEquals(manager.objectKey, result.objectKey)
        assertFalse(result.url.isBlank())
    }

    @Test
    public fun `safe image upload returns checked URL`() = runTest {
        val api = FakeApiService()
        val storage = XmaxStorageManager(StorageService(api, FakeStorageManager()))

        val result = storage.uploadImage(
            data = byteArrayOf(1),
            fileName = "avatar.png",
            contentType = "image/png",
            safetyCheck = true,
            compression = false,
        )

        assertEquals(listOf("/cos/image/check"), api.postPaths)
        assertEquals("https://checked.example/avatar.png", result.url)
    }

    /**
     * Verifies that local image overloads infer the MIME type and forward the safety option.
     */
    @Test
    public fun `image file and path uploads share the optional safety check`() = runTest {
        val api = FakeApiService()
        val manager = FakeStorageManager()
        val storage = XmaxStorageManager(StorageService(api, manager))
        val image = uploadFiles.newFile("avatar.png").apply { writeBytes(byteArrayOf(1)) }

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
     * Verifies MIME inference and progress delivery through the video file and path overloads.
     */
    @Test
    public fun `video file and path uploads share the same transfer behavior`() = runTest {
        val api = FakeApiService()
        val manager = FakeStorageManager()
        val storage = XmaxStorageManager(StorageService(api, manager))
        val video = uploadFiles.newFile("clip.mp4").apply { writeBytes(byteArrayOf(1)) }
        val progress = mutableListOf<Float>()

        val fileResult = storage.uploadVideo(video) { progress += it.fractionCompleted }
        val pathResult = storage.uploadVideo(video.path) { progress += it.fractionCompleted }

        assertEquals("video/mp4", manager.contentType)
        assertTrue(fileResult.objectKey.endsWith("_clip.mp4"))
        assertTrue(pathResult.objectKey.endsWith("_clip.mp4"))
        assertEquals(listOf(1f, 1f), progress)
        assertTrue(api.postPaths.isEmpty())
    }

    @Test
    public fun `video upload rejects image content type before requesting credentials`() {
        val api = FakeApiService()
        val service = StorageService(api, FakeStorageManager())

        val error = assertThrows(XmaxError::class.java) {
            kotlinx.coroutines.test.runTest {
                service.uploadVideo(
                    data = byteArrayOf(1),
                    fileName = "clip.mp4",
                    contentType = "image/jpeg",
                    progress = null,
                )
            }
        }

        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, error.code)
        assertTrue(api.getPaths.isEmpty())
    }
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

//
//  RealtimeReferenceUploader.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package com.xmax.xlab.modules.xlrealtime

import android.content.Context
import android.net.Uri
import ai.xmax.sdk.XmaxClient
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class RealtimeReferenceUploader(
    context: Context,
    client: XmaxClient,
) {
    private val applicationContext = context.applicationContext
    private val storageManager = client.createStorageManager()

    suspend fun upload(uri: Uri): String = withContext(Dispatchers.IO) {
        val resolver = applicationContext.contentResolver
        val directory = File(applicationContext.cacheDir, "realtime_references").apply {
            check(exists() || mkdirs()) { "无法创建参考图缓存目录" }
        }
        val localFile = File.createTempFile("realtime_reference_", null, directory)

        try {
            resolver.openInputStream(uri)?.use { input ->
                localFile.outputStream().use { output -> input.copyTo(output) }
            } ?: error("无法读取所选参考图")
            storageManager.uploadImage(localFile).url
        } finally {
            localFile.delete()
        }
    }
}

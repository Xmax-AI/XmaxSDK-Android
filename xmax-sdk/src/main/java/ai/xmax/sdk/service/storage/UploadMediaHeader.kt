//
//  UploadMediaHeader.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.service.storage

import ai.xmax.sdk.foundation.storage.StorageSource
import java.io.RandomAccessFile

/**
 * The maximum number of bytes inspected when identifying an upload's media type.
 */
private const val HEADER_LIMIT = 4_096

/**
 * Reads the upload prefix with a one-to-one mapping between bytes and characters.
 *
 * @return The prefix used to match binary signatures and ASCII container fields.
 */
internal fun StorageSource.readUploadHeader(): String = when (this) {
    is StorageSource.Bytes -> String(
        data,
        0,
        minOf(data.size, HEADER_LIMIT),
        Charsets.ISO_8859_1,
    )
    is StorageSource.LocalFile -> RandomAccessFile(file, "r").use { input ->
        val bytes = ByteArray(minOf(input.length(), HEADER_LIMIT.toLong()).toInt())
        input.readFully(bytes)
        bytes.toString(Charsets.ISO_8859_1)
    }
}

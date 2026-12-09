//
//  ImageUploadContentType.kt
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
import ai.xmax.sdk.foundation.storage.StorageSource

/**
 * Identifies the MIME type of encoded images for upload from their file headers.
 */
internal object ImageUploadContentType {

    /**
     * Detects the image type without decoding pixels or reading the rest of a file.
     *
     * @param source The encoded image file or bytes.
     * @return The MIME type corresponding to the image header.
     * @throws XmaxError If the image format is unrecognized.
     */
    fun detect(
        source: StorageSource,
    ): String {
        val header = source.readUploadHeader()

        return when {
            header.startsWith("\u00ff\u00d8\u00ff") -> "image/jpeg"
            header.startsWith("\u0089PNG\r\n\u001a\n") -> "image/png"
            header.startsWith("GIF87a") || header.startsWith("GIF89a") -> "image/gif"
            header.length >= 26 && header.startsWith("BM") -> "image/bmp"
            header.startsWith("II*\u0000") || header.startsWith("MM\u0000*") -> "image/tiff"
            header.length >= 16 && header.startsWith("RIFF") && header.startsWith("WEBP", 8) -> "image/webp"
            header.length >= 16 && header.startsWith("ftyp", 4) -> detectContainerType(header)
            isSvg(header) -> "image/svg+xml"
            else -> null
        } ?: throw XmaxError(
            XmaxErrorCode.MEDIA_ERROR,
            "Unrecognized image format",
        )
    }

    /**
     * Identifies HEIF, HEIC, and AVIF from the file type box's major and compatible brands.
     *
     * @param header The file prefix containing the file type box.
     * @return The image MIME type, or null when the box has no recognized image brand.
     */
    private fun detectContainerType(
        header: String,
    ): String? {
        var boxSize = 0L
        for (index in 0 until 4) {
            boxSize = (boxSize shl 8) or header[index].code.toLong()
        }

        val limit = minOf(boxSize, header.length.toLong()).toInt()
        var type: String? = null
        for (offset in 8..(limit - 4) step 4) {
            if (offset == 12) continue
            when (header.substring(offset, offset + 4)) {
                "avif", "avis" -> return "image/avif"
                "heic", "heix", "hevc", "hevx" -> type = "image/heic"
                "mif1", "msf1" -> if (type == null) type = "image/heif"
            }
        }
        return type
    }

    /**
     * Finds the SVG root element after optional UTF-8 and XML prefixes.
     *
     * @param header The file prefix to inspect.
     * @return Whether the prefix identifies an SVG document.
     */
    private fun isSvg(
        header: String,
    ): Boolean {
        var offset = if (header.startsWith("\u00ef\u00bb\u00bf")) 3 else 0
        while (offset < header.length) {
            while (offset < header.length && header[offset] in " \t\r\n") offset++
            if (offset + 4 < header.length && header.startsWith("<svg", offset) && header[offset + 4] in " \t\r\n/>") {
                return true
            }

            val closing = when {
                header.startsWith("<?xml", offset) -> "?>"
                header.startsWith("<!--", offset) -> "-->"
                header.startsWith("<!DOCTYPE svg", offset) -> ">"
                else -> return false
            }
            val end = header.indexOf(closing, offset)
            if (end < 0) return false
            offset = end + closing.length
        }
        return false
    }
}

//
//  VideoUploadContentType.kt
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
 * Identifies the upload MIME type of supported video containers.
 */
internal object VideoUploadContentType {

    /**
     * Image brands that can appear alongside generic ISO media brands.
     */
    private val imageBrands = setOf("avif", "avis", "heic", "heix", "hevc", "hevx", "mif1", "msf1")

    /**
     * Detects the video container from a bounded header without decoding frames.
     *
     * @param source The encoded video file or bytes.
     * @return The MIME type corresponding to the container.
     * @throws XmaxError If the header does not identify a supported container.
     */
    fun detect(
        source: StorageSource,
    ): String {
        val header = source.readUploadHeader()
        val type = when {
            header.startsWith("\u001aE\u00df\u00a3") -> detectEbmlVideo(header)
            header.startsWith("RIFF") && header.startsWith("AVI ", 8) -> "video/x-msvideo"
            isTransportStream(header, 188, 0) ||
                isTransportStream(header, 192, 4) ||
                isTransportStream(header, 204, 0) -> "video/mp2t"
            else -> detectIsoVideo(header)
        }

        return type ?: throw XmaxError(
            XmaxErrorCode.MEDIA_ERROR,
            "Unrecognized video container",
        )
    }

    /**
     * Finds the ISO media file type box, allowing padding boxes before it.
     *
     * @param header The video file prefix.
     * @return The MIME type of the declared container, or null if none is recognized.
     */
    private fun detectIsoVideo(
        header: String,
    ): String? {
        var offset = 0
        while (offset + 8 <= header.length) {
            var boxSize = 0L
            for (index in offset until offset + 4) {
                boxSize = (boxSize shl 8) or header[index].code.toLong()
            }
            if (boxSize < 8) return null

            when (header.substring(offset + 4, offset + 8)) {
                "ftyp" -> {
                    if (boxSize < 16 || boxSize % 4 != 0L || offset + 16 > header.length) return null
                    val end = minOf(offset + boxSize, header.length.toLong()).toInt()
                    val brands = (offset + 8..end - 4 step 4)
                        .filter { it != offset + 12 }
                        .map { header.substring(it, it + 4) }
                    if (brands.any(imageBrands::contains)) return null
                    if (brands.first() in setOf("M4A ", "M4B ", "M4P ")) return null
                    return brands.firstNotNullOfOrNull(::videoBrandType)
                }
                // Legacy QuickTime files can start with a movie atom or a wide atom before mdat.
                "moov" -> if (boxSize >= 16 && offset + 16 <= header.length) {
                    return "video/quicktime"
                }
                "wide" -> if (boxSize == 8L && header.startsWith("mdat", offset + 12)) {
                    return "video/quicktime"
                }
                "free", "skip" -> Unit
                else -> return null
            }

            if (boxSize > header.length - offset) return null
            offset += boxSize.toInt()
        }
        return null
    }

    /**
     * Maps a major or compatible file brand to the corresponding upload MIME type.
     *
     * @param brand The four-byte code in the file type box.
     * @return The MIME type of the brand, or null if it is unrecognized.
     */
    private fun videoBrandType(
        brand: String,
    ): String? = when (brand) {
        "qt  " -> "video/quicktime"
        "M4V ", "M4VH", "M4VP" -> "video/x-m4v"
        "isom", "iso2", "iso3", "iso4", "iso5", "iso6", "iso7", "iso8", "iso9",
        "mp41", "mp42", "avc1", "hvc1", "hev1", "dash", "msnv", "MSNV", "cmfc", "cmfs" -> "video/mp4"
        else -> when {
            brand.startsWith("3g2") -> "video/3gpp2"
            brand.startsWith("3gp") || brand.startsWith("3gr") ||
                brand.startsWith("3gs") || brand.startsWith("3ge") ||
                brand.startsWith("3gg") -> "video/3gpp"
            else -> null
        }
    }

    /**
     * Reads the DocType element in the EBML header to distinguish WebM from Matroska.
     *
     * @param header The video file prefix starting with the EBML identifier.
     * @return The MIME type of the EBML document, or null for an unknown or incomplete header.
     */
    private fun detectEbmlVideo(
        header: String,
    ): String? {
        val headerSizeLength = ebmlFieldLength(header, 4)
        if (headerSizeLength == 0 || 4 + headerSizeLength > header.length) return null

        var offset = 4 + headerSizeLength
        val end = minOf(
            offset + readEbmlSize(header, 4, headerSizeLength),
            header.length.toLong(),
        ).toInt()
        while (offset < end) {
            val idLength = ebmlFieldLength(header, offset)
            if (idLength !in 1..4) return null

            val sizeOffset = offset + idLength
            val sizeLength = ebmlFieldLength(header, sizeOffset)
            val valueOffset = sizeOffset + sizeLength
            if (sizeLength == 0 || valueOffset > end) return null

            val size = readEbmlSize(header, sizeOffset, sizeLength)
            if (size > end - valueOffset) return null

            val next = valueOffset + size.toInt()
            if (idLength == 2 && header.startsWith("B\u0082", offset)) {
                return when (header.substring(valueOffset, next)) {
                    "webm" -> "video/webm"
                    "matroska" -> "video/x-matroska"
                    else -> null
                }
            }
            offset = next
        }
        return null
    }

    /**
     * Reads the width marker of an EBML variable-length integer.
     *
     * @param header The file prefix containing the field.
     * @param offset The field's starting offset in bytes.
     * @return The integer width in bytes, or zero if the marker is absent.
     */
    private fun ebmlFieldLength(
        header: String,
        offset: Int,
    ): Int {
        val first = header.getOrNull(offset)?.code ?: return 0
        for (length in 1..8) {
            if (first and (0x80 shr (length - 1)) != 0) return length
        }
        return 0
    }

    /**
     * Reads the payload of an EBML size field after removing its width marker.
     *
     * @param header The file prefix containing the field.
     * @param offset The size field's starting offset in bytes.
     * @param length The size field width in bytes.
     * @return The length of the element payload in bytes.
     */
    private fun readEbmlSize(
        header: String,
        offset: Int,
        length: Int,
    ): Long {
        var size = (header[offset].code and (0xff shr length)).toLong()
        for (index in offset + 1 until offset + length) {
            size = (size shl 8) or header[index].code.toLong()
        }
        return size
    }

    /**
     * Checks for MPEG transport stream sync bytes at consecutive packet boundaries.
     *
     * @param header The video file prefix.
     * @param packetSize The byte distance between sync bytes.
     * @param firstSync The first sync byte offset.
     * @return Whether three packet headers match the expected layout.
     */
    private fun isTransportStream(
        header: String,
        packetSize: Int,
        firstSync: Int,
    ): Boolean = (0..2).all { packet ->
        val offset = firstSync + packet * packetSize
        offset + 3 < header.length && header[offset] == 'G' && header[offset + 3].code and 0x30 != 0
    }
}

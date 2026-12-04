//
//  RealtimeBeautyFrameBuffer.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.render.video.beauty

import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Parcelable
import android.os.SharedMemory
import android.system.Os
import androidx.annotation.RequiresApi
import androidx.core.os.BundleCompat
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Owns one process's mapping of the shared input and output frame regions.
 *
 * @property buffer The writable mapping, valid until [close].
 * @property handle The descriptor sent to the other process when opening a processor.
 * @property release The operation that unmaps the buffer and closes its handle.
 */
internal class RealtimeBeautyFrameBuffer private constructor(
    val buffer: ByteBuffer,
    private val handle: Parcelable,
    private val release: () -> Unit,
) : Closeable {

    /**
     * Adds this mapping's descriptor to the open message while retaining local ownership.
     *
     * @param data The open message data to which the descriptor is added.
     */
    fun writeTo(data: Bundle) {
        val key = if (handle is ParcelFileDescriptor) FILE_KEY else MEMORY_KEY
        data.putParcelable(key, handle)
    }

    /**
     * Releases the mapping after the process has finished using both frame regions.
     */
    override fun close() = release()

    companion object {

        /** The combined size of both frame regions, in bytes. */
        private const val SIZE = ResultBeautyProtocol.FRAME_CAPACITY * 2

        /** The message key for a platform shared-memory descriptor. */
        private const val MEMORY_KEY = "memory"

        /** The message key for a file-backed descriptor. */
        private const val FILE_KEY = "frameFile"

        /**
         * Allocates the two frame regions using the best available platform transport.
         *
         * @param cacheDir The app-private directory used to allocate a file-backed region on older Android versions.
         * @return The allocating process's mapping.
         */
        fun create(cacheDir: File): RealtimeBeautyFrameBuffer =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) PlatformMemory.create()
            else createFileBacked(cacheDir)

        /**
         * Maps the descriptor received in the open message and takes ownership of it.
         *
         * @param data The open message data containing the descriptor.
         * @return The receiving process's mapping.
         */
        fun open(data: Bundle): RealtimeBeautyFrameBuffer {
            val file = BundleCompat.getParcelable(data, FILE_KEY, ParcelFileDescriptor::class.java)
            if (file != null) return mapFile(file)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) return PlatformMemory.open(data)
            error("Missing beauty frame descriptor")
        }

        /**
         * Creates an anonymous file-backed mapping for systems without `SharedMemory`.
         *
         * @param cacheDir The app-private directory in which to allocate the backing file.
         * @return The allocating process's mapping.
         */
        internal fun createFileBacked(cacheDir: File): RealtimeBeautyFrameBuffer {
            val path = File.createTempFile("xmax-beauty-", ".tmp", cacheDir)
            val descriptor = try {
                RandomAccessFile(path, "rw").use { file ->
                    check(path.delete()) { "Could not unlink the beauty frame buffer" }
                    // Reserve space before mapping so writes cannot fault on an unallocated page.
                    Os.posix_fallocate(file.fd, 0, SIZE.toLong())
                    ParcelFileDescriptor.dup(file.fd)
                }
            } finally {
                path.delete()
            }
            return mapFile(descriptor)
        }

        /**
         * Maps both frame regions from a regular file descriptor.
         *
         * @param handle The owned descriptor of the unlinked backing file.
         * @return A writable mapping of both regions.
         */
        private fun mapFile(handle: ParcelFileDescriptor): RealtimeBeautyFrameBuffer = mapped(
            handle,
            map = {
                check(it.statSize >= SIZE.toLong()) { "Invalid beauty frame buffer size" }
                checkNotNull(RealtimeBeautyFileMapping.map(it.fd, SIZE)) { "Could not map the beauty frame buffer" }
            },
            unmap = { RealtimeBeautyFileMapping.unmap(it) },
        )

        /**
         * Maps a descriptor and closes it if mapping fails.
         *
         * @param handle The descriptor owned by the mapping.
         * @param map Maps the descriptor into this process.
         * @param unmap Releases the mapping without closing the descriptor.
         * @return The mapping and descriptor as a single closeable resource.
         */
        private fun <T> mapped(
            handle: T,
            map: (T) -> ByteBuffer,
            unmap: (ByteBuffer) -> Unit,
        ): RealtimeBeautyFrameBuffer where T : Parcelable, T : Closeable {
            val buffer = try {
                map(handle)
            } catch (error: Throwable) {
                runCatching { handle.close() }
                if (error is LinkageError) throw IllegalStateException("Could not load beauty frame mapping", error)
                throw error
            }
            return RealtimeBeautyFrameBuffer(buffer, handle) {
                try {
                    unmap(buffer)
                } finally {
                    handle.close()
                }
            }
        }

        /**
         * Keeps platform shared-memory references isolated to Android 8.1 and later.
         */
        @RequiresApi(27)
        private object PlatformMemory {

            /** Allocates and maps both frame regions. */
            fun create(): RealtimeBeautyFrameBuffer = map(SharedMemory.create("xmax-beauty-frames", SIZE))

            /** Maps the platform descriptor received in the open message. */
            fun open(data: Bundle): RealtimeBeautyFrameBuffer {
                val handle = checkNotNull(BundleCompat.getParcelable(data, MEMORY_KEY, SharedMemory::class.java))
                return map(handle)
            }

            /** Maps both regions from the owned platform descriptor. */
            private fun map(handle: SharedMemory): RealtimeBeautyFrameBuffer =
                mapped(handle, SharedMemory::mapReadWrite, SharedMemory::unmap)
        }
    }
}

/** Maps the legacy file descriptor to a direct buffer for the native video engine. */
private object RealtimeBeautyFileMapping {
    init {
        System.loadLibrary("xmax_yuv")
    }

    /**
     * Maps a caller-owned descriptor into the current process.
     *
     * @param fd The descriptor number borrowed for the duration of this call.
     * @param size The length to map, in bytes.
     * @return A direct buffer, or null if mapping fails.
     */
    external fun map(fd: Int, size: Int): ByteBuffer?

    /**
     * Releases the memory mapped for a direct buffer.
     *
     * @param buffer The original direct buffer returned by [map].
     */
    external fun unmap(buffer: ByteBuffer)
}

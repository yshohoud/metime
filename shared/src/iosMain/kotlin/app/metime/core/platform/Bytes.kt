package app.metime.core.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.dataWithBytes
import platform.posix.memcpy

/** Fast copies between Foundation's data and Kotlin byte arrays, for Swift (pictures, responses). */
@OptIn(ExperimentalForeignApi::class)
object Bytes {
    fun fromData(data: NSData): ByteArray {
        val size = data.length.toInt()
        val bytes = ByteArray(size)
        if (size > 0) bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        return bytes
    }

    fun toData(bytes: ByteArray): NSData =
        if (bytes.isEmpty()) {
            NSData()
        } else {
            bytes.usePinned { NSData.dataWithBytes(it.addressOf(0), bytes.size.toULong()) }
        }
}

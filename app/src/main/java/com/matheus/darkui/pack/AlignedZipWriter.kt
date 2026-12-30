package com.matheus.darkui.pack

import java.io.Closeable
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes the zip of an APK. Since Android 11 a package only installs when its
 * resources.arsc is uncompressed and starts on a 4-byte boundary, which
 * ZipOutputStream does not take care of.
 */
internal class AlignedZipWriter(output: OutputStream) : Closeable {
    private val counter = CountingOutputStream(output)
    private val zip = ZipOutputStream(counter)

    fun write(name: String, bytes: ByteArray, stored: Boolean) {
        val entry = ZipEntry(name)
        // Dates before 1980 make ZipOutputStream add an extra field of its own,
        // which would shift the data after the padding was computed.
        entry.time = ENTRY_TIME
        if (stored) {
            entry.method = ZipEntry.STORED
            entry.size = bytes.size.toLong()
            entry.compressedSize = bytes.size.toLong()
            entry.crc = CRC32().apply { update(bytes) }.value
            entry.extra = padding(counter.count, name)
        } else {
            entry.method = ZipEntry.DEFLATED
        }
        zip.putNextEntry(entry)
        zip.write(bytes)
        zip.closeEntry()
    }

    override fun close() = zip.close()

    /** A valid zip extra field that moves the data to the next boundary. */
    private fun padding(offset: Long, name: String): ByteArray {
        val base = offset + LOCAL_HEADER + name.toByteArray(Charsets.UTF_8).size + 4
        val size = ((ALIGNMENT - base % ALIGNMENT) % ALIGNMENT).toInt()
        return ByteArray(4 + size).apply {
            this[0] = 0xFE.toByte()
            this[1] = 0xCA.toByte()
            this[2] = size.toByte()
        }
    }

    private class CountingOutputStream(output: OutputStream) : FilterOutputStream(output) {
        var count = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            count += len
        }
    }

    companion object {
        private const val ALIGNMENT = 4L
        private const val LOCAL_HEADER = 30L
        private const val ENTRY_TIME = 1_577_880_000_000L // 2020-01-01

        /** True when Android can map [name] straight from the package. */
        fun isMappable(apk: File, name: String): Boolean = RandomAccessFile(apk, "r").use { file ->
            fun read(at: Long, size: Int): ByteBuffer {
                val bytes = ByteArray(size)
                file.seek(at)
                file.readFully(bytes)
                return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            }

            val tailSize = minOf(file.length(), 65_557L).toInt()
            val tail = read(file.length() - tailSize, tailSize)
            val end = (tailSize - 22 downTo 0).firstOrNull { tail.getInt(it) == 0x06054b50 } ?: return false
            val entries = tail.getShort(end + 10).toInt() and 0xFFFF
            val directory = read(tail.getInt(end + 16).toLong() and 0xFFFFFFFFL, tail.getInt(end + 12))

            var at = 0
            repeat(entries) {
                val nameSize = directory.getShort(at + 28).toInt() and 0xFFFF
                val extraSize = directory.getShort(at + 30).toInt() and 0xFFFF
                val commentSize = directory.getShort(at + 32).toInt() and 0xFFFF
                if (String(directory.array(), at + 46, nameSize, Charsets.UTF_8) == name) {
                    val header = directory.getInt(at + 42).toLong() and 0xFFFFFFFFL
                    val local = read(header, LOCAL_HEADER.toInt())
                    val data = header + LOCAL_HEADER +
                        (local.getShort(26).toInt() and 0xFFFF) + (local.getShort(28).toInt() and 0xFFFF)
                    return directory.getShort(at + 10).toInt() == ZipEntry.STORED && data % ALIGNMENT == 0L
                }
                at += 46 + nameSize + extraSize + commentSize
            }
            false
        }
    }
}

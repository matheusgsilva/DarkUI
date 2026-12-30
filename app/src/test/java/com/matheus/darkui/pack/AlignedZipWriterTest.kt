package com.matheus.darkui.pack

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class AlignedZipWriterTest {
    private fun pack(before: Int, stored: Boolean): File {
        val file = File.createTempFile("pack", ".apk").apply { deleteOnExit() }
        AlignedZipWriter(file.outputStream().buffered()).use { zip ->
            zip.write("a".repeat(before + 1), ByteArray(before * 7) { it.toByte() }, stored = false)
            zip.write("resources.arsc", TABLE, stored)
            zip.write("assets/appfilter.xml", ByteArray(50), stored = false)
        }
        return file
    }

    @Test
    fun resourceTableIsAlwaysAligned() {
        for (before in 0..12) {
            val file = pack(before, stored = true)
            assertTrue("offset case $before", AlignedZipWriter.isMappable(file, "resources.arsc"))
            ZipFile(file).use { zip ->
                val entry = zip.getEntry("resources.arsc")
                assertArrayEquals(TABLE, zip.getInputStream(entry).readBytes())
            }
        }
    }

    @Test
    fun compressedOrMissingTableIsRejected() {
        assertFalse(AlignedZipWriter.isMappable(pack(3, stored = false), "resources.arsc"))
        assertFalse(AlignedZipWriter.isMappable(pack(3, stored = true), "other.arsc"))
    }

    private companion object {
        val TABLE = ByteArray(37) { (it * 3).toByte() }
    }
}

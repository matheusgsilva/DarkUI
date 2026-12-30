package com.matheus.darkui.pack

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Small edits to the compiled AndroidManifest.xml of the icon-pack template. */
internal object BinaryManifest {
    private const val TEST_ONLY = 0x01010272 // android.R.attr.testOnly
    private const val RESOURCE_MAP = 0x0180
    private const val START_ELEMENT = 0x0102

    /**
     * The Run button of Android Studio marks everything it builds as testOnly,
     * the template included, and Android refuses to install such a package.
     */
    fun clearTestOnly(manifest: ByteArray): ByteArray {
        val bytes = manifest.copyOf()
        val xml = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun short(at: Int) = xml.getShort(at).toInt() and 0xFFFF

        var testOnlyName = -1
        var chunk = short(2)
        while (chunk + 8 <= bytes.size) {
            val header = short(chunk + 2)
            val size = xml.getInt(chunk + 4)
            check(size >= 8 && chunk + size <= bytes.size) { "Invalid manifest in the icon-pack template" }

            when (short(chunk)) {
                // Attribute names are indexes into this list of resource ids.
                RESOURCE_MAP -> for (i in 0 until (size - header) / 4) {
                    if (xml.getInt(chunk + header + i * 4) == TEST_ONLY) testOnlyName = i
                }
                START_ELEMENT -> if (testOnlyName >= 0) {
                    val element = chunk + header
                    val first = element + short(element + 8)
                    val step = short(element + 10)
                    repeat(short(element + 12)) { i ->
                        val attribute = first + i * step
                        if (xml.getInt(attribute + 4) == testOnlyName) xml.putInt(attribute + 16, 0)
                    }
                }
            }
            chunk += size
        }
        return bytes
    }
}

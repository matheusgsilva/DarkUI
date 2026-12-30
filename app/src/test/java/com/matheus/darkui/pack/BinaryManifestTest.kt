package com.matheus.darkui.pack

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BinaryManifestTest {
    /** Compiled manifest with testOnly, allowBackup, hasCode and exported set to true. */
    private val manifest = checkNotNull(javaClass.getResourceAsStream("/test-only-manifest.axml")).readBytes()

    @Test
    fun onlyTestOnlyIsCleared() {
        val cleared = BinaryManifest.clearTestOnly(manifest)

        assertEquals(manifest.size, cleared.size)
        // One 32-bit value becomes 0; every other attribute stays the same.
        val changed = manifest.indices.filter { manifest[it] != cleared[it] }
        assertTrue(changed.isNotEmpty())
        assertTrue(changed.last() - changed.first() < 4)
        changed.forEach { assertEquals(0, cleared[it].toInt()) }
    }

    @Test
    fun manifestWithoutTestOnlyIsUntouched() {
        val cleared = BinaryManifest.clearTestOnly(manifest)
        assertArrayEquals(cleared, BinaryManifest.clearTestOnly(cleared))
    }
}

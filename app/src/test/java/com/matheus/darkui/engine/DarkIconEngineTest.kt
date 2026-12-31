package com.matheus.darkui.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Covers the Android side only; the color rules live in IosDarkRendererTest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DarkIconEngineTest {
    @Test
    fun adaptiveLayersAreCroppedToTheVisibleViewport() {
        // 108 units: a green square covering the central 36, half of the visible 72.
        val fg = Bitmap.createBitmap(108, 108, Bitmap.Config.ARGB_8888)
        for (y in 36 until 72) for (x in 36 until 72) fg.setPixel(x, y, Color.rgb(37, 211, 102))
        val resources = RuntimeEnvironment.getApplication().resources
        val icon = AdaptiveIconDrawable(
            ColorDrawable(Color.WHITE),
            BitmapDrawable(resources, fg)
        )

        val out = DarkIconEngine(256).generate(icon).bitmap

        assertEquals(256, out.width)
        // Drawn at half of the viewport (64..192), enlarged to 62% (49..207).
        assertTrue(Color.green(out.getPixel(128, 128)) > 130)
        assertTrue(Color.green(out.getPixel(56, 128)) > 130)
        assertTrue(Color.green(out.getPixel(40, 128)) < 60)
        assertEquals(0, Color.alpha(out.getPixel(0, 0)))
    }
}

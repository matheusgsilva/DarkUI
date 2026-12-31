package com.matheus.darkui.util

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BitmapUtilsTest {
    private fun preview(paint: (Int, Int) -> Int): Bitmap {
        val picture = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
        for (y in 0 until 192) for (x in 0 until 192) picture.setPixel(x, y, paint(x, y))
        val resources = RuntimeEnvironment.getApplication().resources
        return BitmapUtils.inSystemShape(BitmapDrawable(resources, picture), 192)
    }

    @Test
    fun oldSquareIconGetsTheShapeOfThePhone() {
        val out = preview { _, _ -> Color.RED }
        assertEquals(0, Color.alpha(out.getPixel(0, 0)))
        assertEquals(Color.RED, out.getPixel(96, 96))
        assertEquals(Color.RED, out.getPixel(96, 6))
    }

    @Test
    fun oldLooseLogoStandsOnWhite() {
        val out = preview { x, y -> if (x in 86..106 && y in 20..172) Color.RED else 0 }
        assertEquals(0, Color.alpha(out.getPixel(0, 0)))
        assertEquals(Color.RED, out.getPixel(96, 96))
        assertEquals(Color.WHITE, out.getPixel(40, 96))
    }
}

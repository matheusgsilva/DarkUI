package com.matheus.darkui.engine

import com.matheus.darkui.engine.IosDarkRenderer.Input
import com.matheus.darkui.engine.IosDarkRenderer.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs on the plain JVM: the renderer has no Android types. */
class IosDarkRendererTest {
    private val s = 256
    private val renderer = IosDarkRenderer(s)

    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF111111.toInt()
    private val green = 0xFF25D366.toInt()
    private val red = 0xFFFF0000.toInt()

    private fun canvas(paint: (Int, Int) -> Int) = IntArray(s * s) { paint(it % s, it / s) }
    private fun solid(c: Int) = canvas { _, _ -> c }
    private fun disc(x: Int, y: Int, r: Int) = (x - 128) * (x - 128) + (y - 128) * (y - 128) <= r * r
    private fun symbol(c: Int, r: Int = 50) = canvas { x, y -> if (disc(x, y, r)) c else 0 }
    private fun IntArray.at(x: Int, y: Int) = this[y * s + x]
    private fun r(c: Int) = (c shr 16) and 255
    private fun g(c: Int) = (c shr 8) and 255
    private fun b(c: Int) = c and 255

    private fun assertPlate(px: IntArray, x: Int = 128, y: Int = 20) {
        val c = px.at(x, y)
        assertTrue("not a plate: ${Integer.toHexString(c)}", r(c) in 15..52 && r(c) == g(c) && g(c) == b(c))
    }

    @Test
    fun whiteSymbolTakesTheBrandColor() {
        val out = renderer.render(Input(solid(green), solid(green), symbol(white)))
        assertEquals(Kind.BRAND_GLYPH, out.kind)
        assertPlate(out.pixels)
        val c = out.pixels.at(128, 128)
        assertTrue(g(c) > 180 && g(c) > r(c) + 80 && g(c) > b(c) + 60)
    }

    @Test
    fun flatAndLayeredIconsAgree() {
        val flat = canvas { x, y -> if (disc(x, y, 50)) white else green }
        val out = renderer.render(Input(flat))
        assertEquals(Kind.BRAND_GLYPH, out.kind)
        assertPlate(out.pixels)
        assertTrue(g(out.pixels.at(128, 128)) > 180)
    }

    @Test
    fun gradientReachesTheSymbol() {
        val gradient = canvas { x, _ -> (255 shl 24) or ((40 + x * 200 / 255) shl 16) or (60 shl 8) or (240 - x * 200 / 255) }
        val out = renderer.render(Input(gradient, gradient, symbol(white, 90)))
        assertEquals(Kind.BRAND_GLYPH, out.kind)
        val left = out.pixels.at(50, 128); val right = out.pixels.at(206, 128)
        assertTrue(b(left) > r(left))
        assertTrue(r(right) > b(right))
    }

    @Test
    fun blackSymbolOnWhiteTurnsWhite() {
        val out = renderer.render(Input(solid(white), solid(white), symbol(black)))
        assertPlate(out.pixels)
        assertTrue(r(out.pixels.at(128, 128)) > 220)
    }

    @Test
    fun coloredLogoKeepsColorAndEnclosedWhite() {
        val flat = canvas { x, y -> if (disc(x, y, 20)) white else if (disc(x, y, 60)) red else white }
        val out = renderer.render(Input(flat))
        assertEquals(Kind.COLOR_GLYPH, out.kind)
        assertPlate(out.pixels)
        assertEquals(red, out.pixels.at(128, 170))
        assertEquals(white, out.pixels.at(128, 128))
    }

    @Test
    fun darkDetailInsideArtworkIsNotInverted() {
        val fg = canvas { x, y -> if (disc(x, y, 15)) black else if (disc(x, y, 60)) red else 0 }
        val out = renderer.render(Input(solid(white), solid(white), fg))
        assertEquals(black, out.pixels.at(128, 128))
    }

    @Test
    fun alreadyDarkIconIsUnchanged() {
        val out = renderer.render(Input(solid(black), solid(black), symbol(green)))
        assertEquals(Kind.ALREADY_DARK, out.kind)
        assertEquals(black, out.pixels.at(128, 20))
        assertEquals(green, out.pixels.at(128, 128))
    }

    @Test
    fun gamesAreNeverCutOut() {
        val out = renderer.render(Input(solid(green), solid(green), symbol(white), keepArtwork = true))
        assertEquals(Kind.ARTWORK, out.kind)
        assertTrue(g(out.pixels.at(128, 20)) > 120)
    }

    @Test
    fun transparentBlackSymbolStaysReadable() {
        val out = renderer.render(Input(canvas { x, y -> if (disc(x, y, 100) && !disc(x, y, 60)) black else 0 }))
        assertPlate(out.pixels, 128, 128)
        assertTrue(out.pixels.any { r(it) > 220 && (it ushr 24) == 255 })
    }

    @Test
    fun cornersAreTransparentAndEmptyIconsAreSafe() {
        assertEquals(0, renderer.render(Input(solid(green))).pixels[0] ushr 24)
        assertEquals(0, renderer.render(Input(IntArray(s * s))).pixels.count { it != 0 })
    }
}

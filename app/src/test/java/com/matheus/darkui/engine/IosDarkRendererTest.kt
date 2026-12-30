package com.matheus.darkui.engine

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

    private fun disc(x: Int, y: Int, r: Int) = (x - 128) * (x - 128) + (y - 128) * (y - 128) <= r * r
    private fun render(paint: (Int, Int) -> Int) = renderer.render(IntArray(s * s) { paint(it % s, it / s) })
    private fun icon(symbol: Int, base: Int, r: Int = 80) = render { x, y -> if (disc(x, y, r)) symbol else base }
    private fun IosDarkRenderer.Output.at(x: Int, y: Int) = pixels[y * s + x]
    private fun r(c: Int) = (c shr 16) and 255
    private fun g(c: Int) = (c shr 8) and 255
    private fun b(c: Int) = c and 255

    private fun assertPlate(c: Int) =
        assertTrue(Integer.toHexString(c), r(c) in 18..50 && r(c) == g(c) && g(c) == b(c))

    @Test
    fun whiteSymbolTakesTheBackgroundColor() {
        val out = icon(white, green)
        assertEquals(Kind.SYMBOL_TAKES_BACKGROUND, out.kind)
        assertEquals(green, out.at(128, 128))
        assertPlate(out.at(128, 20))
    }

    @Test
    fun blackSymbolTakesTheBackgroundColor() {
        val out = icon(black, green)
        assertEquals(Kind.SYMBOL_TAKES_BACKGROUND, out.kind)
        assertEquals(green, out.at(128, 128))
    }

    @Test
    fun gradientBackgroundMovesIntoTheSymbol() {
        val out = render { x, y ->
            if (disc(x, y, 90)) white
            else (255 shl 24) or ((40 + x * 200 / 255) shl 16) or (120 shl 8) or (240 - x * 200 / 255)
        }
        assertEquals(Kind.SYMBOL_TAKES_BACKGROUND, out.kind)
        assertTrue(b(out.at(50, 128)) > r(out.at(50, 128)))
        assertTrue(r(out.at(206, 128)) > b(out.at(206, 128)))
    }

    @Test
    fun coloredSymbolOnWhiteOrBlackKeepsItsColor() {
        for (base in listOf(white, black)) {
            val out = icon(red, base)
            assertEquals(Kind.SYMBOL_KEEPS_COLOR, out.kind)
            assertEquals(red, out.at(128, 128))
            assertPlate(out.at(128, 20))
        }
    }

    @Test
    fun darkColoredSymbolOnWhiteGetsBrighter() {
        val purple = 0xFF5A3E85.toInt()
        val c = icon(purple, white).at(128, 128)
        assertTrue(r(c) > r(purple) + 30 && b(c) > b(purple) + 30 && b(c) > g(c) + 50)
    }

    @Test
    fun blackSymbolOnWhiteTurnsWhite() = assertEquals(white, icon(black, white).at(128, 128))

    @Test
    fun blackTextNextToAColoredLogoTurnsWhite() {
        val out = render { x, y ->
            if (y < 70) red else if (x in 90..165 && y in 110..200) black else white
        }
        assertEquals(Kind.SYMBOL_KEEPS_COLOR, out.kind)
        assertEquals(red, out.at(128, 30))
        assertEquals(white, out.at(128, 150))
        assertPlate(out.at(40, 150))
    }

    @Test
    fun smallDarkDetailInsideALogoStaysDark() {
        val out = render { x, y -> if (disc(x, y, 20)) black else if (disc(x, y, 80)) red else white }
        assertEquals(black, out.at(128, 128))
    }

    @Test
    fun badgeInAnotherColorSurvives() {
        val blue = 0xFF1A73E8.toInt()
        val out = render { x, y ->
            if (disc(x - 70, y + 70, 18)) red else if (disc(x, y, 75)) white else blue
        }
        assertEquals(Kind.SYMBOL_TAKES_BACKGROUND, out.kind)
        assertTrue(out.pixels.any { it == red })
    }

    @Test
    fun blackTileHoldingALogoStaysBlack() {
        val out = render { x, y ->
            if (disc(x, y, 30)) red else if (x in 60..195 && y in 60..195) black else white
        }
        assertEquals(black, out.at(80, 80))
        assertEquals(red, out.at(128, 128))
    }

    @Test
    fun dimmingLowersMidtonesMoreThanWhite() {
        // Stripes have no background surface, so the icon can only be dimmed.
        val gray = 0xFF909090.toInt()
        val out = render { x, y -> if ((x / 16 + y / 16) % 2 == 0) white else gray }
        assertEquals(Kind.DIMMED, out.kind)
        val whiteLeft = r(out.at(136, 136)) / 255f
        val grayLeft = r(out.at(152, 136)) / 144f
        assertTrue("white=$whiteLeft gray=$grayLeft", whiteLeft > 0.8f && grayLeft < whiteLeft)
    }

    @Test
    fun coloredSymbolOnColorIsOnlyDimmed() {
        val out = icon(red, green)
        assertEquals(Kind.DIMMED, out.kind)
        assertTrue(g(out.at(128, 20)) in 90..210)
        assertTrue(r(out.at(128, 128)) > 150)
    }

    @Test
    fun smallSymbolGrowsAndLargeOneDoesNot() {
        assertEquals(green, icon(white, green, r = 50).at(128, 128 + 70))
        assertPlate(icon(white, green, r = 85).at(128, 128 + 92))
    }

    @Test
    fun roundLegacyIconFillsTheWholePlate() {
        val out = render { x, y -> if (disc(x, y, 60)) white else if (disc(x, y, 120)) green else 0 }
        assertEquals(Kind.SYMBOL_TAKES_BACKGROUND, out.kind)
        assertPlate(out.at(24, 24))
        assertEquals(0, out.at(0, 0) ushr 24)
    }

    @Test
    fun roundMulticolorLogoIsTheSymbolItself() {
        val blue = 0xFF1A73E8.toInt()
        val yellow = 0xFFFBC116.toInt()
        val out = render { x, y ->
            when {
                !disc(x, y, 120) -> 0
                y < 90 -> red
                x < 128 -> green
                y < 180 -> yellow
                else -> blue
            }
        }
        assertEquals(Kind.SYMBOL_KEEPS_COLOR, out.kind)
        assertPlate(out.at(128, 12))
        assertEquals(red, out.at(128, 60))
    }

    @Test
    fun transparentBlackSymbolTurnsWhite() {
        val out = render { x, y -> if (disc(x, y, 110) && !disc(x, y, 60)) black else 0 }
        assertPlate(out.at(128, 128))
        assertTrue(out.pixels.any { it == white })
    }

    @Test
    fun emptyIconDoesNotCrash() {
        renderer.render(IntArray(s * s))
    }
}

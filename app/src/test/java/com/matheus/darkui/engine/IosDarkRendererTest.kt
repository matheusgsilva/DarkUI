package com.matheus.darkui.engine

import com.matheus.darkui.engine.IosDarkRenderer.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs on the plain JVM: the renderer has no Android types. */
class IosDarkRendererTest {
    private val s = 256
    /** Stand-in for the shape of the phone: a circle. */
    private fun outside(x: Int, y: Int) = (x - 128) * (x - 128) + (y - 128) * (y - 128) > 128 * 128

    private val renderer = IosDarkRenderer(s, IntArray(s * s) { i -> if (outside(i % s, i / s)) 0 else 255 })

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
        assertTrue(Integer.toHexString(c), r(c) in 32..50 && r(c) == g(c) && g(c) == b(c))

    /** The background color, a little stronger to stand out on the dark plate. */
    private fun assertVividGreen(c: Int) =
        assertTrue(Integer.toHexString(c), g(c) > 211 && r(c) <= 37 && b(c) in 90..125)

    @Test
    fun whiteSymbolTakesTheBackgroundColor() {
        val out = icon(white, green)
        assertEquals(Kind.SYMBOL_TAKES_BACKGROUND, out.kind)
        assertVividGreen(out.at(128, 128))
        assertPlate(out.at(128, 20))
    }

    @Test
    fun blackSymbolTakesTheBackgroundColor() {
        val out = icon(black, green)
        assertEquals(Kind.SYMBOL_TAKES_BACKGROUND, out.kind)
        assertVividGreen(out.at(128, 128))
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
    fun darkColoredSymbolOnWhiteGetsBrighter() {
        val purple = 0xFF5A3E85.toInt()
        val c = icon(purple, white).at(128, 128)
        assertTrue(r(c) > r(purple) + 30 && b(c) > b(purple) + 30 && b(c) > g(c) + 50)
    }

    @Test
    fun outlineIsAlwaysTheShapeOfThePhone() {
        val icons = listOf(icon(white, green), icon(red, white), icon(white, black), icon(red, green))
        assertEquals(3, icons.map { it.kind }.toSet().size)
        for (out in icons) for (i in out.pixels.indices) {
            assertEquals(if (outside(i % s, i / s)) 0 else 255, out.pixels[i] ushr 24)
        }
    }

    @Test
    fun blackIconOnlyGetsAFaintEdge() {
        val out = render { x, y -> if (disc(x, y, 50)) white else black }
        assertEquals(Kind.UNCHANGED, out.kind)
        assertEquals(black, out.at(128, 30))
        val row = (0 until 128).map { out.at(it, 128) }.first { it ushr 24 == 255 }
        assertTrue(Integer.toHexString(row), r(row) in 30..60)
    }

    @Test
    fun darkLetterOnAWhiteTileIsCutOut() {
        // Samsung Interpreter: a deep blue letter on a white tile.
        val out = render { x, y ->
            if (x in 115..141 && y in 90..166) 0xFF1D5F9C.toInt()
            else if (x in 60..196 && y in 60..196) white else 0xFF4AA6F5.toInt()
        }
        assertEquals(Kind.SYMBOL_TAKES_BACKGROUND, out.kind)
        assertPlate(out.at(128, 128))
        assertTrue(b(out.at(80, 128)) > 200 && r(out.at(80, 128)) < 120)
    }

    @Test
    fun lightColoredPartsNextToWhiteOnesKeepTheirColor() {
        // Gaming Hub: white rings, a yellow and a light blue one, on purple.
        val yellow = 0xFFFFD23C.toInt()
        val out = render { x, y ->
            when {
                x in 60..110 && y in 60..110 || x in 146..196 && y in 146..196 -> white
                x in 146..196 && y in 60..110 -> yellow
                x in 60..110 && y in 146..196 -> 0xFF7FD4FF.toInt()
                else -> 0xFF6008D8.toInt()
            }
        }
        assertEquals(Kind.SYMBOL_TAKES_BACKGROUND, out.kind)
        assertEquals(yellow, out.at(171, 85))
        assertTrue(b(out.at(85, 85)) > 200 && g(out.at(85, 85)) < 140)
    }

    @Test
    fun photoBackgroundGoesDarkAndTheObjectStays() {
        // True Skate: a dark board that leaves the icon, on a pale floor.
        val out = render { x, y ->
            if (disc(x, y, 25)) white
            else if (x in 180..230 && y in 80..120) red
            else if (y in 70..185 && x > 40) 0xFF2A2A2A.toInt()
            else 0xFFF2F4F0.toInt()
        }
        assertEquals(Kind.DIMMED, out.kind)
        assertTrue(r(out.at(128, 25)) < 90)
        assertTrue(r(out.at(128, 128)) > 220)
        assertTrue(r(out.at(200, 150)) in 25..60)
    }

    @Test
    fun darkIconDoesNotChange() {
        // Steam: white symbol on a dark blue gradient.
        val steam = { x: Int, y: Int ->
            if (disc(x, y, 70)) white else (255 shl 24) or (16 shl 16) or ((26 + y / 4) shl 8) or (60 + y / 4)
        }
        val out = render(steam)
        assertEquals(Kind.UNCHANGED, out.kind)
        for (y in 60..190 step 10) for (x in 60..190 step 10) assertEquals(steam(x, y), out.at(x, y))
    }

    @Test
    fun innerWhiteOfAColoredLogoTurnsDark() {
        val out = render { x, y -> if (disc(x, y, 25)) white else if (disc(x, y, 80)) red else white }
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
        assertPlate(out.at(128, 128))
        assertEquals(red, out.at(128, 180))
        assertPlate(out.at(128, 20))
    }

    @Test
    fun whiteDrawingThatReachesTheEdgeOfADiscStaysWhiteOnADarkLogo() {
        val out = render { x, y ->
            if (disc(x, y, 30) || (x < 128 && y in 122..134)) white else if (disc(x, y, 88)) 0xFF12305E.toInt() else white
        }
        assertEquals(white, out.at(80, 128))
        assertPlate(out.at(20, 128))
    }

    @Test
    fun openShapeOnWhiteIsNotFilled() {
        // A "U": the space between the legs is background.
        val out = render { x, y ->
            if (x in 60..195 && y in 60..195 && !(x in 95..160 && y < 160)) red else white
        }
        assertPlate(out.at(128, 100))
    }

    // Samsung apps, as drawn since One UI 8.5.

    private val gray = 0xFFBEC0C6.toInt()

    @Test
    fun samsungCameraGetsAGrayBody() {
        val out = render { x, y ->
            when {
                disc(x, y, 34) -> black
                (x - 76) * (x - 76) + (y - 92) * (y - 92) <= 64 -> red
                x in 55..200 && y in 70..186 -> white
                else -> gray
            }
        }
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
        assertPlate(out.at(128, 20))
        assertTrue(r(out.at(128, 128)) < 25)
        assertTrue(Integer.toHexString(out.at(180, 170)), r(out.at(180, 170)) in 95..160)
        assertTrue(out.pixels.any { it == red })
    }

    @Test
    fun samsungClockGetsADarkFaceWithWhiteHands() {
        val out = render { x, y ->
            if (x in 128..218 && y in 124..132) black else if (disc(x, y, 76)) white else gray
        }
        assertPlate(out.at(128, 14))
        assertTrue(r(out.at(128, 80)) in 55..90)
        assertTrue(r(out.at(170, 128)) > 220)
    }

    @Test
    fun samsungGalleryKeepsTheColoredCenter() {
        val orange = 0xFFFF7A10.toInt()
        val out = render { x, y -> if (disc(x, y, 20)) orange else if (disc(x, y, 70)) white else 0xFFD0108C.toInt() }
        assertEquals(Kind.SYMBOL_TAKES_BACKGROUND, out.kind)
        assertEquals(orange, out.at(128, 128))
        assertTrue(b(out.at(128, 80)) > g(out.at(128, 80)) + 60)
    }

    @Test
    fun samsungContactsKeepsTheDiscAroundThePerson() {
        val out = render { x, y ->
            if (disc(x, y, 45)) white else if (disc(x, y, 98)) 0xFFD42222.toInt() else 0xFFFF4848.toInt()
        }
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
        assertPlate(out.at(128, 18))
        // Two tones of the same color.
        assertEquals(0xFFD42222.toInt(), out.at(128, 45))
        assertTrue(r(out.at(128, 128)) > 240 && g(out.at(128, 128)) in 100..150)
    }

    // Found on a real Galaxy.

    @Test
    fun bookThatFillsTheIconLosesOnlyTheCover() {
        val out = render { x, y -> if (y in 190..249 && x > 12 || (y in 80..110 && x in 60..190)) white else 0xFFC23A3A.toInt() }
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
        assertPlate(out.at(128, 140))
        assertEquals(white, out.at(128, 220))
    }

    @Test
    fun whitePartsOfATransparentLogoStayWhite() {
        val blue = 0xFF1A93CF.toInt()
        val out = render { x, y ->
            val d = Math.abs(x - 128) + Math.abs(y - 128)
            if (d > 120) 0 else if (d > 100 || Math.abs(x - y) < 12) white else blue
        }
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
        assertEquals(white, out.at(128, 128))
        assertTrue(out.pixels.any { it == blue })
    }

    @Test
    fun darkCalculatorButtonIsVisibleOnThePlate() {
        val button = 0xFF3F4044.toInt()
        val out = render { x, y ->
            if (x in 70..90 && y in 124..132) white
            else if ((x - 80) * (x - 80) + (y - 128) * (y - 128) < 1600) button
            else if (x in 150..210 && y in 60..196) green else gray
        }
        assertTrue(r(out.at(60, 110)) > 170)
        assertTrue(r(out.at(80, 128)) < 80)
    }

    @Test
    fun translucentWhiteStaysVivid() {
        // White at 50% over red: the pale bars of the Voice Recorder.
        val out = render { x, y ->
            if (y !in 70..186) 0xFFF02020.toInt()
            else if (x in 80..110) white else if (x in 146..176) 0xFFF88F8F.toInt() else 0xFFF02020.toInt()
        }
        assertEquals(Kind.SYMBOL_TAKES_BACKGROUND, out.kind)
        val solid = r(out.at(95, 128)); val pale = r(out.at(161, 128))
        assertTrue("solid=$solid pale=$pale", pale > 160 && pale < solid)
    }

    @Test
    fun smallDarkerShapeOfTheDrawingIsKept() {
        val tan = 0xFFD98A35.toInt()
        val out = render { x, y ->
            if (x in 110..160 && y in 160..195) tan
            else if (x in 60..195 && y in 60..180) white else 0xFFFFB040.toInt()
        }
        assertEquals(Kind.SYMBOL_TAKES_BACKGROUND, out.kind)
        assertEquals(tan, out.at(135, 178))
    }

    @Test
    fun noPaleRingAroundAColoredAccent() {
        // Soft edge between the orange center and the white petals.
        val out = render { x, y ->
            val d = Math.sqrt(((x - 128) * (x - 128) + (y - 128) * (y - 128)).toDouble())
            val t = ((d - 18) / 8).coerceIn(0.0, 1.0)
            if (d > 75) 0xFFE01060.toInt()
            else (255 shl 24) or (255 shl 16) or ((122 + 133 * t).toInt() shl 8) or (16 + 239 * t).toInt()
        }
        assertEquals(Kind.SYMBOL_TAKES_BACKGROUND, out.kind)
        for (x in 60..196) assertTrue("x=$x", minOf(r(out.at(x, 128)), g(out.at(x, 128)), b(out.at(x, 128))) < 90)
    }

    @Test
    fun whiteRingInsideALogoTurnsDark() {
        // Chrome and YouTube Music.
        val blue = 0xFF1A73E8.toInt()
        val chrome = render { x, y -> if (disc(x, y, 34)) blue else if (disc(x, y, 44)) white else if (disc(x, y, 85)) red else white }
        assertPlate(chrome.at(128, 128 - 40))
        val single = render { x, y -> if (disc(x, y, 34)) red else if (disc(x, y, 44)) white else if (disc(x, y, 85)) red else white }
        assertPlate(single.at(128, 128 - 40))
    }

    @Test
    fun paleTileOnWhiteIsKept() {
        // Google Translate: the light tile fades almost to white.
        val out = render { x, y ->
            if (x in 40..130 && y in 40..130) 0xFF2A66E8.toInt()
            else if (x in 110..215 && y in 110..215) {
                val t = ((x - 110) + (215 - y)) / 210f
                (255 shl 24) or ((168 + 62 * t).toInt() shl 16) or ((199 + 40 * t).toInt() shl 8) or (250 + 4 * t).toInt()
            } else white
        }
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
        for (p in listOf(120 to 205, 160 to 160, 205 to 120, 205 to 205)) assertTrue("$p", b(out.at(p.first, p.second)) > 200)
    }

    @Test
    fun redBookmarkOnARedBookIsKept() {
        val dark = 0xFF9A2E2E.toInt()
        val mark = 0xFFFF3C4C.toInt()
        val out = render { x, y ->
            if (x in 65..85 && y in 165..190) mark
            else if (x in 45..210 && y in 160..200 || x in 60..195 && y in 60..90) white
            else dark
        }
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
        assertPlate(out.at(128, 130))
        assertTrue(r(out.at(75, 178)) - g(out.at(75, 178)) > 100)
        assertTrue(g(out.at(150, 180)) > 200)
    }

    @Test
    fun paleGlowOfAOneColorLogoGetsStronger() {
        // Google Messages: lilac on top, blue below.
        val out = render { x, y ->
            if (!disc(x, y, 80)) white
            else {
                val t = ((y - 48) / 55f).coerceIn(0f, 1f)
                (255 shl 24) or ((172 - 124 * t).toInt() shl 16) or ((166 - 34 * t).toInt() shl 8) or 255
            }
        }
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
        assertTrue(Integer.toHexString(out.at(128, 56)), r(out.at(128, 56)) < 110)
    }

    @Test
    fun whiteFaceInsideALogoStaysWhite() {
        // Like the lion of Brave: eyes and chin in white on an orange head.
        val out = render { x, y ->
            val eye = y in 85..135 && (x in 70..115 || x in 141..186)
            val chin = y in 150..175 && x in 105..151
            if (!disc(x, y, 95) || eye || chin) white else 0xFFFB542B.toInt()
        }
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
        assertEquals(white, out.at(92, 110))
        assertEquals(white, out.at(128, 162))
        assertPlate(out.at(128, 10))
    }

    @Test
    fun outlinedFigureLosesOnlyTheBackground() {
        val out = render { x, y -> if (disc(x, y, 60)) white else if (disc(x, y, 72)) black else green }
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
        assertEquals(white, out.at(128, 128))
        assertPlate(out.at(128, 25))
    }

    @Test
    fun blackSymbolOnWhiteTurnsWhite() = assertEquals(white, icon(black, white).at(128, 128))

    @Test
    fun blackTextNextToAColoredLogoTurnsWhite() {
        val out = render { x, y ->
            if (y < 70) red else if (x in 90..165 && y in 110..200) black else white
        }
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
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
    fun coloredSymbolOnColorKeepsItsColor() {
        val out = icon(red, green)
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
        assertPlate(out.at(128, 20))
        assertEquals(red, out.at(128, 128))
    }

    @Test
    fun smallSymbolGrowsAndLargeOneDoesNot() {
        assertVividGreen(icon(white, green, r = 50).at(128, 128 + 70))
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
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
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

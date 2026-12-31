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

    /** White and [red] in a finished icon: every logo is darkened. */
    private val softWhite = 0xFFEBEBEB.toInt()
    private val darkRed = 0xFFB80000.toInt()

    private fun disc(x: Int, y: Int, r: Int) = (x - 128) * (x - 128) + (y - 128) * (y - 128) <= r * r
    private fun render(paint: (Int, Int) -> Int) = renderer.render(IntArray(s * s) { paint(it % s, it / s) })
    private fun icon(symbol: Int, base: Int, r: Int = 80) = render { x, y -> if (disc(x, y, r)) symbol else base }
    private fun IosDarkRenderer.Output.at(x: Int, y: Int) = pixels[y * s + x]
    private fun r(c: Int) = (c shr 16) and 255
    private fun g(c: Int) = (c shr 8) and 255
    private fun b(c: Int) = c and 255

    private fun assertPlate(c: Int) =
        assertTrue(Integer.toHexString(c), r(c) in 32..50 && r(c) == g(c) && g(c) == b(c))

    /** Every pixel is the original one, only darker. */
    private fun assertOnlyDarker(paint: (Int, Int) -> Int) {
        val out = render(paint)
        assertEquals(Kind.DIMMED, out.kind)
        for (y in 40..215 step 5) for (x in 40..215 step 5) {
            val from = paint(x, y)
            val to = out.at(x, y)
            val k = maxOf(r(to), g(to), b(to)) / maxOf(r(from), g(from), b(from), 1).toFloat()
            assertTrue("($x,$y) $k", k in 0.6f..0.95f)
            assertEquals(r(from) * k, r(to).toFloat(), 2f)
            assertEquals(g(from) * k, g(to).toFloat(), 2f)
            assertEquals(b(from) * k, b(to).toFloat(), 2f)
        }
    }

    @Test
    fun fullIconIsOnlyDarkened() {
        assertOnlyDarker { x, y -> if (disc(x, y, 80)) white else green } // WhatsApp
        assertOnlyDarker { x, y -> if (disc(x, y, 80)) red else green }
        // Contacts: a person on a disc.
        assertOnlyDarker { x, y -> if (disc(x, y, 45)) white else if (disc(x, y, 98)) 0xFFD42222.toInt() else 0xFFFF4848.toInt() }
        // A gradient, as in the Gallery.
        assertOnlyDarker { x, y -> if (disc(x, y, 60)) white else (255 shl 24) or ((60 + x / 2) shl 16) or (60 shl 8) or (240 - x / 2) }
        // The Bible: a page that reaches the edge.
        assertOnlyDarker { x, y -> if (y > 190 && x > 12) white else 0xFFC23A3A.toInt() }
    }

    @Test
    fun whiteSymbolStaysBrightOnADarkenedColor() {
        val out = icon(white, green)
        assertTrue(r(out.at(128, 128)) > 225)
        assertTrue(g(out.at(128, 20)) < 175)
    }

    @Test
    fun photoOnALightFloorIsOnlyDarkened() {
        // True Skate: a dark board that leaves the icon.
        assertOnlyDarker { x, y ->
            if (disc(x, y, 25)) white else if (y in 70..185 && x > 40) 0xFF3A3A3A.toInt() else 0xFFE2E6DE.toInt()
        }
    }

    @Test
    fun photoOnWhiteIsOnlyDarkenedAndNeverANegative() {
        // Asphalt: a dark car with reflections, away from the edges.
        val car = { x: Int, y: Int ->
            val shade = 40 + (30 * Math.sin(x / 5.0) + 30 * Math.cos(y / 4.0)).toInt().coerceIn(-30, 90)
            if (x in 30..225 && y in 90..190) (255 shl 24) or (shade shl 16) or (shade shl 8) or shade else white
        }
        val out = render(car)
        assertEquals(Kind.DIMMED, out.kind)
        for (y in 95..185 step 6) for (x in 35..220 step 6) assertTrue(r(out.at(x, y)) <= r(car(x, y)))
    }

    @Test
    fun smallLogoOnWhiteGrowsAndLargeOneDoesNot() {
        assertEquals(darkRed, icon(red, white, r = 50).at(128, 128 + 70))
        assertPlate(icon(red, white, r = 85).at(128, 128 + 92))
    }

    @Test
    fun roundLegacyIconFillsTheWholeShape() {
        val out = render { x, y -> if (disc(x, y, 60)) white else if (disc(x, y, 120)) green else 0 }
        assertEquals(Kind.DIMMED, out.kind)
        assertTrue(g(out.at(40, 40)) in 120..170)
        assertEquals(0, out.at(0, 0) ushr 24)
    }

    @Test
    fun darkColoredSymbolOnWhiteGetsBrighter() {
        val purple = 0xFF5A3E85.toInt()
        val c = icon(purple, white).at(128, 128)
        assertTrue(r(c) > r(purple) + 30 && b(c) > b(purple) + 30 && b(c) > g(c) + 50)
    }

    @Test
    fun outlineIsAlwaysTheShapeOfThePhone() {
        val icons = listOf(icon(white, green), icon(red, white), icon(white, black))
        assertEquals(Kind.entries.toSet(), icons.map { it.kind }.toSet())
        for (out in icons) for (i in out.pixels.indices) {
            assertEquals(if (outside(i % s, i / s)) 0 else 255, out.pixels[i] ushr 24)
        }
    }

    @Test
    fun blackIconOnlyGetsAFaintEdge() {
        val out = render { x, y -> if (disc(x, y, 50)) white else black }
        assertEquals(Kind.DIMMED, out.kind)
        assertTrue(r(out.at(128, 30)) <= r(black))
        val row = (0 until 128).map { out.at(it, 128) }.first { it ushr 24 == 255 }
        assertTrue(Integer.toHexString(row), r(row) in 30..60)
    }

    @Test
    fun darkIconIsDarkenedTooAndItsSymbolStaysBright() {
        // Steam: white symbol on a dark blue gradient.
        val steam = { x: Int, y: Int ->
            if (disc(x, y, 70)) white else (255 shl 24) or (16 shl 16) or ((26 + y / 4) shl 8) or (60 + y / 4)
        }
        val out = render(steam)
        assertEquals(Kind.DIMMED, out.kind)
        assertTrue(r(out.at(128, 128)) > 220)
        val before = steam(128, 230) and 255
        assertTrue((out.at(128, 230) and 255) in before * 65 / 100..before * 80 / 100)
    }

    @Test
    fun innerWhiteOfAColoredLogoTurnsDark() {
        val out = render { x, y -> if (disc(x, y, 25)) white else if (disc(x, y, 80)) red else white }
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
        assertPlate(out.at(128, 128))
        assertEquals(darkRed, out.at(128, 180))
        assertPlate(out.at(128, 20))
    }

    @Test
    fun whiteDrawingThatReachesTheEdgeOfADiscStaysWhiteOnADarkLogo() {
        val out = render { x, y ->
            if (disc(x, y, 30) || (x < 128 && y in 122..134)) white else if (disc(x, y, 88)) 0xFF12305E.toInt() else white
        }
        assertEquals(softWhite, out.at(80, 128))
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
        assertTrue(out.pixels.any { it == darkRed })
    }

    @Test
    fun samsungClockGetsADarkFaceWithWhiteHands() {
        val out = render { x, y ->
            if (x in 128..218 && y in 124..132) black else if (disc(x, y, 76)) white else gray
        }
        assertPlate(out.at(128, 14))
        assertTrue(r(out.at(128, 80)) in 55..90)
        assertTrue(r(out.at(170, 128)) > 200)
    }

    // Found on a real Galaxy.

    @Test
    fun whitePartsOfATransparentLogoStayWhite() {
        val blue = 0xFF1A93CF.toInt()
        val out = render { x, y ->
            val d = Math.abs(x - 128) + Math.abs(y - 128)
            if (d > 120) 0 else if (d > 100 || Math.abs(x - y) < 12) white else blue
        }
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
        assertEquals(softWhite, out.at(128, 128))
        assertTrue(out.pixels.any { b(it) in b(blue) * 70 / 100..b(blue) * 78 / 100 && b(it) > r(it) + 40 })
    }

    @Test
    fun darkCalculatorButtonIsVisibleOnThePlate() {
        val button = 0xFF3F4044.toInt()
        val out = render { x, y ->
            if (x in 70..90 && y in 124..132) white
            else if ((x - 80) * (x - 80) + (y - 128) * (y - 128) < 1600) button
            else if (x in 150..210 && y in 60..196) green else gray
        }
        assertTrue(r(out.at(60, 110)) in 80..110)
        assertTrue(r(out.at(80, 128)) > 220)
    }

    @Test
    fun whiteRingStaysOnlyBetweenTwoColors() {
        // Chrome keeps it; YouTube Music, with a single color, does not.
        val blue = 0xFF1A73E8.toInt()
        val chrome = render { x, y -> if (disc(x, y, 34)) blue else if (disc(x, y, 44)) white else if (disc(x, y, 85)) red else white }
        assertEquals(softWhite, chrome.at(128, 128 - 40))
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
        assertEquals(softWhite, out.at(92, 110))
        assertEquals(softWhite, out.at(128, 162))
        assertPlate(out.at(128, 10))
    }

    @Test
    fun blackSymbolOnWhiteTurnsWhite() = assertEquals(softWhite, icon(black, white).at(128, 128))

    @Test
    fun blackTextNextToAColoredLogoTurnsWhite() {
        val out = render { x, y ->
            if (y < 70) red else if (x in 90..165 && y in 110..200) black else white
        }
        assertEquals(Kind.LOGO_ON_DARK, out.kind)
        assertEquals(darkRed, out.at(128, 30))
        assertEquals(softWhite, out.at(128, 150))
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
        assertEquals(darkRed, out.at(128, 128))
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
        assertEquals(darkRed, out.at(128, 60))
    }

    @Test
    fun transparentBlackSymbolTurnsWhite() {
        val out = render { x, y -> if (disc(x, y, 110) && !disc(x, y, 60)) black else 0 }
        assertPlate(out.at(128, 128))
        assertTrue(out.pixels.any { it == softWhite })
    }

    @Test
    fun emptyIconDoesNotCrash() {
        renderer.render(IntArray(s * s))
    }
}

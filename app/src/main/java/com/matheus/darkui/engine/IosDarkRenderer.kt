package com.matheus.darkui.engine

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Dark icons with the rules of iOS 18, for a square icon:
 *
 * - an icon that is already dark does not change;
 * - white or black symbol on a color: the symbol takes that color;
 * - logo on white: it keeps its color, and black turns white;
 * - anything else is only dimmed.
 *
 * The outline is never decided here: [shape] is the alpha of the icon shape of
 * the phone. Plain ARGB arrays, no Android types, so tests run this very code.
 */
class IosDarkRenderer(private val size: Int, private val shape: IntArray) {

    enum class Kind { UNCHANGED, SYMBOL_TAKES_BACKGROUND, LOGO_ON_DARK, DIMMED }

    class Output(val pixels: IntArray, val kind: Kind)

    private class Split(val color: IntArray, val alpha: FloatArray, val base: IntArray)

    private val n = size * size

    fun render(icon: IntArray): Output {
        if (icon.any { alphaOf(it) < 255 } && !isPlate(icon)) {
            // The transparency already separates the logo, white parts included.
            recolor(loose(icon), icon)?.let { return it }
        }
        val square = fullBleed(icon)
        val split = separate(square)
        split?.let { recolor(it, square) }?.let { return it }
        // A circle without a background of its own (Chrome) is the symbol itself.
        if (isRound(icon)) recolor(loose(icon), square)?.let { return it }
        if (isDark(mean(square.asList()))) return finish(square, Kind.UNCHANGED)
        return split?.let { figureOnDark(it) } ?: dim(square)
    }

    // --------------------------------------------------------------- iOS rules

    private fun recolor(split: Split, square: IntArray): Output? {
        val base = mean(split.base.asList())
        if (isDark(base)) return finish(square, Kind.UNCHANGED)
        val symbol = (0 until n).filter { split.alpha[it] > 0.95f }
        if (symbol.isEmpty()) return null
        // Something that fills a corner is part of a scene (a book, a photo).
        if (!isNearWhite(base) && fillsCorner(symbol.filter { !isShadow(split.color[it], split.base[it]) })) return null
        // So is a dark drawing that runs out of the icon (the board of True Skate).
        if (isLightNeutral(base) && leavesTheIcon(symbol, split.color)) return null
        return if (isLightNeutral(base)) logoOnDark(split, symbol) else takeBackground(split, symbol)
    }

    private fun fillsCorner(symbol: List<Int>): Boolean {
        val near = size / 16
        // Enough of it along two sides; a bevel or a few stray pixels are not.
        val enough = size * near * 0.15f
        val side = max(
            symbol.count { it % size < near },
            symbol.count { it % size >= size - near }
        )
        val end = max(
            symbol.count { it / size < near },
            symbol.count { it / size >= size - near }
        )
        return side >= enough && end >= enough
    }

    /**
     * For a white symbol, which may carry colored accents (they keep their
     * color), or a plain black one. Dark outlines or details mean no.
     */
    private fun takeBackground(split: Split, area: List<Int>): Output? {
        val symbol = area.filter { !isShadow(split.color[it], split.base[it]) }
        if (symbol.size < area.size * 0.1f) return null
        val white = symbol.count { isWhitish(split, it) }
        val dark = symbol.count { isDarkGray(split.color[it]) }
        val plain = white >= symbol.size * 0.93f
        val ink = inkOnWhite(split)
        val inked = area.count { ink[it] }
        // Colored accents only on a free-standing symbol, not on a scene.
        val edge = size / 32
        val touchesEdge = symbol.any {
            it % size < edge || it % size >= size - edge || it / size < edge || it / size >= size - edge
        }
        // A mascot or a scene has large darker shapes around its white parts.
        val shadow = area.count { !ink[it] && isShadow(split.color[it], split.base[it]) }
        val isLayered = shadow > symbol.size * 0.6f
        val fromWhite = plain || !touchesEdge && !(isLayered && inked > symbol.size * 0.01f) &&
            symbol.count { isDarkGray(split.color[it]) && !ink[it] } <= symbol.size * 0.01f &&
            (white >= symbol.count { !ink[it] } * 0.6f || !isLayered && white >= symbol.size * 0.35f && isBrightDrawing(split, symbol, ink))
        if (!fromWhite && dark < symbol.size * 0.93f) return null
        val color = IntArray(n) { readable(vivid(split.base[it])) }
        val alpha = split.alpha.copyOf()
        val colored = BooleanArray(n) {
            alpha[it] > 0.5f && isColorful(split.color[it]) &&
                symbolWhiteness(split.color[it], split.base[it]) < 0f &&
                !isShadow(split.color[it], split.base[it]) && !ink[it]
        }
        // Real accents have a body; a thin line is just a blurred edge.
        val body = dilate(erode(colored, size / 64), size / 64)
        // An accent in the color of the background (the red bookmark of a red
        // Bible) would vanish in a symbol that takes that same color.
        if (fromWhite && (0 until n).count { body[it] && colored[it] && distance(split.color[it], color[it]) < 90f } > symbol.size * 0.01f) return null
        val accent = BooleanArray(n) { !plain && colored[it] }
        val fullDepth = localMax(FloatArray(n) { if (accent[it]) depth(split.color[it]) else 0f }, size / 24)
        // A darker shape smaller than the symbol belongs to the drawing (the
        // beam of AlfredCamera); a disc or long shadow behind it does not.
        val shade = BooleanArray(n) { alpha[it] > 0.5f && isShadow(split.color[it], split.base[it]) }
        if (fromWhite) discBehind(split, color)?.let { return it }
        val shadeCore = erode(shade, size / 64)
        val detail = BooleanArray(n)
        for (part in components(shade)) {
            if (part.none { shadeCore[it] }) continue
            if (part.any { it % size < edge || it % size >= size - edge || it / size < edge || it / size >= size - edge }) continue
            if (part.size in (symbol.size * 0.03f).toInt()..(symbol.size * 0.5f).toInt()) {
                part.forEach { detail[it] = true }
            }
        }
        if (fromWhite) for (i in 0 until n) {
            if (alpha[i] <= 0f) continue
            val whiteness = symbolWhiteness(mix(split.base[i], split.color[i], alpha[i]), split.base[i])
            when {
                detail[i] -> color[i] = split.color[i]
                accent[i] && body[i] -> {
                    // Around an accent the drawing fades to white; now that the
                    // white has the new color, it has to fade to that color.
                    val white = 1f - min(1f, depth(split.color[i]) / max(1f, fullDepth[i]))
                    val c = split.color[i]
                    val new = color[i]
                    color[i] = rgb(
                        red(c) + (red(new) - 255) * white,
                        green(c) + (green(new) - 255) * white,
                        blue(c) + (blue(new) - 255) * white
                    )
                }
                // Translucent white would turn muddy on a dark plate: the square
                // root keeps it softer than solid white, but still a clear color.
                whiteness >= 0f -> alpha[i] = min(1f, alpha[i] * sqrt(whiteness / alpha[i]))
                // Blurred joint between an accent and the white around it.
                !plain && !isShadow(split.color[i], split.base[i]) -> Unit
                else -> alpha[i] = 0f
            }
        }
        if (fromWhite && inked > 0) cutInk(split, ink, color, alpha)
        return compose(color, alpha, Kind.SYMBOL_TAKES_BACKGROUND)
    }

    /** How far a color is from white. */
    private fun depth(c: Int) = 255f - min(red(c), min(green(c), blue(c)))

    private fun localMax(v: FloatArray, radius: Int): FloatArray {
        fun pass(src: FloatArray, horizontal: Boolean) = FloatArray(n) { i ->
            val p = if (horizontal) i % size else i / size
            val step = if (horizontal) 1 else size
            var best = 0f
            for (d in max(-radius, -p)..min(radius, size - 1 - p)) best = max(best, src[i + d * step])
            best
        }
        return pass(pass(v, true), false)
    }

    private fun isWhitish(split: Split, i: Int) =
        towardsWhite(split.color[i], split.base[i]) > 0.35f || isNearWhite(split.color[i])

    private fun logoOnDark(split: Split, symbol: List<Int>): Output {
        if (symbol.count { isDarkGray(split.color[it]) } >= symbol.size * 0.9f) {
            return compose(IntArray(n) { WHITE }, split.alpha, Kind.LOGO_ON_DARK)
        }
        val inner = innerWhite(split)
        val color = if (inner?.isBadge == true) split.color.copyOf() else lightenDarkParts(split)
        val alpha = split.alpha.copyOf()
        val tone = mean(symbol.map { split.color[it] })
        if (inner?.isBadge != true && contrast(tone, PLATE_BOTTOM) < 4.5f && symbol.count { distance(split.color[it], tone) < 26f } >= symbol.size * 0.9f) {
            // One color: make it readable as a whole; small details keep theirs.
            for (i in 0 until n) if (distance(split.color[i], tone) < 26f) color[i] = readable(tone)
        }
        deepenHighlight(color, split.alpha, symbol)
        if (!isNearWhite(mean(split.base.asList()))) toneDownBody(split, symbol, color)
        if (inner != null) for (i in 0 until n) if (inner.area[i]) {
            // Blend over the new logo color, so the soft edge has no halo.
            color[i] = mix(split.base[i], color[i], split.alpha[i])
            alpha[i] = 1f
        }
        return compose(color, alpha, Kind.LOGO_ON_DARK)
    }

    /**
     * A pale highlight on a logo of one color (the lilac glow of Messages)
     * looks washed out on the dark plate, so it takes the color of the rest.
     */
    private fun deepenHighlight(color: IntArray, alpha: FloatArray, symbol: List<Int>) {
        val pale = symbol.count { saturation(color[it]) < 0.6f }
        if (pale < symbol.size * 0.05f || pale > symbol.size * 0.32f) return
        val main = mean(symbol.filter { saturation(color[it]) >= 0.6f }.map { color[it] })
        val tone = hue(main)
        val isOneColor = isColorful(main) && symbol.count {
            val turn = abs(hue(color[it]) - tone)
            isColorful(color[it]) && min(turn, 6f - turn) < 0.85f
        } >= symbol.size * 0.97f
        if (!isOneColor) return
        for (i in 0 until n) if (alpha[i] > 0f) {
            val wash = ((0.8f - saturation(color[i])) / 0.45f).coerceIn(0f, 1f)
            color[i] = vivid(mix(color[i], main, wash * 0.8f))
        }
    }

    /** Colors look duller on a dark plate than as a full background. */
    private fun vivid(c: Int): Int {
        if (!isColorful(c)) return c
        val top = max(red(c), max(green(c), blue(c))).toFloat()
        val gain = min(255f / top, 1.15f)
        fun channel(v: Int) = ((top - (top - v) * 1.12f) * gain).coerceIn(0f, 255f)
        return rgb(channel(red(c)), channel(green(c)), channel(blue(c)))
    }

    private class InnerWhite(val area: BooleanArray, val isBadge: Boolean)

    /**
     * White enclosed by a filled logo, or on a disc or tile also a drawing with
     * a narrow way out, that has to stay white because the logo is dark.
     */
    private fun innerWhite(split: Split): InnerWhite? {
        val solid = BooleanArray(n) { split.alpha[it] > 0.5f }
        val hull = convexHull(solid) ?: return null
        val area = hull.count { it }
        val rim = erode(hull, 2).let { inside -> BooleanArray(n) { hull[it] && !inside[it] } }
        val near = dilate(solid, size / 96)
        val isBadge = area > n * 0.12f && solid.count { it } >= area * 0.62f &&
            (0 until n).count { rim[it] && near[it] } >= rim.count { it } * 0.86f

        // Size of the piece of the logo each pixel belongs to; 0 when it is a
        // letter or an outline, whose holes are just background.
        val piece = IntArray(n)
        for (part in components(solid)) {
            val w = part.maxOf { it % size } - part.minOf { it % size } + 1
            val h = part.maxOf { it / size } - part.minOf { it / size } + 1
            if (part.size >= n * 0.05f && part.size >= w * h * 0.45f) for (i in part) piece[i] = part.size
        }

        val drawing = BooleanArray(n)
        val holes = components(BooleanArray(n) { hull[it] && !solid[it] })
        val isFace = isFace(holes.filter { part -> part.size >= size / 8 && part.none { rim[it] } }, hull, area)
        for (part in holes) {
            if (part.size < size / 8) continue
            val around = ArrayList<Int>()
            for (i in part) eachNeighbor(i) { j -> if (solid[j]) around += j }
            // Counters of black letters become see-through with the letters.
            if (!isBadge && around.count { isDarkGray(split.color[it]) } > around.size / 2) continue
            val opening = part.count { rim[it] } / 2f
            val belongs = if (opening == 0f) isBadge || part.size < 0.45f * around.maxOf { piece[it] }
            else isBadge && opening < 0.6f * sqrt(part.size.toFloat())
            if (!belongs) continue
            // iOS treats inner white as background, so it turns dark (the
            // YouTube triangle). Only on a dark logo it stays, to be readable.
            // It also stays where it is a face (the lion of Brave).
            val outer = around.maxOf { piece[it] }
            val tone = mean(around.filter { piece[it] == outer }.map { split.color[it] })
            if (contrast(tone, PLATE_BOTTOM) < 3f || isFace && opening == 0f) part.forEach { drawing[it] = true }
        }
        val grown = dilate(drawing, size / 64)
        val inside = erode(hull, 3)
        return InnerWhite(
            BooleanArray(n) { grown[it] && inside[it] && split.alpha[it] < 1f },
            isBadge && drawing.any { it }
        )
    }

    /**
     * A drawing in white made of several large pieces, the same on the left and
     * on the right. In the background color it would look like a negative.
     */
    private fun isFace(holes: List<IntArray>, hull: BooleanArray, area: Int): Boolean {
        val total = holes.sumOf { it.size }
        if (holes.size < 2 || total < area * 0.15f) return false
        val columns = (0 until n).filter { hull[it] }.map { it % size }
        val mirror = columns.min() + columns.max()
        val white = BooleanArray(n).also { m -> holes.forEach { part -> part.forEach { m[it] = true } } }
        val near = dilate(white, size / 96)
        val matching = holes.sumOf { part ->
            part.count { i -> (mirror - i % size).let { x -> x in 0 until size && near[i / size * size + x] } }
        }
        return matching > total * 0.93f
    }

    private fun convexHull(m: BooleanArray): BooleanArray? {
        val points = ArrayList<IntArray>()
        for (y in 0 until size) {
            val row = (0 until size).filter { m[y * size + it] }
            if (row.isNotEmpty()) {
                points += intArrayOf(row.first(), y)
                points += intArrayOf(row.last(), y)
            }
        }
        if (points.size < 6) return null
        fun turn(o: IntArray, a: IntArray, b: IntArray) =
            (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])
        // Points come sorted by y, so each chain walks from top to bottom.
        fun chain(sign: Int): List<IntArray> {
            val out = ArrayList<IntArray>()
            for (p in points) {
                while (out.size > 1 && turn(out[out.size - 2], out.last(), p) * sign >= 0) out.removeAt(out.size - 1)
                out += p
            }
            return out
        }
        fun xAt(c: List<IntArray>, y: Int, pick: (Float, Float) -> Float): Float? {
            var best: Float? = null
            for (k in 1 until c.size) {
                val a = c[k - 1]
                val b = c[k]
                if (y < a[1] || y > b[1]) continue
                val x = if (a[1] == b[1]) pick(a[0].toFloat(), b[0].toFloat())
                else a[0] + (b[0] - a[0]) * (y - a[1]) / (b[1] - a[1]).toFloat()
                best = best?.let { pick(it, x) } ?: x
            }
            return best
        }
        val sides = listOf(chain(1), chain(-1))
        val out = BooleanArray(n)
        for (y in 0 until size) {
            val xs = sides.mapNotNull { c -> xAt(c, y, ::min) } + sides.mapNotNull { c -> xAt(c, y, ::max) }
            if (xs.isEmpty()) continue
            for (x in xs.min().roundToInt()..xs.max().roundToInt()) out[y * size + x] = true
        }
        return out
    }

    /**
     * Dark parts that sat directly on white (calendar digits, a wordmark) would
     * vanish on the plate, and so would a dark main shape (the TikTok note):
     * gray ones turn white, colored ones get brighter. Small enclosed details
     * (eyes) and a dark tile that holds other content stay.
     */
    private fun lightenDarkParts(split: Split): IntArray {
        val out = split.color.copyOf()
        val visible = BooleanArray(n) { split.alpha[it] > 0.02f }
        val weak = BooleanArray(n) { visible[it] && contrast(split.color[it], PLATE_BOTTOM) < 2f }
        val symbolArea = visible.count { it }
        for (part in components(weak)) {
            var plateEdges = 0
            var symbolEdges = 0
            for (i in part) eachNeighbor(i) { j ->
                if (!visible[j]) plateEdges++ else if (!weak[j]) symbolEdges++
            }
            val edges = plateEdges + symbolEdges
            val isMainShape = part.size > symbolArea * 0.35f
            if (plateEdges < edges * 0.25f && !isMainShape) continue
            if (symbolEdges > edges * 0.05f && isTile(part)) {
                // A small dark button (Calculator) would melt into the plate:
                // iOS swaps its light and dark tones.
                val shape0 = BooleanArray(n)
                if (part.size < n * 0.2f && plateEdges > edges * 0.5f) for (i in part) {
                    shape0[i] = true
                }
                if (part.size < n * 0.2f && plateEdges > edges * 0.5f) invertTile(shape0, split, out)
                continue
            }
            // Already readable: it lies on white (the hands of the Clock).
            val shape = BooleanArray(n).also { m -> part.forEach { m[it] = true } }
            val ring = dilate(shape, size / 64).let { near -> (0 until n).filter { near[it] && !shape[it] } }
            if (ring.count { split.alpha[it] > 0.95f && isNearWhite(split.color[it]) } > ring.size * 0.25f) continue
            for (i in part) out[i] = if (isDarkGray(out[i])) WHITE else readable(out[i])
        }
        return out
    }

    private fun isTile(part: IntArray): Boolean {
        val rows = part.groupBy { it / size }
        val spans = rows.values.sumOf { row -> row.max() - row.min() + 1 }
        val width = part.maxOf { it % size } - part.minOf { it % size } + 1
        return spans > width * rows.size * 0.75f
    }

    private fun invertTile(tile: BooleanArray, split: Split, out: IntArray) {
        val area = convexHull(tile) ?: tile
        for (i in 0 until n) if (area[i] && !isColorful(out[i])) {
            // Soft edges inside the button are a mix with its white symbol.
            val seen = if (tile[i]) out[i] else mix(split.base[i], out[i], split.alpha[i])
            val tone = (0.86f - (luma(seen) - 0.22f) * 0.9f).coerceIn(0.14f, 0.86f) * 255f
            out[i] = rgb(tone, tone, tone)
        }
    }

    /**
     * The white body of a camera and the white dial of a clock are toned down
     * on iOS; thin dark hands on them turn white.
     */
    private fun toneDownBody(split: Split, symbol: List<Int>, color: IntArray) {
        val body = BooleanArray(n) {
            split.alpha[it] > 0f && !isColorful(split.color[it]) && luma(split.color[it]) > 0.6f
        }
        if (body.count { it } < symbol.size * 0.35f) return
        val dark = BooleanArray(n) { split.alpha[it] > 0.5f && isDarkGray(color[it]) }
        val hasThickParts = erode(dark, size / 20).any { it }
        val hasHands = !hasThickParts && dark.count { it } > symbol.size * 0.02f
        val besideBody = dilate(body, size / 96)
        for (i in 0 until n) if (split.alpha[i] > 0f) {
            if (isColorful(color[i])) {
                // The soft edge of a colored part still holds some white.
                if (!besideBody[i]) continue
                val c = color[i]
                val white = min(red(c), min(green(c), blue(c))) * (if (hasHands) 0.73f else 0.45f)
                color[i] = rgb(red(c) - white, green(c) - white, blue(c) - white)
                continue
            }
            val l = luma(color[i])
            val tone = when {
                hasHands -> 0.27f + (1f - l) * 0.72f
                l > 0.45f -> 0.45f + (l - 1f) * 0.5f + 0.12f * (1f - (i / size) / size.toFloat())
                else -> l * 0.6f
            }.coerceIn(0f, 1f) * 255f
            color[i] = rgb(tone, tone, tone)
        }
    }

    /** Raises brightness, then lowers saturation, until the color reads on the plate. */
    private fun readable(color: Int): Int = readableCache.getOrPut(color) {
        val top = max(red(color), max(green(color), blue(color))) / 255f
        if (top == 0f) return@getOrPut WHITE
        var c = color
        var value = top
        while (contrast(c, PLATE_MIDDLE) < 4.5f && value < 1f) {
            value = min(1f, value + 0.01f)
            val k = value / top
            c = rgb(red(color) * k, green(color) * k, blue(color) * k)
        }
        val full = c
        var whiten = 0f
        while (contrast(c, PLATE_MIDDLE) < 2.9f && whiten < 1f) {
            whiten += 0.01f
            c = mix(full, WHITE, whiten)
        }
        c
    }

    private val readableCache = HashMap<Int, Int>()

    /**
     * Highlights come down to 0.925 and the average brightness towards 0.45, by
     * at most 35%. Midtones take most of it; white and black barely move.
     */
    /**
     * A figure in its own colors (a mascot, a book) loses only the background,
     * like the dark icons apps provide on iOS.
     */
    private fun figureOnDark(split: Split): Output? {
        val alpha = split.alpha.copyOf()
        // Long shadows belong to the background.
        val shade = BooleanArray(n) { alpha[it] > 0.05f && isShadow(split.color[it], split.base[it]) }
        for (part in components(shade)) {
            val onRim = part.any { it % size == 0 || it % size == size - 1 || it < size || it >= n - size }
            if (onRim) for (i in part) alpha[i] = 0f
        }
        if (saturation(mean(split.base.asList())) < 0.4f) return null
        val figure = BooleanArray(n) { alpha[it] > 0.5f }
        val parts = components(figure)
        val total = parts.sumOf { it.size }
        val largest = parts.maxOfOrNull { it.size } ?: return null
        if (total < n * 0.06f || total > n * 0.65f || largest < total * 0.2f || parts.count { it.size > size / 8 } > 30) return null
        // Photos and game art: they fill the icon, melt into the background, or
        // leave crumbs when they are cut out.
        if (parts.size > 100) return null
        val onRim = (0 until n).count {
            figure[it] && (it % size == 0 || it % size == size - 1 || it < size || it >= n - size)
        }
        if (onRim > size * 1.5f) return null
        val inner = erode(figure, size / 96, edgeIsOutside = false)
        val deeper = erode(figure, size / 48, edgeIsOutside = false)
        val outline = (0 until n).filter { inner[it] && !deeper[it] }
        if (outline.count { distance(split.color[it], split.base[it]) < 45f } > outline.size * 0.12f) return null

        // Black lines around the figure may melt into the plate; what is only
        // black (the smile of Amazon) has to turn white.
        val color = split.color.copyOf()
        val weak = BooleanArray(n) { figure[it] && isDarkGray(color[it]) && contrast(color[it], PLATE_MIDDLE) < 2f }
        val isMostlyBlack = weak.count { it } > total * 0.5f
        for (part in components(weak)) {
            var open = 0
            var closed = 0
            for (i in part) eachNeighbor(i) { j -> if (!figure[j]) open++ else if (!weak[j]) closed++ }
            if (!isMostlyBlack && open < (open + closed) * 0.85f) continue
            val soft = BooleanArray(n).also { m -> part.forEach { m[it] = true } }.let { dilate(it, 2) }
            for (i in 0 until n) if (soft[i] && isDarkGray(color[i])) color[i] = WHITE
        }
        return compose(color, alpha, Kind.LOGO_ON_DARK)
    }

    private fun leavesTheIcon(symbol: List<Int>, color: IntArray): Boolean {
        val margin = size / 64
        val onRim = symbol.count { i ->
            min(min(i % size, size - 1 - i % size), min(i / size, size - 1 - i / size)) == margin &&
                luma(color[i]) < 0.45f && saturation(color[i]) < 0.35f
        }
        return onRim > 4 * size * 0.04f
    }

    /** The light, colorless background of a photo goes dark; what is in front of it stays. */
    private fun darkenScenery(px: IntArray): IntArray {
        val light = FloatArray(n) { luma(px[it]) }
        val pale = BooleanArray(n) { light[it] > 0.45f && saturation(px[it]) < 0.35f }
        // A black and white photo has no object to tell from its background.
        if ((0 until n).count { isColorful(px[it]) } < n * 0.03f) return px
        // The background fills long stretches of the rim. Thin links to what is
        // in front of it (letters, wheels) are cut by the erosion.
        val wide = erode(pale, size / 48, edgeIsOutside = false)
        val scenery = BooleanArray(n)
        for (part in components(wide)) {
            val onRim = part.count { it % size == 0 || it % size == size - 1 || it < size || it >= n - size }
            if (onRim >= size * 0.2f) for (i in part) scenery[i] = true
        }
        val core = dilate(scenery, size / 48)
        for (i in 0 until n) scenery[i] = core[i] && pale[i]
        // Too little to matter, or everything: then nothing stands in front.
        if (scenery.count { it } / n.toFloat() !in 0.12f..0.85f) return px
        // A light page at the bottom (the Bible) is an object, not a background.
        val above = (0 until n / 2).count { scenery[it] } / scenery.count { it }.toFloat()
        if (above !in 0.15f..0.85f) return px

        // Its darker shades follow, through smooth steps only: a sharp edge is
        // the outline of something in front.
        val queue = IntArray(n)
        var tail = 0
        for (i in 0 until n) if (scenery[i]) queue[tail++] = i
        var head = 0
        while (head < tail) {
            val i = queue[head++]
            eachNeighbor(i) { j ->
                if (!scenery[j] && !pale[j] && light[j] > SCENERY_TONE && saturation(px[j]) < 0.45f &&
                    abs(light[i] - light[j]) < 0.05f
                ) {
                    scenery[j] = true
                    queue[tail++] = j
                }
            }
        }
        // Specks of texture inside it, and its soft edges.
        for (part in components(BooleanArray(n) { !scenery[it] })) if (part.size < n * 0.004f) for (i in part) scenery[i] = true
        val edge = dilate(scenery, size / 128)
        for (i in 0 until n) if (edge[i]) scenery[i] = true
        return IntArray(n) {
            if (!scenery[it] || light[it] <= SCENERY_TONE) px[it]
            else mix(BLACK, px[it], (SCENERY_TONE + (light[it] - SCENERY_TONE) * 0.06f) / light[it])
        }
    }

    private fun dim(picture: IntArray): Output {
        val px = darkenScenery(picture)
        val light = FloatArray(n) { luma(px[it]) }
        val highlight = light.copyOf().also { it.sort() }[(n * 0.85f).toInt()]
        val peak = min(1f, 0.925f / max(highlight, 0.01f))
        val lowered = IntArray(n) {
            val k = if (peak == 1f) 1f else 1f + (peak - 1f) * light[it].pow(1f / (1f - peak) - 1f)
            mix(BLACK, px[it], k)
        }
        val average = lowered.sumOf { luma(it).toDouble() }.toFloat() / n
        if (average <= 0.45f) return finish(lowered, Kind.DIMMED)
        val cube = average * average * average
        val keep = ((0.45f - cube) / (average - cube)).coerceIn(0.65f, 1f)
        return finish(IntArray(n) {
            val l = luma(lowered[it])
            scaleLightness(lowered[it], keep + (1f - keep) * l * l)
        }, Kind.DIMMED)
    }

    /** Scales CIE lightness, applied as a gain on linear light. */
    private fun scaleLightness(c: Int, k: Float): Int {
        val y = luminance(c)
        if (y <= 0.0001f) return c
        fun toLightness(v: Float) = if (v > 0.008856f) 116f * v.pow(1f / 3f) - 16f else 903.3f * v
        fun toLight(v: Float) = if (v > 8f) ((v + 16f) / 116f).pow(3) else v / 903.3f
        val gain = toLight(toLightness(y) * k) / y
        return rgb(encode(LINEAR[red(c)] * gain), encode(LINEAR[green(c)] * gain), encode(LINEAR[blue(c)] * gain))
    }

    /**
     * Dark drawing on the white symbol: the eyes of a face, the letter on a
     * tile. The symbol takes a deeper color, so it has to be cut out to be seen.
     */
    private fun inkOnWhite(split: Split): BooleanArray {
        val inkArea = BooleanArray(n)
        val dark = BooleanArray(n) {
            split.alpha[it] > 0.5f && !isWhitish(split, it) &&
                luma(split.color[it]) < max(0.35f, min(0.55f, luma(split.base[it]) * 0.95f))
        }
        val core = erode(dark, size / 128)
        for (part in components(dark)) {
            if (part.none { core[it] }) continue
            val shape = BooleanArray(n).also { m -> part.forEach { m[it] = true } }
            val near = dilate(shape, size / 64)
            val far = dilate(shape, size / 32)
            val ring = (0 until n).filter { far[it] && !near[it] }
            if (ring.count { split.alpha[it] > 0.9f && (isWhitish(split, it) || dark[it]) } > ring.size * 0.9f) {
                part.forEach { inkArea[it] = true }
            }
        }
        return inkArea
    }

    /** Next to the white parts there are only light, colored ones (Gaming Hub). */
    private fun isBrightDrawing(split: Split, symbol: List<Int>, ink: BooleanArray) =
        symbol.count { !ink[it] && luma(split.color[it]) < luma(split.base[it]) + 0.2f } < symbol.size * 0.06f

    private fun cutInk(split: Split, ink: BooleanArray, color: IntArray, alpha: FloatArray) {
        val near = dilate(ink, size / 64)
        val tone = luma(mean((0 until n).filter { ink[it] }.map { split.color[it] }))
        for (i in 0 until n) if (near[i] && split.alpha[i] > 0.9f) {
            if (!ink[i] && isColorful(split.color[i]) && luma(split.color[i]) > luma(split.base[i])) continue
            color[i] = readable(vivid(split.base[i]))
            alpha[i] = min(alpha[i].coerceAtLeast(if (ink[i]) 0f else 1f), 1f) *
                ((luma(split.color[i]) - tone - 0.05f) / (0.9f - tone)).coerceIn(0f, 1f)
        }
    }

    /** A disc that holds the white symbol (Contacts) stays: the disc keeps its deep tone, the symbol takes a light one. */
    private fun discBehind(split: Split, background: IntArray): Output? {
        val darker = BooleanArray(n) {
            val c = split.color[it]
            val base = split.base[it]
            val turn = abs(hue(c) - hue(base))
            split.alpha[it] > 0.5f && isColorful(c) && isColorful(base) &&
                luma(c) < luma(base) * 0.95f && min(turn, 6f - turn) < 0.35f
        }
        val ring = components(darker).maxByOrNull { it.size } ?: return null
        val x0 = ring.minOf { it % size }
        val x1 = ring.maxOf { it % size }
        val y0 = ring.minOf { it / size }
        val y1 = ring.maxOf { it / size }
        val radius = (x1 - x0 + y1 - y0 + 2) / 4f
        if (abs((x1 - x0) - (y1 - y0)) > size * 0.03f || radius !in size * 0.22f..size * 0.46f) return null
        val away = FloatArray(n) {
            hypot(it % size - (x0 + x1) / 2f, it / size - (y0 + y1) / 2f) - radius
        }
        val white = (0 until n).filter { isWhitish(split, it) && luma(split.color[it]) > 0.8f }
        val isHeld = white.isNotEmpty() && white.count { away[it] < -size / 64f } > white.size * 0.93f
        val inside = (0 until n).filter { away[it] < -size / 96f }
        val isFull = inside.count { split.alpha[it] > 0.5f } > inside.size * 0.97f
        if (!isHeld || !isFull || ring.count { away[it] > size / 96f } > ring.size * 0.02f) return null

        val disc = mean(ring.filter { away[it] < -size / 48f }.map { split.color[it] })
        val tone = luma(disc)
        val alpha = FloatArray(n) { (0.5f - away[it]).coerceIn(0f, 1f) }
        val color = IntArray(n) {
            val c = mix(split.base[it], split.color[it], split.alpha[it])
            // Near the edge the old background would shine through.
            val whiteness = if (away[it] > -size / 48f) 0f else ((luma(c) - tone) / (1f - tone)).coerceIn(0f, 1f)
            mix(disc, mix(background[it], WHITE, 0.35f), whiteness)
        }
        return compose(color, alpha, Kind.LOGO_ON_DARK)
    }

    private fun compose(color: IntArray, alpha: FloatArray, kind: Kind): Output {
        dropEdgeRemains(alpha)
        val symbol = enlarge(IntArray(n) {
            ((alpha[it] * 255f).roundToInt() shl 24) or (color[it] and 0xFFFFFF)
        })
        return finish(IntArray(n) {
            over(symbol[it], mix(PLATE_TOP, PLATE_END, (it / size) / (size - 1f)))
        }, kind)
    }

    /** The lit rim of an icon leaves thin marks along its border. */
    private fun dropEdgeRemains(alpha: FloatArray) {
        val near = size / 12
        val parts = components(BooleanArray(n) { alpha[it] > 0.05f })
        val total = parts.sumOf { it.size }
        for (part in parts) {
            if (part.size > total * 0.06f) continue
            val inBorder = part.all { i ->
                val x = i % size
                val y = i / size
                val corner = min(x, size - 1 - x) + min(y, size - 1 - y) < size / 4
                corner || x < near || x >= size - near || y < near || y >= size - near
            }
            if (inBorder) for (i in part) alpha[i] = 0f
        }
    }

    /**
     * Not part of the iOS algorithm: Android symbols are often drawn smaller
     * than on the iPhone, so small ones grow to the size used there. Symbols
     * that reach the edge are left alone.
     */
    private fun enlarge(symbol: IntArray): IntArray {
        val box = bounds(symbol, 127) ?: return symbol
        val edge = size * 0.04f
        if (box.x0 < edge || box.y0 < edge || box.x1 > size - 1 - edge || box.y1 > size - 1 - edge) return symbol
        val scale = min(
            min(SYMBOL_SIZE * size / sqrt(box.w.toFloat() * box.h), SYMBOL_MAX * size / max(box.w, box.h)),
            MAX_ENLARGE
        )
        if (scale < 1.03f) return symbol
        val cx = (box.x0 + box.x1 + 1) / 2f
        val cy = (box.y0 + box.y1 + 1) / 2f
        return resample(symbol, cx, cy, 1f / scale, 1f / scale)
    }

    // -------------------------------------------------------------- separation

    /** iOS icons are opaque squares; older Android icons are circles or loose shapes. */
    private fun fullBleed(icon: IntArray): IntArray {
        if (icon.all { alphaOf(it) == 255 }) return icon
        val box = bounds(icon, 160) ?: return IntArray(n) { WHITE }
        val cx = (box.x0 + box.x1 + 1) / 2f
        val cy = (box.y0 + box.y1 + 1) / 2f
        val scaled = resample(icon, cx, cy, box.w / size.toFloat(), box.h / size.toFloat())
        // The rim of old round icons carries a highlight or a shadow: rebuild it.
        val body = erode(BooleanArray(n) { alphaOf(scaled[it]) > 245 }, if (isRound(icon)) size / 48 else 3)
        val outside = fill(scaled, body)
        return IntArray(n) { if (body[it]) scaled[it] else outside[it] }
    }

    private fun isPlate(icon: IntArray): Boolean {
        val box = bounds(icon, 160) ?: return false
        return fillRatio(icon, box) > 0.74f && box.w / box.h.toFloat() in 0.86f..1.16f && box.w > size * 0.4f
    }

    /** A free-standing logo, as if it were drawn on white. */
    private fun loose(icon: IntArray): Split {
        val white = IntArray(n) { WHITE }
        val box = bounds(icon, 160) ?: return Split(white, FloatArray(n), white)
        val step = max(box.w, box.h) / (size * SYMBOL_MAX)
        val logo = resample(icon, (box.x0 + box.x1 + 1) / 2f, (box.y0 + box.y1 + 1) / 2f, step, step)
        return Split(logo, FloatArray(n) { alphaOf(logo[it]) / 255f }, white)
    }

    /** A circle fills 79% of its box; a rounded square fills more. */
    private fun isRound(icon: IntArray): Boolean {
        val box = bounds(icon, 160) ?: return false
        return fillRatio(icon, box) < 0.84f
    }

    private fun fillRatio(icon: IntArray, box: Box) =
        icon.count { alphaOf(it) > 160 } / (box.w * box.h).toFloat()

    /** The background color, only darker. */
    private fun isShadow(c: Int, base: Int): Boolean {
        val k = luma(c) / max(luma(base), 0.01f)
        if (k !in 0.45f..1f) return false
        if (distance(c, rgb(red(base) * k, green(base) * k, blue(base) * k)) < 24f) return true
        if (!isColorful(c) || !isColorful(base)) return false
        val turn = abs(hue(c) - hue(base))
        return min(turn, 6f - turn) < 0.2f
    }

    /** Null when the icon has no clear background or no clear symbol. */
    private fun separate(px: IntArray): Split? {
        val surface = borderSurface(px) ?: return null
        var base = fill(px, erode(surface, 1, edgeIsOutside = false))
        var dist = FloatArray(n) { distance(px[it], base[it]) }
        // Background showing through a white symbol, on gradients.
        repeat(3) {
            val more = seeThrough(px, base, dist, surface)
            if (more.isEmpty()) return@repeat
            for (i in more) surface[i] = true
            base = fill(px, erode(surface, 1, edgeIsOutside = false))
            dist = FloatArray(n) { distance(px[it], base[it]) }
        }

        // On an off-white background, pure white is the same white.
        val whiteBase = isNearWhite(mean(base.asList()))
        val isBase = BooleanArray(n) {
            surface[it] || dist[it] < (if (whiteBase) 10f else 16f) ||
                whiteBase && distance(px[it], WHITE) < 24f && luma(px[it]) >= luma(base[it])
        }
        absorbSoftShadow(px, base, dist, isBase)
        var paleBody = BooleanArray(n)
        if (whiteBase) {
            // Very pale areas count as part of the logo only when they have a
            // body; a pale line around it is a soft edge or image noise.
            val pale = BooleanArray(n) { !isBase[it] && dist[it] < 60f }
            val core = erode(pale, size / 96)
            val body = dilate(core, size / 64)
            val besideBase = dilate(isBase, size / 96)
            for (part in components(pale)) {
                val isLine = part.none { core[it] }
                for (i in part) if (isLine || !body[i] && besideBase[i]) isBase[i] = true
            }
            paleBody = core
        }
        val color = px.copyOf()
        val alpha = FloatArray(n)
        // Wide enough for the soft edges of low resolution icons.
        val reach = size / 64
        val nearBase = dilate(isBase, reach)
        val nearSymbol = dilate(BooleanArray(n) { !isBase[it] && dist[it] > 30f || paleBody[it] }, reach - 1)
        for (i in 0 until n) {
            if (!nearBase[i]) { alpha[i] = 1f; continue }
            if (!nearSymbol[i]) continue
            // An antialiased pixel mixes the background and the strongest color
            // nearby that explains it.
            var best = i
            val x = i % size
            val y = i / size
            for (yy in max(0, y - reach)..min(size - 1, y + reach)) for (xx in max(0, x - reach)..min(size - 1, x + reach)) {
                val j = yy * size + xx
                if (dist[j] > dist[best] && project(px[i], base[i], px[j]) >= 0f) best = j
            }
            val a = if (best == i) -1f else project(px[i], base[i], px[best])
            alpha[i] = when {
                // A pixel equal to its neighbors is a color of the logo, not a soft edge.
                !isBase[i] && isEven(px, i) -> 1f
                a >= 0f -> a
                isBase[i] -> 0f
                dist[i] < 110f -> dist[i] / 255f
                else -> 1f
            }
            if (alpha[i] < 0.97f) color[i] = px[best]
        }
        val coverage = alpha.count { it > 0.5f } / n.toFloat()
        return if (coverage in 0.008f..(if (isNearWhite(mean(base.asList()))) 0.85f else 0.72f)) Split(color, alpha, base) else null
    }

    private fun isEven(px: IntArray, i: Int): Boolean {
        var same = 0
        eachNeighbor(i) { j -> if (distance(px[i], px[j]) < 6f) same++ }
        return same >= 3
    }

    /**
     * A drop shadow or glow fades from the background without any edge, and
     * ends at the logo. When it flows into a full color it is part of the logo.
     */
    private fun absorbSoftShadow(px: IntArray, base: IntArray, dist: FloatArray, isBase: BooleanArray) {
        val queue = IntArray(n)
        var tail = 0
        for (i in 0 until n) if (isBase[i]) queue[tail++] = i
        var head = 0
        val soft = BooleanArray(n)
        while (head < tail) {
            val i = queue[head++]
            eachNeighbor(i) { j ->
                if (!isBase[j] && !soft[j] && luma(px[j]) <= luma(base[j]) && distance(px[i], px[j]) < SMOOTH_STEP) {
                    soft[j] = true
                    queue[tail++] = j
                }
            }
        }
        for (part in components(soft)) {
            // A shadow meets the background softly all along; a pale shape
            // (the light tile of Translate) only at its palest corner.
            var soften = 0
            var border = 0
            for (i in part) eachNeighbor(i) { j ->
                if (!soft[j]) {
                    border++
                    if (isBase[j]) soften++
                }
            }
            val isLogo = soften < border * 0.35f || part.count { dist[it] > 170f } > part.size * 0.1f
            for (i in part) if (dist[i] < (if (isLogo) 0f else 110f)) isBase[i] = true
        }
    }

    /** The smooth surface along the border: gradients flow, symbol edges stop it. */
    private fun borderSurface(px: IntArray): BooleanArray? {
        val rim = (0 until n).filter {
            val d = min(min(it % size, size - 1 - it % size), min(it / size, size - 1 - it / size))
            d == size / 64
        }
        val tint = mean(rim.map { px[it] })
        if (rim.count { distance(px[it], tint) < 14f } >= rim.size * 0.8f) {
            val plain = mean(rim.map { px[it] }.filter { distance(it, tint) < 14f })
            return BooleanArray(n) { distance(px[it], plain) < (if (isNearWhite(plain)) 8f else 12f) }
        }
        // Grow only through flat areas, so a blurred edge is not a gradient.
        val flat = BooleanArray(n) { i ->
            val x = i % size
            val y = i / size
            distance(px[y * size + max(0, x - 3)], px[y * size + min(size - 1, x + 3)]) < 34f &&
                distance(px[max(0, y - 3) * size + x], px[min(size - 1, y + 3) * size + x]) < 34f
        }
        val label = IntArray(n) { -1 }
        val queue = IntArray(n)
        for (seed in rim) {
            if (label[seed] >= 0 || !flat[seed]) continue
            var head = 0
            var tail = 0
            queue[tail++] = seed
            label[seed] = seed
            while (head < tail) {
                val i = queue[head++]
                eachNeighbor(i) { j ->
                    if (label[j] < 0 && flat[j] && distance(px[i], px[j]) < SMOOTH_STEP) {
                        label[j] = seed
                        queue[tail++] = j
                    }
                }
            }
        }
        val groups = rim.filter { label[it] >= 0 }.groupBy { label[it] }
        val main = groups.maxByOrNull { it.value.size } ?: return null
        val tone = mean(main.value.map { px[it] })
        val kept = groups.filter { (key, value) ->
            key == main.key || distance(mean(value.map { px[it] }), tone) < 34f
        }
        if (kept.values.sumOf { it.size } < rim.size * 0.55f) return null
        val surface = BooleanArray(n) { label[it] in kept }
        return if (surface.count { it } >= n * 0.16f) surface else null
    }

    private fun seeThrough(px: IntArray, base: IntArray, dist: FloatArray, surface: BooleanArray): List<Int> {
        var white = 0
        var other = 0
        val candidate = BooleanArray(n)
        for (i in 0 until n) {
            if (surface[i]) continue
            if (towardsWhite(px[i], base[i]) > 0.85f) white++ else if (dist[i] >= 16f) other++
            candidate[i] = dist[i] < 85f && isColorful(px[i]) && isColorful(base[i]) &&
                towardsWhite(px[i], base[i]) < 0.2f
        }
        if (white < other * 0.5f || white < n * 0.01f) return emptyList()
        // Seen through the symbol means enclosed by it. Next to the open
        // background, a different color is a shape of its own.
        val open = dilate(surface, size / 48)
        val area = BooleanArray(n)
        for (part in components(erode(candidate, 2))) {
            if (part.count { open[it] } <= part.size * 0.02f) part.forEach { area[it] = true }
        }
        val grown = dilate(area, 1)
        return (0 until n).filter { grown[it] && candidate[it] }
    }

    // ------------------------------------------------------------------ pixels

    private fun finish(picture: IntArray, kind: Kind): Output {
        val px = outlineBlack(picture)
        return Output(IntArray(n) { (shape[it] shl 24) or (px[it] and 0xFFFFFF) }, kind)
    }

    /**
     * A black icon has no visible shape on a black wallpaper: a faint line
     * along its edge shows where it ends. The picture itself does not change.
     */
    private fun outlineBlack(px: IntArray): IntArray {
        val inside = BooleanArray(n) { shape[it] > 127 }
        val width = max(2, size / 110)
        val core = erode(inside, width)
        val rim = (0 until n).filter { inside[it] && !core[it] }
        if (rim.isEmpty() || rim.sumOf { luma(px[it]).toDouble() } / rim.size > 0.1) return px
        val out = px.copyOf()
        for (i in rim) if (luma(px[i]) < 0.17f) out[i] = mix(px[i], WHITE, 0.17f - luma(px[i]))
        return out
    }

    private class Box(val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
        val w get() = x1 - x0 + 1
        val h get() = y1 - y0 + 1
    }

    private fun bounds(px: IntArray, minAlpha: Int): Box? {
        var x0 = size; var y0 = size; var x1 = -1; var y1 = -1
        for (i in 0 until n) if (alphaOf(px[i]) > minAlpha) {
            x0 = min(x0, i % size); x1 = max(x1, i % size)
            y0 = min(y0, i / size); y1 = max(y1, i / size)
        }
        return if (x1 < 0) null else Box(x0, y0, x1, y1)
    }

    /**
     * The same for a symbol already told apart from its background: shading and
     * translucent white drift further from the straight line.
     */
    private fun symbolWhiteness(c: Int, base: Int) = project(c, base, WHITE, tolerance = 52f, below = -0.35f)

    /** 0 at [base], 1 at white, -1 when [c] is not between them. */
    private fun towardsWhite(c: Int, base: Int) = project(c, base, WHITE)

    private fun project(c: Int, from: Int, to: Int, tolerance: Float = 34f, below: Float = -0.08f): Float {
        val dr = (red(to) - red(from)).toFloat()
        val dg = (green(to) - green(from)).toFloat()
        val db = (blue(to) - blue(from)).toFloat()
        val len = dr * dr + dg * dg + db * db
        if (len < 1f) return -1f
        val cr = (red(c) - red(from)).toFloat()
        val cg = (green(c) - green(from)).toFloat()
        val cb = (blue(c) - blue(from)).toFloat()
        val t = (cr * dr + cg * dg + cb * db) / len
        val r = sq(cr - t * dr) + sq(cg - t * dg) + sq(cb - t * db)
        if (t < below || r > tolerance * tolerance) return -1f
        return t.coerceIn(0f, 1f)
    }

    /** Extends the known pixels smoothly over the unknown ones (pull-push). */
    private fun fill(px: IntArray, known: BooleanArray): IntArray {
        var s = size
        val levels = ArrayList<FloatArray>()
        val sizes = ArrayList<Int>()
        var cur = FloatArray(n * 4)
        for (i in 0 until n) if (known[i]) {
            cur[i * 4] = red(px[i]).toFloat(); cur[i * 4 + 1] = green(px[i]).toFloat()
            cur[i * 4 + 2] = blue(px[i]).toFloat(); cur[i * 4 + 3] = 1f
        }
        levels += cur; sizes += s
        while (s > 1) {
            val half = (s + 1) / 2
            val next = FloatArray(half * half * 4)
            for (y in 0 until s) for (x in 0 until s) {
                val from = (y * s + x) * 4
                val to = ((y / 2) * half + x / 2) * 4
                val w = cur[from + 3]
                for (k in 0..2) next[to + k] += cur[from + k] * w
                next[to + 3] += w
            }
            for (i in 0 until half * half) {
                val w = next[i * 4 + 3]
                if (w > 0f) {
                    for (k in 0..2) next[i * 4 + k] /= w
                    next[i * 4 + 3] = min(1f, w)
                }
            }
            cur = next; s = half
            levels += cur; sizes += s
        }
        for (level in levels.size - 2 downTo 0) {
            val fine = levels[level]; val fs = sizes[level]
            val coarse = levels[level + 1]; val cs = sizes[level + 1]
            for (y in 0 until fs) for (x in 0 until fs) {
                val i = (y * fs + x) * 4
                val w = fine[i + 3]
                if (w >= 1f) continue
                val fx = ((x + 0.5f) / 2f - 0.5f).coerceIn(0f, cs - 1f)
                val fy = ((y + 0.5f) / 2f - 0.5f).coerceIn(0f, cs - 1f)
                val ax = fx.toInt(); val ay = fy.toInt()
                val bx = min(cs - 1, ax + 1); val by = min(cs - 1, ay + 1)
                val tx = fx - ax; val ty = fy - ay
                for (k in 0..2) {
                    val top = coarse[(ay * cs + ax) * 4 + k] * (1 - tx) + coarse[(ay * cs + bx) * 4 + k] * tx
                    val bottom = coarse[(by * cs + ax) * 4 + k] * (1 - tx) + coarse[(by * cs + bx) * 4 + k] * tx
                    fine[i + k] = fine[i + k] * w + (top * (1 - ty) + bottom * ty) * (1 - w)
                }
                fine[i + 3] = 1f
            }
        }
        val out = levels[0]
        return IntArray(n) { rgb(out[it * 4], out[it * 4 + 1], out[it * 4 + 2]) }
    }

    /** Bilinear sampling centered on ([cx], [cy]) with the given source step per pixel. */
    private fun resample(src: IntArray, cx: Float, cy: Float, stepX: Float, stepY: Float) = IntArray(n) { i ->
        val fx = cx + (i % size + 0.5f - size / 2f) * stepX - 0.5f
        val fy = cy + (i / size + 0.5f - size / 2f) * stepY - 0.5f
        val ax = floor(fx).toInt()
        val ay = floor(fy).toInt()
        var a = 0f; var r = 0f; var g = 0f; var b = 0f
        for (y in ay..ay + 1) for (x in ax..ax + 1) {
            if (x !in 0 until size || y !in 0 until size) continue
            val c = src[y * size + x]
            val w = (1f - abs(fx - x)) * (1f - abs(fy - y)) * alphaOf(c)
            a += w; r += red(c) * w; g += green(c) * w; b += blue(c) * w
        }
        if (a < 0.5f) 0
        else (a.roundToInt().coerceIn(0, 255) shl 24) or (rgb(r / a, g / a, b / a) and 0xFFFFFF)
    }

    private inline fun eachNeighbor(i: Int, body: (Int) -> Unit) {
        val x = i % size
        if (x > 0) body(i - 1)
        if (x < size - 1) body(i + 1)
        if (i >= size) body(i - size)
        if (i < n - size) body(i + size)
    }

    private fun components(m: BooleanArray): List<IntArray> {
        val seen = BooleanArray(n)
        val queue = IntArray(n)
        val out = ArrayList<IntArray>()
        for (start in 0 until n) {
            if (!m[start] || seen[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            while (head < tail) eachNeighbor(queue[head++]) { j ->
                if (m[j] && !seen[j]) {
                    seen[j] = true
                    queue[tail++] = j
                }
            }
            out += queue.copyOf(tail)
        }
        return out
    }

    private fun dilate(m: BooleanArray, r: Int) = spread(m, r, true)

    private fun erode(m: BooleanArray, r: Int, edgeIsOutside: Boolean = true) = spread(m, r, false, edgeIsOutside)

    private fun spread(m: BooleanArray, r: Int, value: Boolean, edgeIsOutside: Boolean = false): BooleanArray {
        fun pass(src: BooleanArray, horizontal: Boolean) = BooleanArray(n) { i ->
            val p = if (horizontal) i % size else i / size
            val step = if (horizontal) 1 else size
            var found = edgeIsOutside && (p < r || p >= size - r)
            var d = -r
            while (!found && d <= r) {
                if (p + d in 0 until size && src[i + d * step] == value) found = true
                d++
            }
            found == value
        }
        return pass(pass(m, true), false)
    }

    private companion object {
        const val PLATE_TOP = 0xFF2E2E2E.toInt()
        /** iOS ends at #141414, which melts into a black wallpaper at the bottom. */
        const val PLATE_END = 0xFF222222.toInt()
        const val PLATE_MIDDLE = 0xFF282828.toInt()
        /** Colors are checked against the iOS plate, so they match it. */
        const val PLATE_BOTTOM = 0xFF141414.toInt()
        const val WHITE = -1
        const val SCENERY_TONE = 0.2f
        const val BLACK = 0xFF000000.toInt()
        const val SMOOTH_STEP = 9f

        /** Symbol size on the plate, as a fraction of the icon. */
        const val SYMBOL_SIZE = 0.62f
        const val SYMBOL_MAX = 0.72f
        const val MAX_ENLARGE = 1.6f

        val LINEAR = FloatArray(256) {
            val s = it / 255f
            if (s <= 0.04045f) s / 12.92f else ((s + 0.055f) / 1.055f).pow(2.4f)
        }

        fun alphaOf(c: Int) = c ushr 24
        fun red(c: Int) = (c shr 16) and 255
        fun green(c: Int) = (c shr 8) and 255
        fun blue(c: Int) = c and 255
        fun sq(v: Float) = v * v

        fun rgb(r: Float, g: Float, b: Float) = BLACK or
            (r.roundToInt().coerceIn(0, 255) shl 16) or
            (g.roundToInt().coerceIn(0, 255) shl 8) or
            b.roundToInt().coerceIn(0, 255)

        fun mix(a: Int, b: Int, t: Float) = rgb(
            red(a) + (red(b) - red(a)) * t,
            green(a) + (green(b) - green(a)) * t,
            blue(a) + (blue(b) - blue(a)) * t
        )

        fun encode(v: Float) =
            255f * if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1f / 2.4f) - 0.055f

        fun over(top: Int, bottom: Int) = mix(bottom, top, alphaOf(top) / 255f)

        fun distance(a: Int, b: Int) = sqrt(
            sq((red(a) - red(b)).toFloat()) + sq((green(a) - green(b)).toFloat()) +
                sq((blue(a) - blue(b)).toFloat())
        )

        fun mean(c: List<Int>): Int {
            var r = 0L; var g = 0L; var b = 0L
            c.forEach { r += red(it); g += green(it); b += blue(it) }
            val k = max(1, c.size).toFloat()
            return rgb(r / k, g / k, b / k)
        }

        fun isNearWhite(c: Int) = distance(c, WHITE) <= 60f

        fun isDark(c: Int) = luma(c) < 0.32f && max(red(c), max(green(c), blue(c))) < 135

        /** White, or the light gray of the Samsung Camera and Clock. */
        fun isLightNeutral(c: Int) = isNearWhite(c) || (!isColorful(c) && luma(c) > 0.55f)

        fun isDarkGray(c: Int) = !isColorful(c) && luma(c) < 0.35f

        /** 0 to 6. */
        fun hue(c: Int): Float {
            val r = red(c); val g = green(c); val b = blue(c)
            val top = max(r, max(g, b))
            val d = max(1, top - min(r, min(g, b))).toFloat()
            return when (top) {
                r -> ((g - b) / d + 6f) % 6f
                g -> (b - r) / d + 2f
                else -> (r - g) / d + 4f
            }
        }

        fun saturation(c: Int): Float {
            val top = max(red(c), max(green(c), blue(c)))
            return if (top == 0) 0f else 1f - min(red(c), min(green(c), blue(c))) / top.toFloat()
        }

        fun isColorful(c: Int) =
            max(red(c), max(green(c), blue(c))) - min(red(c), min(green(c), blue(c))) > 40

        fun luma(c: Int) = (0.2126f * red(c) + 0.7152f * green(c) + 0.0722f * blue(c)) / 255f

        fun contrast(a: Int, b: Int): Float {
            val x = luminance(a) + 0.05f
            val y = luminance(b) + 0.05f
            return max(x, y) / min(x, y)
        }

        fun luminance(c: Int) =
            0.2126f * LINEAR[red(c)] + 0.7152f * LINEAR[green(c)] + 0.0722f * LINEAR[blue(c)]
    }
}

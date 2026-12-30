package com.matheus.darkui.engine

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The automatic dark icon of iOS 18, for a full-bleed square icon:
 *
 * 1. separate the symbol from the background;
 * 2. white or black symbol on a color: the symbol takes that color;
 * 3. symbol on white or black: it keeps its color, and black turns white;
 * 4. put it on the system dark background;
 * 5. when 1-3 do not apply cleanly, only dim the whole icon.
 *
 * Plain ARGB arrays, no Android types, so tests run the production code.
 */
class IosDarkRenderer(private val size: Int) {

    enum class Kind { SYMBOL_TAKES_BACKGROUND, SYMBOL_KEEPS_COLOR, DIMMED }

    class Output(val pixels: IntArray, val kind: Kind)

    private class Split(val color: IntArray, val alpha: FloatArray, val base: IntArray)

    private val n = size * size
    private val mask = squircleMask()

    fun render(icon: IntArray): Output {
        val square = fullBleed(icon)
        separate(square)?.let(::recolor)?.let { return it }
        // A circle without a background of its own (Chrome) is the symbol itself.
        if (isRound(icon)) separate(onWhite(icon))?.let(::recolor)?.let { return it }
        return dim(square)
    }

    // --------------------------------------------------------------- iOS rules

    private fun recolor(split: Split): Output? {
        val base = mean(split.base.asList())
        val plainBase = isNearBlack(base) || isNearWhite(base)
        val symbol = (0 until n).filter { split.alpha[it] > 0.95f }
        if (symbol.isEmpty()) return null

        if (!plainBase) {
            val white = symbol.count { towardsWhite(split.color[it], split.base[it]) > 0.35f || isNearWhite(split.color[it]) }
            val black = symbol.count { isNearBlack(split.color[it]) }
            val fromWhite = white >= symbol.size * 0.85f
            if (!fromWhite && black < symbol.size * 0.85f) return null
            val color = IntArray(n) { readable(split.base[it]) }
            val alpha = split.alpha.copyOf()
            if (fromWhite) for (i in 0 until n) {
                val shown = mix(split.base[i], split.color[i], split.alpha[i])
                val white = towardsWhite(shown, split.base[i])
                when {
                    white >= 0f -> alpha[i] = white
                    // A badge in another color stays; the shadow of the symbol goes.
                    isColorful(split.color[i]) && !isShadow(split.color[i], split.base[i]) -> color[i] = split.color[i]
                    else -> alpha[i] = 0f
                }
            }
            return compose(color, alpha, Kind.SYMBOL_TAKES_BACKGROUND)
        }

        if (symbol.count { isDarkGray(split.color[it]) } >= symbol.size * 0.9f) {
            return compose(IntArray(n) { WHITE }, split.alpha, Kind.SYMBOL_KEEPS_COLOR)
        }
        val color = if (isNearWhite(base)) lightenDarkParts(split) else split.color.copyOf()
        val tone = mean(symbol.map { split.color[it] })
        if (symbol.count { distance(split.color[it], tone) < 26f } >= symbol.size * 0.9f) {
            // One color: make it readable as a whole; small details keep theirs.
            for (i in 0 until n) if (distance(split.color[i], tone) < 26f) color[i] = readable(tone)
        }
        return compose(color, split.alpha, Kind.SYMBOL_KEEPS_COLOR)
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
            if (symbolEdges > edges * 0.05f && isTile(part)) continue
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

    /** Raises brightness, then lowers saturation, until the color reads on the plate. */
    private fun readable(color: Int): Int = readableCache.getOrPut(color) {
        val top = max(red(color), max(green(color), blue(color))) / 255f
        if (top == 0f) return@getOrPut WHITE
        var c = color
        var value = top
        while (contrast(c, PLATE_BOTTOM) < 4.5f && value < 1f) {
            value = min(1f, value + 0.01f)
            val k = value / top
            c = rgb(red(color) * k, green(color) * k, blue(color) * k)
        }
        val full = c
        var whiten = 0f
        while (contrast(c, PLATE_BOTTOM) < 3f && whiten < 1f) {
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
    private fun dim(px: IntArray): Output {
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

    private fun compose(color: IntArray, alpha: FloatArray, kind: Kind): Output {
        val symbol = enlarge(IntArray(n) {
            ((alpha[it] * 255f).roundToInt() shl 24) or (color[it] and 0xFFFFFF)
        })
        return finish(IntArray(n) {
            over(symbol[it], mix(PLATE_TOP, PLATE_BOTTOM, (it / size) / (size - 1f)))
        }, kind)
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
        val plate = fillRatio(icon, box) > 0.74f && box.w / box.h.toFloat() in 0.86f..1.16f && box.w > size * 0.4f
        if (!plate) return onWhite(icon)
        val cx = (box.x0 + box.x1 + 1) / 2f
        val cy = (box.y0 + box.y1 + 1) / 2f
        val scaled = resample(icon, cx, cy, box.w / size.toFloat(), box.h / size.toFloat())
        // The rim of old round icons carries a highlight or a shadow: rebuild it.
        val body = erode(BooleanArray(n) { alphaOf(scaled[it]) > 245 }, if (isRound(icon)) size / 48 else 3)
        val outside = fill(scaled, body)
        return IntArray(n) { if (body[it]) scaled[it] else outside[it] }
    }

    private fun onWhite(icon: IntArray): IntArray {
        val box = bounds(icon, 160) ?: return IntArray(n) { WHITE }
        val step = max(box.w, box.h) / (size * SYMBOL_MAX)
        val symbol = resample(icon, (box.x0 + box.x1 + 1) / 2f, (box.y0 + box.y1 + 1) / 2f, step, step)
        return IntArray(n) { over(symbol[it], WHITE) }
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
        return k < 1f && distance(c, rgb(red(base) * k, green(base) * k, blue(base) * k)) < 40f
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

        val isBase = BooleanArray(n) { surface[it] || dist[it] < 16f }
        val color = px.copyOf()
        val alpha = FloatArray(n)
        val nearBase = dilate(isBase, 2)
        val nearSymbol = dilate(BooleanArray(n) { !isBase[it] && dist[it] > 30f }, 1)
        for (i in 0 until n) {
            if (!nearBase[i]) { alpha[i] = 1f; continue }
            if (!nearSymbol[i]) continue
            // An antialiased pixel mixes the background and the strongest color nearby.
            var best = i
            val x = i % size
            val y = i / size
            for (yy in max(0, y - 2)..min(size - 1, y + 2)) for (xx in max(0, x - 2)..min(size - 1, x + 2)) {
                val j = yy * size + xx
                if (dist[j] > dist[best]) best = j
            }
            val a = project(px[i], base[i], px[best])
            val share = dist[i] / dist[best]
            alpha[i] = if (a >= 0f) a else if (isBase[i]) 0f else if (share < 0.6f) share else 1f
            if (alpha[i] < 0.97f) color[i] = px[best]
        }
        val coverage = alpha.count { it > 0.5f } / n.toFloat()
        return if (coverage in 0.008f..0.72f) Split(color, alpha, base) else null
    }

    /** The smooth surface along the border: gradients flow, symbol edges stop it. */
    private fun borderSurface(px: IntArray): BooleanArray? {
        val rim = (0 until n).filter {
            val d = min(min(it % size, size - 1 - it % size), min(it / size, size - 1 - it / size))
            d == size / 64
        }
        val label = IntArray(n) { -1 }
        val queue = IntArray(n)
        for (seed in rim) {
            if (label[seed] >= 0) continue
            var head = 0
            var tail = 0
            queue[tail++] = seed
            label[seed] = seed
            while (head < tail) {
                val i = queue[head++]
                eachNeighbor(i) { j ->
                    if (label[j] < 0 && distance(px[i], px[j]) < SMOOTH_STEP) {
                        label[j] = seed
                        queue[tail++] = j
                    }
                }
            }
        }
        val groups = rim.groupBy { label[it] }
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
            candidate[i] = dist[i] < 85f && isColorful(px[i]) && isColorful(base[i])
        }
        if (white < other * 0.5f || white < n * 0.01f) return emptyList()
        val area = dilate(erode(candidate, 2), 1)
        return (0 until n).filter { area[it] && candidate[it] }
    }

    // ------------------------------------------------------------------ pixels

    private fun finish(px: IntArray, kind: Kind) =
        Output(IntArray(n) { (mask[it] shl 24) or (px[it] and 0xFFFFFF) }, kind)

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

    /** 0 at [base], 1 at white, -1 when [c] is not between them. */
    private fun towardsWhite(c: Int, base: Int) = project(c, base, WHITE)

    private fun project(c: Int, from: Int, to: Int): Float {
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
        if (t < -0.08f || r > 34f * 34f) return -1f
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

    private fun squircleMask() = IntArray(n) { i ->
        var hit = 0
        for (sy in 0..3) for (sx in 0..3) {
            val x = abs(((i % size) + (sx + 0.5f) / 4f) / size * 2f - 1f)
            val y = abs(((i / size) + (sy + 0.5f) / 4f) / size * 2f - 1f)
            if (x.pow(5) + y.pow(5) <= 1f) hit++
        }
        hit * 255 / 16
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
        const val PLATE_TOP = 0xFF313131.toInt()
        const val PLATE_BOTTOM = 0xFF141414.toInt()
        const val WHITE = -1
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

        fun isNearBlack(c: Int) = distance(c, BLACK) <= 60f
        fun isNearWhite(c: Int) = distance(c, WHITE) <= 60f

        fun isDarkGray(c: Int) = !isColorful(c) && luma(c) < 0.35f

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

package com.matheus.darkui.engine

import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * iOS-style dark appearance, written over plain ARGB arrays (no Android types)
 * so the exact production code can run in a JVM test.
 *
 * 1. Split the icon into background + glyph. Adaptive icons already ship that
 *    split; flat icons are separated by growing the smooth surface that touches
 *    the border.
 * 2. Replace the background with the dark plate.
 * 3. Recolor the glyph: a white/black symbol takes the brand color of the
 *    background it sat on; colored logos keep their colors; black symbols on a
 *    white base turn white.
 * 4. Icons that are already dark are kept, and artwork that cannot be split is
 *    only dimmed.
 */
class IosDarkRenderer(private val size: Int = 256) {

    enum class Kind { BRAND_GLYPH, COLOR_GLYPH, ALREADY_DARK, ARTWORK }

    class Input(
        /** The icon as the launcher draws it. */
        val flat: IntArray,
        /** Adaptive layers, already cropped to the visible 72/108 viewport. */
        val background: IntArray? = null,
        val foreground: IntArray? = null,
        val monochrome: IntArray? = null,
        /** Games: never cut anything out. */
        val keepArtwork: Boolean = false
    )

    class Output(val pixels: IntArray, val kind: Kind)

    /** Glyph colors + coverage, and the background color behind every pixel. */
    private class Split(val color: IntArray, val alpha: FloatArray, val base: IntArray?)

    private val n = size * size
    private val mask = squircleMask()

    fun render(input: Input): Output {
        val bg = input.background
        val fg = input.foreground
        if (bg != null && fg != null) {
            val composite = IntArray(n) { over(fg[it], over(bg[it], BLACK)) }
            if (input.keepArtwork) return artwork(composite)
            splitLayers(bg, fg)?.let { return recolor(it, composite) }
            separate(composite, null)?.let { return recolor(it, composite) }
            splitMonochrome(composite, input.monochrome)?.let { return recolor(it, composite) }
            return artwork(composite)
        }
        return renderLegacy(input.flat, input.keepArtwork)
    }

    // ---------------------------------------------------------------- splitting

    private fun splitLayers(bg: IntArray, fg: IntArray): Split? {
        val coverage = fg.count { alphaOf(it) > 127 } / n.toFloat()
        if (coverage !in 0.008f..0.60f) return null
        val solidBg = IntArray(n) { over(bg[it], BLACK) }
        // Blur removes background patterns so they do not print on the glyph.
        val base = fill(solidBg, BooleanArray(n) { true }, startLevel = 4)
        return Split(fg, FloatArray(n) { alphaOf(fg[it]) / 255f }, base)
    }

    private fun splitMonochrome(composite: IntArray, mono: IntArray?): Split? {
        if (mono == null) return null
        val alpha = FloatArray(n) { alphaOf(mono[it]) / 255f }
        if (alpha.count { it > 0.5f } / n.toFloat() !in 0.008f..0.60f) return null
        val outside = erode(BooleanArray(n) { alpha[it] < 0.05f }, 3)
        if (outside.count { it } < n / 10) return null
        return Split(composite, alpha, fill(composite, outside, 0))
    }

    private fun renderLegacy(flat: IntArray, keepArtwork: Boolean): Output {
        var x0 = size; var y0 = size; var x1 = -1; var y1 = -1; var solid = 0
        for (i in 0 until n) if (alphaOf(flat[i]) > 160) {
            val x = i % size; val y = i / size
            x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y); solid++
        }
        if (x1 < x0) return Output(flat.copyOf(), Kind.ARTWORK)
        val w = x1 - x0 + 1
        val h = y1 - y0 + 1
        val fillRatio = solid / (w * h).toFloat()
        val isPlate = w / h.toFloat() in 0.86f..1.16f && fillRatio > 0.74f && w > size * 0.4f

        if (isPlate) {
            val scaled = resample(flat, x0, y0, w, h, 0f)
            val valid = BooleanArray(n) { alphaOf(scaled[it]) > 245 }
            val filled = fill(scaled, erode(valid, 2), 0)
            val opaque = IntArray(n) { over(scaled[it], filled[it]) }
            if (!keepArtwork) separate(opaque, valid)?.let { return recolor(it, opaque) }
            if (keepArtwork || fillRatio > 0.86f) return artwork(opaque)
        }
        // A free-standing symbol: center it on the plate.
        val fitted = resample(flat, x0, y0, w, h, if (isPlate) 0.12f else 0.17f)
        return recolor(
            Split(fitted, FloatArray(n) { alphaOf(fitted[it]) / 255f }, null), fitted
        )
    }

    /** Separates a flat icon, or null when it has no clear background surface. */
    private fun separate(px: IntArray, valid: BooleanArray?): Split? {
        val inside = erode(valid ?: BooleanArray(n) { true }, 4)
        val inner = erode(inside, 3)
        val ring = (0 until n).filter { inside[it] && !inner[it] }
        if (ring.isEmpty()) return null

        // Connected smooth surfaces: gradients flow through, glyph edges do not.
        val label = IntArray(n) { -1 }
        val queue = IntArray(n)
        for (seed in ring) {
            if (label[seed] >= 0) continue
            var head = 0; var tail = 0
            queue[tail++] = seed; label[seed] = seed
            while (head < tail) {
                val i = queue[head++]
                eachNeighbor(i) { j ->
                    if (label[j] < 0 && inside[j] && distance(px[i], px[j]) < SMOOTH_STEP) {
                        label[j] = seed; queue[tail++] = j
                    }
                }
            }
        }
        val main = ring.groupingBy { label[it] }.eachCount().maxByOrNull { it.value }!!.key
        val meanMain = mean(ring.filter { label[it] == main }.map { px[it] })
        val accepted = ring.map { label[it] }.toSet().filter { l ->
            l == main || distance(mean(ring.filter { label[it] == l }.map { px[it] }), meanMain) < 34f
        }.toSet()
        if (ring.count { label[it] in accepted } < ring.size * 0.55f) return null

        val surface = BooleanArray(n) { label[it] in accepted }
        val insideCount = inside.count { it }
        if (surface.count { it } < insideCount * 0.16f) return null

        var base = fill(px, erode(surface, 1), 0)
        var dist = FloatArray(n) { distance(px[it], base[it]) }
        // A radial gradient seen through a white glyph (Instagram) drifts from
        // the estimate. Absorb those areas and estimate the background again.
        repeat(3) {
            val more = seeThroughAreas(px, base, dist, surface, inside) ?: return@repeat
            for (i in more) surface[i] = true
            base = fill(px, erode(surface, 1), 0)
            dist = FloatArray(n) { distance(px[it], base[it]) }
        }
        val isBg = BooleanArray(n) { surface[it] || !inside[it] || dist[it] < 16f }

        // Un-mix antialiased edges: a pixel next to the background is a blend of
        // the background and the strongest glyph color nearby.
        val color = px.copyOf()
        val alpha = FloatArray(n)
        val nearBg = dilate(isBg, 2)
        val strong = dilate(BooleanArray(n) { !isBg[it] && dist[it] > 30f }, 1)
        for (i in 0 until n) {
            if (!inside[i]) continue
            if (!nearBg[i]) { alpha[i] = 1f; continue }
            if (!strong[i]) continue
            var best = i
            val x = i % size; val y = i / size
            for (yy in max(0, y - 2)..min(size - 1, y + 2))
                for (xx in max(0, x - 2)..min(size - 1, x + 2)) {
                    val j = yy * size + xx
                    if (inside[j] && dist[j] > dist[best]) best = j
                }
            val a = project(px[i], base[i], px[best])
            alpha[i] = if (a < 0f) { if (isBg[i]) 0f else 1f } else a
            if (alpha[i] < 0.97f) color[i] = px[best]
        }
        // The trimmed border repeats the pixel next to it, so shapes that bleed
        // off the icon still reach the edge.
        for (i in 0 until n) if (!inside[i]) {
            var x = (i % size).toFloat(); var y = (i / size).toFloat()
            val c = (size - 1) / 2f
            val len = max(1f, sqrt(sq(c - x) + sq(c - y)))
            val dx = (c - x) / len; val dy = (c - y) / len
            var j = i
            while (!inside[j] && (abs(c - x) > 1f || abs(c - y) > 1f)) {
                x += dx; y += dy
                j = y.roundToInt() * size + x.roundToInt()
            }
            if (inside[j]) { alpha[i] = alpha[j]; color[i] = color[j] }
        }
        val coverage = alpha.count { it > 0.5f } / n.toFloat()
        if (coverage !in 0.008f..0.72f) return null

        keepEnclosedWhites(px, base, BooleanArray(n) { isBg[it] && inside[it] }, surface, alpha, color)
        return Split(color, alpha, base)
    }

    private fun seeThroughAreas(
        px: IntArray, base: IntArray, dist: FloatArray, surface: BooleanArray, inside: BooleanArray
    ): IntArray? {
        var white = 0; var other = 0
        val candidate = BooleanArray(n)
        for (i in 0 until n) {
            if (!inside[i] || surface[i]) continue
            if (whiteness(px[i], base[i]) > 0.85f) white++
            else if (dist[i] >= 16f) other++
            candidate[i] = dist[i] < 85f && chroma(lab(px[i])) > 0.055f && chroma(lab(base[i])) > 0.055f
        }
        if (white < other * 0.5f || white < n * 0.01f) return null
        // Thin candidates are glyph edges, not areas.
        val core = erode(candidate, 2)
        val area = dilate(core, 1)
        return (0 until n).filter { area[it] && candidate[it] }.toIntArray().takeIf { it.isNotEmpty() }
    }

    /**
     * On a white base, white areas trapped inside a colored mark (Chrome's ring,
     * the play triangle) are part of the logo, not see-through background.
     */
    private fun keepEnclosedWhites(
        px: IntArray, base: IntArray, isBg: BooleanArray, surface: BooleanArray,
        alpha: FloatArray, color: IntArray
    ) {
        val hole = BooleanArray(n) { isBg[it] && !surface[it] && lab(base[it]).let { c -> c[0] > 0.86f && chroma(c) < 0.04f } }
        val glyphArea = alpha.count { it > 0.5f }
        for (part in components(hole)) {
            if (part.size > glyphArea * 0.45f || part.size < 6) continue
            val inPart = BooleanArray(n).also { m -> part.forEach { m[it] = true } }
            val grown = dilate(inPart, 4)
            var colored = 0; var total = 0
            for (i in 0 until n) if (grown[i] && !isBg[i] && alpha[i] > 0.9f) {
                total++
                if (chroma(lab(px[i])) > 0.07f) colored++
            }
            if (total == 0 || colored < total * 0.7f) continue
            val touched = dilate(inPart, 3)
            for (i in 0 until n) if (touched[i] && !surface[i]) { alpha[i] = 1f; color[i] = px[i] }
        }
    }

    // --------------------------------------------------------------- recoloring

    private fun recolor(split: Split, composite: IntArray): Output {
        val base = split.base
        val baseLab = base?.let { lab(mean(it.asList())) }
        if (baseLab != null && baseLab[0] < 0.33f) return finish(composite, Kind.ALREADY_DARK)

        if (base != null && baseLab != null && chroma(baseLab) > 0.055f) {
            var total = 0f; var light = 0f; var dark = 0f
            for (i in 0 until n) {
                val a = split.alpha[i]
                if (a < 0.5f) continue
                val c = lab(split.color[i])
                total += a
                if (whiteness(split.color[i], base[i]) > 0.35f || (c[0] > 0.8f && chroma(c) < 0.05f)) light += a
                else if (c[0] < 0.42f && chroma(c) < 0.06f) dark += a
            }
            if (total > 0f && light >= total * 0.78f) return brandGlyph(split, base, fromWhite = true)
            if (total > 0f && dark >= total * 0.80f) return brandGlyph(split, base, fromWhite = false)
        }
        return finish(plate(liftDark(split), split.alpha), Kind.COLOR_GLYPH)
    }

    /** The background color moves into the symbol. */
    private fun brandGlyph(split: Split, base: IntArray, fromWhite: Boolean): Output {
        val color = IntArray(n)
        val alpha = FloatArray(n)
        for (i in 0 until n) {
            val a = split.alpha[i]
            if (a <= 0f) continue
            val shown = mix(base[i], split.color[i], a)
            val c = lab(split.color[i])
            val w = whiteness(shown, base[i])
            when {
                !fromWhite -> { color[i] = vivid(base[i], i); alpha[i] = a }
                w >= 0f -> { color[i] = vivid(base[i], i); alpha[i] = w }
                // A differently colored accent keeps its color; shadows vanish.
                chroma(c) > 0.07f && !isShade(shown, base[i]) -> { color[i] = split.color[i]; alpha[i] = a }
            }
        }
        return finish(plate(color, alpha), Kind.BRAND_GLYPH)
    }

    /** Brand color, brought to a lightness that reads on the dark plate. */
    private fun vivid(brand: Int, index: Int): Int {
        val c = lab(brand)
        val shade = 0.03f - 0.06f * (index / size) / (size - 1f)
        return fromLab(c[0].coerceIn(0.67f, 0.96f) + shade, c[1], c[2])
    }

    /**
     * Dark parts lying directly on the plate would disappear: neutral ones flip
     * to white, colored ones are lightened. Dark details inside the artwork
     * (eyes, lenses) are left alone.
     */
    private fun liftDark(split: Split): IntArray {
        val out = split.color.copyOf()
        val visible = BooleanArray(n) { split.alpha[it] > 0.3f }
        val labs = Array(n) { if (visible[it]) lab(split.color[it]) else ZERO }
        val dark = BooleanArray(n) { visible[it] && labs[it][0] < 0.52f }
        for (part in components(dark)) {
            var toPlate = 0; var toLight = 0; var edges = 0
            var l = 0f; var cSum = 0f
            for (i in part) {
                l += labs[i][0]; cSum += chroma(labs[i])
                eachNeighbor(i) { j ->
                    if (!dark[j]) {
                        edges++
                        if (!visible[j]) toPlate++
                        else if (labs[j][0] > 0.8f && split.alpha[j] > 0.9f) toLight++
                    }
                }
            }
            if (edges == 0 || toPlate < edges * 0.35f) continue
            l /= part.size
            val neutral = cSum / part.size < 0.055f
            if (neutral && toLight > edges * 0.12f) continue
            for (i in part) {
                val c = labs[i]
                out[i] = if (neutral) fromLab(1f - c[0] * 0.35f, c[1], c[2])
                else fromLab(c[0] + (0.64f - l).coerceAtLeast(0f), c[1], c[2])
            }
        }
        return out
    }

    private fun artwork(px: IntArray): Output {
        val average = px.sumOf { lab(it)[0].toDouble() }.toFloat() / n
        if (average < 0.36f) return finish(px, Kind.ALREADY_DARK)
        val gain = if (average > 0.75f) 0.80f else 0.88f
        return finish(IntArray(n) {
            val c = lab(px[it]); fromLab(c[0] * gain, c[1] * gain, c[2] * gain)
        }, Kind.ARTWORK)
    }

    private fun plate(color: IntArray, alpha: FloatArray) = IntArray(n) {
        val t = (it / size) / (size - 1f)
        val base = mix(PLATE_TOP, PLATE_BOTTOM, t)
        if (alpha[it] <= 0f) base else mix(base, color[it], alpha[it])
    }

    private fun finish(px: IntArray, kind: Kind) =
        Output(IntArray(n) { (mask[it] shl 24) or (px[it] and 0xFFFFFF) }, kind)

    // ------------------------------------------------------------------- pixels

    /** Position of [c] between [b] (0) and white (1); -1 when it is another color. */
    private fun whiteness(c: Int, b: Int): Float = project(c, b, WHITE)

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

    private fun isShade(c: Int, b: Int): Boolean {
        val k = (red(c) * red(b) + green(c) * green(b) + blue(c) * blue(b)) /
            max(1f, sq(red(b).toFloat()) + sq(green(b).toFloat()) + sq(blue(b).toFloat()))
        val r = sq(red(c) - k * red(b)) + sq(green(c) - k * green(b)) + sq(blue(c) - k * blue(b))
        return k < 1f && r < 30f * 30f
    }

    /** Extends the known pixels smoothly over the unknown ones (pull-push). */
    private fun fill(px: IntArray, known: BooleanArray, startLevel: Int): IntArray {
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
                val w = if (level < startLevel) 0f else fine[i + 3]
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

    /** Fits a crop into the canvas leaving [margin] free on every side. */
    private fun resample(src: IntArray, x0: Int, y0: Int, w: Int, h: Int, margin: Float): IntArray {
        val span = size * (1f - 2f * margin)
        val sx: Float; val sy: Float
        if (margin == 0f) { sx = w / span; sy = h / span } else { sx = max(w, h) / span; sy = sx }
        val cx = x0 + w / 2f; val cy = y0 + h / 2f
        return IntArray(n) { i ->
            val fx = cx + (i % size + 0.5f - size / 2f) * sx - 0.5f
            val fy = cy + (i / size + 0.5f - size / 2f) * sy - 0.5f
            var a = 0f; var r = 0f; var g = 0f; var b = 0f
            val ax = kotlin.math.floor(fx).toInt(); val ay = kotlin.math.floor(fy).toInt()
            for (dy in 0..1) for (dx in 0..1) {
                val x = ax + dx; val y = ay + dy
                if (x !in 0 until size || y !in 0 until size) continue
                val w2 = (if (dx == 0) 1 - (fx - ax) else fx - ax) * (if (dy == 0) 1 - (fy - ay) else fy - ay)
                val c = src[y * size + x]; val wa = w2 * alphaOf(c)
                a += wa; r += red(c) * wa; g += green(c) * wa; b += blue(c) * wa
            }
            if (a < 0.5f) 0 else (a.roundToInt().coerceIn(0, 255) shl 24) or (rgb(r / a, g / a, b / a) and 0xFFFFFF)
        }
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
            var head = 0; var tail = 0
            queue[tail++] = start; seen[start] = true
            while (head < tail) eachNeighbor(queue[head++]) { j ->
                if (m[j] && !seen[j]) { seen[j] = true; queue[tail++] = j }
            }
            out += queue.copyOf(tail)
        }
        return out
    }

    private fun dilate(m: BooleanArray, r: Int) = spread(m, r, true)

    /** The canvas edge counts as outside, so eroding also trims the border. */
    private fun erode(m: BooleanArray, r: Int) = spread(m, r, false)

    private fun spread(m: BooleanArray, r: Int, value: Boolean): BooleanArray {
        fun pass(src: BooleanArray, horizontal: Boolean) = BooleanArray(n) { i ->
            val p = if (horizontal) i % size else i / size
            val step = if (horizontal) 1 else size
            var found = !value && (p < r || p >= size - r)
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
        val ZERO = FloatArray(3)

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

        /** OKLab: lightness changes keep the perceived hue. */
        fun lab(c: Int): FloatArray {
            val r = LINEAR[red(c)]; val g = LINEAR[green(c)]; val b = LINEAR[blue(c)]
            val l = cbrt(0.41222147f * r + 0.53633254f * g + 0.05144599f * b)
            val m = cbrt(0.2119035f * r + 0.6806995f * g + 0.10739696f * b)
            val s = cbrt(0.08830246f * r + 0.28171884f * g + 0.6299787f * b)
            return floatArrayOf(
                0.21045426f * l + 0.7936178f * m - 0.00407205f * s,
                1.9779985f * l - 2.4285922f * m + 0.4505937f * s,
                0.02590404f * l + 0.78277177f * m - 0.80867577f * s
            )
        }

        fun chroma(c: FloatArray) = sqrt(c[1] * c[1] + c[2] * c[2])

        /** Back to sRGB, lowering chroma only as far as the gamut requires. */
        fun fromLab(lightness: Float, a: Float, b: Float): Int {
            val l0 = lightness.coerceIn(0f, 1f)
            var k = 1f
            var low = 0f
            var high = 1f
            repeat(9) { step ->
                val l = (l0 + 0.39633778f * a * k + 0.21580376f * b * k).pow3()
                val m = (l0 - 0.105561346f * a * k - 0.06385417f * b * k).pow3()
                val s = (l0 - 0.08948418f * a * k - 1.2914855f * b * k).pow3()
                val r = 4.0767417f * l - 3.3077116f * m + 0.23096993f * s
                val g = -1.268438f * l + 2.6097574f * m - 0.34131938f * s
                val bl = -0.0041960863f * l - 0.7034186f * m + 1.7076147f * s
                val ok = min(r, min(g, bl)) >= -0.002f && max(r, max(g, bl)) <= 1.002f
                if ((ok && step == 0) || step == 8) return rgb(gamma(r), gamma(g), gamma(bl))
                if (ok) low = k else high = k
                k = if (step == 7) low else (low + high) / 2f
            }
            return BLACK
        }

        fun Float.pow3() = this * this * this

        fun gamma(v: Float): Float {
            val x = v.coerceIn(0f, 1f)
            return 255f * if (x <= 0.0031308f) x * 12.92f else 1.055f * x.pow(1f / 2.4f) - 0.055f
        }
    }
}

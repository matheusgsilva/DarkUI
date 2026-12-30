package com.matheus.darkui.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import com.matheus.darkui.model.SmartIconResult
import com.matheus.darkui.util.BitmapUtils

/** Android side of [IosDarkRenderer]: drawable in, bitmap out. */
class DarkIconEngine(private val outputSize: Int = 256) {
    companion object {
        /** Part of the cache key: bump it whenever the rendering changes. */
        const val ENGINE_VERSION = 40

        /** Larger than the output, so enlarged symbols stay sharp. */
        private const val WORK_SIZE = 384
    }

    private val renderer = IosDarkRenderer(WORK_SIZE, systemShape())

    fun generate(drawable: Drawable): SmartIconResult {
        val source = IntArray(WORK_SIZE * WORK_SIZE)
        square(drawable).getPixels(source, 0, WORK_SIZE, 0, 0, WORK_SIZE, WORK_SIZE)
        val output = renderer.render(source)

        val large = Bitmap.createBitmap(WORK_SIZE, WORK_SIZE, Bitmap.Config.ARGB_8888)
        large.setPixels(output.pixels, 0, WORK_SIZE, 0, 0, WORK_SIZE, WORK_SIZE)
        val bitmap = Bitmap.createScaledBitmap(large, outputSize, outputSize, true)
        return when (output.kind) {
            IosDarkRenderer.Kind.SYMBOL_TAKES_BACKGROUND ->
                SmartIconResult(bitmap, "iOS • símbolo na cor do fundo")
            IosDarkRenderer.Kind.LOGO_ON_DARK ->
                SmartIconResult(bitmap, "iOS • fundo escuro")
            IosDarkRenderer.Kind.UNCHANGED ->
                SmartIconResult(bitmap, "iOS • já era escuro")
            IosDarkRenderer.Kind.DIMMED ->
                SmartIconResult(bitmap, "iOS • só escurecido")
        }
    }

    /** Alpha of the icon shape of this phone (the One UI squircle on a Galaxy). */
    private fun systemShape(): IntArray {
        val icon = AdaptiveIconDrawable(ColorDrawable(Color.BLACK), ColorDrawable(Color.BLACK))
        val pixels = IntArray(WORK_SIZE * WORK_SIZE)
        BitmapUtils.drawableToBitmap(icon, WORK_SIZE)
            .getPixels(pixels, 0, WORK_SIZE, 0, 0, WORK_SIZE, WORK_SIZE)
        return IntArray(pixels.size) { Color.alpha(pixels[it]) }
    }

    /** Adaptive icons as the full square under the launcher mask, like an iOS icon. */
    private fun square(drawable: Drawable): Bitmap {
        if (drawable !is AdaptiveIconDrawable) return BitmapUtils.drawableToBitmap(drawable, WORK_SIZE)
        val bitmap = Bitmap.createBitmap(WORK_SIZE, WORK_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        // Layers are 108dp wide and the launcher shows the central 72dp.
        val bleed = WORK_SIZE / 4
        for (layer in listOfNotNull(drawable.background, drawable.foreground)) {
            val old = layer.copyBounds()
            layer.setBounds(-bleed, -bleed, WORK_SIZE + bleed, WORK_SIZE + bleed)
            layer.draw(canvas)
            layer.bounds = old
        }
        return bitmap
    }
}

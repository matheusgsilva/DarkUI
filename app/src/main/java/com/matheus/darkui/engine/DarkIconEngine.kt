package com.matheus.darkui.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import com.matheus.darkui.model.SmartIconResult
import com.matheus.darkui.util.BitmapUtils

/** Feeds Android drawables to [IosDarkRenderer], keeping adaptive layers apart. */
class DarkIconEngine(private val size: Int = 256) {
    companion object {
        /** Part of the cache key: bump it whenever the rendering changes. */
        const val ENGINE_VERSION = 27
    }

    private val renderer = IosDarkRenderer(size)

    fun generate(drawable: Drawable, isGame: Boolean = false): SmartIconResult {
        val adaptive = drawable as? AdaptiveIconDrawable
        val background = adaptive?.background
        val foreground = adaptive?.foreground
        val hasLayers = background != null && foreground != null

        val output = renderer.render(
            IosDarkRenderer.Input(
                flat = pixels(BitmapUtils.drawableToBitmap(drawable, size)),
                background = if (hasLayers) layer(background) else null,
                foreground = if (hasLayers) layer(foreground) else null,
                monochrome = if (hasLayers && Build.VERSION.SDK_INT >= 33) {
                    layer(adaptive?.monochrome)
                } else {
                    null
                },
                keepArtwork = isGame
            )
        )

        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(output.pixels, 0, size, 0, 0, size, size)
        return when (output.kind) {
            IosDarkRenderer.Kind.BRAND_GLYPH ->
                SmartIconResult(bitmap, "Dark iOS • cor da marca no símbolo", 0.97f)
            IosDarkRenderer.Kind.COLOR_GLYPH ->
                SmartIconResult(bitmap, "Dark iOS • logo sobre fundo escuro", 0.95f)
            IosDarkRenderer.Kind.ALREADY_DARK ->
                SmartIconResult(bitmap, "Dark iOS • já era escuro", 0.99f)
            IosDarkRenderer.Kind.ARTWORK ->
                SmartIconResult(bitmap, "Dark iOS • arte preservada", 0.85f)
        }
    }

    /** Layers are 108dp wide and the launcher shows the central 72dp. */
    private fun layer(drawable: Drawable?): IntArray? {
        if (drawable == null) return null
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val old = drawable.copyBounds()
        val bleed = size / 4
        drawable.setBounds(-bleed, -bleed, size + bleed, size + bleed)
        drawable.draw(Canvas(bitmap))
        drawable.bounds = old
        return pixels(bitmap)
    }

    private fun pixels(bitmap: Bitmap): IntArray =
        IntArray(size * size).also { bitmap.getPixels(it, 0, size, 0, 0, size, size) }
}

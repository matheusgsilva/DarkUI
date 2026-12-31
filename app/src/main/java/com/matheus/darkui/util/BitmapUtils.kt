package com.matheus.darkui.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable

object BitmapUtils {
    fun drawableToBitmap(drawable: Drawable, size: Int): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val old = Rect(drawable.bounds)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        drawable.bounds = old
        return out
    }

    /**
     * The icon as the home screen shows it. Old icons are plain pictures: the
     * launcher puts them in the icon shape of the phone, so this does it too.
     */
    fun inSystemShape(drawable: Drawable, size: Int): Bitmap {
        val picture = drawableToBitmap(drawable, size)
        if (drawable is AdaptiveIconDrawable) return picture
        val box = opaqueBounds(picture) ?: return picture

        val ratio = box.width() / box.height().toFloat()
        val isPlate = opaqueShare(picture, box) > 0.74f && ratio in 0.86f..1.16f &&
            box.width() > size * 0.4f
        // A plate fills the shape; a loose logo stands on white.
        val background = if (isPlate) {
            picture.getPixel(box.centerX(), box.top + box.height() / 16) or (0xFF shl 24)
        } else {
            Color.WHITE
        }
        val scale = (if (isPlate) 1f else 0.72f) * size / maxOf(box.width(), box.height())
        val halfWidth = box.width() * scale / 2
        val halfHeight = box.height() * scale / 2
        val middle = size / 2f

        val shape = AdaptiveIconDrawable(ColorDrawable(background), null)
        val out = drawableToBitmap(shape, size)
        Canvas(out).drawBitmap(
            picture,
            box,
            RectF(middle - halfWidth, middle - halfHeight, middle + halfWidth, middle + halfHeight),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
            }
        )
        return out
    }

    private fun opaqueBounds(bitmap: Bitmap): Rect? {
        val box = Rect(bitmap.width, bitmap.height, 0, 0)
        forEachOpaque(bitmap, Rect(0, 0, bitmap.width, bitmap.height)) { x, y ->
            box.set(minOf(box.left, x), minOf(box.top, y), maxOf(box.right, x + 1), maxOf(box.bottom, y + 1))
        }
        return box.takeIf { it.right > it.left && it.bottom > it.top }
    }

    private fun opaqueShare(bitmap: Bitmap, box: Rect): Float {
        var count = 0
        forEachOpaque(bitmap, box) { _, _ -> count++ }
        return count / (box.width() * box.height()).toFloat()
    }

    private inline fun forEachOpaque(bitmap: Bitmap, area: Rect, action: (Int, Int) -> Unit) {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        for (y in area.top until area.bottom) for (x in area.left until area.right) {
            if (Color.alpha(pixels[y * bitmap.width + x]) > 160) action(x, y)
        }
    }
}

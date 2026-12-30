package com.matheus.darkui.pack

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import com.matheus.darkui.model.AppIconItem

/** The picture Theme Park shows for the pack: nine of its own icons. */
internal object PackCover {
    private const val SIZE = 512
    private const val COLUMNS = 3

    /** Well-known apps first, so the preview is easy to recognize. */
    private val PREFERRED = listOf(
        "com.whatsapp",
        "com.google.android.youtube",
        "com.sec.android.gallery3d",
        "com.android.chrome",
        "com.samsung.android.dialer",
        "com.sec.android.app.camera",
        "com.instagram.android",
        "com.google.android.apps.messaging",
        "com.sec.android.app.myfiles",
        "com.google.android.gm",
        "com.google.android.apps.maps"
    )

    fun choose(packages: List<String>): List<Int> {
        val known = PREFERRED.map { packages.indexOf(it) }.filter { it >= 0 }
        return (known + packages.indices).distinct().take(COLUMNS * COLUMNS)
    }

    fun draw(items: List<AppIconItem>): Bitmap {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, SIZE.toFloat(),
                Color.rgb(74, 78, 98), Color.rgb(38, 40, 54), Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, SIZE.toFloat(), SIZE.toFloat(), plate)

        val icon = SIZE * 0.24f
        val gap = (SIZE - COLUMNS * icon) / (COLUMNS + 1)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        choose(items.map { it.app.packageName }).forEachIndexed { position, index ->
            val x = gap + (position % COLUMNS) * (icon + gap)
            val y = gap + (position / COLUMNS) * (icon + gap)
            val source = requireNotNull(items[index].generated).bitmap
            canvas.drawBitmap(source, null, RectF(x, y, x + icon, y + icon), paint)
        }
        return bitmap
    }
}

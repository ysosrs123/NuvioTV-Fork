package com.nuvio.tv.ui.util

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import coil3.size.Dimension
import coil3.size.Size
import coil3.transform.Transformation

/** Rounds a picture's own corners once, keeping its size and aspect (Coil's own version crops to the request size). */
class RoundedKeepSizeTransformation(private val radiusPx: Float) : Transformation() {
    override val cacheKey: String = "rounded_keep_size_$radiusPx"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val output = Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(input, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        // The radius is given for the requested size; Coil may decode up to about twice as large, so scale with it.
        val w = (size.width as? Dimension.Pixels)?.px ?: 0
        val h = (size.height as? Dimension.Pixels)?.px ?: 0
        val scale = maxOf(if (w > 0) input.width / w.toFloat() else 0f, if (h > 0) input.height / h.toFloat() else 0f)
            .takeIf { it > 0f } ?: 1f
        val r = (radiusPx * scale).coerceAtMost(minOf(input.width, input.height) / 2f)
        Canvas(output).drawRoundRect(RectF(0f, 0f, input.width.toFloat(), input.height.toFloat()), r, r, paint)
        return output
    }
}

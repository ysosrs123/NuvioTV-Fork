package com.nuvio.tv.ui.v2.appearance

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize

/**
 * The fixed shades over a page's background (the poster wall's vignette, the ambience glow and the side shade) painted
 * once into one picture, so the screen draws them as one layer instead of up to four. Made off the main thread when
 * the page, its look or its accent changes; until it is ready the shades are drawn as before.
 */
object PageScrimBake {
    const val ENABLED = true
    /** The shades are soft gradients: a picture this wide, stretched with filtering, matches them. */
    const val MAX_WIDTH = 960

    /** `adb shell setprop debug.arc.bakescrims 0` draws every shade as its own layer again, for comparing on a box. */
    val switchedOff: Boolean by lazy {
        runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, "debug.arc.bakescrims") as? String
        }.getOrNull() == "0"
    }

    fun on(off: Boolean = switchedOff): Boolean = ENABLED && !off

    fun size(pageWidth: Int, pageHeight: Int): IntSize {
        if (pageWidth <= 0 || pageHeight <= 0) return IntSize(1, 1)
        val w = pageWidth.coerceAtMost(MAX_WIDTH)
        return IntSize(w, (pageHeight.toLong() * w / pageWidth).toInt().coerceAtLeast(1))
    }

    /** The shades in drawing order, as ARGB colours; [wallCentre] and [wallEdges] only over the poster wall. */
    data class Recipe(
        val wallCentre: List<Int>?,
        val wallEdges: List<Int>?,
        val ambience: Int?,
        val shade: List<Int>
    )

    /** How many full-screen layers the recipe draws on its own; the baked picture is one. */
    fun layers(recipe: Recipe): Int =
        (if (recipe.wallCentre != null) 1 else 0) + (if (recipe.wallEdges != null) 1 else 0) +
            (if (recipe.ambience != null) 1 else 0) + 1

    fun paint(canvas: Canvas, w: Float, h: Float, recipe: Recipe) {
        val p = Paint(Paint.DITHER_FLAG)
        recipe.wallCentre?.let {
            p.shader = RadialGradient(w * .5f, h * .48f, w * .65f, it.toIntArray(), null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, p)
        }
        recipe.wallEdges?.let {
            p.shader = LinearGradient(0f, 0f, 0f, h, it.toIntArray(), null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, p)
        }
        recipe.ambience?.let {
            p.shader = RadialGradient(w * .77f, h * .15f, w * .8f, intArrayOf(it, 0), null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, p)
        }
        p.shader = LinearGradient(0f, 0f, w, 0f, recipe.shade.toIntArray(), null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, p)
    }

    /** Paints [recipe] for a page of [pageWidth] x [pageHeight]; call off the main thread. */
    fun bake(recipe: Recipe, pageWidth: Int, pageHeight: Int): ImageBitmap {
        val size = size(pageWidth, pageHeight)
        val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        paint(Canvas(bitmap), size.width.toFloat(), size.height.toFloat(), recipe)
        bitmap.prepareToDraw()
        return bitmap.asImageBitmap()
    }
}

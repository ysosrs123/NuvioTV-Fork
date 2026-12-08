package com.nuvio.tv.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toIntSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * While something covers this content, draw one soft still of it instead. The still is made once, from a small copy,
 * when the cover arrives; nothing is blurred per frame, and the content underneath is hidden while the still covers it.
 * If the still cannot be made the content simply stays sharp.
 */
@Composable
fun Modifier.softWhenCovered(covered: Boolean): Modifier {
    val content = rememberGraphicsLayer()
    val small = rememberGraphicsLayer()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val view = LocalView.current
    val bounds = remember { android.graphics.Rect() }
    val still = remember { mutableStateOf<ImageBitmap?>(null) }
    val shown = remember { Animatable(0f) }
    val hidden = remember { derivedStateOf { still.value != null && shown.value >= 1f } }
    LaunchedEffect(covered) {
        if (covered) {
            withFrameNanos { }
            val full = content.size
            if (full.width > 0 && full.height > 0) {
                val made = try {
                    val target = SoftStill.targetSize(full.width, full.height)
                    small.record(density, direction, target) {
                        scale(target.width / full.width.toFloat(), target.height / full.height.toFloat(), Offset.Zero) {
                            drawLayer(content)
                        }
                    }
                    val shot = small.toImageBitmap()
                    withContext(Dispatchers.Default) { SoftStill.soften(shot) }
                } catch (e: CancellationException) {
                    throw e
                } catch (failure: Throwable) {
                    null
                }
                // Some boxes (Fire TV) cannot render a layer off screen and hand back an empty picture; copy the window instead.
                val result = made ?: try {
                    SoftStill.windowCopy(view, bounds)
                } catch (e: CancellationException) {
                    throw e
                } catch (failure: Throwable) {
                    null
                }
                if (result != null) still.value = result
            }
            if (still.value != null) shown.animateTo(1f, tween(SoftStill.IN_MS))
        } else {
            shown.animateTo(0f, tween(SoftStill.OUT_MS))
            still.value = null
        }
    }
    // The still and its fade sit outside the content's own layer, so fading never records the page again.
    return drawWithContent {
        drawContent()
        val soft = still.value
        val amount = shown.value
        if (soft != null && amount > 0f) {
            drawImage(soft, dstSize = size.toIntSize(), alpha = amount, filterQuality = FilterQuality.Low)
        }
    }
        .onGloballyPositioned {
            val at = it.positionInWindow()
            bounds.set(at.x.toInt(), at.y.toInt(), at.x.toInt() + it.size.width, at.y.toInt() + it.size.height)
        }
        .graphicsLayer { alpha = if (hidden.value) 0f else 1f }
        .drawWithContent {
            content.record(this, layoutDirection, size.toIntSize()) { this@drawWithContent.drawContent() }
            drawLayer(content)
        }
}

internal object SoftStill {
    const val IN_MS = 190
    const val OUT_MS = 150
    private const val WIDTH = 240
    private const val RADIUS = 3
    private const val PASSES = 3

    fun targetSize(width: Int, height: Int): IntSize =
        if (width <= WIDTH) IntSize(width, height)
        else IntSize(WIDTH, (height.toLong() * WIDTH / width).toInt().coerceAtLeast(1))

    /** The window the view draws into: a dialog's own window, else its activity's. */
    private fun windowOf(view: android.view.View): android.view.Window? {
        var parent: android.view.ViewParent? = view.parent
        while (parent != null) {
            if (parent is androidx.compose.ui.window.DialogWindowProvider) return parent.window
            parent = parent.parent
        }
        var context = view.context
        while (context is android.content.ContextWrapper) {
            if (context is android.app.Activity) return context.window
            context = context.baseContext
        }
        return null
    }

    /** A small copy of what the window shows inside [bounds], scaled down by the copy itself, then softened. */
    suspend fun windowCopy(view: android.view.View, bounds: android.graphics.Rect): ImageBitmap? {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return null
        if (bounds.width() <= 0 || bounds.height() <= 0) return null
        val window = windowOf(view) ?: return null
        val target = targetSize(bounds.width(), bounds.height())
        val bitmap = Bitmap.createBitmap(target.width, target.height, Bitmap.Config.ARGB_8888)
        val copied = suspendCancellableCoroutine { done ->
            android.view.PixelCopy.request(window, android.graphics.Rect(bounds), bitmap, { code ->
                if (done.isActive) done.resumeWith(Result.success(code == android.view.PixelCopy.SUCCESS))
            }, android.os.Handler(android.os.Looper.getMainLooper()))
        }
        if (!copied) {
            bitmap.recycle()
            return null
        }
        android.util.Log.i("SoftCover", "page copied from the window (${target.width}x${target.height})")
        return withContext(Dispatchers.Default) { soften(bitmap.asImageBitmap()) }
    }

    fun isFlat(pixels: IntArray): Boolean {
        if (pixels.isEmpty()) return true
        val first = pixels[0]
        return pixels.all { it == first }
    }

    fun soften(shot: ImageBitmap): ImageBitmap? {
        val shotBitmap = shot.asAndroidBitmap()
        val source = if (shotBitmap.config == Bitmap.Config.ARGB_8888) shotBitmap
            else checkNotNull(shotBitmap.copy(Bitmap.Config.ARGB_8888, false))
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        if (source !== shotBitmap) source.recycle()
        shotBitmap.recycle()
        // A copy of one flat colour means the page could not be copied (a page always has something on it);
        // hiding the page behind it would show a black screen, so the page stays sharp.
        if (isFlat(pixels)) {
            android.util.Log.w("SoftCover", "page copy came back flat (${w}x$h, 0x${Integer.toHexString(pixels.firstOrNull() ?: 0)})")
            return null
        }
        var out = premultiply(pixels)
        repeat(PASSES) { out = boxBlur(out, w, h, RADIUS) }
        return Bitmap.createBitmap(unpremultiply(out), w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    /** Blurring straight colours lets transparent pixels pull edges towards grey; blur weighted by alpha instead. */
    fun premultiply(src: IntArray): IntArray = IntArray(src.size) { i ->
        val c = src[i]
        val a = c ushr 24
        if (a == 255) c else (a shl 24) or ((((c shr 16) and 0xFF) * a / 255) shl 16) or
            ((((c shr 8) and 0xFF) * a / 255) shl 8) or ((c and 0xFF) * a / 255)
    }

    fun unpremultiply(src: IntArray): IntArray = IntArray(src.size) { i ->
        val c = src[i]
        val a = c ushr 24
        if (a == 255 || a == 0) c else (a shl 24) or ((((c shr 16) and 0xFF) * 255 / a).coerceAtMost(255) shl 16) or
            ((((c shr 8) and 0xFF) * 255 / a).coerceAtMost(255) shl 8) or ((c and 0xFF) * 255 / a).coerceAtMost(255)
    }

    /** One horizontal and one vertical running-sum pass; edges repeat the border pixel, so the outline stays put. */
    fun boxBlur(src: IntArray, w: Int, h: Int, r: Int): IntArray {
        if (r <= 0 || w == 0 || h == 0) return src.copyOf()
        val tmp = IntArray(src.size)
        val dst = IntArray(src.size)
        pass(src, tmp, w, h, r, horizontal = true)
        pass(tmp, dst, w, h, r, horizontal = false)
        return dst
    }

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val length = if (horizontal) w else h
        val span = 2 * r + 1
        for (line in 0 until lines) {
            fun at(i: Int): Int {
                val p = i.coerceIn(0, length - 1)
                return if (horizontal) src[line * w + p] else src[p * w + line]
            }
            var a = 0; var red = 0; var green = 0; var blue = 0
            for (i in -r..r) {
                val c = at(i)
                a += c ushr 24; red += (c shr 16) and 0xFF; green += (c shr 8) and 0xFF; blue += c and 0xFF
            }
            for (i in 0 until length) {
                val index = if (horizontal) line * w + i else i * w + line
                dst[index] = ((a / span) shl 24) or ((red / span) shl 16) or ((green / span) shl 8) or (blue / span)
                val add = at(i + r + 1)
                val drop = at(i - r)
                a += (add ushr 24) - (drop ushr 24)
                red += ((add shr 16) and 0xFF) - ((drop shr 16) and 0xFF)
                green += ((add shr 8) and 0xFF) - ((drop shr 8) and 0xFF)
                blue += (add and 0xFF) - (drop and 0xFF)
            }
        }
    }
}

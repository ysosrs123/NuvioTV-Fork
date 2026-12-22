package com.nuvio.tv.ui.v2.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import com.nuvio.tv.ui.components.SoftStill
import com.nuvio.tv.ui.screens.player.iec.isAmlogicBox
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * While a film is paused, one soft copy of the paused picture sits under the player panels, so they frost over it like
 * pop-ups over a page; on play they go back to smoke. Where no copy can be made (tunnelled or protected playback, a copy
 * that comes back blank) the panels simply stay smoked. Amlogic boxes are never asked for one: reading a decoded frame
 * back is a likely cause of the box restarting right after a pause.
 */
object PauseFrost {
    const val ENABLED = true
    const val WIDTH = 480
    private const val RADIUS = 6
    private const val PASSES = 3
    /** The last frame has landed by then. */
    internal const val SETTLE_MS = 40L
    const val IN_MS = 190
    const val OUT_MS = 150
    /** Body strength over the frost: Arc's Liquid Glass as its pop-ups over a soft page, Nuvio Original's Liquid Glass a little stronger. */
    const val ARC_LIQUID = .50f
    const val ORIGINAL_LIQUID = .62f

    /** For testing on a box: `adb shell setprop debug.arc.pausefrost 0` keeps the smoke everywhere, 1 allows the copy on Amlogic too. */
    private val property: String? by lazy {
        runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, "debug.arc.pausefrost") as? String
        }.getOrNull()
    }
    private val amlogicBox: Boolean by lazy { isAmlogicBox() }

    class Frost(val still: BackdropStill, val amount: State<Float>)

    /** The paused picture's frost, while there is one; one player at a time. */
    val current = mutableStateOf<Frost?>(null)

    fun on(property: String? = this.property, amlogic: Boolean = amlogicBox): Boolean =
        ENABLED && property != "0" && (!amlogic || property == "1")

    /** Arc's Frosted and Liquid Glass and Nuvio Original's Liquid Glass frost; Standard, Pure Black and Obsidian keep their solid panels. */
    fun frosts(look: ArcLook, arc: Boolean): Boolean =
        look == ArcLook.LIQUID_GLASS || (arc && look == ArcLook.FROSTED_GLASS)

    /** The body over the frost; Frosted Glass keeps its own, only the picture under it softens. */
    fun bodyOver(look: ArcLook, arc: Boolean, smoke: Float): Float = when {
        look == ArcLook.LIQUID_GLASS && arc -> ARC_LIQUID
        look == ArcLook.LIQUID_GLASS -> ORIGINAL_LIQUID
        else -> smoke
    }

    /** The alpha scale on a body made at [smoke] strength, [amount] of the way to [over]. */
    fun bodyScale(smoke: Float, over: Float, amount: Float): Float =
        if (smoke <= 0f) 1f else 1f + (over / smoke - 1f) * amount.coerceIn(0f, 1f)

    /** Blurred as the pop-up still is; null for a flat copy (a blank or black frame), which keeps the panels smoked. */
    fun soften(pixels: IntArray, w: Int, h: Int): IntArray? {
        if (SoftStill.isFlat(pixels)) return null
        var px = SoftStill.premultiply(pixels)
        repeat(PASSES) { px = SoftStill.boxBlur(px, w, h, RADIUS) }
        return SoftStill.unpremultiply(px)
    }

    /** Where the film sits inside a still that covers the whole screen, in still pixels: left, top, right, bottom. */
    fun placement(viewLeft: Int, viewTop: Int, viewWidth: Int, viewHeight: Int, scale: Float): IntArray = intArrayOf(
        (viewLeft * scale).toInt(), (viewTop * scale).toInt(),
        ((viewLeft + viewWidth) * scale).toInt(), ((viewTop + viewHeight) * scale).toInt())

    /** Copies the paused picture from the film's own surface and softens it into a still the size of the screen. */
    suspend fun copy(view: SurfaceView): BackdropStill? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !on()) return null
        if (view.width <= 0 || view.height <= 0 || view.holder.surface?.isValid != true) return null
        val root = view.rootView
        val screenW = root.width.takeIf { it > 0 } ?: return null
        val screenH = root.height.takeIf { it > 0 } ?: return null
        val vw = WIDTH.coerceAtMost(view.width)
        val vh = (vw.toLong() * view.height / view.width).toInt().coerceAtLeast(1)
        val film = Bitmap.createBitmap(vw, vh, Bitmap.Config.ARGB_8888)
        val copied = suspendCancellableCoroutine { cont ->
            PixelCopy.request(view, film, { result -> cont.resume(result == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
        }
        if (!copied) {
            film.recycle()
            android.util.Log.i("PauseFrost", "copy failed, panels stay smoked")
            return null
        }
        val at = IntArray(2).also { view.getLocationInWindow(it) }
        val rootAt = IntArray(2).also { root.getLocationOnScreen(it) }
        return withContext(Dispatchers.Default) {
            val scale = WIDTH / screenW.toFloat()
            val sw = WIDTH
            val sh = (screenH * scale).toInt().coerceAtLeast(1)
            val still = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
            Canvas(still).apply {
                drawColor(android.graphics.Color.BLACK)
                val p = placement(at[0], at[1], view.width, view.height, scale)
                drawBitmap(film, null, Rect(p[0], p[1], p[2], p[3]),
                    android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            }
            val filmPixels = IntArray(vw * vh).also { film.getPixels(it, 0, vw, 0, 0, vw, vh) }
            film.recycle()
            if (SoftStill.isFlat(filmPixels)) {
                still.recycle()
                android.util.Log.i("PauseFrost", "copy came back flat, panels stay smoked")
                return@withContext null
            }
            val pixels = IntArray(sw * sh).also { still.getPixels(it, 0, sw, 0, 0, sw, sh) }
            val soft = soften(pixels, sw, sh) ?: run { still.recycle(); return@withContext null }
            still.setPixels(soft, 0, sw, 0, 0, sw, sh)
            still.prepareToDraw()
            BackdropStill(still.asImageBitmap(), screenW / sw.toFloat(), rootAt[0].toFloat(), rootAt[1].toFloat(), 0f)
        }
    }
}

/**
 * Keeps [PauseFrost.current] in step with the player: a copy shortly after pausing, eased in; eased out and dropped on
 * play. [view] is the film's surface, read when the pause lands.
 */
@Composable
fun PauseFrostEffect(paused: Boolean, tunnelled: () -> Boolean, view: () -> SurfaceView?) {
    val amount = remember { Animatable(0f) }
    val frosts = PauseFrost.frosts(arcLook(), arc = LocalV2Appearance.current != null)
    DisposableEffect(Unit) { onDispose { PauseFrost.current.value = null } }
    LaunchedEffect(paused) {
        if (paused && frosts && PauseFrost.on() && !tunnelled()) {
            delay(PauseFrost.SETTLE_MS)
            val surface = view() ?: return@LaunchedEffect
            val still = try {
                PauseFrost.copy(surface)
            } catch (e: CancellationException) {
                throw e
            } catch (failure: Throwable) {
                android.util.Log.w("PauseFrost", "copy not made, panels stay smoked", failure)
                null
            } ?: return@LaunchedEffect
            amount.snapTo(0f)
            PauseFrost.current.value = PauseFrost.Frost(still, amount.asState())
            amount.animateTo(1f, tween(PauseFrost.IN_MS))
        } else if (PauseFrost.current.value != null) {
            amount.animateTo(0f, tween(PauseFrost.OUT_MS))
            PauseFrost.current.value = null
        }
    }
}

package com.nuvio.tv.ui.v2.appearance

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Shader
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The details page and Sources draw their artwork and the fixed shade over it as one draw: the picture and the shade go
 * through one shader, so each pixel is written once instead of once per layer (page colour, artwork, shade). Nothing is
 * baked and no extra picture is kept: the shader reads the artwork Coil already holds.
 */
object ArtScrim {
    /** Off: Sources scrolls slower with it at 4K, and the details page gains nothing. The layers are drawn one by one. */
    const val ENABLED = false

    /** `adb shell setprop debug.arc.artscrim 1` turns the one draw on, for measuring on a box. */
    private val switchedOn: Boolean by lazy {
        runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, "debug.arc.artscrim") as? String
        }.getOrNull() == "1"
    }

    fun on(wanted: Boolean = ENABLED || switchedOn, sdk: Int = Build.VERSION.SDK_INT): Boolean =
        wanted && sdk >= Build.VERSION_CODES.P

    /**
     * Where ContentScale.Crop with a top, end alignment puts a [bw] x [bh] picture in [w] x [h], rounded the way the
     * image painter rounds it: x scale, y scale, x offset, y offset.
     */
    fun cropTopEnd(bw: Int, bh: Int, w: Float, h: Float, rtl: Boolean): FloatArray {
        if (bw <= 0 || bh <= 0) return floatArrayOf(1f, 1f, 0f, 0f)
        val s = max(w / bw, h / bh)
        val sw = (bw * s).roundToInt()
        val sh = (bh * s).roundToInt()
        val centre = (w.roundToInt() - sw) / 2f
        val dx = (centre * (if (rtl) 0f else 2f)).roundToInt()
        return floatArrayOf(sw.toFloat() / bw, sh.toFloat() / bh, dx.toFloat(), 0f)
    }

    private fun artShader(art: Bitmap, w: Float, h: Float, rtl: Boolean): Shader {
        val m = cropTopEnd(art.width, art.height, w, h, rtl)
        return BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(m[0], m[1]); postTranslate(m[2], m[3]) })
        }
    }

    /** The details page: the artwork with the side shade (a stretched strip picture) over it. */
    fun details(paint: Paint, art: Bitmap, shade: ImageBitmap, w: Float, h: Float, rtl: Boolean) {
        val strip = shade.asAndroidBitmap()
        val shadeShader = BitmapShader(strip, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(w / strip.width, h / strip.height) })
        }
        paint.isFilterBitmap = true
        paint.shader = ComposeShader(artShader(art, w, h, rtl), shadeShader, PorterDuff.Mode.SRC_OVER)
    }

    /** Sources' side shade: the page colour at these alphas across the width. */
    val SOURCES_STOPS = floatArrayOf(0f, .15f, .30f, .50f, .70f, .85f, 1f)
    val SOURCES_SHADE = floatArrayOf(1f, .85f, .40f, .15f, .40f, .85f, 1f)

    /**
     * How much artwork shows through at each stop when the artwork, faded to [artAlpha], sits on the page colour under
     * the shade: the shade over (artwork over page) is the artwork over the page at artAlpha x (1 - shade).
     */
    fun sourcesArtAlpha(artAlpha: Float): FloatArray =
        FloatArray(SOURCES_SHADE.size) { (artAlpha * (1f - SOURCES_SHADE[it])).coerceIn(0f, 1f) }

    /** Sources: the page colour, the faded artwork and the shade, one opaque draw. */
    fun sources(paint: Paint, art: Bitmap, page: Int, artAlpha: Float, w: Float, h: Float, rtl: Boolean) {
        val through = sourcesArtAlpha(artAlpha)
        val mask = LinearGradient(
            0f, 0f, w, 0f,
            IntArray(through.size) { (through[it] * 255f).roundToInt() shl 24 },
            SOURCES_STOPS, Shader.TileMode.CLAMP
        )
        val pageShader = LinearGradient(0f, 0f, w, 0f, page or (0xFF shl 24), page or (0xFF shl 24), Shader.TileMode.CLAMP)
        val shownArt = ComposeShader(artShader(art, w, h, rtl), mask, PorterDuff.Mode.DST_IN)
        paint.isFilterBitmap = true
        paint.isDither = true
        paint.shader = ComposeShader(shownArt, pageShader, PorterDuff.Mode.DST_OVER)
    }
}

/**
 * Shared by the details page's artwork and its side shade, which sit in different parts of the screen: when both are
 * at rest the artwork draws the shade itself and the shade layer draws nothing; when the artwork is opaque and fully
 * shown the page colour under it is skipped.
 */
class DetailArtFold(private val on: Boolean = ArtScrim.on()) {
    var art by mutableStateOf<Bitmap?>(null)
    var artUrl: String? = null
    var artAlpha by mutableStateOf({ 0f })
    var liveGlassSource by mutableStateOf(false)
    var shade by mutableStateOf<ImageBitmap?>(null)
    var shadeAlpha by mutableStateOf({ 0f })
    var trailer by mutableStateOf(false)
    var handoff by mutableStateOf(false)

    fun covers(): Boolean = on && art?.hasAlpha() == false && artAlpha() >= 1f

    /** The live blur reads the artwork alone, so with it on the shade stays its own layer. */
    fun folds(): Boolean = on && !liveGlassSource && !trailer && !handoff && art != null && shade != null &&
        artAlpha() >= 1f && shadeAlpha() >= 1f
}

val LocalDetailArtFold = staticCompositionLocalOf<DetailArtFold?> { null }

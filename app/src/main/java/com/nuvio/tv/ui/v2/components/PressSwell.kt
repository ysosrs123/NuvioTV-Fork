package com.nuvio.tv.ui.v2.components

import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * The card or button in focus swells a little while OK is held and settles back on a damped spring, so the press is
 * answered before the next page arrives. Only the focused item's drawing changes, never the layout.
 */
object PressSwell {
    const val ENABLED = true
    const val SWELL = .035f
    const val DAMPING = .6f
    const val STIFFNESS = 700f
    internal val Settle = spring<Float>(dampingRatio = DAMPING, stiffness = STIFFNESS)
    /** Liquid Glass only: a soft white wash from the middle of the card. */
    const val LIGHT_MS = 260
    const val LIGHT_ALPHA = .12f

    /** `adb shell setprop debug.arc.pressswell 0` turns it off, for comparing on a box. */
    val switchedOff: Boolean by lazy {
        runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, "debug.arc.pressswell") as? String
        }.getOrNull() == "0"
    }

    /** Off with the switch, and when the system's animations are turned off. */
    fun on(animatorScale: Float, off: Boolean = switchedOff): Boolean = ENABLED && !off && animatorScale > 0f

    fun isPress(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

    /** The wash's strength [elapsedMs] after the press: rises quickly, then fades out by [LIGHT_MS]. */
    fun light(elapsedMs: Float): Float {
        if (elapsedMs < 0f || elapsedMs >= LIGHT_MS) return 0f
        val u = elapsedMs / LIGHT_MS
        return LIGHT_ALPHA * sin(PI.toFloat() * min(1f, u * 1.6f)) * (1f - u)
    }

    /** The item's size at [press] 0 to 1; the spring may pass both ends a little. */
    fun scale(press: Float): Float = 1f + SWELL * press

    /** Nuvio Original's posters: held OK grows the focused poster a little more instead of shrinking it back. */
    fun originalPressedScale(focusedScale: Float, on: Boolean): Float = if (on) focusedScale * (1f + SWELL) else 1f

    @Composable
    fun rememberOn(): Boolean {
        val context = LocalContext.current
        return remember(context) {
            on(runCatching {
                android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            }.getOrDefault(1f))
        }
    }
}

/** For a tv Card's pressedScale: Arc swells through its focus decoration, so Arc keeps the library's pressed size. */
@Composable
fun arcPressedScale(focusedScale: Float): Float {
    if (LocalV2Appearance.current != null) return 1f
    return PressSwell.originalPressedScale(focusedScale, PressSwell.rememberOn())
}

/** How far the item is pressed, 0 to 1; null while the swell is off. */
@Composable
internal fun rememberPressSwell(focused: Boolean): Animatable<Float, AnimationVector1D>? {
    if (!PressSwell.rememberOn()) return null
    val swell = remember { Animatable(0f) }
    // The release goes to whatever has the focus by then, so an item left while OK is held settles here.
    LaunchedEffect(focused) { if (!focused && swell.value != 0f) swell.animateTo(0f, PressSwell.Settle) }
    return swell
}

/**
 * Follows OK on the way to the focused node and never consumes it, so the press still reaches the item. It adds no layer:
 * one that comes and goes with the focus takes what is drawn after it in the same chain with it.
 */
@Composable
internal fun Modifier.pressSwell(swell: Animatable<Float, AnimationVector1D>, focused: Boolean): Modifier {
    val scope = rememberCoroutineScope()
    return onPreviewKeyEvent { event ->
        if (focused && PressSwell.isPress(event.nativeKeyEvent.keyCode)) {
            when (event.nativeKeyEvent.action) {
                KeyEvent.ACTION_DOWN -> if (event.nativeKeyEvent.repeatCount == 0) scope.launch { swell.animateTo(1f, PressSwell.Settle) }
                KeyEvent.ACTION_UP -> scope.launch { swell.animateTo(0f, PressSwell.Settle) }
            }
        }
        false
    }
}

/** The swell as plain drawing, for items without a focus layer of their own. */
internal fun Modifier.drawPressSwell(swell: Animatable<Float, AnimationVector1D>): Modifier = drawWithContent {
    val s = PressSwell.scale(swell.value)
    if (s == 1f) drawContent() else scale(s) { this@drawWithContent.drawContent() }
}

/**
 * Liquid Glass's soft light from the middle of the item when OK is pressed on it. Key events reach this modifier only
 * while the item or something inside it has focus, so it needs no focus state of its own.
 */
@Composable
internal fun Modifier.pressLight(shape: Shape): Modifier {
    if (!PressSwell.rememberOn()) return this
    val light = remember { Animatable(PressSwell.LIGHT_MS.toFloat()) }
    val scope = rememberCoroutineScope()
    return onPreviewKeyEvent { event ->
        if (PressSwell.isPress(event.nativeKeyEvent.keyCode) && event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
            event.nativeKeyEvent.repeatCount == 0) scope.launch {
            light.snapTo(0f)
            light.animateTo(PressSwell.LIGHT_MS.toFloat(), tween(PressSwell.LIGHT_MS, easing = LinearEasing))
        }
        false
    }.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val wash = Brush.radialGradient(listOf(Color.White, Color.Transparent),
            center = Offset(size.width / 2f, size.height / 2f), radius = size.maxDimension * .6f)
        onDrawWithContent {
            drawContent()
            val a = PressSwell.light(light.value)
            if (a > 0f) drawOutline(outline, wash, alpha = a)
        }
    }
}

/** Nuvio Original's posters in Liquid Glass take the same soft light; every other look and Arc are left as they are. */
@Composable
fun Modifier.originalPressLight(shape: Shape): Modifier =
    if (LocalV2Appearance.current == null && arcLook() == ArcLook.LIQUID_GLASS) pressLight(shape) else this

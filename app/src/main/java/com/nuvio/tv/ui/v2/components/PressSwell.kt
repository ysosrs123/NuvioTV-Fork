package com.nuvio.tv.ui.v2.components

import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * The card or button in focus swells a little while OK is held and settles back on a damped spring, so the press is
 * answered before the next page arrives. Only the focused item's drawing layer changes, never the layout.
 */
object PressSwell {
    const val ENABLED = true
    const val SWELL = .035f
    const val DAMPING = .6f
    const val STIFFNESS = 700f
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

/**
 * The swell on the item in focus, with the soft light in Liquid Glass. It reads OK on the way to the focused node and
 * never consumes it, so the press still reaches the item.
 */
@Composable
internal fun Modifier.pressSwell(focused: Boolean, shape: Shape, liquid: Boolean): Modifier {
    if (!focused) return this
    if (!PressSwell.rememberOn()) return this
    val swell = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val pressSpring = remember { spring<Float>(dampingRatio = PressSwell.DAMPING, stiffness = PressSwell.STIFFNESS) }
    return onPreviewKeyEvent { event ->
        if (PressSwell.isPress(event.nativeKeyEvent.keyCode)) {
            when (event.nativeKeyEvent.action) {
                KeyEvent.ACTION_DOWN -> if (event.nativeKeyEvent.repeatCount == 0) scope.launch { swell.animateTo(1f, pressSpring) }
                KeyEvent.ACTION_UP -> scope.launch { swell.animateTo(0f, pressSpring) }
            }
        }
        false
    }.graphicsLayer {
        val s = 1f + PressSwell.SWELL * swell.value
        scaleX = s
        scaleY = s
    }.then(if (liquid) Modifier.pressLight(shape) else Modifier)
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

package com.nuvio.tv.ui.v2.atmosphere

import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import com.nuvio.tv.core.atmosphere.motion.AtmosMotion

/**
 * Where the running effect and the focused card meet: the effect layer puts its motion here, and the card that
 * holds the focus draws the motion's own part on itself (snow settling, splashes, a neon edge).
 */
internal class AtmosphereFocusStage {
    var motion: AtmosMotion? by mutableStateOf(null)
    var sink: AtmosCanvasSink? = null
    var pixelsPerDp = 0f
    val frame = mutableLongStateOf(0L)
    private var holder: Any? = null

    fun take(card: Any, widthDp: Float, heightDp: Float) {
        val env = motion?.env ?: return
        if (holder !== card) {
            holder = card
            env.focusSerial++
        }
        env.hasFocus = true
        env.focusX = 0f
        env.focusY = 0f
        env.focusW = widthDp
        env.focusH = heightDp
    }

    /** The motion to draw on [card], or null. Only the card with the focus reads the frame clock. */
    fun motionFor(card: Any, focused: Boolean): AtmosMotion? {
        if (!focused) {
            leave(card)
            return null
        }
        val running = motion ?: return null
        frame.longValue
        return running
    }

    fun leave(card: Any) {
        if (holder !== card) return
        holder = null
        motion?.env?.hasFocus = false
    }

    fun clear() {
        motion?.env?.hasFocus = false
        motion = null
        sink = null
        holder = null
    }
}

internal val LocalAtmosphereFocusStage = staticCompositionLocalOf<AtmosphereFocusStage?> { null }

/**
 * Pixels for one unit of a card effect. The card's own density carries the interface scale, so the snow, splashes
 * and tube grow and shrink with the cards; the screen's figure is only the fallback.
 */
internal fun atmosCardScale(cardDensity: Float, screenPixelsPerDp: Float): Float =
    if (cardDensity > 0f && cardDensity.isFinite()) cardDensity else screenPixelsPerDp

/**
 * Draws the active theme's focus detail over this card while it holds the focus; the card itself sits in its own
 * layer below, so only the detail is drawn again each frame. Nothing is added without a theme.
 */
internal fun Modifier.atmosphereFocusDetail(stage: AtmosphereFocusStage?, focused: State<Boolean>): Modifier {
    if (stage == null) return this
    return drawWithContent {
        drawContent()
        val motion = stage.motionFor(focused, focused.value) ?: return@drawWithContent
        val sink = stage.sink ?: return@drawWithContent
        val scale = atmosCardScale(density, stage.pixelsPerDp)
        if (scale <= 0f) return@drawWithContent
        stage.take(focused, size.width / scale, size.height / scale)
        if (motion.env.master <= 0f) return@drawWithContent
        drawIntoCanvas {
            sink.canvas = it.nativeCanvas
            sink.pixelsPerDp = scale
            motion.drawFocus(sink)
            sink.canvas = null
        }
    }.graphicsLayer()
}

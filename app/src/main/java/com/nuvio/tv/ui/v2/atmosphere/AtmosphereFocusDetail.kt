package com.nuvio.tv.ui.v2.atmosphere

import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.nuvio.tv.core.atmosphere.motion.AtmosMotion
import com.nuvio.tv.core.atmosphere.motion.STAGE_W
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.ceil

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
    private var detail: DetailLayer? = null
    private val places = WeakHashMap<Any, CardPlace>()

    /** Where [card] was last placed; the card writes it, the effect layer reads it only for the card with the focus. */
    fun placeFor(card: Any): CardPlace = places.getOrPut(card) { CardPlace() }

    /**
     * Puts the focused card's place on the stage into the motion, for an effect that starts from the card.
     * [pixelsPerUnit] is the effect layer's width over the stage width.
     */
    fun measure(layer: LayoutCoordinates?, pixelsPerUnit: Float, mirrored: Boolean) {
        val env = motion?.env ?: return
        val card = holder?.let { places[it] }?.coords
        if (!env.hasFocus || layer == null || card == null || !layer.isAttached || !card.isAttached || pixelsPerUnit <= 0f) {
            env.placeKnown = false
            return
        }
        val box = try {
            layer.localBoundingBoxOf(card, clipBounds = false)
        } catch (_: IllegalArgumentException) {
            env.placeKnown = false
            return
        }
        val left = box.left / pixelsPerUnit
        val width = box.width / pixelsPerUnit
        env.placeX = if (mirrored) STAGE_W - left - width else left
        env.placeY = box.top / pixelsPerUnit
        env.placeW = width
        env.placeH = box.height / pixelsPerUnit
        env.placeKnown = true
    }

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
        detail = null
    }

    /** The focused card hands over its own clipped layer; the effect layer draws the detail into it each frame. */
    internal fun attach(layer: GraphicsLayer, density: Density, cardWidth: Float, cardHeight: Float, scale: Float) {
        detail = DetailLayer(layer, density, cardWidth, cardHeight, scale)
    }

    internal fun detach(layer: GraphicsLayer) {
        if (detail?.layer === layer) detail = null
    }

    /**
     * Records this frame's detail into the focused card's layer. Only that layer changes, so the card and the page
     * around it are not drawn again, and the box redraws only the card and the room above it.
     */
    fun drawDetail() {
        val target = detail ?: return
        val running = motion?.takeIf { it.env.master > 0f }
        val canvasSink = sink
        val room = detailRoom(target.scale)
        val width = ceil(target.cardWidth + room.side * 2).toInt()
        val height = ceil(target.cardHeight + room.top + room.bottom).toInt()
        target.layer.topLeft = IntOffset(-room.side.toInt(), -room.top.toInt())
        target.layer.clip = true
        target.layer.record(target.density, LayoutDirection.Ltr, IntSize(width, height)) {
            if (running == null || canvasSink == null) return@record
            translate(room.side.toInt().toFloat(), room.top.toInt().toFloat()) {
                drawIntoCanvas {
                    canvasSink.canvas = it.nativeCanvas
                    canvasSink.pixelsPerDp = target.scale
                    running.drawFocus(canvasSink)
                    canvasSink.canvas = null
                }
            }
        }
    }

    /** Held weakly: the coordinates reach the whole page, and this list outlives it. */
    internal class CardPlace {
        private var held: WeakReference<LayoutCoordinates>? = null
        var coords: LayoutCoordinates?
            get() = held?.get()
            set(value) {
                if (held?.get() !== value) held = value?.let(::WeakReference)
            }
    }

    private class DetailLayer(
        val layer: GraphicsLayer,
        val density: Density,
        val cardWidth: Float,
        val cardHeight: Float,
        val scale: Float
    )
}

/** Room around the card for detail that reaches past it: the snow cap and falling clumps above, splashes and glow at the sides. */
internal class DetailRoom(val top: Float, val side: Float, val bottom: Float)

internal fun detailRoom(pixelsPerDp: Float): DetailRoom =
    DetailRoom(top = DETAIL_ROOM_TOP_DP * pixelsPerDp, side = DETAIL_ROOM_SIDE_DP * pixelsPerDp, bottom = DETAIL_ROOM_SIDE_DP * pixelsPerDp)

private const val DETAIL_ROOM_TOP_DP = 48f
private const val DETAIL_ROOM_SIDE_DP = 24f

internal val LocalAtmosphereFocusStage = staticCompositionLocalOf<AtmosphereFocusStage?> { null }

/**
 * Pixels for one unit of a card effect. The card's own density carries the interface scale, so the snow, splashes
 * and tube grow and shrink with the cards; the screen's figure is only the fallback.
 */
internal fun atmosCardScale(cardDensity: Float, screenPixelsPerDp: Float): Float =
    if (cardDensity > 0f && cardDensity.isFinite()) cardDensity else screenPixelsPerDp

/**
 * Shows the active theme's focus detail over this card while it holds the focus. The card sits in its own layer, and
 * the detail in a clipped layer of its own that the effect layer redraws each frame, so the card is not drawn again
 * and only the card's area of the screen changes. Nothing is added without a theme.
 */
internal fun Modifier.atmosphereFocusDetail(stage: AtmosphereFocusStage?, focused: State<Boolean>): Modifier {
    if (stage == null) return this
    val place = stage.placeFor(focused)
    return onPlaced { place.coords = it }.drawWithCache {
        val layer = obtainGraphicsLayer()
        onDrawWithContent {
            drawContent()
            if (!focused.value) {
                stage.leave(focused)
                stage.detach(layer)
                return@onDrawWithContent
            }
            val scale = atmosCardScale(density, stage.pixelsPerDp)
            if (scale <= 0f) return@onDrawWithContent
            stage.take(focused, size.width / scale, size.height / scale)
            if (stage.motion?.drawsOnCard == false) {
                stage.detach(layer)
                return@onDrawWithContent
            }
            stage.attach(layer, Density(density, fontScale), size.width, size.height, scale)
            drawLayer(layer)
        }
    }.graphicsLayer()
}

package com.nuvio.tv.ui.v2.atmosphere

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.nuvio.tv.core.atmosphere.motion.AtmosMath
import com.nuvio.tv.ui.v2.components.arcPageColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Noir's way into a title: the page freezes, the room behind the card stretches away while the card keeps its size
 * (a dolly zoom), then the card grows to the full screen and gives way to the title page, which has opened beneath it.
 */
internal class NoirDolly(private val scope: CoroutineScope) {
    internal val sources = LinkedHashSet<NoirDollySourceNode>()
    internal var origin = Offset.Zero
    internal var pending: NoirDollyPending? by mutableStateOf(null)
    var shot: NoirShot? by mutableStateOf(null)
        internal set

    /** Takes the opening over when a card holds the focus: [go] runs once the page has been frozen. */
    fun open(go: () -> Unit): Boolean {
        if (pending != null || shot != null) return false
        val card = sources.firstOrNull { it.focused.value }?.bounds() ?: return false
        val rect = card.translate(-origin)
        if (rect.width < 2f || rect.height < 2f) return false
        pending = NoirDollyPending(rect, go)
        return true
    }

    internal fun captured(room: GraphicsLayer, card: GraphicsLayer, open: NoirDollyPending, width: Float, height: Float) {
        pending = null
        scope.launch {
            try {
                val roomShot = runCatching { room.toImageBitmap() }.getOrNull()
                val cardShot = runCatching { card.toImageBitmap() }.getOrNull()
                if (roomShot != null && cardShot != null) shot = NoirShot(roomShot, cardShot, open.rect, width, height)
            } finally {
                open.go()
            }
        }
    }

    internal fun finished() {
        shot = null
    }
}

internal class NoirDollyPending(val rect: Rect, val go: () -> Unit)

class NoirShot internal constructor(
    internal val room: ImageBitmap,
    internal val card: ImageBitmap,
    internal val rect: Rect,
    internal val width: Float,
    internal val height: Float
)

/** Set while Noir is on Home and moving; null everywhere else, so nothing below costs anything. */
internal val LocalNoirDolly = staticCompositionLocalOf<NoirDolly?> { null }

/** Lets the dolly find the focused card on screen when a title is opened. */
internal fun Modifier.noirDollySource(dolly: NoirDolly?, focused: State<Boolean>): Modifier =
    if (dolly == null) this else then(NoirDollySourceElement(dolly, focused))

private data class NoirDollySourceElement(val dolly: NoirDolly, val focused: State<Boolean>) :
    ModifierNodeElement<NoirDollySourceNode>() {
    override fun create() = NoirDollySourceNode(dolly, focused)

    override fun update(node: NoirDollySourceNode) {
        if (node.dolly !== dolly) {
            node.dolly.sources -= node
            node.dolly = dolly
            if (node.isAttached) dolly.sources += node
        }
        node.focused = focused
    }
}

internal class NoirDollySourceNode(var dolly: NoirDolly, var focused: State<Boolean>) :
    Modifier.Node(), LayoutAwareModifierNode {
    private var coordinates: LayoutCoordinates? = null

    override fun onAttach() {
        dolly.sources += this
    }

    override fun onDetach() {
        dolly.sources -= this
        coordinates = null
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
    }

    fun bounds(): Rect? = coordinates?.takeIf { it.isAttached }?.boundsInWindow()
}

/** On the box that holds the screens: freezes them once into a half-size room and a full-size card. */
internal fun Modifier.noirDollyCapture(dolly: NoirDolly): Modifier =
    onPlaced { dolly.origin = it.positionInWindow() }.drawWithCache {
        val whole = obtainGraphicsLayer()
        val room = obtainGraphicsLayer()
        val card = obtainGraphicsLayer()
        onDrawWithContent {
            val open = dolly.pending
            if (open == null) {
                drawContent()
                return@onDrawWithContent
            }
            whole.record { this@onDrawWithContent.drawContent() }
            drawLayer(whole)
            val w = size.width
            val h = size.height
            room.record(size = IntSize((w / 2f).roundToInt().coerceAtLeast(1), (h / 2f).roundToInt().coerceAtLeast(1))) {
                scale(0.5f, 0.5f, pivot = Offset.Zero) { drawLayer(whole) }
            }
            val r = open.rect
            card.record(size = IntSize(r.width.roundToInt().coerceAtLeast(1), r.height.roundToInt().coerceAtLeast(1))) {
                translate(-r.left, -r.top) { drawLayer(whole) }
            }
            dolly.captured(room, card, open, w, h)
        }
    }

/** Plays the frozen page over the title page that has already opened beneath it. */
@Composable
internal fun NoirDollyOverlay(dolly: NoirDolly) {
    val shot = dolly.shot ?: return
    val time = remember(shot) { Animatable(0f) }
    LaunchedEffect(shot) {
        time.animateTo(DOLLY_SECONDS, tween((DOLLY_SECONDS * 1000).toInt(), easing = LinearEasing))
        dolly.finished()
    }
    val shade = arcPageColor(Color.Black)
    Canvas(Modifier.fillMaxSize()) {
        val u = time.value
        val r = shot.rect
        val pivot = r.center
        val zoom = AtmosMath.smooth(u / ZOOM_END)
        val gone = 1f - AtmosMath.smooth((u - FADE_FROM) / (DOLLY_SECONDS - FADE_FROM))
        if (gone <= 0f) return@Canvas
        val stretch = 1f + ROOM_STRETCH * zoom
        withTransform({ scale(stretch, stretch, pivot = pivot) }) {
            drawImage(
                shot.room, dstOffset = IntOffset.Zero,
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                alpha = gone, filterQuality = FilterQuality.Low
            )
        }
        drawRect(shade, alpha = ROOM_DARKEN * zoom * gone)
        val grow = AtmosMath.smooth((u - GROW_FROM) / GROW_SECONDS)
        val left = r.left * (1f - grow)
        val top = r.top * (1f - grow)
        val right = r.right + (size.width - r.right) * grow
        val bottom = r.bottom + (size.height - r.bottom) * grow
        drawImage(
            shot.card, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
            dstSize = IntSize((right - left).roundToInt().coerceAtLeast(1), (bottom - top).roundToInt().coerceAtLeast(1)),
            alpha = gone, filterQuality = FilterQuality.Medium
        )
    }
}

internal const val DOLLY_SECONDS = 1.15f
private const val ZOOM_END = 0.55f
private const val ROOM_STRETCH = 0.35f
private const val ROOM_DARKEN = 0.45f
private const val GROW_FROM = 0.5f
private const val GROW_SECONDS = 0.5f
private const val FADE_FROM = 0.72f

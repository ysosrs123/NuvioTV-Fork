package com.nuvio.tv.ui.light

import android.os.Build
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.tv.material3.Border
import androidx.tv.material3.Glow
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.surfaceColorAtElevation
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.launch

/** One value for each state of a control. */
@Immutable
internal data class PerState<T>(
    val rest: T,
    val focused: T,
    val pressed: T,
    val disabled: T,
    val focusedDisabled: T
) {
    fun pick(enabled: Boolean, focused: Boolean, pressed: Boolean): T = when {
        !enabled -> if (focused) focusedDisabled else disabled
        pressed -> this.pressed
        focused -> this.focused
        else -> rest
    }

    /** The value when neither focus nor a press changes it, or null. */
    fun steady(enabled: Boolean): T? =
        if (enabled) rest.takeIf { it == focused && it == pressed } else disabled.takeIf { it == focusedDisabled }
}

@Immutable
internal data class ControlLook(
    val shape: PerState<Shape>,
    val fill: PerState<Color>,
    val ink: PerState<Color>,
    val scale: PerState<Float>,
    val border: PerState<Border>,
    val glow: PerState<Glow>
)

/** True around a control that takes the place of a focused one: it looks focused from its first frame. */
internal val LocalStartsFocused = staticCompositionLocalOf { false }

internal const val FOCUS_AWAITED_FRAMES = 20

@Stable
internal class ControlState(startsFocused: Boolean) {
    var focused by mutableStateOf(startsFocused)
        private set
    private var focusSeen = !startsFocused
    var pressed by mutableStateOf(false)
        private set
    private var last: Interaction? = null

    /** The library's own times: quick to press, slow to settle. */
    val zoomMillis: Int
        get() = when (last) {
            is FocusInteraction.Unfocus -> 500
            is PressInteraction.Press -> 120
            else -> 300
        }

    /** Drops the look of a focus that never came. */
    suspend fun awaitFocus(onChange: () -> Unit) {
        if (focusSeen) return
        repeat(FOCUS_AWAITED_FRAMES) { withFrameNanos { } }
        if (focusSeen) return
        focused = false
        onChange()
    }

    /** The highlight can be there before [follow] listens, and its interaction isn't told again. */
    fun arrived(onChange: () -> Unit) {
        focusSeen = true
        if (focused) return
        focused = true
        onChange()
    }

    suspend fun follow(source: MutableInteractionSource, onChange: () -> Unit) {
        source.interactions.collect { interaction ->
            last = interaction
            when (interaction) {
                is FocusInteraction.Focus -> {
                    focusSeen = true
                    focused = true
                }
                is FocusInteraction.Unfocus -> focused = false
                is PressInteraction.Press -> pressed = true
                is PressInteraction.Release, is PressInteraction.Cancel -> pressed = false
            }
            onChange()
        }
    }
}

/**
 * The body of [Card], [Button], [IconButton] and [Surface]: it looks and handles OK like the TV library's clickable `Surface`.
 * The library reads its focus animations while composing, so a highlight rebuilds the control on every frame of them.
 * Here focus, press and zoom are read while placing and drawing; only the ink, where it changes, is read once per change.
 */
@Composable
internal fun LightControl(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    enabled: Boolean,
    look: ControlLook,
    interactionSource: MutableInteractionSource?,
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val startsFocused = LocalStartsFocused.current
    val state = remember(source) { ControlState(startsFocused) }
    val scope = rememberCoroutineScope()
    val scaleNow by rememberUpdatedState { look.scale.pick(enabled, state.focused, state.pressed) }
    val zoom = remember(state) { Animatable(Snapshot.withoutReadObservation { scaleNow() }) }
    val rezoom = {
        val target = scaleNow()
        if (target != zoom.targetValue) scope.launch { zoom.animateTo(target, tween(state.zoomMillis, easing = ZoomEasing)) }
    }
    LaunchedEffect(source, state) { state.follow(source, rezoom) }
    if (startsFocused) LaunchedEffect(state) { state.awaitFocus(rezoom) }
    LaunchedEffect(look.scale, enabled) { rezoom() }

    val press = remember { PressInteraction.Press(Offset.Zero) }
    val ok = remember { OkPress() }
    val shown = if (enabled) look else {
        val ring = Border(NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs))
        val edge = disabledFocusBorder(look.border, modifier.hasOwnFocus(), ring)
        look.copy(border = look.border.copy(focusedDisabled = edge))
    }
    val fill = look.fill.onSurface()
    val glowColors = look.glow.glowColors()

    Box(
        modifier = modifier
            .onFocusChanged { if (it.isFocused) state.arrived(rezoom) }
            .then(
                if (!enabled) Modifier else Modifier
                    .onFocusChanged {
                        if (!it.isFocused && state.pressed) scope.launch { source.emit(PressInteraction.Release(press)) }
                    }
                    .onKeyEvent { event ->
                        val key = event.nativeKeyEvent
                        if (key.keyCode !in OkKeys) return@onKeyEvent false
                        val release = { scope.launch { source.emit(PressInteraction.Release(press)) } }
                        when (key.action) {
                            AndroidKeyEvent.ACTION_DOWN -> when (ok.down(key.repeatCount, canHold = onLongClick != null)) {
                                OkPress.Step.PRESS -> scope.launch { source.emit(press) }
                                OkPress.Step.HOLD -> {
                                    release()
                                    onLongClick?.invoke()
                                }
                                OkPress.Step.NONE -> Unit
                            }
                            AndroidKeyEvent.ACTION_UP -> if (ok.up()) {
                                release()
                                onClick()
                            }
                        }
                        true
                    }
            )
            .focusable(interactionSource = source)
            .semantics(mergeDescendants = true) {
                onClick {
                    onClick()
                    true
                }
                onLongClick {
                    onLongClick?.invoke()
                    onLongClick != null
                }
                if (!enabled) disabled()
            }
            .graphicsLayer {
                scaleX = zoom.value
                scaleY = zoom.value
            }
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) {
                    placeable.place(0, 0, zIndex = if (state.focused) 0.5f else 0f)
                }
            }
            .then(ControlBodyElement(shown, fill, glowColors, enabled, state))
            .graphicsLayer {
                alpha = if (enabled) 1f else if (state.focused) 0.8f else 0.6f
                shape = look.shape.pick(enabled, state.focused, state.pressed)
                clip = true
            },
        propagateMinConstraints = true
    ) {
        Box(Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.8f }) {
            val ink = look.ink.steady(enabled) ?: look.ink.pick(enabled, state.focused, state.pressed)
            CompositionLocalProvider(LocalContentColor provides ink) { content() }
        }
    }
}

@Composable
private fun PerState<Color>.onSurface(): PerState<Color> {
    val surface = MaterialTheme.colorScheme.surface
    if (rest != surface && focused != surface && pressed != surface && disabled != surface) return this
    val scheme = MaterialTheme.colorScheme
    val raised = scheme.surfaceColorAtElevation(androidx.compose.ui.unit.Dp(0f))
    fun of(color: Color) = if (color == surface) raised else color
    return PerState(of(rest), of(focused), of(pressed), of(disabled), of(focusedDisabled))
}

@Composable
private fun PerState<Glow>.glowColors(): PerState<Color> {
    val scheme = MaterialTheme.colorScheme
    fun of(glow: Glow) = if (glow.elevationColor == scheme.surface) scheme.surfaceColorAtElevation(glow.elevation) else glow.elevationColor
    return PerState(of(rest), of(focused), of(pressed), of(disabled), of(focusedDisabled))
}

private val ZoomEasing = CubicBezierEasing(0f, 0f, 0.2f, 1f)

/** Tells a click from a hold. A hold's key-up can go to the menu it opened, so each new press starts afresh. */
internal class OkPress {
    enum class Step { PRESS, HOLD, NONE }

    private var held = false

    fun down(repeatCount: Int, canHold: Boolean): Step = when {
        repeatCount == 0 -> {
            held = false
            Step.PRESS
        }
        repeatCount == 1 && canHold -> {
            held = true
            Step.HOLD
        }
        else -> Step.NONE
    }

    /** True when this key-up is a click. */
    fun up(): Boolean {
        val click = !held
        held = false
        return click
    }
}

private val OkKeys = intArrayOf(
    AndroidKeyEvent.KEYCODE_DPAD_CENTER,
    AndroidKeyEvent.KEYCODE_ENTER,
    AndroidKeyEvent.KEYCODE_NUMPAD_ENTER
)

/** What a [Border] made without a shape carries; it means the control's own shape. */
private val OwnShape = Border(Border.None.border).shape

internal class OutlineCache {
    private var outline: Outline? = null
    private var shape: Shape? = null
    private var size = Size.Unspecified
    private var direction: LayoutDirection? = null
    private var density = 0f
    private var fontScale = 0f

    fun get(shape: Shape, size: Size, direction: LayoutDirection, density: Density): Outline {
        outline?.let {
            if (shape == this.shape && size == this.size && direction == this.direction &&
                density.density == this.density && density.fontScale == fontScale
            ) return it
        }
        this.shape = shape
        this.size = size
        this.direction = direction
        this.density = density.density
        fontScale = density.fontScale
        return shape.createOutline(size, direction, density).also { outline = it }
    }
}

private data class ControlBodyElement(
    val look: ControlLook,
    val fill: PerState<Color>,
    val glowColors: PerState<Color>,
    val enabled: Boolean,
    val state: ControlState
) : ModifierNodeElement<ControlBodyNode>() {
    override fun create() = ControlBodyNode(this)

    override fun update(node: ControlBodyNode) {
        node.body = this
    }
}

private class ControlBodyNode(var body: ControlBodyElement) : DrawModifierNode, Modifier.Node() {
    private val bodyOutline = OutlineCache()
    private val borderOutline = OutlineCache()
    private var stroke: Stroke? = null
    private var glowPaint: Paint? = null
    private var glowRadius = 0f
    private var glowColor = Color.Unspecified

    override fun ContentDrawScope.draw() {
        val enabled = body.enabled
        val focused = body.state.focused
        val pressed = body.state.pressed
        val shape = body.look.shape.pick(enabled, focused, pressed)
        val outline = bodyOutline.get(shape, size, layoutDirection, this)

        val glow = body.look.glow.pick(enabled, focused, pressed)
        if (glow != Glow.None && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            drawGlow(outline, glow.elevation.toPx(), body.glowColors.pick(enabled, focused, pressed))
        }
        val fill = body.fill.pick(enabled, focused, pressed)
        if (fill.alpha > 0f) drawOutline(outline, fill)

        drawContent()

        val border = body.look.border.pick(enabled, focused, pressed)
        if (border == Border.None) return
        val width = border.border.width.toPx()
        val line = stroke?.takeIf { it.width == width } ?: Stroke(width, cap = StrokeCap.Round).also { stroke = it }
        inset(-border.inset.toPx()) {
            drawOutline(
                borderOutline.get(if (border.shape == OwnShape) shape else border.shape, size, layoutDirection, this),
                border.border.brush,
                style = line
            )
        }
    }

    private fun ContentDrawScope.drawGlow(outline: Outline, radius: Float, color: Color) {
        val paint = glowPaint ?: Paint().also { glowPaint = it }
        if (radius != glowRadius || color != glowColor) {
            glowRadius = radius
            glowColor = color
            paint.asFrameworkPaint().run {
                this.color = color.copy(alpha = 0f).toArgb()
                setShadowLayer(radius, 0f, 0f, color.toArgb())
            }
        }
        drawIntoCanvas { canvas ->
            when (outline) {
                is Outline.Rectangle -> canvas.drawRect(outline.rect, paint)
                is Outline.Rounded -> canvas.drawRoundRect(
                    0f, 0f, size.width, size.height,
                    outline.roundRect.topLeftCornerRadius.x, outline.roundRect.topLeftCornerRadius.y, paint
                )
                is Outline.Generic -> canvas.drawPath(outline.path, paint)
            }
        }
    }
}

package com.nuvio.tv.ui.light

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Glow
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.ShapeDefaults
import androidx.tv.material3.contentColorFor

@Immutable
@ConsistentCopyVisibility
data class ClickableSurfaceShape internal constructor(internal val states: PerState<Shape>)

@Immutable
@ConsistentCopyVisibility
data class ClickableSurfaceColors internal constructor(internal val container: PerState<Color>, internal val content: PerState<Color>)

@Immutable
@ConsistentCopyVisibility
data class ClickableSurfaceScale internal constructor(internal val states: PerState<Float>)

@Immutable
@ConsistentCopyVisibility
data class ClickableSurfaceBorder internal constructor(internal val states: PerState<Border>)

@Immutable
@ConsistentCopyVisibility
data class ClickableSurfaceGlow internal constructor(internal val states: PerState<Glow>)

/** The same defaults as the TV library's `ClickableSurfaceDefaults`. */
object ClickableSurfaceDefaults {
    @Composable
    @ReadOnlyComposable
    fun shape(
        shape: Shape = MaterialTheme.shapes.medium,
        focusedShape: Shape = shape,
        pressedShape: Shape = shape,
        disabledShape: Shape = shape,
        focusedDisabledShape: Shape = disabledShape
    ) = ClickableSurfaceShape(PerState(shape, focusedShape, pressedShape, disabledShape, focusedDisabledShape))

    @Composable
    @ReadOnlyComposable
    fun colors(
        containerColor: Color = MaterialTheme.colorScheme.surface,
        contentColor: Color = contentColorFor(containerColor),
        focusedContainerColor: Color = MaterialTheme.colorScheme.inverseSurface,
        focusedContentColor: Color = contentColorFor(focusedContainerColor),
        pressedContainerColor: Color = focusedContainerColor,
        pressedContentColor: Color = contentColorFor(pressedContainerColor),
        disabledContainerColor: Color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        disabledContentColor: Color = MaterialTheme.colorScheme.onSurface
    ) = ClickableSurfaceColors(
        PerState(containerColor, focusedContainerColor, pressedContainerColor, disabledContainerColor, disabledContainerColor),
        PerState(contentColor, focusedContentColor, pressedContentColor, disabledContentColor, disabledContentColor)
    )

    fun scale(
        scale: Float = 1f,
        focusedScale: Float = 1.1f,
        pressedScale: Float = scale,
        disabledScale: Float = scale,
        focusedDisabledScale: Float = disabledScale
    ) = ClickableSurfaceScale(PerState(scale, focusedScale, pressedScale, disabledScale, focusedDisabledScale))

    @Composable
    @ReadOnlyComposable
    fun border(
        border: Border = Border.None,
        focusedBorder: Border = border,
        pressedBorder: Border = focusedBorder,
        disabledBorder: Border = border,
        focusedDisabledBorder: Border = Border(
            BorderStroke(2.dp, MaterialTheme.colorScheme.border),
            inset = 0.dp,
            shape = ShapeDefaults.Small
        )
    ) = ClickableSurfaceBorder(PerState(border, focusedBorder, pressedBorder, disabledBorder, focusedDisabledBorder))

    fun glow(glow: Glow = Glow.None, focusedGlow: Glow = glow, pressedGlow: Glow = glow) =
        ClickableSurfaceGlow(PerState(glow, focusedGlow, pressedGlow, Glow.None, Glow.None))
}

/** Takes what the TV library's clickable `Surface` takes; see [LightControl] for why it is Arc's own. */
@Composable
fun Surface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    shape: ClickableSurfaceShape = ClickableSurfaceDefaults.shape(),
    colors: ClickableSurfaceColors = ClickableSurfaceDefaults.colors(),
    scale: ClickableSurfaceScale = ClickableSurfaceDefaults.scale(),
    border: ClickableSurfaceBorder = ClickableSurfaceDefaults.border(),
    glow: ClickableSurfaceGlow = ClickableSurfaceDefaults.glow(),
    interactionSource: MutableInteractionSource? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val look = remember(shape, colors, scale, border, glow) {
        ControlLook(shape.states, colors.container, colors.content, scale.states, border.states, glow.states)
    }
    LightControl(onClick, onLongClick, enabled, look, interactionSource, modifier, content)
}

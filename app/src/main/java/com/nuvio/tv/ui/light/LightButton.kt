package com.nuvio.tv.ui.light

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Glow
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.ProvideTextStyle

@Immutable
@ConsistentCopyVisibility
data class ButtonShape internal constructor(internal val states: PerState<Shape>)

@Immutable
@ConsistentCopyVisibility
data class ButtonColors internal constructor(internal val container: PerState<Color>, internal val content: PerState<Color>)

@Immutable
@ConsistentCopyVisibility
data class ButtonScale internal constructor(internal val states: PerState<Float>) {
    companion object {
        val None = ButtonScale(PerState(1f, 1f, 1f, 1f, 1f))
    }
}

@Immutable
@ConsistentCopyVisibility
data class ButtonBorder internal constructor(internal val states: PerState<Border>)

@Immutable
@ConsistentCopyVisibility
data class ButtonGlow internal constructor(internal val states: PerState<Glow>)

/** What [ButtonDefaults] and [IconButtonDefaults] share. */
open class ButtonParts internal constructor() {
    fun shape(
        shape: Shape = CircleShape,
        focusedShape: Shape = shape,
        pressedShape: Shape = shape,
        disabledShape: Shape = shape,
        focusedDisabledShape: Shape = disabledShape
    ) = ButtonShape(PerState(shape, focusedShape, pressedShape, disabledShape, focusedDisabledShape))

    fun scale(
        scale: Float = 1f,
        focusedScale: Float = 1.1f,
        pressedScale: Float = scale,
        disabledScale: Float = scale,
        focusedDisabledScale: Float = disabledScale
    ) = ButtonScale(PerState(scale, focusedScale, pressedScale, disabledScale, focusedDisabledScale))

    fun glow(glow: Glow = Glow.None, focusedGlow: Glow = glow, pressedGlow: Glow = glow) =
        ButtonGlow(PerState(glow, focusedGlow, pressedGlow, Glow.None, Glow.None))

    internal fun colorsOf(rest: Color, ink: Color, focused: Color, focusedInk: Color, pressed: Color, pressedInk: Color, disabled: Color, disabledInk: Color) =
        ButtonColors(PerState(rest, focused, pressed, disabled, disabled), PerState(ink, focusedInk, pressedInk, disabledInk, disabledInk))
}

/** The same defaults as the TV library's `ButtonDefaults`. */
object ButtonDefaults : ButtonParts() {
    val ContentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
    val ButtonWithIconContentPadding = PaddingValues(start = 12.dp, top = 10.dp, end = 16.dp, bottom = 10.dp)
    val IconSize = 20.dp
    val IconSpacing = 8.dp

    @Composable
    @ReadOnlyComposable
    fun colors(
        containerColor: Color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
        contentColor: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
        focusedContainerColor: Color = MaterialTheme.colorScheme.onSurface,
        focusedContentColor: Color = MaterialTheme.colorScheme.inverseOnSurface,
        pressedContainerColor: Color = focusedContainerColor,
        pressedContentColor: Color = focusedContentColor,
        disabledContainerColor: Color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        disabledContentColor: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
    ) = colorsOf(
        containerColor, contentColor, focusedContainerColor, focusedContentColor,
        pressedContainerColor, pressedContentColor, disabledContainerColor, disabledContentColor
    )

    @Composable
    @ReadOnlyComposable
    fun border(
        border: Border = Border.None,
        focusedBorder: Border = border,
        pressedBorder: Border = focusedBorder,
        disabledBorder: Border = border,
        focusedDisabledBorder: Border = Border(
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f)),
            shape = CircleShape
        )
    ) = ButtonBorder(PerState(border, focusedBorder, pressedBorder, disabledBorder, focusedDisabledBorder))
}

/** The same defaults as the TV library's `IconButtonDefaults`. */
object IconButtonDefaults : ButtonParts() {
    val SmallIconSize = 16.dp
    val MediumIconSize = 20.dp
    val LargeIconSize = 28.dp
    val SmallButtonSize = 28.dp
    val MediumButtonSize = 40.dp
    val LargeButtonSize = 56.dp

    @Composable
    @ReadOnlyComposable
    fun colors(
        containerColor: Color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
        contentColor: Color = MaterialTheme.colorScheme.onSurface,
        focusedContainerColor: Color = MaterialTheme.colorScheme.onSurface,
        focusedContentColor: Color = MaterialTheme.colorScheme.inverseOnSurface,
        pressedContainerColor: Color = focusedContainerColor,
        pressedContentColor: Color = focusedContentColor,
        disabledContainerColor: Color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        disabledContentColor: Color = contentColor
    ) = colorsOf(
        containerColor, contentColor, focusedContainerColor, focusedContentColor,
        pressedContainerColor, pressedContentColor, disabledContainerColor, disabledContentColor
    )

    @Composable
    @ReadOnlyComposable
    fun border(
        border: Border = Border.None,
        focusedBorder: Border = border,
        pressedBorder: Border = focusedBorder,
        disabledBorder: Border = border,
        focusedDisabledBorder: Border = Border(
            BorderStroke(2.dp, MaterialTheme.colorScheme.border.copy(alpha = 0.2f)),
            shape = CircleShape
        )
    ) = ButtonBorder(PerState(border, focusedBorder, pressedBorder, disabledBorder, focusedDisabledBorder))
}

@Composable
private fun rememberLook(shape: ButtonShape, colors: ButtonColors, scale: ButtonScale, border: ButtonBorder, glow: ButtonGlow) =
    remember(shape, colors, scale, border, glow) {
        ControlLook(shape.states, colors.container, colors.content, scale.states, border.states, glow.states)
    }

/** Takes what the TV library's `Button` takes; see [LightControl] for why it is Arc's own. */
@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    scale: ButtonScale = ButtonDefaults.scale(),
    glow: ButtonGlow = ButtonDefaults.glow(),
    shape: ButtonShape = ButtonDefaults.shape(),
    colors: ButtonColors = ButtonDefaults.colors(),
    border: ButtonBorder = ButtonDefaults.border(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit
) {
    LightControl(onClick, onLongClick, enabled, rememberLook(shape, colors, scale, border, glow), interactionSource, modifier.semantics { role = Role.Button }) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) {
            Row(
                modifier = Modifier.defaultMinSize(58.dp, 40.dp).padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content
            )
        }
    }
}

/** Takes what the TV library's `IconButton` takes; see [LightControl] for why it is Arc's own. */
@Composable
fun IconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    scale: ButtonScale = IconButtonDefaults.scale(),
    glow: ButtonGlow = IconButtonDefaults.glow(),
    shape: ButtonShape = IconButtonDefaults.shape(),
    colors: ButtonColors = IconButtonDefaults.colors(),
    border: ButtonBorder = IconButtonDefaults.border(),
    interactionSource: MutableInteractionSource? = null,
    content: @Composable BoxScope.() -> Unit
) {
    LightControl(
        onClick, onLongClick, enabled, rememberLook(shape, colors, scale, border, glow), interactionSource,
        modifier.semantics { role = Role.Button }.size(IconButtonDefaults.MediumButtonSize)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center, content = content)
    }
}

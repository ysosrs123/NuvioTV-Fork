@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.v2.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import com.nuvio.tv.ui.light.Button
import com.nuvio.tv.ui.light.ButtonBorder
import com.nuvio.tv.ui.light.ButtonDefaults
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardBorder
import com.nuvio.tv.ui.light.CardDefaults
import com.nuvio.tv.ui.light.ClickableSurfaceBorder
import com.nuvio.tv.ui.light.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.nuvio.tv.ui.light.Surface

/*
 * Buttons, cards and rows that have colours of their own. Nuvio Original's Standard Look draws them as the caller gives
 * them; every other look draws its own body and focus, without scaling past it.
 */

@Composable
fun ArcOwnButton(
    onClick: () -> Unit,
    rest: Color,
    ink: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    focusedRest: Color? = null,
    focusedInk: Color? = null,
    shape: Shape = CircleShape,
    border: ButtonBorder = ButtonDefaults.border(),
    scale: Float = 1.1f,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    /** A main button keeps its accent fill in every look. */
    filled: Boolean = false,
    /** A chosen chip: the caller's colours in Standard; the other looks give it their body, white text and an accent edge. */
    selected: Boolean = false,
    content: @Composable RowScope.() -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val drawn = !filled && arcDrawsControl()
    val chosen = arcOwnChosen(drawn, selected)
    val onBody = com.nuvio.tv.ui.theme.NuvioTheme.colors.TextPrimary
    val colors = when {
        drawn -> ButtonDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = Color.Transparent,
            pressedContainerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
            contentColor = if (chosen) onBody else ink,
            focusedContentColor = arcControlFocusContent(if (chosen) onBody else focusedInk ?: ink)
        )
        focusedRest != null -> ButtonDefaults.colors(
            containerColor = rest,
            contentColor = ink,
            focusedContainerColor = focusedRest,
            focusedContentColor = focusedInk ?: ink
        )
        else -> ButtonDefaults.colors(containerColor = rest, contentColor = ink)
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .then(if (drawn) Modifier.arcControlDrawn(focused, shape, if (chosen) com.nuvio.tv.ui.theme.NuvioTheme.colors.BackgroundCard else rest, enabled) else Modifier),
        colors = colors,
        shape = ButtonDefaults.shape(shape),
        border = if (drawn) ButtonDefaults.border(
            border = if (chosen) arcChosenEdge(shape) else Border.None,
            focusedBorder = Border.None,
            disabledBorder = Border.None,
            focusedDisabledBorder = Border.None
        ) else border,
        scale = ButtonDefaults.scale(focusedScale = if (drawn) 1f else scale),
        contentPadding = contentPadding,
        content = content
    )
}

internal fun arcOwnChosen(drawn: Boolean, selected: Boolean): Boolean = drawn && selected

/** The thin accent edge that marks a chosen chip on the look's own body; focus replaces it. */
@Composable
fun arcChosenEdge(shape: Shape): Border =
    Border(androidx.compose.foundation.BorderStroke(1.dp, com.nuvio.tv.ui.theme.NuvioTheme.colors.Secondary), shape = shape)

/** [content] is given the text colour the look's focused body needs, or null where the card keeps its own colours. */
@Composable
fun ArcOwnCard(
    onClick: () -> Unit,
    rest: Color,
    shape: Shape,
    modifier: Modifier = Modifier,
    focusedRest: Color = rest,
    border: CardBorder = CardDefaults.border(),
    scale: Float = 1.1f,
    content: @Composable ColumnScope.(focusedInk: Color?) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val drawn = arcDrawsControl()
    val onBody = arcControlFocusContent(com.nuvio.tv.ui.theme.NuvioTheme.colors.TextPrimary)
    Card(
        onClick = onClick,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .arcControlOrOwn(focused, shape, rest) { this },
        colors = CardDefaults.colors(
            containerColor = arcControlOwn(rest),
            focusedContainerColor = arcControlOwn(focusedRest),
            pressedContainerColor = arcControlOwn(focusedRest)
        ),
        border = if (drawn) CardDefaults.border(focusedBorder = Border.None, pressedBorder = Border.None) else border,
        shape = CardDefaults.shape(shape = shape),
        scale = CardDefaults.scale(focusedScale = if (drawn) 1f else scale)
    ) {
        content(onBody.takeIf { drawn && focused })
    }
}

/** A clickable tv Surface; [content] as for [ArcOwnCard]. */
@Composable
fun ArcOwnSurface(
    onClick: () -> Unit,
    rest: Color,
    shape: Shape,
    modifier: Modifier = Modifier,
    focusedRest: Color = rest,
    ink: Color? = null,
    border: ClickableSurfaceBorder = ClickableSurfaceDefaults.border(),
    scale: Float = 1.1f,
    /** Stays lit while a field inside it has the focus. */
    holdsFocus: Boolean = false,
    content: @Composable BoxScope.(focusedInk: Color?) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val drawn = arcDrawsControl()
    val onBody = arcControlFocusContent(com.nuvio.tv.ui.theme.NuvioTheme.colors.TextPrimary)
    val colors = if (ink == null) ClickableSurfaceDefaults.colors(
        containerColor = arcControlOwn(rest),
        focusedContainerColor = arcControlOwn(focusedRest),
        pressedContainerColor = arcControlOwn(focusedRest)
    ) else ClickableSurfaceDefaults.colors(
        containerColor = arcControlOwn(rest),
        focusedContainerColor = arcControlOwn(focusedRest),
        pressedContainerColor = arcControlOwn(focusedRest),
        contentColor = ink,
        focusedContentColor = arcControlFocusContent(ink),
        pressedContentColor = arcControlFocusContent(ink)
    )
    Surface(
        onClick = onClick,
        modifier = modifier
            .onFocusChanged { focused = if (holdsFocus) it.hasFocus else it.isFocused }
            .arcControlOrOwn(focused, shape, rest) { this },
        colors = colors,
        border = if (drawn) ClickableSurfaceDefaults.border(focusedBorder = Border.None, pressedBorder = Border.None) else border,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = if (drawn) 1f else scale)
    ) {
        content(onBody.takeIf { drawn && focused })
    }
}

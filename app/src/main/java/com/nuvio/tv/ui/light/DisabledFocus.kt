package com.nuvio.tv.ui.light

import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.MaterialTheme

/** Stands for "as when enabled": [disabledFocusBorder] picks the edge of a control that has the focus but can't be pressed. */
internal val LikeFocused = Border(BorderStroke(0.dp, Color.Transparent))

/**
 * Marks a modifier chain in which the look draws the focus itself while [on], so the control adds no edge of its own.
 * Keep it in the chain and change [on]: a chain that grows on focus has its nodes made anew.
 */
fun Modifier.drawsOwnFocus(on: Boolean = true): Modifier = then(OwnFocusElement(on))

private data class OwnFocusElement(val on: Boolean) : ModifierNodeElement<OwnFocusNode>() {
    override fun create() = OwnFocusNode()
    override fun update(node: OwnFocusNode) = Unit
}

private class OwnFocusNode : Modifier.Node()

internal fun Modifier.hasOwnFocus(): Boolean = any { it is OwnFocusElement && it.on }

/** One edge, never two: none where the look draws it, else the caller's focus edge, else [ring] in the control's own shape. */
internal fun disabledFocusBorder(border: PerState<Border>, ownFocus: Boolean, ring: Border): Border = when {
    border.focusedDisabled !== LikeFocused -> border.focusedDisabled
    ownFocus -> Border.None
    border.focused != Border.None && border.focused != border.rest -> border.focused
    else -> ring
}

/** A control that shows no body of its own shows none when disabled either: the look draws it underneath. */
@Composable
@ReadOnlyComposable
internal fun disabledBody(rest: Color): Color =
    if (rest.alpha == 0f) Color.Transparent else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)

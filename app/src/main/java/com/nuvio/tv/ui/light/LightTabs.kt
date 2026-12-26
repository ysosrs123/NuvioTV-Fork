package com.nuvio.tv.ui.light

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

@Stable
private class TabPill {
    val places = mutableStateMapOf<Int, Rect>()
    var rowFocused by mutableStateOf(false)
    val left = Animatable(0f)
    val width = Animatable(0f)
    var settled by mutableStateOf(false)
}

/**
 * Looks like the TV library's `TabRow` with its pill. The library rebuilds the row on every frame the pill moves;
 * here the pill is only painted, and a tab is rebuilt when its text colour changes.
 */
@Composable
fun LightTabRow(
    count: Int,
    selected: Int,
    onFocus: (Int) -> Unit,
    onClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    tabModifier: (Int) -> Modifier = { Modifier },
    tab: @Composable (Int) -> Unit
) {
    val pill = remember { TabPill() }
    val chosen by rememberUpdatedState(selected)
    val scheme = MaterialTheme.colorScheme
    val fill = animateColorAsState(if (pill.rowFocused) scheme.onSurface else scheme.secondaryContainer.copy(alpha = 0.4f), label = "tabPill")
    LaunchedEffect(pill) {
        // Each move takes over from the one before it, so quick presses keep their speed.
        snapshotFlow { pill.places[chosen] }.filterNotNull().collect { place ->
            if (!pill.settled) {
                pill.left.snapTo(place.left)
                pill.width.snapTo(place.width)
                pill.settled = true
            } else {
                launch { pill.left.animateTo(place.left) }
                launch { pill.width.animateTo(place.width) }
            }
        }
    }
    Row(
        modifier = modifier
            .clipToBounds()
            .horizontalScroll(rememberScrollState())
            .onFocusChanged { pill.rowFocused = it.hasFocus }
            .selectableGroup()
            .drawBehind {
                val place = pill.places[chosen]?.takeIf { chosen < count } ?: return@drawBehind
                drawRoundRect(
                    color = fill.value,
                    topLeft = Offset(if (pill.settled) pill.left.value else place.left, place.top),
                    size = Size(if (pill.settled) pill.width.value else place.width, place.height),
                    cornerRadius = CornerRadius(place.height / 2f)
                )
            },
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        repeat(count) { index ->
            LightTab(
                pill = pill,
                index = index,
                selected = index == selected,
                onFocus = onFocus,
                onClick = onClick,
                modifier = tabModifier(index),
                tab = tab
            )
        }
    }
}

@Composable
private fun LightTab(
    pill: TabPill,
    index: Int,
    selected: Boolean,
    onFocus: (Int) -> Unit,
    onClick: (Int) -> Unit,
    modifier: Modifier,
    tab: @Composable (Int) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val rest = when {
        selected -> scheme.onPrimaryContainer
        pill.rowFocused -> scheme.onSurface
        else -> scheme.onSurface.copy(alpha = 0.4f)
    }
    val onPill = if (selected) scheme.surfaceVariant else rest
    Surface(
        onClick = { onClick(index) },
        modifier = modifier
            .onPlaced { spot -> spot.boundsInParent().let { if (pill.places[index] != it) pill.places[index] = it } }
            .onFocusChanged { if (it.isFocused) onFocus(index) }
            .semantics {
                this.selected = selected
                role = Role.Tab
            },
        shape = ClickableSurfaceDefaults.shape(RectangleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = rest,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = onPill,
            pressedContentColor = onPill
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) { tab(index) }
}

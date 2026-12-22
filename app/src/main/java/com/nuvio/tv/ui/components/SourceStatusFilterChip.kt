package com.nuvio.tv.ui.components

import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.contentTextDirection

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.FilterChip
import androidx.tv.material3.FilterChipDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

enum class SourceChipStatus {
    LOADING,
    SUCCESS,
    ERROR
}

data class SourceChipItem(
    val name: String,
    val status: SourceChipStatus
)

private val SourceChipLoadingIndicatorSize = 12.dp

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SourceStatusFilterChip(
    name: String,
    isSelected: Boolean,
    status: SourceChipStatus = SourceChipStatus.SUCCESS,
    isSelectable: Boolean = true,
    onClick: () -> Unit,
    onFocusSelect: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null
) {
    var isFocused by remember { mutableStateOf(false) }
    if (com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null) {
        com.nuvio.tv.ui.v2.components.NuvioFilterPill(
            onClick = { if (isSelectable) onClick() }, selected = isSelected,
            modifier = modifier.onFocusChanged {
                if (it.isFocused && !isSelected && isSelectable) onFocusSelect?.invoke()
            }
        ) {
            val onPill = com.nuvio.tv.ui.v2.components.LocalFilterPillOnPill.current
            if (status == SourceChipStatus.LOADING) LoadingIndicator(
                Modifier.size(SourceChipLoadingIndicatorSize), color = if (onPill) com.nuvio.tv.ui.v2.appearance.PureBlackLook.PillText else NuvioTheme.colors.TextSecondary)
            if (icon != null) androidx.tv.material3.Icon(
                imageVector = icon, contentDescription = null, modifier = Modifier.size(NuvioTheme.spacing.lg),
                tint = if (onPill) com.nuvio.tv.ui.v2.appearance.PureBlackLook.PillText else NuvioTheme.colors.TextPrimary)
            Text(name, style = MaterialTheme.typography.labelLarge,
                color = if (onPill) com.nuvio.tv.ui.v2.appearance.PureBlackLook.PillText else if (status == SourceChipStatus.ERROR) NuvioTheme.colors.Error else NuvioTheme.colors.TextPrimary)
        }
        return
    }
    val isError = status == SourceChipStatus.ERROR
    val isLoading = status == SourceChipStatus.LOADING
    val shouldUseNormalColors = !isError
    val shakeOffsetPx = remember { Animatable(0f) }
    val alphaPulse = remember { Animatable(1f) }

    LaunchedEffect(isError) {
        shakeOffsetPx.snapTo(0f)
        alphaPulse.snapTo(1f)
        if (!isError) return@LaunchedEffect

        alphaPulse.animateTo(
            targetValue = 0.9f,
            animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing)
        )
        alphaPulse.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)
        )

        // Two gentle shakes (less abrupt than the previous infinite shake/blink loop).
        shakeOffsetPx.animateTo(3f, tween(80, easing = FastOutSlowInEasing))
        shakeOffsetPx.animateTo(-3f, tween(110, easing = FastOutSlowInEasing))
        shakeOffsetPx.animateTo(2f, tween(90, easing = FastOutSlowInEasing))
        shakeOffsetPx.animateTo(-2f, tween(90, easing = FastOutSlowInEasing))
        shakeOffsetPx.animateTo(0f, tween(140, easing = FastOutSlowInEasing))
    }

    val textColor = when {
        isError -> NuvioTheme.colors.Error
        isFocused || isSelected -> NuvioTheme.colors.OnSecondary
        else -> NuvioTheme.colors.TextSecondary
    }

    val cutRing = com.nuvio.tv.ui.v2.components.ObsidianGlass.originalCutRing()
    FilterChip(
        selected = isSelected,
        onClick = { if (isSelectable) onClick() },
        modifier = modifier
            .graphicsLayer {
                alpha = alphaPulse.value
                translationX = shakeOffsetPx.value
            }
            .onFocusChanged {
                val nowFocused = it.isFocused
                isFocused = nowFocused
                if (nowFocused && !isSelected && isSelectable) {
                    onFocusSelect?.invoke()
                }
            }
            .then(if (cutRing && !isError) with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { Modifier.originalButtonRing(RoundedCornerShape(20.dp)) } else Modifier),
        colors = FilterChipDefaults.colors(
            containerColor = if (shouldUseNormalColors) NuvioTheme.colors.BackgroundCard else NuvioTheme.colors.Error.copy(alpha = 0.05f),
            focusedContainerColor = if (shouldUseNormalColors) NuvioTheme.colors.Secondary else NuvioTheme.colors.Error.copy(alpha = 0.08f),
            selectedContainerColor = if (shouldUseNormalColors) NuvioTheme.colors.Secondary else NuvioTheme.colors.Error.copy(alpha = 0.07f),
            focusedSelectedContainerColor = if (shouldUseNormalColors) NuvioTheme.colors.Secondary else NuvioTheme.colors.Error.copy(alpha = 0.09f),
            contentColor = textColor,
            focusedContentColor = textColor,
            selectedContentColor = textColor,
            focusedSelectedContentColor = textColor
        ),
        border = FilterChipDefaults.border(
            border = Border(
                border = BorderStroke(NuvioTheme.spacing.hairline, if (isError) NuvioTheme.colors.Error.copy(alpha = 0.7f) else NuvioTheme.colors.Border),
                shape = RoundedCornerShape(20.dp)
            ),
            focusedBorder = if (cutRing && !isError) Border.None else Border(
                border = if (isError) {
                    BorderStroke(NuvioTheme.spacing.xxs, NuvioTheme.colors.Error.copy(alpha = 0.8f))
                } else {
                    NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs)
                },
                shape = RoundedCornerShape(20.dp)
            ),
            selectedBorder = Border(
                border = BorderStroke(NuvioTheme.spacing.hairline, if (isError) NuvioTheme.colors.Error.copy(alpha = 0.75f) else NuvioTheme.colors.Primary),
                shape = RoundedCornerShape(20.dp)
            ),
            focusedSelectedBorder = if (cutRing && !isError) Border.None else Border(
                border = if (isError) {
                    BorderStroke(NuvioTheme.spacing.xxs, NuvioTheme.colors.Error.copy(alpha = 0.8f))
                } else {
                    NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs)
                },
                shape = RoundedCornerShape(20.dp)
            )
        ),
        shape = FilterChipDefaults.shape(shape = RoundedCornerShape(20.dp))
    ) {
        androidx.compose.foundation.layout.Row(
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            if (icon != null) androidx.tv.material3.Icon(
                imageVector = icon, contentDescription = null, modifier = Modifier.size(NuvioTheme.spacing.lg), tint = textColor)
            Text(
                text = name,
                modifier = Modifier.shimmer(isLoading),
                style = MaterialTheme.typography.labelLarge.copy(
                    textDirection = name.contentTextDirection()
                ),
                color = textColor
            )
        }
    }
}

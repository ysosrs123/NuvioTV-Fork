package com.nuvio.tv.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.smallText
import com.nuvio.tv.ui.light.PaintedText
import com.nuvio.tv.ui.light.paintedFill
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.arcControlSurface
import com.nuvio.tv.ui.v2.components.arcLook

enum class ProfileEditorTab {
    Avatar,
    Background,
    RatingLimit
}

@Composable
fun ProfileEditorTabs(
    selectedTab: ProfileEditorTab,
    showBackgroundTab: Boolean,
    onTabSelected: (ProfileEditorTab) -> Unit,
    modifier: Modifier = Modifier,
    showRatingLimitTab: Boolean = false
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
    ) {
        ProfileEditorTabItem(
            label = stringResource(R.string.profile_editor_tab_avatar),
            isSelected = selectedTab == ProfileEditorTab.Avatar,
            onClick = { onTabSelected(ProfileEditorTab.Avatar) }
        )
        if (showBackgroundTab) {
            ProfileEditorTabItem(
                label = stringResource(R.string.profile_editor_tab_background),
                isSelected = selectedTab == ProfileEditorTab.Background,
                onClick = { onTabSelected(ProfileEditorTab.Background) }
            )
        }
        if (showRatingLimitTab) {
            ProfileEditorTabItem(
                label = stringResource(R.string.rating_limit_tab),
                isSelected = selectedTab == ProfileEditorTab.RatingLimit,
                onClick = { onTabSelected(ProfileEditorTab.RatingLimit) }
            )
        }
    }
}

@Composable
private fun ProfileEditorTabItem(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    if (com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null) {
        com.nuvio.tv.ui.v2.components.NuvioFilterPill(
            onClick = onClick,
            modifier = Modifier.semantics { role = Role.Tab },
            selected = isSelected
        ) {
            Text(
                text = label,
                color = if (com.nuvio.tv.ui.v2.components.LocalFilterPillOnPill.current) com.nuvio.tv.ui.v2.appearance.PureBlackLook.PillText
                    else if (isSelected) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
                fontSize = smallText(13.sp),
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
            )
        }
        return
    }
    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val backgroundColor = animateColorAsState(
        targetValue = when {
            isFocused -> NuvioTheme.colors.FocusBackground
            isSelected -> NuvioTheme.colors.Secondary.copy(alpha = 0.22f)
            else -> Color.White.copy(alpha = 0.06f)
        },
        animationSpec = tween(120),
        label = "profileEditorTabBackground"
    )
    val textColor = animateColorAsState(
        targetValue = if (isFocused) com.nuvio.tv.ui.v2.components.arcControlFocusContent(Color.White)
            else if (isSelected) Color.White else NuvioTheme.colors.TextSecondary,
        animationSpec = tween(120),
        label = "profileEditorTabText"
    )
    val shape = RoundedCornerShape(20.dp)
    val standard = com.nuvio.tv.ui.v2.components.arcLook() == com.nuvio.tv.ui.v2.components.ArcLook.STANDARD

    PaintedText(
        text = label,
        style = LocalTextStyle.current.merge(TextStyle(fontSize = smallText(13.sp), fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium)),
        color = { textColor.value },
        modifier = Modifier
            .clip(shape)
            .then(if (standard) Modifier.paintedFill { backgroundColor.value }.border(
                border = if (isFocused) {
                    NuvioTheme.focusRing.border(2.dp)
                } else {
                    BorderStroke(1.dp, if (isSelected) NuvioTheme.colors.Secondary else NuvioTheme.colors.Border)
                },
                shape = shape
            ) else Modifier.originalLookTab(isFocused, isSelected, shape) { backgroundColor.value })
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .semantics {
                role = Role.Tab
                selected = isSelected
            }
            .padding(horizontal = 18.dp, vertical = NuvioTheme.spacing.sm)
    )
}

/** A Nuvio Original tab in its Pure Black or Obsidian Look: the look's control, the selected one keeps its accent line. */
@Composable
internal fun Modifier.originalLookTab(focused: Boolean, selected: Boolean, shape: androidx.compose.ui.graphics.Shape, fill: () -> Color): Modifier =
    when (arcLook()) {
        ArcLook.PURE_BLACK, ArcLook.OBSIDIAN -> arcControlSurface(focused, shape, Color.Transparent)
        else -> paintedFill(shape, fill).then(if (focused) Modifier.border(NuvioTheme.focusRing.border(2.dp), shape) else Modifier)
    }
        .then(if (selected && !focused) Modifier.border(1.dp, NuvioTheme.colors.Secondary, shape) else Modifier)

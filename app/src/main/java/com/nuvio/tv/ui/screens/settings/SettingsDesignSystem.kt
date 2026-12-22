@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.drawscope.Stroke
import com.nuvio.tv.ui.v2.components.arcInset
import com.nuvio.tv.ui.v2.components.arcControlFocusFill
import com.nuvio.tv.ui.v2.components.arcControlFocusContent
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.components.GlassRole
import com.nuvio.tv.ui.v2.components.NuvioActionPill
import com.nuvio.tv.ui.v2.components.nuvioGlass
import com.nuvio.tv.ui.v2.components.nuvioV2Focus

import androidx.annotation.RawRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.SurfaceKind
import com.nuvio.tv.ui.v2.components.arcLook
import com.nuvio.tv.ui.v2.components.arcControlSurface
import com.nuvio.tv.ui.v2.components.arcControlDrawn
import com.nuvio.tv.ui.v2.components.arcSurface
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardBorder
import androidx.tv.material3.CardColors
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.SettingsUiStyle
import com.nuvio.tv.ui.components.FocusMarqueeText
import com.nuvio.tv.ui.components.BrandWordmark
import com.nuvio.tv.ui.util.contentTextDirection
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioComponents
import com.nuvio.tv.ui.theme.NuvioRadii
import com.nuvio.tv.ui.util.rememberRawSvgPainter

internal val SettingsContainerRadius = NuvioComponents.tokens.settings.containerRadius
internal val SettingsPillRadius = NuvioRadii.tokens.full
internal val SettingsSecondaryCardRadius = NuvioComponents.tokens.settings.secondaryCardRadius
internal val SettingsRailItemHeight = NuvioComponents.tokens.settings.railItemHeight

internal val SettingsZenRowShape = RoundedCornerShape(12.dp)
internal val SettingsHorizonRowShape = RoundedCornerShape(10.dp)
internal val SettingsHorizonGroupShape = RoundedCornerShape(16.dp)

@Composable
@androidx.compose.runtime.ReadOnlyComposable
internal fun settingsGroupShape(): RoundedCornerShape =
    if (isFlatSettingsStyle()) {
        SettingsHorizonGroupShape
    } else {
        RoundedCornerShape(SettingsSecondaryCardRadius)
    }

/**
 * Marks a row that holds several options side by side. Without it, moving into the row uses a
 * geometric search and lands on whichever option sits nearest the full width row above, which is
 * the middle one. With it, coming back to the row takes the option last used, and anything else
 * takes [fallbackOption], which callers point at the first option.
 *
 * The fallback has to be named. Left at the default it hands the choice back to the same geometric
 * search, which puts focus in the middle again.
 */
internal fun Modifier.settingsOptionRow(fallbackOption: FocusRequester): Modifier = this
    .focusRestorer(fallbackOption)
    .focusGroup()

/**
 * Focus entering a pick list in a pop-up goes straight to [target], the selected row, instead of
 * the first row and then a jump. Pair it with [PickListEntryFallback] inside the pop-up's content.
 */
internal fun Modifier.pickListEntry(target: FocusRequester): Modifier = focusRestorer(target)

/** Asks for the selected row from inside the pop-up, at once if it is placed, else over the next frames. */
@Composable
internal fun PickListEntryFallback(target: FocusRequester) {
    LaunchedEffect(target) {
        if (!target.requestFocusAfterFrames(frames = 0)) target.requestFocusAfterFrames()
    }
}

@Composable
@androidx.compose.runtime.ReadOnlyComposable
internal fun isFlatSettingsStyle(): Boolean = isV2Settings() || NuvioTheme.settingsUiStyle != SettingsUiStyle.CLASSIC

@Composable
@androidx.compose.runtime.ReadOnlyComposable
internal fun settingsHeaderInset(): Dp = when (NuvioTheme.settingsUiStyle) {
    SettingsUiStyle.CLASSIC -> 0.dp
    SettingsUiStyle.ZEN -> NuvioTheme.spacing.md
    SettingsUiStyle.HORIZON -> NuvioTheme.spacing.xs
}

@Composable
@androidx.compose.runtime.ReadOnlyComposable
internal fun settingsRowShape(): RoundedCornerShape = if (isV2Settings()) settingsItemShape() else when (NuvioTheme.settingsUiStyle) {
    SettingsUiStyle.CLASSIC -> RoundedCornerShape(SettingsPillRadius)
    SettingsUiStyle.ZEN -> SettingsZenRowShape
    SettingsUiStyle.HORIZON -> SettingsHorizonRowShape
}

@Composable
@androidx.compose.runtime.ReadOnlyComposable
internal fun settingsTallRowShape(): RoundedCornerShape =
    if (isFlatSettingsStyle()) settingsRowShape() else RoundedCornerShape(SettingsSecondaryCardRadius)

@Composable
internal fun settingsRowColors(): CardColors = if (isFlatSettingsStyle()) {
    CardDefaults.colors(
        containerColor = Color.Transparent,
        focusedContainerColor = if (settingsPillOn()) com.nuvio.tv.ui.v2.appearance.pureBlackPill() else settingsFocusFill()
    )
} else {
    CardDefaults.colors(
        containerColor = NuvioTheme.colors.Background,
        focusedContainerColor = settingsFocusFill(NuvioTheme.colors.Background)
    )
}

@Composable
internal fun settingsRowBorder(
    contentAlpha: Float = 1f,
    shape: RoundedCornerShape = settingsRowShape()
): CardBorder = if (isFlatSettingsStyle() || settingsCutRingOn()) {
    CardDefaults.border(border = Border.None, focusedBorder = Border.None)
} else {
    CardDefaults.border(
        focusedBorder = Border(
            border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs, alpha = contentAlpha),
            shape = shape
        )
    )
}

internal object SettingsTestTags {
    const val ROW_ICON = "settings_row_icon"
}

@Composable
private fun SettingsRowLeadingIcon(
    icon: ImageVector,
    enabled: Boolean,
    focused: Boolean
) {
    val contentAlpha = if (enabled) 1f else 0.4f
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = settingsRowText(
            if (focused && enabled) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
            focused
        ).copy(alpha = contentAlpha),
        modifier = Modifier
            .size(NuvioTheme.spacing.xl)
            .testTag(SettingsTestTags.ROW_ICON)
    )
}

internal data class SettingsPickerOption<T>(
    val value: T,
    val title: String,
    val description: String? = null,
    val trailing: String? = null,
    val titleFontFamily: FontFamily? = null,
    val warning: String? = null,
    val note: String? = null,
    val leading: (@Composable () -> Unit)? = null
)

@Composable
internal fun SettingsStandaloneScaffold(
    title: String,
    subtitle: String,
    classicContainer: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = NuvioTheme.spacing.xxl, vertical = NuvioTheme.spacing.xl)
    ) {
        SettingsWorkspaceSurface(
            modifier = Modifier
                .fillMaxSize(),
            classicContainer = classicContainer
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
            ) {
                content()
            }
        }
    }
}

@Composable
internal fun SettingsBrandPanel(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    showBuiltInHeader: Boolean = true
) {
    val titleColor = if (showBuiltInHeader) NuvioTheme.colors.TextPrimary else Color.Transparent
    val subtitleColor = if (showBuiltInHeader) NuvioTheme.colors.TextSecondary else Color.Transparent

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(SettingsContainerRadius))
            .originalSettingsCard(RoundedCornerShape(SettingsContainerRadius), NuvioTheme.colors.BackgroundElevated, line = true)
            .padding(26.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .arcInset(CircleShape, NuvioTheme.colors.BackgroundCard),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = null,
                    tint = titleColor
                )
            }
            Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
            Text(
                text = stringResource(R.string.nav_settings),
                style = MaterialTheme.typography.titleLarge,
                color = titleColor
            )
        }

        Spacer(modifier = Modifier.height(26.dp))

        BrandWordmark(
            contentDescription = stringResource(R.string.cd_nuvio_logo),
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .height(72.dp),
            contentScale = ContentScale.Fit
        )

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = titleColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))

        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = subtitleColor,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.weight(1f))

        Text(
            text = stringResource(R.string.settings_rounded_ui),
            style = MaterialTheme.typography.labelMedium,
            letterSpacing = 1.2.sp,
            color = subtitleColor
        )
    }
}

@Composable
internal fun SettingsWorkspaceSurface(
    modifier: Modifier = Modifier,
    classicContainer: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    if (isFlatSettingsStyle() || !classicContainer) {
        Box(
            modifier = modifier.padding(horizontal = NuvioTheme.spacing.md, vertical = NuvioTheme.spacing.sm),
            content = content
        )
    } else {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(SettingsContainerRadius))
                .originalSettingsCard(RoundedCornerShape(SettingsContainerRadius), NuvioTheme.colors.BackgroundElevated, line = true)
                .padding(20.dp),
            content = content
        )
    }
}

@Composable
internal fun SettingsRailButton(
    title: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onFocused: () -> Unit = {},
    icon: ImageVector? = null,
    rawIconRes: Int? = null
) {
    var isFocused by remember { mutableStateOf(false) }
    val zen = isFlatSettingsStyle()
    val pill = settingsPillOn()
    val onPill = pill && isFocused
    val railShape = if (pill) RoundedCornerShape(50) else if (zen) SettingsZenRowShape else RoundedCornerShape(SettingsPillRadius)
    val contentColor = when {
        onPill -> com.nuvio.tv.ui.v2.appearance.PureBlackLook.PillText
        isSelected || isFocused -> NuvioTheme.colors.TextPrimary
        else -> NuvioTheme.colors.TextSecondary
    }
    val appliedModifier = if (focusRequester != null) {
        modifier.focusRequester(focusRequester)
    } else {
        modifier
    }

    Card(
        onClick = onClick,
        modifier = appliedModifier
            .padding(top = NuvioTheme.spacing.xxs, bottom = NuvioTheme.spacing.xxs)
            .fillMaxWidth()
            .heightIn(min = if (LocalV2Appearance.current != null) 54.dp else SettingsRailItemHeight)
            .settingsRowFocus(isFocused, railShape)
            .settingsCutRing({ isFocused }, railShape)
            .onFocusChanged { state ->
                val nowFocused = state.isFocused
                if (isFocused != nowFocused) {
                    isFocused = nowFocused
                    if (nowFocused) onFocused()
                }
            }
            .semantics {
                contentDescription = title
                role = Role.Tab
                this.selected = isSelected
            },
        colors = CardDefaults.colors(
            containerColor = when {
                zen -> Color.Transparent
                isSelected -> NuvioTheme.colors.Secondary.copy(alpha = 0.07f)
                else -> NuvioTheme.colors.Background
            },
            focusedContainerColor = when {
                pill -> com.nuvio.tv.ui.v2.appearance.pureBlackPill()
                isV2Settings() -> settingsFocusFill()
                zen -> settingsFocusFill()
                else -> settingsFocusFill(NuvioTheme.colors.FocusBackground)
            }
        ),
        border = if (zen) {
            CardDefaults.border(border = Border.None, focusedBorder = Border.None)
        } else {
            CardDefaults.border(
                border = if (isSelected) Border(
                    border = NuvioTheme.focusRing.border(NuvioTheme.spacing.hairline),
                    shape = RoundedCornerShape(SettingsPillRadius)
                ) else Border.None,
                focusedBorder = if (settingsCutRingOn()) Border.None else Border(
                    border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                    shape = RoundedCornerShape(SettingsPillRadius)
                )
            )
        },
        shape = CardDefaults.shape(railShape),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (LocalV2Appearance.current != null) 54.dp else SettingsRailItemHeight),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (isV2Settings()) 8.dp else if (zen) 14.dp else 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (zen) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(16.dp)
                                .clip(RoundedCornerShape(SettingsPillRadius))
                                .background(
                                    if (isSelected && !onPill) NuvioTheme.colors.Secondary else Color.Transparent
                                )
                        )
                        Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
                    }
                    if (rawIconRes != null) {
                        Image(
                            painter = rememberRawSvgPainter(rawIconRes),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            contentScale = ContentScale.Fit,
                            colorFilter = ColorFilter.tint(contentColor)
                        )
                    } else if (icon != null) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    if (rawIconRes != null || icon != null) {
                        Spacer(modifier = Modifier.width(10.dp))
                    }

                    FocusMarqueeText(
                        text = title,
                        focused = isFocused,
                        modifier = Modifier.clearAndSetSemantics {},
                        style = (if (LocalV2Appearance.current != null) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleMedium).copy(
                            fontWeight = if (isSelected || isFocused) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = contentColor,
                    )
                }

                if (!zen) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = settingsRowText(NuvioTheme.colors.TextTertiary, isFocused, secondary = true),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun SettingsTopBarTab(
    title: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onFocused: () -> Unit = {},
    icon: ImageVector? = null,
    rawIconRes: Int? = null,
    onFocusedTabPositioned: ((LayoutCoordinates) -> Unit)? = null
) {
    var isFocused by remember { mutableStateOf(false) }
    var tabCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val glideIndicator = onFocusedTabPositioned != null
    val appliedModifier = if (focusRequester != null) {
        modifier.focusRequester(focusRequester)
    } else {
        modifier
    }
    val contentColor by animateColorAsState(
        targetValue = when {
            isFocused -> if (glideIndicator) Color.White else NuvioTheme.colors.OnSecondary
            isSelected -> NuvioTheme.colors.TextPrimary
            else -> NuvioTheme.colors.TextSecondary
        },
        animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing),
        label = "topBarTabContentColor"
    )

    Card(
        onClick = onClick,
        modifier = appliedModifier
            .semantics {
                role = Role.Tab
                this.selected = isSelected
            }
            .onGloballyPositioned { coordinates ->
                tabCoordinates = coordinates
                if (isFocused) onFocusedTabPositioned?.invoke(coordinates)
            }
            .onFocusChanged { state ->
                val nowFocused = state.isFocused
                if (isFocused != nowFocused) {
                    isFocused = nowFocused
                    if (nowFocused) {
                        onFocused()
                        tabCoordinates?.let { onFocusedTabPositioned?.invoke(it) }
                    }
                }
            },
        colors = CardDefaults.colors(
            containerColor = if (isSelected) {
                NuvioTheme.colors.Secondary.copy(alpha = 0.18f)
            } else {
                Color.Transparent
            },
            focusedContainerColor = if (glideIndicator) {
                Color.Transparent
            } else {
                NuvioTheme.colors.Secondary
            }
        ),
        border = CardDefaults.border(border = Border.None, focusedBorder = Border.None),
        shape = CardDefaults.shape(RoundedCornerShape(SettingsPillRadius)),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (rawIconRes != null) {
                Image(
                    painter = rememberRawSvgPainter(rawIconRes),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    contentScale = ContentScale.Fit,
                    colorFilter = ColorFilter.tint(contentColor)
                )
                Spacer(modifier = Modifier.width(NuvioTheme.spacing.sm))
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(NuvioTheme.spacing.sm))
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = if (isSelected || isFocused) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun SettingsDetailHeader(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    when (NuvioTheme.settingsUiStyle) {
        SettingsUiStyle.ZEN -> Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(start = settingsHeaderInset(), bottom = NuvioTheme.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                color = NuvioTheme.colors.TextPrimary
            )
            Box(
                modifier = Modifier
                    .width(28.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(SettingsPillRadius))
                    .background(NuvioTheme.colors.Secondary.copy(alpha = 0.14f))
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = NuvioTheme.colors.TextTertiary
            )
        }
        SettingsUiStyle.HORIZON -> Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(start = settingsHeaderInset(), bottom = NuvioTheme.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.SemiBold),
                color = NuvioTheme.colors.TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = NuvioTheme.colors.TextSecondary
            )
        }
        SettingsUiStyle.CLASSIC -> Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = NuvioTheme.colors.TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = NuvioTheme.colors.TextSecondary
            )
        }
    }
}

@Composable
internal fun SettingsGroupCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    clipContent: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val v2 = LocalV2Appearance.current
    if (v2 != null) {
        // Presentation changes material in place; category, scroll and focus owners stay attached.
        val glass = v2SettingsCards(v2.visualStyle)
        Column(
            modifier = modifier.fillMaxWidth().padding(top = NuvioTheme.spacing.xs)
                // Pure Black: an opaque black card with the fine line, so the rows never sit on the poster wall.
                .then(if (glass) Modifier.nuvioGlass(GlassRole.PANEL, shape = SettingsHorizonGroupShape, clipContent = clipContent, stoneCard = true)
                    else Modifier.arcSurface(SurfaceKind.PLAIN, SettingsHorizonGroupShape, Color.Black))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (!title.isNullOrBlank()) {
                Text(title, style = MaterialTheme.typography.labelMedium,
                    letterSpacing = 1.4.sp, color = NuvioTheme.colors.TextTertiary,
                    modifier = Modifier.padding(start = 14.dp))
            }
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextTertiary.copy(alpha = 0.8f),
                    modifier = Modifier.padding(start = 14.dp))
            }
            content()
        }
        return
    }
    when (NuvioTheme.settingsUiStyle) {
        SettingsUiStyle.ZEN, SettingsUiStyle.HORIZON -> Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(top = NuvioTheme.spacing.xs),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    letterSpacing = 1.2.sp,
                    color = NuvioTheme.colors.TextTertiary,
                    modifier = Modifier.padding(start = NuvioTheme.spacing.lg)
                )
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextTertiary.copy(alpha = 0.8f),
                    modifier = Modifier.padding(start = NuvioTheme.spacing.lg)
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(settingsGroupShape())
                    .originalSettingsCard(settingsGroupShape(), NuvioTheme.colors.BackgroundCard.copy(alpha = 0.55f), line = false)
                    .padding(NuvioTheme.spacing.sm),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxs)
            ) {
                content()
            }
        }
        SettingsUiStyle.CLASSIC -> Column(
            modifier = modifier
                .fillMaxWidth()
                .clip(settingsGroupShape())
                .originalSettingsCard(settingsGroupShape(), NuvioTheme.colors.BackgroundCard, line = true)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = NuvioTheme.colors.TextPrimary
                )
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary
                )
            }
            content()
        }
    }
}

@Composable
internal fun SettingsToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
    enabled: Boolean = true,
    titleTrailingIcon: ImageVector? = null,
    titleTrailingIconTint: Color = NuvioTheme.colors.TextPrimary,
    expandSubtitleOnFocus: Boolean = false,
    leadingIcon: ImageVector? = null,
    titleMaxLines: Int = 1
) {
    val contentAlpha = if (enabled) 1f else 0.4f
    var isFocused by remember { mutableStateOf(false) }

    Card(
        onClick = {
            if (enabled) onToggle()
        },
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (isV2Settings()) 50.dp else 62.dp)
            .settingsJumpAnchor(title, settingsRowShape())
            .focusProperties { canFocus = enabled }
            .semantics {
                if (!enabled) disabled()
                role = Role.Switch
                toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
            }
            .settingsRowDivider()
            .settingsRowFocus(isFocused, settingsRowShape())
            .settingsCutRing({ isFocused }, settingsRowShape())
            .onFocusChanged { state ->
                val nowFocused = state.isFocused
                if (isFocused != nowFocused) {
                    isFocused = nowFocused
                    if (nowFocused) onFocused()
                }
            },
        colors = settingsRowColors(),
        border = settingsRowBorder(contentAlpha),
        shape = CardDefaults.shape(settingsRowShape()),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = settingsItemVerticalPadding()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (leadingIcon != null) {
                SettingsRowLeadingIcon(icon = leadingIcon, enabled = enabled, focused = isFocused)
                Spacer(modifier = Modifier.width(NuvioTheme.spacing.lg))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = settingsRowText(NuvioTheme.colors.TextPrimary.copy(alpha = contentAlpha), isFocused),
                        maxLines = titleMaxLines,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (titleTrailingIcon != null) {
                        Spacer(modifier = Modifier.width(NuvioTheme.spacing.sm))
                        Icon(
                            imageVector = titleTrailingIcon,
                            contentDescription = null,
                            tint = titleTrailingIconTint.copy(alpha = contentAlpha),
                            modifier = Modifier.size(NuvioTheme.spacing.lg)
                        )
                    }
                }
                if (!subtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxs))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = settingsRowText(NuvioTheme.colors.TextSecondary.copy(alpha = contentAlpha), isFocused, secondary = true),
                        maxLines = if (expandSubtitleOnFocus && isFocused) 8 else 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
            SettingsTogglePill(
                checked = checked,
                enabled = enabled,
                onPill = isFocused && settingsPillOn(),
                onSilver = isFocused && arcLook() == ArcLook.OBSIDIAN
            )
        }
    }
}

@Composable
internal fun SettingsActionRow(
    title: String,
    subtitle: String?,
    value: String? = null,
    /** Overrides the style-derived row shape (and the focus ring that follows it).
     *  Null keeps settingsRowShape() - the default pill in the CLASSIC style. */
    shape: RoundedCornerShape? = null,
    subtitleContent: (@Composable (focused: Boolean, contentAlpha: Float) -> Unit)? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
    enabled: Boolean = true,
    /** Null renders no trailing affordance - for rows that display a value
     *  rather than opening anything. */
    trailingIcon: ImageVector? = Icons.AutoMirrored.Filled.KeyboardArrowRight,
    titleTrailingIcon: ImageVector? = null,
    titleTrailingIconTint: Color = NuvioTheme.colors.TextPrimary,
    leadingIcon: ImageVector? = null,
    @RawRes leadingRawIconRes: Int? = null,
    leadingArtworkSize: Dp = NuvioTheme.spacing.xl,
    valueColor: Color = NuvioTheme.colors.TextSecondary,
    annotatedTitle: AnnotatedString? = null,
    jumpAnchor: Boolean = true,
    titleMaxLines: Int = 1,
    subtitleMaxLines: Int = 3,
    valueMaxLines: Int = 1,
    /** The colour the value names, shown as a small dot after it. */
    valueDot: Color? = null
) {
    val contentAlpha = if (enabled) 1f else 0.4f
    var isFocused by remember { mutableStateOf(false) }
    val rowShape = shape ?: settingsRowShape()
    val verticalPadding = settingsItemVerticalPadding()
    val sideSteps = with(NuvioTheme.spacing) { listOf(lg, xl, xxl, xxxl) }
    val ringWidth = NuvioTheme.spacing.xxs
    val rowPadding = remember(rowShape, verticalPadding, sideSteps, ringWidth) {
        Modifier.settingsRowPadding(rowShape, verticalPadding, sideSteps, ringWidth)
    }

    Card(
        onClick = { if (enabled) onClick() },
        modifier = modifier
            .padding(top = NuvioTheme.spacing.xxs, bottom = NuvioTheme.spacing.xxs)
            .fillMaxWidth()
            .then(if (jumpAnchor) Modifier.settingsJumpAnchor(title, shape ?: settingsRowShape()) else Modifier)
            .focusProperties { canFocus = enabled }
            .semantics {
                if (!enabled) disabled()
                role = Role.Button
            }
            .settingsRowDivider()
            .settingsRowFocus(isFocused, shape ?: settingsRowShape())
            .settingsCutRing({ isFocused }, shape ?: settingsRowShape())
            .onFocusChanged { state ->
                val nowFocused = state.isFocused
                if (isFocused != nowFocused) {
                    isFocused = nowFocused
                    if (nowFocused) onFocused()
                }
            },
        colors = settingsRowColors(),
        border = settingsRowBorder(contentAlpha, shape ?: settingsRowShape()),
        shape = CardDefaults.shape(shape ?: settingsRowShape()),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (isV2Settings()) 50.dp else 62.dp)
                .then(rowPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leadingRawIconRes != null) {
                Image(
                    painter = rememberRawSvgPainter(leadingRawIconRes, leadingArtworkSize),
                    contentDescription = null,
                    modifier = Modifier
                        .size(leadingArtworkSize)
                        .alpha(contentAlpha),
                    contentScale = ContentScale.Fit
                )
                Spacer(modifier = Modifier.width(NuvioTheme.spacing.lg))
            } else if (leadingIcon != null) {
                SettingsRowLeadingIcon(icon = leadingIcon, enabled = enabled, focused = isFocused)
                Spacer(modifier = Modifier.width(NuvioTheme.spacing.lg))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = annotatedTitle ?: AnnotatedString(title),
                        style = MaterialTheme.typography.bodyLarge,
                        color = settingsRowText(NuvioTheme.colors.TextPrimary.copy(alpha = contentAlpha), isFocused),
                        maxLines = titleMaxLines,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (titleTrailingIcon != null) {
                        Spacer(modifier = Modifier.width(NuvioTheme.spacing.sm))
                        Icon(
                            imageVector = titleTrailingIcon,
                            contentDescription = null,
                            tint = titleTrailingIconTint.copy(alpha = contentAlpha),
                            modifier = Modifier.size(NuvioTheme.spacing.lg)
                        )
                    }
                }
                if (subtitleContent != null) {
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxs))
                    subtitleContent(isFocused, contentAlpha)
                } else if (!subtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxs))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = settingsRowText(NuvioTheme.colors.TextSecondary.copy(alpha = contentAlpha), isFocused, secondary = true),
                        maxLines = subtitleMaxLines,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (!value.isNullOrBlank()) {
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelLarge,
                    color = settingsRowText(valueColor.copy(alpha = contentAlpha), isFocused, secondary = true),
                    maxLines = valueMaxLines,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    modifier = Modifier.widthIn(max = 260.dp)
                )
                if (valueDot != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    val ring = settingsRowText(NuvioTheme.colors.TextTertiary.copy(alpha = contentAlpha), isFocused, secondary = true)
                    Canvas(Modifier.size(16.dp)) {
                        drawCircle(valueDot.copy(alpha = contentAlpha))
                        drawCircle(ring, style = Stroke(1.5.dp.toPx()))
                    }
                }
            }

            if (trailingIcon != null) {
                Spacer(modifier = Modifier.width(10.dp))
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    tint = settingsRowText(NuvioTheme.colors.TextTertiary.copy(alpha = contentAlpha), isFocused, secondary = true),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
internal fun <T> SettingsSingleChoiceDialog(
    title: String,
    options: List<SettingsPickerOption<T>>,
    selectedValue: T,
    onOptionSelected: (T) -> Unit,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    width: Dp = 420.dp,
    maxHeight: Dp = 320.dp
) {
    val focusRequester = remember { FocusRequester() }
    val focusedIndex = options.indexOfFirst { it.value == selectedValue }
        .let { if (it >= 0) it else 0 }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = focusedIndex)

    NuvioDialog(
        onDismiss = onDismiss,
        title = title,
        subtitle = subtitle,
        width = width,
        suppressFirstKeyUp = false
    ) {
        PickListEntryFallback(focusRequester)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
        ) {
            LazyColumn(
                modifier = Modifier.pickListEntry(focusRequester),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                contentPadding = PaddingValues(vertical = NuvioTheme.spacing.sm)
            ) {
                itemsIndexed(
                    items = options,
                    key = { index, option -> "$index-${option.value}" }
                ) { index, option ->
                    val isSelected = option.value == selectedValue
                    var rowFocused by remember { mutableStateOf(false) }
                    val pill = com.nuvio.tv.ui.v2.appearance.usesPureBlackLook()
                    val titleColor = if (isSelected && !pill) settingsPickerChosenText() else NuvioTheme.colors.TextPrimary
                    Card(
                        onClick = { onOptionSelected(option.value) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (index == focusedIndex) Modifier.focusRequester(focusRequester) else Modifier)
                            .onFocusChanged { rowFocused = it.isFocused }
                            .settingsPickerRow(rowFocused, isSelected)
                            .semantics {
                                role = Role.RadioButton
                                this.selected = isSelected
                            },
                        colors = settingsPickerRowColors(isSelected),
                        border = settingsPickerRowBorder(),
                        shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
                        scale = CardDefaults.scale(focusedScale = 1f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(NuvioTheme.spacing.lg),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            option.leading?.let { leading ->
                                leading()
                                Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = option.title,
                                    color = settingsPickerText(titleColor, rowFocused),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontFamily = option.titleFontFamily
                                )
                                if (!option.description.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
                                    Text(
                                        text = option.description,
                                        color = settingsPickerDetailText(rowFocused),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                if (!option.warning.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxs))
                                    Text(
                                        text = option.warning,
                                        color = NuvioTheme.colors.Warning,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                if (!option.note.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxs))
                                    Text(
                                        text = option.note,
                                        color = settingsPickerText(NuvioTheme.colors.Secondary, rowFocused, NuvioTheme.colors.Secondary),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                            if (!option.trailing.isNullOrBlank()) {
                                Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
                                Text(
                                    text = option.trailing,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = settingsPickerDetailText(rowFocused),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.End
                                )
                            }
                            if (isSelected) {
                                val tickColor = if (pill) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.Secondary
                                Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = settingsPickerTick(tickColor, rowFocused),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun <T> SettingsMultiChoiceDialog(
    title: String,
    options: List<SettingsPickerOption<T>>,
    selectedValues: List<T>,
    onValuesSelected: (List<T>) -> Unit,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    width: Dp = 520.dp,
    maxHeight: Dp = 420.dp,
    maxSelections: Int? = null,
    preserveSelectionOrder: Boolean = false
) {
    val focusRequester = remember { FocusRequester() }
    val selected = remember(selectedValues) { mutableStateListOf<T>().also { it.addAll(selectedValues) } }
    val firstSelectedIndex = options.indexOfFirst { option -> selectedValues.contains(option.value) }
        .let { if (it >= 0) it else 0 }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = firstSelectedIndex)

    NuvioDialog(
        onDismiss = onDismiss,
        title = title,
        subtitle = subtitle,
        width = width,
        suppressFirstKeyUp = false
    ) {
        PickListEntryFallback(focusRequester)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
            ) {
                LazyColumn(
                    modifier = Modifier.pickListEntry(focusRequester),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                    contentPadding = PaddingValues(vertical = NuvioTheme.spacing.sm)
                ) {
                    itemsIndexed(
                        items = options,
                        key = { index, option -> "$index-${option.value}" }
                    ) { index, option ->
                        val isSelected = selected.contains(option.value)
                        var rowFocused by remember { mutableStateOf(false) }
                        val titleColor = if (isSelected) settingsPickerChosenText() else NuvioTheme.colors.TextPrimary
                        Card(
                            onClick = {
                                if (isSelected) {
                                    selected.remove(option.value)
                                } else if (maxSelections == null || selected.size < maxSelections) {
                                    selected.add(option.value)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (index == firstSelectedIndex) Modifier.focusRequester(focusRequester) else Modifier)
                                .onFocusChanged { rowFocused = it.isFocused }
                                .settingsPickerRow(rowFocused, isSelected)
                                .semantics {
                                    role = Role.Checkbox
                                    toggleableState = if (isSelected) ToggleableState.On else ToggleableState.Off
                                },
                            colors = settingsPickerRowColors(isSelected),
                            border = settingsPickerRowBorder(),
                            shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
                            scale = CardDefaults.scale(focusedScale = 1f)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(NuvioTheme.spacing.lg),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = option.title,
                                        color = settingsPickerText(titleColor, rowFocused),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontFamily = option.titleFontFamily
                                    )
                                    if (!option.description.isNullOrBlank()) {
                                        Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
                                        Text(
                                            text = option.description,
                                            color = settingsPickerDetailText(rowFocused),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                                if (isSelected) {
                                    Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = settingsPickerTick(NuvioTheme.colors.Secondary, rowFocused),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            SettingsDialogActionRow {
                SettingsDialogActionButton(
                    text = stringResource(R.string.action_clear),
                    onClick = { selected.clear() }
                )
                SettingsDialogActionButton(
                    text = stringResource(R.string.action_save),
                    onClick = {
                        onValuesSelected(if (preserveSelectionOrder) selected.toList()
                            else options.map { it.value }.filter { it in selected })
                    },
                    primary = true
                )
            }
        }
    }
}

/** Accent text in a pick-list row. Under focus on the glass looks it takes the focus text, as accent is lost on the tint. */
@Composable
internal fun settingsPickerText(rest: Color, focused: Boolean, elsewhere: Color? = null): Color {
    if (!focused) return rest
    return if (pickListGlass(arcLook())) arcControlFocusContent(NuvioTheme.colors.TextPrimary) else elsewhere ?: arcControlFocusContent(rest)
}

/** A pick-list row's second line and end text: dark on the pale pill of a focused Pure Black row, in both interfaces. */
@Composable
internal fun settingsPickerDetailText(focused: Boolean): Color =
    if (focused && arcLook() == ArcLook.PURE_BLACK) com.nuvio.tv.ui.v2.appearance.PureBlackLook.PillText.copy(alpha = .72f)
    else NuvioTheme.colors.TextSecondary

/** The chosen row's name: the accent, white in the glass looks, where the accent tick marks the row. */
@Composable
internal fun settingsPickerChosenText(): Color =
    if (pickListGlass(arcLook())) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.Secondary

/** The chosen row's tick: the accent, and the focus text on a focused glass row, whose tint takes the accent. */
@Composable
internal fun settingsPickerTick(rest: Color, focused: Boolean): Color = settingsPickerText(rest, focused)

internal fun pickListGlass(look: ArcLook): Boolean = look == ArcLook.LIQUID_GLASS || look == ArcLook.FROSTED_GLASS

/** Standard and Frosted Glass keep the dark card with the focus ring: in Frosted the pop-up's body is the glass. */
@Composable
private fun settingsPickerRowsPlain(): Boolean = arcLook().let { it == ArcLook.STANDARD || it == ArcLook.FROSTED_GLASS }

/** A pick-list row in a pop-up: Pure Black has its pale pill, Liquid Glass and Obsidian draw their own control. */
@Composable
internal fun Modifier.settingsPickerRow(focused: Boolean, selected: Boolean): Modifier {
    if (settingsPickerRowsPlain() || com.nuvio.tv.ui.v2.appearance.usesPureBlackLook()) return this
    val rest = if (selected) NuvioTheme.colors.Secondary.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.5f)
    return arcControlSurface(
        focused = focused,
        shape = RoundedCornerShape(10.dp),
        fallback = if (focused) arcControlFocusFill(NuvioTheme.colors.FocusBackground) else rest
    )
}

@Composable
internal fun settingsPickerRowColors(selected: Boolean): CardColors = when {
    com.nuvio.tv.ui.v2.appearance.usesPureBlackLook() -> CardDefaults.colors(
        containerColor = Color.Transparent,
        focusedContainerColor = com.nuvio.tv.ui.v2.appearance.pureBlackPill()
    )
    settingsPickerRowsPlain() -> {
        val rest = if (selected) NuvioTheme.colors.Secondary.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.5f)
        CardDefaults.colors(containerColor = rest, focusedContainerColor = NuvioTheme.colors.FocusBackground)
    }
    else -> CardDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent)
}

@Composable
internal fun settingsPickerRowBorder(): CardBorder {
    val ring = NuvioTheme.colors.FocusRing
    return if (!settingsPickerRowsPlain() || com.nuvio.tv.ui.v2.appearance.usesPureBlackLook()) {
        CardDefaults.border(border = Border.None, focusedBorder = Border.None)
    } else {
        CardDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(NuvioTheme.spacing.xxs, ring),
                shape = RoundedCornerShape(10.dp)
            )
        )
    }
}

@Composable
internal fun SettingsDialogActionRow(
    horizontalAlignment: Alignment.Horizontal = Alignment.End,
    content: @Composable RowScope.() -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm, horizontalAlignment),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
internal fun SettingsDialogActionButton(
    text: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    destructive: Boolean = false
) {
    if (settingsPillOn()) {
        var focused by remember { mutableStateOf(false) }
        val shape = RoundedCornerShape(12.dp)
        val restLine = com.nuvio.tv.ui.v2.components.arcControlLine(Color.Transparent)
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier
                .onFocusChanged { focused = it.isFocused }
                .background(com.nuvio.tv.ui.v2.components.arcControlRestFill(NuvioTheme.colors.BackgroundElevated), shape)
                .border(1.dp, if (focused) Color.Transparent else restLine, shape),
            shape = ButtonDefaults.shape(shape),
            scale = ButtonDefaults.scale(focusedScale = 1f),
            colors = ButtonDefaults.colors(
                containerColor = Color.Transparent,
                focusedContainerColor = com.nuvio.tv.ui.v2.appearance.pureBlackPill(),
                contentColor = NuvioTheme.colors.TextPrimary,
                focusedContentColor = com.nuvio.tv.ui.v2.appearance.PureBlackLook.PillText
            ),
            border = ButtonDefaults.border(border = Border.None, focusedBorder = Border.None),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 22.dp, vertical = 14.dp)
        ) {
            val base = when {
                destructive -> NuvioTheme.colors.Error
                primary -> NuvioTheme.colors.Secondary
                else -> NuvioTheme.colors.TextPrimary
            }
            Text(
                text = text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = settingsRowText(if (enabled) base else base.copy(alpha = .4f), focused)
            )
        }
        return
    }
    if (isV2Settings()) {
        var focused by remember { mutableStateOf(false) }
        NuvioActionPill(onClick = onClick, modifier = modifier.onFocusChanged { focused = it.isFocused }, enabled = enabled) {
            Text(
                text = text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (destructive) {
                    if (focused) Color.Unspecified else NuvioTheme.colors.Error
                } else if (primary && com.nuvio.tv.ui.v2.components.arcLook() != com.nuvio.tv.ui.v2.components.ArcLook.PURE_BLACK) {
                    if (focused) com.nuvio.tv.ui.v2.components.arcControlFocusContent(NuvioTheme.colors.Secondary)
                    else NuvioTheme.colors.Secondary
                } else Color.Unspecified
            )
        }
        return
    }
    if (arcLook() != ArcLook.STANDARD) {
        OriginalLookDialogButton(text, onClick, primary, enabled, modifier, destructive)
        return
    }
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.colors(
            containerColor = when {
                destructive -> NuvioTheme.colors.Error.copy(alpha = 0.25f)
                primary -> NuvioTheme.colors.Secondary.copy(alpha = 0.18f)
                else -> Color.White.copy(alpha = 0.06f)
            },
            contentColor = if (destructive) NuvioTheme.colors.Error else NuvioTheme.colors.TextPrimary,
            focusedContainerColor = if (primary) NuvioTheme.colors.Secondary.copy(alpha = 0.28f) else NuvioTheme.colors.FocusBackground,
            focusedContentColor = if (destructive) NuvioTheme.colors.Error else NuvioTheme.colors.TextPrimary
        )
    ) {
        Text(
            text = text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** At rest the main button stands out by its edge (Liquid Glass, Pure Black) or brighter text (Obsidian), not by a fill. */
@Composable
private fun OriginalLookDialogButton(
    text: String,
    onClick: () -> Unit,
    primary: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    destructive: Boolean
) {
    var focused by remember { mutableStateOf(false) }
    val shape = CircleShape
    val look = arcLook()
    val primaryLine = when {
        !primary -> null
        look == ArcLook.PURE_BLACK -> NuvioTheme.colors.TextPrimary
        look == ArcLook.LIQUID_GLASS -> com.nuvio.tv.ui.v2.components.arcGlassTint()?.copy(alpha = 1f)
            ?: NuvioTheme.colors.TextSecondary
        else -> null
    }
    val rest = when {
        destructive -> NuvioTheme.colors.Error
        look == ArcLook.OBSIDIAN && !primary -> NuvioTheme.colors.TextSecondary
        else -> NuvioTheme.colors.TextPrimary
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .arcControlDrawn(focused, shape, Color.White.copy(alpha = 0.06f), enabled)
            .then(if (primaryLine != null && !focused) Modifier.border(1.dp, primaryLine, shape) else Modifier),
        shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
            contentColor = rest,
            focusedContentColor = com.nuvio.tv.ui.v2.components.arcControlFocusContent(NuvioTheme.colors.TextPrimary)
        ),
        border = ButtonDefaults.border(border = Border.None, focusedBorder = Border.None, disabledBorder = Border.None)
    ) {
        Text(text = text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun SettingsChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
    multiSelect: Boolean = false
) {
    var isFocused by remember { mutableStateOf(false) }
    val zen = isFlatSettingsStyle()

    Card(
        onClick = onClick,
        modifier = modifier.then(
            if (isV2Settings() && !settingsPillOn()) Modifier.nuvioV2Focus(
                isFocused, RoundedCornerShape(SettingsPillRadius), stationary = true
            ) else Modifier
        ).settingsSilverEdge(isFocused, RoundedCornerShape(SettingsPillRadius)).semantics { this.selected = selected }.onFocusChanged { state ->
            val nowFocused = state.isFocused
            if (isFocused != nowFocused) {
                isFocused = nowFocused
                if (nowFocused) onFocused()
            }
        }.semantics {
            if (multiSelect) {
                role = Role.Checkbox
                toggleableState = if (selected) ToggleableState.On else ToggleableState.Off
            } else {
                role = Role.RadioButton
                this.selected = selected
            }
        },
        colors = CardDefaults.colors(
            containerColor = when {
                zen && selected -> NuvioTheme.colors.Secondary.copy(alpha = 0.18f)
                zen -> Color.Transparent
                selected -> NuvioTheme.colors.Secondary.copy(alpha = 0.12f)
                else -> NuvioTheme.colors.Background
            },
            focusedContainerColor = when {
                settingsPillOn() -> com.nuvio.tv.ui.v2.appearance.pureBlackPill()
                zen -> settingsFocusFill()
                selected -> settingsFocusFill(NuvioTheme.colors.Secondary.copy(alpha = 0.12f))
                else -> settingsFocusFill(NuvioTheme.colors.Background)
            }
        ),
        border = if (zen) {
            CardDefaults.border(
                border = if (selected) Border(
                    border = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.FocusRing.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(SettingsPillRadius)
                ) else Border.None,
                focusedBorder = if (!isV2Settings()) Border(
                    border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                    shape = RoundedCornerShape(SettingsPillRadius)
                ) else Border.None
            )
        } else {
            CardDefaults.border(
                border = if (selected) Border(
                    border = NuvioTheme.focusRing.border(NuvioTheme.spacing.hairline),
                    shape = RoundedCornerShape(SettingsPillRadius)
                ) else Border.None,
                focusedBorder = Border(
                    border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                    shape = RoundedCornerShape(SettingsPillRadius)
                )
            )
        },
        shape = CardDefaults.shape(RoundedCornerShape(SettingsPillRadius)),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                textDirection = label.contentTextDirection()
            ),
            color = settingsRowText(if (selected || isFocused) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary, isFocused),
            modifier = Modifier.padding(horizontal = NuvioTheme.spacing.lg, vertical = 10.dp)
        )
    }
}

/** An Off switch's track on Obsidian's focused silver row: dark, so the knob does not stand alone. */
internal const val OFF_TRACK_ON_SILVER = .45f

@Composable
internal fun SettingsTogglePill(
    checked: Boolean,
    enabled: Boolean,
    onPill: Boolean = false,
    /** On Obsidian's focused silver row, which is about the grey an Off track is drawn in. */
    onSilver: Boolean = false
) {
    val alpha = if (enabled) 1f else 0.35f
    val zen = isFlatSettingsStyle()
    val pillText = com.nuvio.tv.ui.v2.appearance.PureBlackLook.PillText
    val trackColor = when {
        onPill && checked -> pillText.copy(alpha = alpha)
        onPill -> pillText.copy(alpha = .22f * alpha)
        zen && checked -> NuvioTheme.colors.Secondary.copy(alpha = 0.9f * alpha)
        checked -> NuvioTheme.colors.Secondary.copy(alpha = 0.35f * alpha)
        onSilver -> Color.Black.copy(alpha = OFF_TRACK_ON_SILVER * alpha)
        else -> NuvioTheme.colors.Border.copy(alpha = alpha)
    }
    // On the pale pill an Off switch keeps a dark knob, so it does not vanish into the track.
    val knobColor = if (onPill && !checked) {
        pillText.copy(alpha = alpha)
    } else if (zen && checked) {
        Color.White.copy(alpha = alpha)
    } else {
        Color.White.copy(alpha = alpha)
    }
    Box(
        modifier = Modifier
            .width(46.dp)
            .height(NuvioTheme.spacing.xl)
            .clip(RoundedCornerShape(SettingsPillRadius))
            .background(trackColor)
            .padding(NuvioTheme.spacing.xxs),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(knobColor)
        )
    }
}

/** A Nuvio Original settings card in its Look: Pure Black's black with the fine line, Obsidian's stone; the Standard Look keeps [fallback]. */
@Composable
private fun Modifier.originalSettingsCard(shape: androidx.compose.ui.graphics.Shape, fallback: Color, line: Boolean): Modifier =
    if (LocalV2Appearance.current != null || arcLook() == ArcLook.STANDARD) {
        val filled = background(fallback, shape)
        if (line) filled.border(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border, shape) else filled
    } else arcSurface(SurfaceKind.PANEL, shape, fallback)

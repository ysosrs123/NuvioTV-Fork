@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.SubtitleOutlineSize
import com.nuvio.tv.data.local.next
import com.nuvio.tv.ui.screens.settings.SubtitleFontDialog
import com.nuvio.tv.ui.screens.settings.subtitleFontLabel
import com.nuvio.tv.ui.screens.settings.subtitleOutlineSizeName
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.keepLtr

import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.background
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import com.nuvio.tv.ui.v2.components.PlayerPanelContent
import com.nuvio.tv.ui.v2.components.playerPanelGrey
import kotlin.math.roundToInt
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Remove
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import com.nuvio.tv.ui.light.IconButton
import com.nuvio.tv.ui.light.IconButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.data.local.SubtitleStyleSettings
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.softWhenCovered
import com.nuvio.tv.ui.v2.components.arcSurface
import com.nuvio.tv.ui.v2.components.SurfaceKind
import com.nuvio.tv.ui.v2.components.arcInset
import com.nuvio.tv.ui.v2.components.arcControlFocusContent
import com.nuvio.tv.ui.v2.components.arcControlFocusFill
import com.nuvio.tv.ui.v2.components.arcControlLine
import com.nuvio.tv.ui.v2.components.arcControlRestFill
import androidx.compose.foundation.BorderStroke
import androidx.tv.material3.Border

private val StyleCardWidth = 220.dp
private val StyleCardHeight = 102.dp
private val StyleCardGap = NuvioTheme.spacing.md
private val StyleGridWidth = (StyleCardWidth * 3) + (StyleCardGap * 2)

@Composable
internal fun SubtitleStyleSidePanel(
    subtitleStyle: SubtitleStyleSettings,
    onEvent: (PlayerEvent) -> Unit,
    modifier: Modifier = Modifier,
    isStyleDisabledByLibass: Boolean = false,
    bitmapTrack: Boolean = false,
    bitmapScaleAvailable: Boolean = true,
    isEditingHdrStyle: Boolean = false
) {
    var showFontPicker by remember { mutableStateOf(false) }
    // A styled track keeps its own font and colours; only its own size applies to it.
    val assTrack = isStyleDisabledByLibass && !bitmapTrack
    val displayedSize = when {
        bitmapTrack -> subtitleStyle.bitmapSize
        assTrack -> subtitleStyle.assSize
        else -> subtitleStyle.size
    }
    fun sizeEvent(size: Int): PlayerEvent = when {
        bitmapTrack -> PlayerEvent.OnSetSubtitleBitmapSize(size)
        assTrack -> PlayerEvent.OnSetSubtitleAssSize(size)
        else -> PlayerEvent.OnSetSubtitleSize(size)
    }
    val firstItemFocusRequester = remember { FocusRequester() }
    val dispatchStyleEvent: (PlayerEvent) -> Unit = { event ->
        if (!isStyleDisabledByLibass) {
            onEvent(event)
        }
    }
    val contentModifier = if (isStyleDisabledByLibass && !assTrack) Modifier.alpha(0.35f) else Modifier
    val assDim = if (assTrack) Modifier.alpha(0.35f) else Modifier

    LaunchedEffect(Unit) {
        if (!isStyleDisabledByLibass || assTrack) {
            kotlinx.coroutines.delay(100)
            try {
                firstItemFocusRequester.requestFocus()
            } catch (_: Exception) {
            }
        }
    }

    Column(
        modifier = modifier
            .width(760.dp)
            .height(if (isEditingHdrStyle && !bitmapTrack) 440.dp else 330.dp)
            .softWhenCovered(showFontPicker)
            .clip(RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp))
            .then(Modifier.arcSurface(SurfaceKind.PLAYER_PANEL, RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp), Color(0xFF101010)))
            .then(if (isStyleDisabledByLibass && !assTrack) Modifier.focusProperties { canFocus = false } else Modifier)
            .padding(start = NuvioTheme.spacing.lg, end = NuvioTheme.spacing.lg, top = 22.dp, bottom = 10.dp)
    ) {
        PlayerPanelContent {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            Row(
                modifier = Modifier.width(StyleGridWidth),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.subtitle_style_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White
                )
                Spacer(modifier = Modifier.weight(1f))
                var resetFocused by remember { mutableStateOf(false) }
                Card(
                    onClick = { onEvent(PlayerEvent.OnResetSubtitleDefaults) },
                    modifier = contentModifier.then(assDim).onFocusChanged { resetFocused = it.isFocused },
                    colors = CardDefaults.colors(
                        containerColor = arcControlRestFill(Color.White.copy(alpha = 0.1f)),
                        focusedContainerColor = arcControlFocusFill(Color.White.copy(alpha = 0.2f))
                    ),
                    shape = CardDefaults.shape(RoundedCornerShape(NuvioTheme.radii.md)),
                    border = CardDefaults.border(border = innerControlLine(RoundedCornerShape(NuvioTheme.radii.md)))
                ) {
                    Text(
                        text = stringResource(R.string.subtitle_style_reset),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (resetFocused) arcControlFocusContent(Color.White.copy(alpha = 0.8f)) else playerPanelGrey(Color.White.copy(alpha = 0.8f)),
                        modifier = Modifier.padding(horizontal = NuvioTheme.spacing.md, vertical = 6.dp)
                    )
                }
            }
        }

        if (bitmapTrack) Text(
            stringResource(if (bitmapScaleAvailable) R.string.subtitle_bitmap_style_note else R.string.subtitle_bitmap_mpv_note),
            color = playerPanelGrey(Color.White.copy(alpha = .7f))
        )
        if (assTrack) Text(stringResource(R.string.subtitle_ass_style_note), color = playerPanelGrey(Color.White.copy(alpha = .7f)))
        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(contentModifier),
            horizontalArrangement = Arrangement.spacedBy(StyleCardGap, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.Top
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                SubtitleStyleSection(
                    title = stringResource(
                        when {
                            bitmapTrack -> R.string.subtitle_style_image_size
                            assTrack -> R.string.subtitle_style_ass_size
                            else -> R.string.subtitle_style_font_size
                        }
                    ),
                    modifier = Modifier
                        .width(StyleCardWidth)
                        .height(StyleCardHeight)
                ) {
                    SubtitleStyleSettingRow {
                        SubtitleStyleStepperButton(
                            icon = Icons.Default.Remove,
                            contentDescription = stringResource(R.string.cd_decrease),
                            onClick = { if (!bitmapTrack || bitmapScaleAvailable) onEvent(sizeEvent(displayedSize - 5)) },
                            modifier = Modifier.focusRequester(firstItemFocusRequester)
                        )
                        SubtitleStyleValueDisplay(text = "${displayedSize}%")
                        SubtitleStyleStepperButton(
                            icon = Icons.Default.Add,
                            contentDescription = stringResource(R.string.cd_increase),
                            onClick = { if (!bitmapTrack || bitmapScaleAvailable) onEvent(sizeEvent(displayedSize + 5)) }
                        )
                    }
                }
                if (!bitmapTrack) {
                    SubtitleStyleSection(
                        title = stringResource(R.string.subtitle_font_and_weight),
                        modifier = assDim
                            .width(StyleCardWidth)
                            .height(StyleCardHeight + 32.dp)
                    ) {
                        SubtitleAppearanceButton(subtitleFontLabel(subtitleStyle), { showFontPicker = true })
                        SubtitleStyleSettingRow(label = stringResource(R.string.subtitle_style_weight)) {
                            SubtitleStyleToggleButton(
                                isEnabled = subtitleStyle.bold,
                                onClick = { onEvent(PlayerEvent.OnSetSubtitleBold(!subtitleStyle.bold)) }
                            )
                        }
                    }
                }
            }

            if (!bitmapTrack) {
                Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                    SubtitleStyleSection(
                        title = if (isEditingHdrStyle) {
                            stringResource(R.string.subtitle_style_text_color_hdr)
                        } else {
                            stringResource(R.string.subtitle_style_text_color)
                        },
                        centerContent = false,
                        modifier = assDim
                            .width(StyleCardWidth)
                            .height(140.dp)
                    ) {
                        val currentAlphaPercent = (Color(subtitleStyle.textColor).alpha * 100f).roundToInt().coerceIn(0, 100)
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
                        ) {
                            LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                                items(SubtitleTextColors) { color ->
                                    SubtitleStyleColorChip(
                                        color = color,
                                        isSelected = Color(subtitleStyle.textColor).copy(alpha = 1f).toArgb() == color.copy(alpha = 1f).toArgb(),
                                        onClick = {
                                            val currentAlpha = Color(subtitleStyle.textColor).alpha
                                            onEvent(PlayerEvent.OnSetSubtitleTextColor(color.copy(alpha = currentAlpha).toArgb()))
                                        }
                                    )
                                }
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SubtitleStyleStepperButton(
                                    icon = Icons.Default.Remove,
                                    contentDescription = stringResource(R.string.cd_decrease),
                                    onClick = {
                                        val newAlpha = (currentAlphaPercent - 10).coerceAtLeast(0) / 100f
                                        onEvent(PlayerEvent.OnSetSubtitleTextColor(Color(subtitleStyle.textColor).copy(alpha = newAlpha).toArgb()))
                                    }
                                )
                                SubtitleStyleValueDisplay(text = "$currentAlphaPercent%")
                                SubtitleStyleStepperButton(
                                    icon = Icons.Default.Add,
                                    contentDescription = stringResource(R.string.cd_increase),
                                    onClick = {
                                        val newAlpha = (currentAlphaPercent + 10).coerceAtMost(100) / 100f
                                        onEvent(PlayerEvent.OnSetSubtitleTextColor(Color(subtitleStyle.textColor).copy(alpha = newAlpha).toArgb()))
                                    }
                                )
                            }
                        }
                    }
                    val outlineSize = subtitleStyle.effectiveOutlineSize
                    SubtitleStyleSection(
                        title = stringResource(R.string.subtitle_style_outline),
                        centerContent = false,
                        modifier = assDim
                            .width(StyleCardWidth)
                            .height(StyleCardHeight)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SubtitleAppearanceButton(subtitleOutlineSizeName(outlineSize), {
                                onEvent(PlayerEvent.OnSetSubtitleOutlineSize(outlineSize.next()))
                            })
                            LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                                items(SubtitleOutlineColors) { color ->
                                    SubtitleStyleColorChip(
                                        color = color.copy(alpha = if (outlineSize != SubtitleOutlineSize.OFF) 1f else 0.35f),
                                        isSelected = subtitleStyle.outlineColor == color.toArgb(),
                                        onClick = {
                                            if (outlineSize == SubtitleOutlineSize.OFF) {
                                                onEvent(PlayerEvent.OnSetSubtitleOutlineSize(SubtitleOutlineSize.NORMAL))
                                            }
                                            onEvent(PlayerEvent.OnSetSubtitleOutlineColor(color.toArgb()))
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                if (!bitmapTrack) {
                    val shadow = subtitleStyle.effectiveShadowEnabled
                    SubtitleStyleSection(
                        title = stringResource(R.string.subtitle_shadow),
                        centerContent = false,
                        modifier = assDim
                            .width(StyleCardWidth)
                            .height(196.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                            SubtitleStyleToggleButton(
                                isEnabled = shadow,
                                onClick = { onEvent(PlayerEvent.OnSetSubtitleShadowEnabled(!shadow)) }
                            )
                            Row(
                                modifier = if (shadow) Modifier else Modifier.alpha(0.35f),
                                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SubtitleStyleStepperButton(
                                    icon = Icons.Default.Remove,
                                    contentDescription = stringResource(R.string.cd_decrease),
                                    onClick = { onEvent(PlayerEvent.OnSetSubtitleShadowOpacity(subtitleStyle.shadowOpacity - 10)) }
                                )
                                SubtitleStyleValueDisplay(text = "${subtitleStyle.shadowOpacity}%")
                                SubtitleStyleStepperButton(
                                    icon = Icons.Default.Add,
                                    contentDescription = stringResource(R.string.cd_increase),
                                    onClick = { onEvent(PlayerEvent.OnSetSubtitleShadowOpacity(subtitleStyle.shadowOpacity + 10)) }
                                )
                            }
                            Row(
                                modifier = if (shadow) Modifier else Modifier.alpha(0.35f),
                                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SubtitleStyleStepperButton(
                                    icon = Icons.Default.Remove,
                                    contentDescription = stringResource(R.string.cd_decrease),
                                    onClick = { onEvent(PlayerEvent.OnSetSubtitleShadowSize(subtitleStyle.shadowSize - 1)) }
                                )
                                SubtitleStyleValueDisplay(text = subtitleStyle.shadowSize.toString())
                                SubtitleStyleStepperButton(
                                    icon = Icons.Default.Add,
                                    contentDescription = stringResource(R.string.cd_increase),
                                    onClick = { onEvent(PlayerEvent.OnSetSubtitleShadowSize(subtitleStyle.shadowSize + 1)) }
                                )
                            }
                        }
                    }
                }
                SubtitleStyleSection(
                    title = stringResource(R.string.subtitle_style_bottom_offset),
                    modifier = assDim
                        .width(StyleCardWidth)
                        .height(StyleCardHeight)
                ) {
                    SubtitleStyleSettingRow {
                        SubtitleStyleStepperButton(
                            icon = Icons.Default.Remove,
                            contentDescription = stringResource(R.string.cd_decrease),
                            onClick = { onEvent(PlayerEvent.OnSetSubtitleVerticalOffset(subtitleStyle.verticalOffset - 1)) }
                        )
                        SubtitleStyleValueDisplay(text = subtitleStyle.verticalOffset.toString())
                        SubtitleStyleStepperButton(
                            icon = Icons.Default.Add,
                            contentDescription = stringResource(R.string.cd_increase),
                            onClick = { onEvent(PlayerEvent.OnSetSubtitleVerticalOffset(subtitleStyle.verticalOffset + 1)) }
                        )
                    }
                }
                if (isEditingHdrStyle && !bitmapTrack) {
                    SubtitleStyleSection(
                        title = stringResource(R.string.subtitle_style_brightness_hdr),
                        modifier = assDim
                            .width(StyleCardWidth)
                            .height(StyleCardHeight)
                    ) {
                        SubtitleStyleSettingRow {
                            SubtitleStyleStepperButton(
                                icon = Icons.Default.Remove,
                                contentDescription = stringResource(R.string.cd_decrease),
                                onClick = {
                                    onEvent(PlayerEvent.OnSetSubtitleHdrBrightness(subtitleStyle.hdrBrightness - 10))
                                }
                            )
                            SubtitleStyleValueDisplay(text = "${subtitleStyle.hdrBrightness}%")
                            SubtitleStyleStepperButton(
                                icon = Icons.Default.Add,
                                contentDescription = stringResource(R.string.cd_increase),
                                onClick = {
                                    onEvent(PlayerEvent.OnSetSubtitleHdrBrightness(subtitleStyle.hdrBrightness + 10))
                                }
                            )
                        }
                    }
                }
            }
        }
        }
    }
    if (showFontPicker && !bitmapTrack && !isStyleDisabledByLibass) SubtitleFontDialog(
        selected = subtitleStyle.font,
        selectedImportedId = subtitleStyle.importedFontId,
        onSelected = { dispatchStyleEvent(PlayerEvent.OnSetSubtitleFont(it)) },
        onSelectedImported = { dispatchStyleEvent(PlayerEvent.OnSetSubtitleImportedFont(it)) },
        onDismiss = { showFontPicker = false }
    )
}

@Composable
private fun SubtitleStyleSection(
    title: String,
    centerContent: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .arcInset(RoundedCornerShape(14.dp), Color.White.copy(alpha = 0.06f))
            .padding(NuvioTheme.spacing.md)
    ) {
        Column(
            modifier = Modifier.align(Alignment.TopStart)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 6.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = playerPanelGrey(Color.White.copy(alpha = 0.8f))
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(if (centerContent) Alignment.CenterStart else Alignment.TopStart)
                .padding(top = 14.dp),
            contentAlignment = if (centerContent) Alignment.CenterStart else Alignment.TopStart
        ) {
            content()
        }
    }
}

@Composable
private fun SubtitleStyleSettingRow(
    label: String? = null,
    content: @Composable () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            content()
        }
    }
}

@Composable
private fun SubtitleStyleStepperButton(
    icon: ImageVector,
    contentDescription: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(NuvioTheme.spacing.xxl),
        colors = IconButtonDefaults.colors(
            containerColor = arcControlRestFill(Color.White.copy(alpha = 0.16f)),
            focusedContainerColor = arcControlFocusFill(Color.White.copy(alpha = 0.28f)),
            contentColor = Color.White,
            focusedContentColor = arcControlFocusContent(Color.White)
        ),
        shape = IconButtonDefaults.shape(shape = RoundedCornerShape(10.dp)),
        border = IconButtonDefaults.border(border = innerControlLine(RoundedCornerShape(10.dp)), focusedBorder = Border.None)
    ) {
        Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(NuvioTheme.spacing.lg))
    }
}

@Composable
private fun SubtitleStyleValueDisplay(text: String) {
    Box(
        modifier = Modifier
            .widthIn(min = 52.dp)
            .clip(RoundedCornerShape(10.dp))
            .arcInset(RoundedCornerShape(10.dp), Color.White.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text.keepLtr(),
            style = MaterialTheme.typography.bodySmall,
            color = Color.White,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun SubtitleStyleColorChip(
    color: Color,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val isLight = (color.red + color.green + color.blue) / 3f > 0.5f
    var isFocused by remember { mutableStateOf(false) }
    val swatchLabel = stringResource(R.string.cd_color_swatch, panelSwatchColorLabel(color))

    val borderModifier = when {
        isFocused || isSelected -> Modifier.border(NuvioTheme.spacing.xxs, Color.White, CircleShape)
        else -> Modifier
    }

    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(30.dp)
            .then(borderModifier)
            .clearAndSetSemantics {
                contentDescription = swatchLabel
                role = Role.RadioButton
                this.selected = isSelected
            }
            .onFocusChanged { isFocused = it.isFocused },
        colors = IconButtonDefaults.colors(
            containerColor = color,
            focusedContainerColor = color,
            contentColor = if (isLight) Color.Black else Color.White,
            focusedContentColor = if (isLight) Color.Black else Color.White
        ),
        shape = IconButtonDefaults.shape(shape = CircleShape)
    ) {
        if (isSelected) {
            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun SubtitleStyleToggleButton(
    isEnabled: Boolean,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Card(
        onClick = onClick,
        modifier = Modifier.semantics {
            role = Role.Switch
            toggleableState = if (isEnabled) ToggleableState.On else ToggleableState.Off
        }.onFocusChanged { focused = it.isFocused },
        colors = CardDefaults.colors(
            containerColor = arcControlRestFill(if (isEnabled) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.08f)),
            focusedContainerColor = arcControlFocusFill(Color.White.copy(alpha = 0.28f))
        ),
        shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
        border = CardDefaults.border(border = innerControlLine(RoundedCornerShape(10.dp)))
    ) {
        val restColor = if (isEnabled) Color.White else playerPanelGrey(Color.White.copy(alpha = 0.55f))
        Text(
            text = if (isEnabled) stringResource(R.string.subtitle_style_on) else stringResource(R.string.subtitle_style_off),
            style = MaterialTheme.typography.bodySmall,
            color = if (focused) arcControlFocusContent(restColor) else restColor,
            modifier = Modifier.padding(horizontal = NuvioTheme.spacing.md, vertical = 6.dp)
        )
    }
}

/** Pure Black parts the black inner controls with its fine line; the other looks draw none. */
@Composable
internal fun innerControlLine(shape: androidx.compose.ui.graphics.Shape): Border {
    val line = arcControlLine(Color.Transparent)
    return if (line.alpha > 0f) Border(BorderStroke(1.dp, line), shape = shape) else Border.None
}

/** Accessible name for a colour swatch: its own RGB value, as that is the only colour
 *  description available on this panel (there are no per-colour name resources). */
private fun panelSwatchColorLabel(color: Color): String {
    val rgb = color.toArgb() and 0xFFFFFF
    return "#" + rgb.toString(16).padStart(6, '0').uppercase()
}

package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.ui.light.CardBorder
import com.nuvio.tv.ui.light.CardColors
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.focus.onFocusChanged
import com.nuvio.tv.ui.v2.components.arcControlFocusContent
import com.nuvio.tv.ui.v2.components.arcControlFocusFill
import com.nuvio.tv.ui.v2.components.arcControlSurface
import com.nuvio.tv.ui.v2.components.arcLook
import com.nuvio.tv.ui.v2.components.ArcLook
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import com.nuvio.tv.ui.light.Button
import com.nuvio.tv.ui.light.ButtonDefaults
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.CustomThemeColors
import com.nuvio.tv.domain.model.formatHexColor
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.LocalNuvioFocusRingStyle
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.ThemeColors
import com.nuvio.tv.ui.theme.accentBrush
import com.nuvio.tv.ui.theme.createFocusRingStyle
import com.nuvio.tv.ui.theme.toColorPalette

@Composable
internal fun CustomThemeDialog(
    initialColors: CustomThemeColors,
    allowGradient: Boolean,
    onSave: (CustomThemeColors) -> Unit,
    onDismiss: () -> Unit
) {
    var gradientEnabled by remember(allowGradient) { mutableStateOf(allowGradient && !initialColors.isSolid) }
    val editorFocusRing = remember { createFocusRingStyle(ThemeColors.White) }
    CompositionLocalProvider(LocalNuvioFocusRingStyle provides editorFocusRing) {
        NuvioDialog(
            onDismiss = onDismiss,
            title = stringResource(
                if (gradientEnabled) R.string.custom_theme_title else R.string.custom_theme_solid_title
            ),
            subtitle = stringResource(
                if (gradientEnabled) R.string.custom_theme_subtitle else R.string.custom_theme_solid_subtitle
            ),
            width = 840.dp,
            usePlatformDefaultWidth = false,
            contentPadding = 20.dp,
            contentSpacing = 12.dp
        ) {
            CustomThemeEditor(
                initialColors = initialColors,
                gradientEnabled = gradientEnabled,
                onSave = onSave,
                onDismiss = onDismiss,
                onGradientChanged = if (allowGradient) { { gradientEnabled = it } } else null
            )
        }
    }
}

@Composable
internal fun CustomThemeEditor(
    initialColors: CustomThemeColors,
    gradientEnabled: Boolean,
    onSave: (CustomThemeColors) -> Unit,
    onDismiss: () -> Unit,
    onGradientChanged: ((Boolean) -> Unit)? = null
) {
    var draftColors by remember { mutableStateOf(initialColors) }
    val colors = if (gradientEnabled) draftColors else CustomThemeColors.solid(draftColors.second)
    var selectedIndex by remember(gradientEnabled) { mutableStateOf(0) }
    var showHexEditor by remember(gradientEnabled) { mutableStateOf(false) }
    var restoreHexFocus by remember(gradientEnabled) { mutableStateOf(false) }
    val firstColorFocusRequester = remember { FocusRequester() }
    val firstSwatchFocusRequester = remember { FocusRequester() }
    val modeFocusRequester = remember { FocusRequester() }
    val hexFocusRequester = remember { FocusRequester() }
    val cancelFocusRequester = remember { FocusRequester() }
    val selectedColor = colors.colors[selectedIndex]

    fun updateColor(color: Int) {
        draftColors = draftColors.withColor(if (gradientEnabled) selectedIndex else 1, color)
    }

    LaunchedEffect(Unit) {
        val focusRequester = when {
            onGradientChanged != null -> modeFocusRequester
            gradientEnabled -> firstColorFocusRequester
            else -> firstSwatchFocusRequester
        }
        focusRequester.requestFocusAfterFrames()
    }
    LaunchedEffect(showHexEditor) {
        if (!showHexEditor && restoreHexFocus) {
            restoreHexFocus = false
            hexFocusRequester.requestFocusAfterFrames()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
        if (onGradientChanged != null) {
            Row(
                modifier = Modifier.selectableGroup().settingsOptionRow(modeFocusRequester),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(true, false).forEach { gradient ->
                    val selected = gradientEnabled == gradient
                    SettingsChoiceChip(
                        label = stringResource(
                            if (gradient) R.string.custom_theme_mode_gradient else R.string.custom_theme_mode_solid
                        ),
                        selected = selected,
                        onClick = { onGradientChanged(gradient) },
                        modifier = Modifier
                            .then(if (selected) Modifier.focusRequester(modeFocusRequester) else Modifier)
                            .semantics {
                                role = Role.RadioButton
                                this.selected = selected
                            }
                    )
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)
        ) {
            Column(
                modifier = Modifier.weight(1.25f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (gradientEnabled) {
                    Row(
                        modifier = Modifier.settingsOptionRow(firstColorFocusRequester),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        colors.colors.forEachIndexed { index, color ->
                            ThemeColorSlot(
                                index = index,
                                color = color,
                                selected = index == selectedIndex,
                                onClick = { selectedIndex = index },
                                modifier = Modifier.weight(1f).then(
                                    if (index == 0) Modifier.focusRequester(firstColorFocusRequester) else Modifier
                                )
                            )
                        }
                    }
                }

                ThemeColorPicker(
                    color = selectedColor,
                    colorIndex = selectedIndex,
                    onColorChanged = ::updateColor,
                    firstSwatchFocusRequester = firstSwatchFocusRequester
                )

                var hexFocused by remember { mutableStateOf(false) }
                Card(
                    onClick = { restoreHexFocus = true; showHexEditor = true },
                    modifier = Modifier.fillMaxWidth().focusRequester(hexFocusRequester)
                        .onFocusChanged { hexFocused = it.isFocused }
                        .themeEditorControl(hexFocused, RoundedCornerShape(10.dp)),
                    colors = themeEditorColors(),
                    shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
                    border = themeEditorBorder(RoundedCornerShape(10.dp)),
                    scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(
                            stringResource(R.string.custom_theme_enter_hex),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            formatHexColor(selectedColor),
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
                        )
                    }
                }
            }

            CustomThemeSample(colors, modifier = Modifier.weight(1f).fillMaxHeight())
        }

        Row(
            modifier = Modifier.fillMaxWidth().settingsOptionRow(cancelFocusRequester),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                stringResource(R.string.custom_theme_remote_hint),
                style = MaterialTheme.typography.labelSmall,
                color = NuvioTheme.colors.TextSecondary,
                modifier = Modifier.weight(1f)
            )
            val cancelModifier = Modifier
                .focusRequester(cancelFocusRequester)
                .focusProperties { up = hexFocusRequester }
            val saveModifier = Modifier.focusProperties { up = hexFocusRequester }
            if (arcLook() == ArcLook.STANDARD) {
                Button(onClick = onDismiss, modifier = cancelModifier.height(36.dp)) {
                    Text(stringResource(R.string.action_cancel))
                }
                val white = StandardThemeEdge
                val ink = Color.Black
                Button(
                    onClick = { onSave(colors) },
                    modifier = saveModifier.height(36.dp),
                    colors = ButtonDefaults.colors(
                        containerColor = white,
                        contentColor = ink,
                        focusedContainerColor = white,
                        focusedContentColor = ink
                    )
                ) { Text(stringResource(R.string.custom_theme_save)) }
            } else {
                SettingsDialogActionButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = onDismiss,
                    modifier = cancelModifier
                )
                SettingsDialogActionButton(
                    text = stringResource(R.string.custom_theme_save),
                    onClick = { onSave(colors) },
                    primary = true,
                    modifier = saveModifier
                )
            }
        }
    }

    if (showHexEditor) {
        HexColorDialog(
            initialColor = selectedColor,
            onConfirm = {
                updateColor(it)
                showHexEditor = false
            },
            onDismiss = { showHexEditor = false }
        )
    }
}

/** The Standard Look's white focus edge in the theme editor. */
private val StandardThemeEdge = Color.White

/** A theme editor row, slot or slider: the Standard Look keeps its white ring, the other looks draw their own control. */
@Composable
internal fun Modifier.themeEditorControl(focused: Boolean, shape: Shape): Modifier =
    if (arcLook() == ArcLook.STANDARD) this
    else arcControlSurface(
        focused = focused,
        shape = shape,
        fallback = if (focused) arcControlFocusFill(NuvioTheme.colors.Background) else NuvioTheme.colors.Background
    )

@Composable
internal fun themeEditorColors(): CardColors {
    val body = NuvioTheme.colors.Background
    return if (arcLook() == ArcLook.STANDARD) {
        CardDefaults.colors(containerColor = body, focusedContainerColor = body)
    } else {
        CardDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = arcControlFocusContent(NuvioTheme.colors.TextPrimary)
        )
    }
}

@Composable
internal fun themeEditorBorder(shape: Shape, rest: Border = Border.None): CardBorder =
    if (arcLook() == ArcLook.STANDARD) {
        CardDefaults.border(border = rest, focusedBorder = Border(BorderStroke(2.dp, StandardThemeEdge), shape = shape))
    } else {
        CardDefaults.border(border = rest, focusedBorder = Border.None)
    }

@Composable
private fun ThemeColorSlot(
    index: Int,
    color: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(12.dp)
    val label = stringResource(R.string.custom_theme_color_number, index + 1)
    var focused by remember { mutableStateOf(false) }
    val selectedEdge = if (arcLook() == ArcLook.STANDARD) BorderStroke(1.dp, StandardThemeEdge.copy(alpha = 0.5f))
        else NuvioTheme.focusRing.border(1.dp)
    Card(
        onClick = onClick,
        modifier = modifier.onFocusChanged { focused = it.isFocused }.themeEditorControl(focused, shape).semantics {
            role = Role.RadioButton
            this.selected = selected
            contentDescription = "$label, ${formatHexColor(color)}"
        },
        shape = CardDefaults.shape(shape),
        colors = themeEditorColors(),
        border = themeEditorBorder(shape, if (selected) Border(selectedEdge, shape = shape) else Border.None),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(Modifier.size(22.dp).background(Color(color or 0xFF000000.toInt()), CircleShape))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = if (focused) arcControlFocusContent(NuvioTheme.colors.TextPrimary) else NuvioTheme.colors.TextPrimary
            )
        }
    }
}

@Composable
private fun CustomThemeSample(colors: CustomThemeColors, modifier: Modifier = Modifier) {
    val palette = remember(colors) { colors.toColorPalette() }
    val brush = palette.accentBrush()
    val sampleShape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .background(palette.background, RoundedCornerShape(16.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            stringResource(R.string.custom_theme_preview),
            style = MaterialTheme.typography.labelMedium,
            color = NuvioTheme.colors.TextSecondary
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .border(BorderStroke(2.dp, brush), sampleShape)
                .background(palette.backgroundElevated, sampleShape)
                .padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                stringResource(R.string.custom_theme_preview_ring),
                style = MaterialTheme.typography.titleMedium,
                color = Color.White
            )
        }
    }
}

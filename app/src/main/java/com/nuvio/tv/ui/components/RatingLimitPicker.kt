package com.nuvio.tv.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.ratinglimit.RatingLimit
import com.nuvio.tv.ui.screens.settings.SettingsVerticalScrollIndicators
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.smallText
import com.nuvio.tv.ui.v2.components.arcControlFocusContent
import com.nuvio.tv.ui.v2.components.arcControlSurface
import kotlinx.coroutines.launch

@Composable
fun ratingLimitDescription(limit: RatingLimit?): String = stringResource(
    when (limit) {
        null -> R.string.rating_limit_none
        RatingLimit.PRESCHOOL -> R.string.rating_limit_preschool
        RatingLimit.YOUNG -> R.string.rating_limit_young
        RatingLimit.PG -> R.string.rating_limit_pg
        RatingLimit.TEEN -> R.string.rating_limit_teen
    }
)

private val RatingLimitChoices = listOf<RatingLimit?>(null) + RatingLimit.entries

/** The picker in a page that may be too low for it: it scrolls, up to the first line and down to the last one. */
@Composable
internal fun ScrollingRatingLimitPicker(
    selected: RatingLimit?,
    ownerName: String,
    onSelected: (RatingLimit?) -> Unit,
    entryFocusRequester: FocusRequester,
    leftFocusRequester: FocusRequester,
    modifier: Modifier = Modifier
) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    Box(modifier = modifier) {
        RatingLimitPicker(
            selected = selected,
            ownerName = ownerName,
            onSelected = onSelected,
            modifier = Modifier
                .softTextEdges(scroll)
                .verticalScroll(scroll)
                .padding(horizontal = 6.dp),
            entryFocusRequester = entryFocusRequester,
            leftFocusRequester = leftFocusRequester,
            onChoiceFocused = { index, last ->
                if (index == 0 || index == last) scope.launch {
                    // After the choice itself was brought into view, so its line above or below comes with it.
                    withFrameNanos { }
                    scroll.animateScrollTo(if (index == 0) 0 else scroll.maxValue)
                }
            }
        )
        SettingsVerticalScrollIndicators(state = scroll, suppressBackward = true)
    }
}

@Composable
fun RatingLimitPicker(
    selected: RatingLimit?,
    ownerName: String,
    onSelected: (RatingLimit?) -> Unit,
    modifier: Modifier = Modifier,
    entryFocusRequester: FocusRequester? = null,
    leftFocusRequester: FocusRequester? = null,
    onChoiceFocused: (index: Int, last: Int) -> Unit = { _, _ -> }
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(R.string.rating_limit_hint, ownerName),
            modifier = Modifier.fillMaxWidth(),
            color = NuvioTheme.colors.TextSecondary,
            fontSize = smallText(13.sp),
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center
        )
        Column(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
        ) {
            RatingLimitChoices.forEachIndexed { index, limit ->
                ChoiceOption(
                    title = limit?.label ?: ratingLimitDescription(null),
                    subtitle = limit?.let { ratingLimitDescription(it) },
                    isSelected = selected == limit,
                    onClick = { onSelected(limit) },
                    modifier = Modifier
                        .then(if (selected == limit && entryFocusRequester != null) Modifier.focusRequester(entryFocusRequester) else Modifier)
                        .focusProperties {
                            if (leftFocusRequester != null) start = leftFocusRequester
                            // Below the last one is only the note; the nearest thing down there is the name field.
                            if (leftFocusRequester != null && index == RatingLimitChoices.lastIndex) down = FocusRequester.Cancel
                        }
                        .onFocusChanged { if (it.isFocused) onChoiceFocused(index, RatingLimitChoices.lastIndex) }
                )
            }
        }
        Text(
            text = stringResource(R.string.rating_limit_note, ownerName) + " " + stringResource(R.string.source_pin_limit_note) + " " +
                stringResource(R.string.rating_limit_this_box),
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
            color = NuvioTheme.colors.TextTertiary,
            fontSize = smallText(12.sp),
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun ChoiceOption(
    title: String,
    subtitle: String?,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    note: String? = null
) {
    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(14.dp)
    val titleColor = if (isFocused) arcControlFocusContent(NuvioTheme.colors.TextPrimary)
        else if (isSelected) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary
    val detailColor = if (isFocused) arcControlFocusContent(NuvioTheme.colors.TextTertiary) else NuvioTheme.colors.TextTertiary
    val markColor = if (isFocused) arcControlFocusContent(if (isSelected) NuvioTheme.colors.Secondary else NuvioTheme.colors.TextTertiary)
        else if (isSelected) NuvioTheme.colors.Secondary else NuvioTheme.colors.TextTertiary
    Row(
        modifier = modifier
            .fillMaxWidth()
            .arcControlSurface(
                focused = isFocused,
                shape = shape,
                fallback = if (isFocused) NuvioTheme.colors.FocusBackground else Color.White.copy(alpha = 0.06f),
                restBorder = BorderStroke(1.dp, NuvioTheme.colors.Border)
            )
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .semantics {
                role = Role.RadioButton
                selected = isSelected
            }
            .padding(horizontal = NuvioTheme.spacing.lg, vertical = NuvioTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = titleColor,
                fontSize = smallText(15.sp),
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
            )
            if (subtitle != null) {
                Text(text = subtitle, color = detailColor, fontSize = smallText(12.sp))
            }
            if (note != null) {
                Text(text = note, color = NuvioTheme.colors.Warning, fontSize = smallText(12.sp))
            }
        }
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .border(2.dp, markColor, CircleShape)
                .padding(4.dp)
        ) {
            if (isSelected) Box(Modifier.size(10.dp).clip(CircleShape).background(markColor))
        }
    }
}

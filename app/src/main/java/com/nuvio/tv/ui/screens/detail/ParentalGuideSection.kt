package com.nuvio.tv.ui.screens.detail

import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.data.repository.ParentalGuideCategory
import com.nuvio.tv.data.repository.ParentalGuideEntry
import com.nuvio.tv.ui.theme.NuvioTheme

@Composable
internal fun parentalSeverityColor(severity: String): Color = when (severity) {
    "severe" -> NuvioTheme.colors.Error
    "moderate" -> NuvioTheme.colors.Warning
    "none" -> NuvioTheme.colors.TextSecondary
    else -> NuvioTheme.colors.Success
}

private val slotEntries = ParentalGuideCategory.entries.map { ParentalGuideEntry(it, "moderate") }

/** Holds the row's height until the guide arrives, so the sections below stay put. */
@Composable
fun ParentalGuideSlot(entries: List<ParentalGuideEntry>) {
    androidx.compose.animation.Crossfade(entries.isNotEmpty(), label = "parentalGuide") { ready ->
        if (ready) {
            ParentalGuideSection(entries)
        } else {
            Box(Modifier.alpha(0f)) { ParentalGuideSection(slotEntries) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ParentalGuideSection(entries: List<ParentalGuideEntry>) {
    if (entries.isEmpty()) return
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = detailStartInset, end = NuvioTheme.spacing.xxxl, top = 20.dp, bottom = NuvioTheme.spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xl),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
    ) {
        Text(
            text = stringResource(R.string.detail_section_parental_guide),
            style = MaterialTheme.typography.labelLarge,
            color = NuvioTheme.colors.TextPrimary,
            modifier = Modifier.semantics { heading() }
        )
        entries.forEach { entry ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(parentalSeverityColor(entry.severity), CircleShape)
                )
                Text(
                    text = stringResource(parentalCategoryLabel(entry.category)),
                    style = MaterialTheme.typography.labelLarge,
                    color = NuvioTheme.colors.TextPrimary
                )
                Text(
                    text = stringResource(parentalSeverityLabel(entry.severity)),
                    style = MaterialTheme.typography.labelLarge,
                    color = NuvioTheme.extendedColors.textSecondary
                )
            }
        }
    }
}

private fun parentalCategoryLabel(category: ParentalGuideCategory): Int = when (category) {
    ParentalGuideCategory.NUDITY -> R.string.parental_nudity
    ParentalGuideCategory.VIOLENCE -> R.string.parental_violence
    ParentalGuideCategory.PROFANITY -> R.string.parental_profanity
    ParentalGuideCategory.ALCOHOL -> R.string.parental_alcohol
    ParentalGuideCategory.FRIGHTENING -> R.string.parental_frightening
}

private fun parentalSeverityLabel(severity: String): Int = when (severity) {
    "severe" -> R.string.parental_severity_severe
    "moderate" -> R.string.parental_severity_moderate
    else -> R.string.parental_severity_mild
}

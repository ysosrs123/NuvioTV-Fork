package com.nuvio.tv.ui.components

import com.nuvio.tv.ui.v2.components.arcDrawsControl
import com.nuvio.tv.ui.v2.components.arcControlOwn
import com.nuvio.tv.ui.v2.components.arcControlOrOwn
import com.nuvio.tv.ui.v2.components.arcControlFocusContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.assessment.HeavySetup
import com.nuvio.tv.ui.screens.ambient.AmbientDialogEffect
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.components.arcSurface
import com.nuvio.tv.ui.v2.components.SurfaceKind

@Composable
fun HeavySetupNoticeDialog(
    check: HeavySetup.Check,
    ramLabel: String,
    onShowMeHow: () -> Unit,
    onDismiss: () -> Unit
) {
    val showFocusRequester = remember { FocusRequester() }
    val catalogues = HeavySetup.Reason.CATALOGUES in check.reasons
    val catalogueCount = java.text.NumberFormat.getIntegerInstance().format(check.counts.catalogues)
    val body = if (catalogues && check.ceiling == HeavySetup.Ceiling.APP) {
        stringResource(R.string.heavy_setup_notice_body_catalogues_app, catalogueCount)
    } else if (catalogues) {
        stringResource(R.string.heavy_setup_notice_body_catalogues, catalogueCount, ramLabel)
    } else {
        stringResource(R.string.heavy_setup_notice_body_streams, check.counts.streamAddons, ramLabel)
    }
    val effect = stringResource(
        if (catalogues) R.string.heavy_setup_notice_effect_catalogues else R.string.heavy_setup_notice_effect_streams
    )

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        AmbientDialogEffect(onDismiss)
        LaunchedEffect(Unit) { showFocusRequester.requestFocusAfterFrames() }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(NuvioTheme.radii.xl))
                .then(Modifier.arcSurface(SurfaceKind.POPUP, RoundedCornerShape(NuvioTheme.radii.xl), NuvioTheme.colors.BackgroundCard))
        ) {
            Column(
                modifier = Modifier
                    .width(560.dp)
                    .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.9f).dp)
                    .padding(NuvioTheme.spacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(R.string.heavy_setup_notice_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = NuvioTheme.colors.TextPrimary,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.lg))
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextSecondary,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.md))
                    Text(
                        text = effect,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextSecondary,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.md))
                    Text(
                        text = stringResource(R.string.heavy_setup_notice_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = NuvioTheme.colors.TextTertiary,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(modifier = Modifier.height(NuvioTheme.spacing.xl))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    NoticeButton(
                        label = stringResource(R.string.heavy_setup_notice_show),
                        primary = true,
                        onClick = onShowMeHow,
                        modifier = Modifier.weight(1f).focusRequester(showFocusRequester)
                    )
                    NoticeButton(
                        label = stringResource(R.string.heavy_setup_notice_ok),
                        primary = false,
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun NoticeButton(label: String, primary: Boolean, onClick: () -> Unit, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    val drawn = arcDrawsControl()
    val shape = RoundedCornerShape(NuvioTheme.radii.md)
    val focusedText = if (drawn) arcControlFocusContent(NuvioTheme.colors.TextPrimary)
        else if (primary) NuvioTheme.colors.OnSecondary else NuvioTheme.colors.TextPrimary
    Card(
        onClick = onClick,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .arcControlOrOwn(focused, shape, NuvioTheme.colors.BackgroundElevated) { this },
        colors = CardDefaults.colors(
            containerColor = arcControlOwn(NuvioTheme.colors.BackgroundElevated),
            focusedContainerColor = arcControlOwn(
                if (primary) NuvioTheme.colors.Secondary else NuvioTheme.colors.BackgroundElevated
            )
        ),
        border = CardDefaults.border(
            focusedBorder = if (drawn) Border.None else Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = shape
            )
        ),
        shape = CardDefaults.shape(shape = shape),
        scale = CardDefaults.scale(focusedScale = if (drawn) 1f else 1.05f)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = if (focused) focusedText else NuvioTheme.colors.TextPrimary,
            modifier = Modifier
                .padding(horizontal = NuvioTheme.spacing.lg, vertical = 14.dp)
                .fillMaxWidth(),
            textAlign = TextAlign.Center
        )
    }
}

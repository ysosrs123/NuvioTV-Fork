package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.share.SharePick
import com.nuvio.tv.core.share.SharedFilm
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.PlayerPanelRow
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.stream.SourceCardText
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.keepLtr

/** Smaller copies of the film for the other device, and the TV's own file to go back to. */
@Composable
internal fun SmallerCopiesDialog(shown: WatchElsewherePanel.Copies, onPick: (SmallerCopy?, SharePick?) -> Unit, onBack: () -> Unit) {
    val open = shown.open
    val film = open.shown.film
    val picked = open.link.pick?.key
    val first = remember {
        open.copies.indexOfFirst { it.key == picked }.takeIf { it >= 0 }
            ?: SmallerCopies.firstChoice(open.copies, film.sizeBytes, film.durationMillis, open.connection)
    }
    val start = remember { FocusRequester() }
    NuvioDialog(
        onDismiss = onBack,
        title = stringResource(R.string.film_share_smaller_title),
        subtitle = stringResource(R.string.film_share_smaller_subtitle)
    ) {
        LaunchedEffect(Unit) { start.requestFocusAfterFrames() }
        Column(
            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
        ) {
            open.copies.forEachIndexed { index, copy ->
                val words = copyWords(copy)
                val size = fileSize(copy.sizeBytes)
                val details = filmDetails(open.shown, copy.sizeBytes)
                CopyRow(
                    title = words.title, size = size, about = words.about, chosen = copy.key == picked, opening = shown.opening == copy.key,
                    focus = start.takeIf { index == first }
                ) {
                    onPick(copy, SharePick(copy.key, listOfNotNull(words.resolution, size).joinToString(", "), details, copy.sizeBytes, SharedFilm.extensionOf(copy.card?.fileName)))
                }
            }
            CopyRow(
                title = stringResource(R.string.film_share_same_file), size = film.sizeBytes?.let { fileSize(it) }, about = null,
                chosen = picked == null, opening = shown.opening == "", focus = null
            ) { onPick(null, null) }
        }
        if (shown.failed) Text(stringResource(R.string.film_share_copy_failed), style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.Warning)
    }
}

@Composable
private fun CopyRow(title: String, size: String?, about: String?, chosen: Boolean, opening: Boolean, focus: FocusRequester?, onClick: () -> Unit) {
    PlayerPanelRow(
        title = title,
        titleEnd = size?.keepLtr(),
        subtitle = if (opening) stringResource(R.string.player_loading_preparing) else about,
        selected = chosen,
        onClick = onClick,
        focusRequester = focus
    )
}

private class CopyWords(val title: String, val about: String?, val resolution: String?)

@Composable
private fun copyWords(copy: SmallerCopy): CopyWords {
    val res = LocalResources.current
    val unknown = stringResource(R.string.stream_unknown)
    return remember(copy, res) {
        val card = copy.card?.let { SourceCardText.of(res, it) }
        CopyWords(
            title = card?.facts?.ifEmpty { null } ?: copy.stream.getDisplayNameOrNull()?.replace(LINE_BREAKS, " ")?.trim()?.ifEmpty { null } ?: unknown,
            about = listOfNotNull(card?.kind?.ifEmpty { null }, copy.stream.addonName.ifBlank { null }).joinToString(" · ").ifEmpty { null },
            resolution = copy.card?.let { SourceCardText.resolutionName(res, it) }
        )
    }
}

private val LINE_BREAKS = Regex("\\s*[\\r\\n]+\\s*")

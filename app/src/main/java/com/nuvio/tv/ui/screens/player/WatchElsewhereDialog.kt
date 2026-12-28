@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.core.server.WebPageDirection
import com.nuvio.tv.core.share.FilmShareColors
import com.nuvio.tv.core.share.FilmShareLink
import com.nuvio.tv.core.share.FilmShareLook
import com.nuvio.tv.core.share.FilmShareWords
import com.nuvio.tv.core.share.ShareUse
import com.nuvio.tv.core.share.SharedFilm
import com.nuvio.tv.core.util.formatRuntimeMinutes
import com.nuvio.tv.ui.util.localizeEpisodeTitle
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionRow
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.keepLtr
import com.nuvio.tv.ui.util.languageCodeToName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val QR_PIXELS = 480

internal enum class WatchElsewhereNote { REFUSED, STAY_OPEN, PICKED, WATCHING, LARGE }

/** One note at most, the one the viewer needs first. */
internal fun watchElsewhereNote(use: ShareUse, insideBox: Boolean, large: Boolean, picked: Boolean = false): WatchElsewhereNote? = when {
    use.refused -> WatchElsewhereNote.REFUSED
    insideBox -> WatchElsewhereNote.STAY_OPEN
    picked -> WatchElsewhereNote.PICKED
    use.watching > 0 -> WatchElsewhereNote.WATCHING
    large -> WatchElsewhereNote.LARGE
    else -> null
}

/** "Watch on another device" over the player: the code and the address, or why there is none. */
@Composable
internal fun WatchElsewhereHost(controller: PlayerRuntimeController) {
    val panel by controller.watchElsewhere.panel.collectAsState()
    when (val shown = panel) {
        null -> Unit
        is WatchElsewherePanel.Starting -> {
            val film = shown.film.copy(details = filmDetails(shown, shown.film.sizeBytes))
            val look = filmShareLook(film, controller.shownSubtitleLanguage())
            LaunchedEffect(shown) { controller.startWatchElsewhere(shown, film, look) }
        }
        is WatchElsewherePanel.Open -> WatchElsewhereDialog(
            link = shown.link,
            large = shown.large,
            hasSmaller = shown.copies.isNotEmpty(),
            onKeep = { controller.closeWatchElsewhere() },
            onSmaller = { controller.showSmallerCopies() },
            onStop = { controller.closeWatchElsewhere(stopSharing = true) }
        )
        is WatchElsewherePanel.Copies -> SmallerCopiesDialog(shown, onPick = controller::pickCopy, onBack = { controller.leaveSmallerCopies() })
        WatchElsewherePanel.Unavailable -> WatchElsewhereMessage(
            stringResource(R.string.film_share_unavailable_title), stringResource(R.string.film_share_unavailable)
        ) { controller.closeWatchElsewhere() }
        WatchElsewherePanel.Over -> WatchElsewhereMessage(
            stringResource(R.string.film_share_over), stringResource(R.string.film_share_over_text)
        ) { controller.closeWatchElsewhere() }
    }
}

@Composable
private fun WatchElsewhereDialog(
    link: FilmShareLink, large: Boolean, hasSmaller: Boolean, onKeep: () -> Unit, onSmaller: () -> Unit, onStop: () -> Unit
) {
    val keep = remember { FocusRequester() }
    val smaller = remember { FocusRequester() }
    val film = link.film
    NuvioDialog(
        onDismiss = onKeep,
        title = stringResource(R.string.film_share_title),
        subtitle = placeOf(film)?.let { stringResource(R.string.film_share_from, film.title, it) } ?: film.title,
        width = 740.dp,
        usePlatformDefaultWidth = false
    ) {
        // In the pop-up's own window: from outside, the request comes before there is a button to take it.
        LaunchedEffect(Unit) { (if (large && hasSmaller && link.pick == null) smaller else keep).requestFocusAfterFrames() }
        Row(
            modifier = Modifier.weight(1f, fill = false),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xl),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ShareCode(link.pageUrl)
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
            ) {
                Text(stringResource(R.string.film_share_scan), style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextPrimary)
                Text(link.shortAddress.keepLtr(), style = MaterialTheme.typography.titleLarge, color = NuvioTheme.colors.TextPrimary)
                Text(stringResource(R.string.film_share_apps), style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
                Text(stringResource(R.string.film_share_limits), style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
                ShareNote(link, large)
            }
        }
        SettingsDialogActionRow(horizontalAlignment = Alignment.Start) {
            SettingsDialogActionButton(
                text = stringResource(R.string.film_share_keep),
                onClick = onKeep,
                primary = true,
                modifier = Modifier.focusRequester(keep)
            )
            if (hasSmaller) SettingsDialogActionButton(
                text = stringResource(if (link.pick == null) R.string.film_share_smaller else R.string.film_share_other_file),
                onClick = onSmaller,
                modifier = Modifier.focusRequester(smaller)
            )
            SettingsDialogActionButton(text = stringResource(R.string.film_share_stop), onClick = onStop)
        }
    }
}

@Composable
private fun ShareCode(link: String) {
    val code by produceState<ImageBitmap?>(null, link) {
        value = withContext(Dispatchers.Default) { runCatching { QrCodeGenerator.generate(link, QR_PIXELS, margin = 1).asImageBitmap() }.getOrNull() }
    }
    Box(Modifier.size(176.dp).clip(RoundedCornerShape(NuvioTheme.radii.sm)).background(Color.White)) {
        code?.let { Image(bitmap = it, contentDescription = stringResource(R.string.film_share_code), modifier = Modifier.matchParentSize()) }
    }
}

@Composable
private fun ColumnScope.ShareNote(link: FilmShareLink, large: Boolean) {
    val use by link.use.collectAsState()
    when (watchElsewhereNote(use, link.film.insideBox, large, link.pick != null)) {
        null -> Unit
        WatchElsewhereNote.REFUSED -> NoteLine(Icons.Default.Warning, NuvioTheme.colors.Warning, stringResource(R.string.film_share_refused), NuvioTheme.colors.Warning)
        WatchElsewhereNote.STAY_OPEN -> NoteLine(null, Color.Unspecified, stringResource(R.string.film_share_stay_open), NuvioTheme.colors.TextPrimary)
        WatchElsewhereNote.PICKED -> NoteLine(
            Icons.Default.Devices, NuvioTheme.colors.FocusRing, stringResource(R.string.film_share_gets, link.pick?.name.orEmpty().keepLtr()), NuvioTheme.colors.TextPrimary
        )
        WatchElsewhereNote.WATCHING -> NoteLine(
            Icons.Default.Devices, NuvioTheme.colors.FocusRing,
            pluralStringResource(R.plurals.film_share_watching, use.watching, use.watching), NuvioTheme.colors.TextPrimary
        )
        WatchElsewhereNote.LARGE -> NoteLine(
            Icons.Default.Warning, NuvioTheme.colors.Warning,
            stringResource(R.string.film_share_large, fileSize(link.film.sizeBytes ?: 0).keepLtr()), NuvioTheme.colors.Warning
        )
    }
}

@Composable
private fun NoteLine(icon: ImageVector?, tint: Color, text: String, color: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
        if (icon != null) Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
    }
}

@Composable
private fun WatchElsewhereMessage(title: String, text: String, onClose: () -> Unit) {
    val ok = remember { FocusRequester() }
    LaunchedEffect(Unit) { ok.requestFocusAfterFrames() }
    NuvioDialog(onDismiss = onClose, title = title, subtitle = text, suppressFirstKeyUp = false) {
        SettingsDialogActionRow {
            SettingsDialogActionButton(text = stringResource(R.string.formats_ok), onClick = onClose, primary = true, modifier = Modifier.focusRequester(ok))
        }
    }
}

private fun placeOf(film: SharedFilm): String? = film.startSeconds?.let(::placeAt)

private fun placeAt(seconds: Long): String? = formatRuntimeMinutes((seconds / 60).toInt())

@Composable
internal fun fileSize(bytes: Long): String =
    if (bytes >= 1_073_741_824L) stringResource(R.string.unit_size_gb, "%.1f".format(bytes / 1_073_741_824.0))
    else stringResource(R.string.unit_size_mb, "%.1f".format(bytes / 1_048_576.0))

@Composable
internal fun filmDetails(shown: WatchElsewherePanel.Starting, sizeBytes: Long?): String = listOfNotNull(
    shown.year?.takeIf { it.isNotBlank() },
    shown.episodeTitle?.takeIf { it.isNotBlank() }?.localizeEpisodeTitle(LocalContext.current),
    formatRuntimeMinutes((shown.film.durationMillis / 60_000).toInt()),
    sizeBytes?.let { fileSize(it) }
).joinToString(" · ")

private fun Color.hex(): String = "#%06X".format(java.util.Locale.ROOT, toArgb() and 0xFFFFFF)

/** The phone page takes the viewer's colours and language from the TV. */
@Composable
private fun filmShareLook(film: SharedFilm, subtitleLanguage: String?): FilmShareLook {
    val context = LocalContext.current
    val colors = NuvioTheme.colors
    return FilmShareLook(
        FilmShareColors(colors.Background.hex(), colors.Secondary.hex(), colors.OnSecondary.hex(), colors.FocusRing.hex()),
        FilmShareWords(
            htmlAttributes = remember(context) { WebPageDirection.htmlAttributes(context) },
            at = placeOf(film)?.let { stringResource(R.string.film_share_page_at, it) } ?: stringResource(R.string.film_share_page_at_start),
            continueVlc = stringResource(R.string.film_share_page_continue_vlc),
            continueInfuse = stringResource(R.string.film_share_page_continue_infuse),
            openVlc = stringResource(R.string.film_share_page_open_vlc),
            openInfuse = stringResource(R.string.film_share_page_open_infuse),
            fromBeginning = stringResource(R.string.film_share_page_beginning),
            otherPlayer = stringResource(R.string.film_share_page_other),
            copyLink = stringResource(R.string.film_share_page_copy),
            copied = stringResource(R.string.film_share_page_copied),
            vlcAppStore = stringResource(R.string.film_share_page_app_store),
            vlcPlayStore = stringResource(R.string.film_share_page_play_store),
            sameWifi = stringResource(R.string.film_share_page_wifi),
            apple = stringResource(R.string.film_share_page_apple),
            android = stringResource(R.string.film_share_page_android),
            computer = stringResource(R.string.film_share_page_computer),
            endedTitle = stringResource(R.string.film_share_page_ended),
            endedText = stringResource(R.string.film_share_page_ended_text),
            wrongTitle = stringResource(R.string.film_share_page_wrong),
            wrongText = stringResource(R.string.film_share_page_wrong_text),
            blockedText = stringResource(R.string.film_share_page_blocked),
            subtitles = subtitleLanguage?.let { stringResource(R.string.film_share_page_subtitles, languageCodeToName(it)) },
            subtitlesFromChapter = stringResource(R.string.film_share_page_subtitles_chapter, film.chapter?.let { placeAt(it.startMillis / 1000) }.orEmpty()),
            subtitlesFromStart = stringResource(R.string.film_share_page_subtitles_start),
            subtitlesNotHere = stringResource(R.string.film_share_page_subtitles_not_here)
        )
    )
}

package com.nuvio.tv.ui.screens.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.ui.components.PlayerPanelRow
import com.nuvio.tv.ui.util.languageCodeToName

/** What the viewer picked in "Translate from". It holds for this title, its next episodes included. */
sealed interface TranslateSourceChoice {
    data object Automatic : TranslateSourceChoice
    data class FromFile(val trackIndex: Int, val name: String) : TranslateSourceChoice
    data class FromAddon(val url: String, val addonName: String) : TranslateSourceChoice
}

/** One English subtitle a translation can be made from. */
internal sealed interface TranslateSource {
    data class InFile(val track: TrackInfo) : TranslateSource
    data class AddOn(val subtitle: Subtitle) : TranslateSource

    fun toChoice(): TranslateSourceChoice = when (this) {
        is InFile -> TranslateSourceChoice.FromFile(track.index, track.name)
        is AddOn -> TranslateSourceChoice.FromAddon(subtitle.url, subtitle.addonName)
    }
}

/**
 * The English subtitles a translation can use, the one to try first at the front.
 *
 * Automatic starts with the track inside the file, because it always matches the release, then add-on files. A track
 * that is only partly a subtitle (forced lines, commentary) or may be empty (closed captions) waits behind the add-ons,
 * unless it is the one on screen. An add-on file the viewer picked in the panel ([pickedUrl]) goes before all.
 */
internal fun translateSources(
    addonSubtitles: List<Subtitle>,
    internalTracks: List<TrackInfo>,
    selected: Subtitle?,
    selectedTrackIndex: Int,
    installedAddonOrder: List<String>,
    releaseName: String?,
    choice: TranslateSourceChoice = TranslateSourceChoice.Automatic,
    pickedUrl: String? = null
): List<TranslateSource> {
    val shownTrack = if (selected == null) selectedTrackIndex else -1
    val track = embeddedEnglishSource(internalTracks, shownTrack)
    val addons = englishSourcesInOrder(addonSubtitles, selected, installedAddonOrder, releaseName)
    val picked = pickedUrl != null && selected?.url == pickedUrl && addons.firstOrNull()?.url == pickedUrl
    val trackFirst = track != null && (track.index == shownTrack || (!picked && track.isFullSubtitle()))
    val inFile = listOfNotNull(track).map { TranslateSource.InFile(it) }
    val addonFiles = addons.map { TranslateSource.AddOn(it) }
    val automatic = if (trackFirst) inFile + addonFiles else addonFiles + inFile
    val chosen = when (choice) {
        TranslateSourceChoice.Automatic -> null
        is TranslateSourceChoice.FromFile ->
            internalTracks.firstOrNull { it.index == choice.trackIndex && it.name == choice.name && isTranslatableEmbeddedTrack(it) }
                ?.let { TranslateSource.InFile(it) } ?: inFile.firstOrNull()
        is TranslateSourceChoice.FromAddon ->
            addonFiles.firstOrNull { it.subtitle.url == choice.url } ?: addonFiles.firstOrNull { it.subtitle.addonName == choice.addonName }
    } ?: return automatic
    return listOf(chosen) + automatic.filterNot { it == chosen }
}

private fun TrackInfo.isFullSubtitle(): Boolean =
    !isForced && role != TrackRole.COMMENTARY && !isClosedCaptionTrack(this)

/** The rows of the "Translate from" list under Automatic: tracks inside the file, then add-on files in add-on order. */
internal fun translateSourceRows(
    addonSubtitles: List<Subtitle>,
    internalTracks: List<TrackInfo>,
    installedAddonOrder: List<String>
): List<TranslateSource> =
    internalTracks.filter(::isTranslatableEmbeddedTrack).map { TranslateSource.InFile(it) } +
        englishSourcesInOrder(addonSubtitles, null, installedAddonOrder).map { TranslateSource.AddOn(it) }

/** The first of [sources] that can be used; a track inside the file needs no check, add-on files are loaded, a few at most. */
internal suspend fun firstUsableSource(sources: List<TranslateSource>, loads: suspend (Subtitle) -> Boolean): TranslateSource? {
    var tries = 0
    for (source in sources) {
        when (source) {
            is TranslateSource.InFile -> return source
            is TranslateSource.AddOn -> if (tries++ < MAX_SOURCE_TRIES && loads(source.subtitle)) return source
        }
    }
    return null
}

@Composable
private fun sourceTitle(source: TranslateSource): String {
    val english = languageCodeToName("en")
    return when (source) {
        is TranslateSource.InFile -> {
            val name = if (source.track.isSdh) "$english SDH" else english
            translateCodecLabel(source.track.codec)?.let { "$name ($it)" } ?: name
        }
        is TranslateSource.AddOn -> source.subtitle.addonName.trim().takeIf { it.isNotEmpty() }?.let { "$english \u00b7 $it" } ?: english
    }
}

@Composable
private fun sourceDetail(source: TranslateSource): String? = when (source) {
    is TranslateSource.InFile -> listOfNotNull(
        stringResource(R.string.ai_subs_from_file), source.track.title?.trim()?.takeIf { it.isNotEmpty() }
    ).joinToString(" \u00b7 ")
    is TranslateSource.AddOn -> translateReleaseLabel(source.subtitle)
}

internal fun translateCodecLabel(codec: String?): String? = when (codec) {
    "SRT" -> "SubRip"
    "VTT" -> "WebVTT"
    else -> codec?.takeIf { it.isNotBlank() }
}

/** The release a subtitle was made for; a link that ends in an id says nothing to a viewer. */
internal fun translateReleaseLabel(subtitle: Subtitle): String? =
    SubtitleReleaseMatch.nameOf(subtitle)?.trim()?.takeIf { name ->
        val base = name.substringBeforeLast('.')
        base.any { it == '.' || it == ' ' || it == '-' || it == '_' } && base.count { it.isLetter() } >= 4
    }

/** "Translate from: English (SubRip)", under the translate row while that one shows. */
@Composable
internal fun TranslateFromRow(source: TranslateSource, choice: TranslateSourceChoice, onClick: () -> Unit, focusRequester: FocusRequester?) {
    val detail = sourceDetail(source)
    PlayerPanelRow(
        title = stringResource(R.string.ai_subs_from_title, sourceTitle(source)),
        titleMaxLines = 2,
        subtitle = if (choice == TranslateSourceChoice.Automatic) {
            listOfNotNull(stringResource(R.string.ai_subs_from_auto_short), detail).joinToString(" \u00b7 ")
        } else detail,
        selected = false,
        onClick = onClick,
        focusRequester = focusRequester
    )
}

@Composable
internal fun TranslateSourceRow(source: TranslateSource, automatic: Boolean, selected: Boolean, onClick: () -> Unit, focusRequester: FocusRequester?) {
    val title = sourceTitle(source)
    PlayerPanelRow(
        title = if (automatic) stringResource(R.string.ai_subs_from_auto, title) else title,
        titleMaxLines = 2,
        subtitle = sourceDetail(source),
        selected = selected,
        onClick = onClick,
        focusRequester = focusRequester
    )
}

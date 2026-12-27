package com.nuvio.tv.ui.screens.settings

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.core.build.AppFeaturePolicy
import com.nuvio.tv.data.local.AutoSkipSegmentType
import com.nuvio.tv.data.local.NextEpisodeThresholdMode
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.ui.screens.player.nightModeLabelRes
import com.nuvio.tv.domain.model.DetailImdbRatingsVisibility
import com.nuvio.tv.domain.model.WatchedTitlesMode

/** Settings as Arc comes; what differs from it is called changed. */
private val asItComes = PlayerSettings()
private val pagesAsTheyCome = LayoutSettingsUiState()

private fun <T> differs(from: T, now: T, vararg parts: (T) -> Any?): Boolean = parts.any { it(from) != it(now) }

@Composable
internal fun skippedByItself(settings: PlayerSettings): String {
    val names = listOf(
        AutoSkipSegmentType.INTRO to R.string.auto_skip_intro,
        AutoSkipSegmentType.RECAP to R.string.auto_skip_recap,
        AutoSkipSegmentType.OUTRO to R.string.auto_skip_outro,
        AutoSkipSegmentType.MOVIE_CREDITS to R.string.auto_skip_movie_credits
    ).filter { settings.skipIntroEnabled && it.first in settings.autoSkipSegmentTypes }.map { stringResource(it.second) }
    return if (names.isEmpty()) stringResource(R.string.settings_fold_nothing) else names.joinToString()
}

internal fun interfaceExtrasChanged(now: PlayerSettings) =
    differs(asItComes, now, { it.chaptersEnabled }, { it.pauseOverlayEnabled }, { it.statsPanelCorner }, { it.skipBarEnabled })

internal fun nextOfferedLabel(settings: PlayerSettings): String = when (settings.nextEpisodeThresholdMode) {
    NextEpisodeThresholdMode.PERCENTAGE -> "${formatHalfStepValue(settings.nextEpisodeThresholdPercent)}%"
    NextEpisodeThresholdMode.MINUTES_BEFORE_END -> "${formatHalfStepValue(settings.nextEpisodeThresholdMinutesBeforeEnd)} min"
}

internal fun nextExtrasChanged(now: PlayerSettings) = differs(
    asItComes, now, { it.streamAutoPlayPreferBingeGroupForNextEpisode }, { it.streamAutoPlayReuseBingeGroup }
) || now.postPlayRecommendationsEnabled && differs(asItComes, now, { it.postPlayMovieThresholdPercent }) ||
    now.streamAutoPlayNextEpisodeEnabled && now.streamAutoPlayMode == StreamAutoPlayMode.MANUAL &&
    differs(asItComes, now, { it.streamAutoPlayNextEpisodeFallbackEnabled })

/** Which add-ons and plugins the chosen scope looks at; a list picked for another scope doesn't count. */
@StringRes
internal fun mayStartLabelRes(settings: PlayerSettings, pluginsEnabled: Boolean): Int {
    val scope = settings.streamAutoPlaySource.takeIf { pluginsEnabled || it != StreamAutoPlaySource.ENABLED_PLUGINS_ONLY }
        ?: StreamAutoPlaySource.INSTALLED_ADDONS_ONLY
    val addons = scope != StreamAutoPlaySource.ENABLED_PLUGINS_ONLY && settings.streamAutoPlaySelectedAddons.isNotEmpty()
    val plugins = pluginsEnabled && scope != StreamAutoPlaySource.INSTALLED_ADDONS_ONLY && settings.streamAutoPlaySelectedPlugins.isNotEmpty()
    return when {
        addons || plugins -> R.string.layout_custom
        scope == StreamAutoPlaySource.ALL_SOURCES -> R.string.autoplay_scope_all
        scope == StreamAutoPlaySource.ENABLED_PLUGINS_ONLY -> R.string.autoplay_scope_plugins
        else -> R.string.autoplay_scope_addons
    }
}

@Composable
internal fun mayStartLabel(settings: PlayerSettings): String = stringResource(mayStartLabelRes(settings, AppFeaturePolicy.pluginsEnabled))

/** The badges and the release group only count while their rows are there. */
internal fun sourceExtrasChanged(now: PlayerSettings, listExtrasOff: Boolean) = listExtrasOff ||
    now.speculativeStreamSearchEnabled && differs(asItComes, now, { it.showSourceLineBadges }, { it.showSourceLineReleaseGroup })

@Composable
internal fun nightModeSummary(settings: PlayerSettings, formatTime: (Int) -> String): String {
    val times = settings.nightSchedule.takeIf { it.enabled }?.let { "${formatTime(it.fromMinute)} – ${formatTime(it.untilMinute)}" }
    val level = stringResource(nightModeLabelRes(settings.nightMode))
    return when {
        times == null -> level
        settings.nightMode == com.nuvio.tv.data.local.NightModeLevel.OFF -> times
        else -> "$level · $times"
    }
}

@Composable
internal fun fewerSpeakersLabel(settings: PlayerSettings): String =
    if (settings.effectiveDownmixEnabled) settings.audioOutputChannels.displayLabel else onOffLabel(false)

internal fun audioExtrasChanged(now: PlayerSettings) = differs(
    asItComes, now, { it.skipSilence }, { it.decoderPriority }, { it.effectiveDownmixEnabled }, { it.surroundFormatMode },
    { it.surroundChannelTarget }, { it.forceOpticalPassthrough }
)

/** Lines such as [door creaks]: two switches of old, one of which always gave way to the other. */
internal enum class SoundWords { LEAVE, PREFER, REMOVE }

internal fun soundWords(style: SubtitleStyleSettings): SoundWords = when {
    style.preferSdhSubtitles -> SoundWords.PREFER
    style.stripSdh -> SoundWords.REMOVE
    else -> SoundWords.LEAVE
}

@StringRes
internal fun soundWordsLabel(choice: SoundWords): Int = when (choice) {
    SoundWords.LEAVE -> R.string.settings_sound_words_leave
    SoundWords.PREFER -> R.string.settings_sound_words_prefer
    SoundWords.REMOVE -> R.string.settings_sound_words_remove
}

internal enum class AddonSubtitles { OFF, AFTER, FIRST }

internal fun addonSubtitles(settings: PlayerSettings): AddonSubtitles = when {
    !settings.addonSubtitlesEnabled -> AddonSubtitles.OFF
    settings.subtitleStyle.preferAddonSubtitles -> AddonSubtitles.FIRST
    else -> AddonSubtitles.AFTER
}

@StringRes
internal fun addonSubtitlesLabel(choice: AddonSubtitles): Int = when (choice) {
    AddonSubtitles.OFF -> R.string.scout_picks_off
    AddonSubtitles.AFTER -> R.string.settings_addon_subs_after
    AddonSubtitles.FIRST -> R.string.settings_addon_subs_first
}

internal fun videoExtrasChanged(now: PlayerSettings, trueBlackBars: Boolean) = trueBlackBars || differs(
    asItComes, now, { it.resolutionMatchingEnabled }, { it.afrAllowOtherSizes }, { it.afrAllowSeamlessSwitch }, { it.afrAllowLowRates },
    { it.dimHdrOverlays }, { it.stripHdr10PlusSei }
)

/** Anything here that is not as Arc comes counts as set by hand, so nothing a viewer changed is ever hidden. */
internal fun bufferingByHand(now: PlayerSettings) = differs(
    asItComes, now, { it.bufferEngineEnabled }, { it.parallelNetworkEnabled }, { it.autoSpeedupEnabled }, { it.vodCacheEnabled },
    { it.vodCacheSizeMode }, { it.nuvioPerformanceModeEnabled }
)

/** A row that is only there while buffering is set by hand. */
internal fun isBufferingRow(entry: SettingsSearchEntry): Boolean =
    entry.playback == PlaybackSection.BUFFER_NETWORK && entry.title != R.string.settings_buffering

@Composable
internal fun BufferingDialog(byHand: Boolean, onChosen: (Boolean) -> Unit, onDismiss: () -> Unit) = SettingsSingleChoiceDialog(
    title = stringResource(R.string.settings_buffering),
    options = listOf(
        SettingsPickerOption(false, stringResource(R.string.playback_net_connections_auto), stringResource(R.string.settings_buffering_auto_sub)),
        SettingsPickerOption(true, stringResource(R.string.settings_by_hand), stringResource(R.string.settings_buffering_hand_sub))
    ),
    selectedValue = byHand,
    onOptionSelected = onChosen,
    onDismiss = onDismiss
)

@Composable
internal fun leftOffHomeLabel(now: LayoutSettingsUiState): String = when {
    listOf(now.hideUnreleasedContent, now.watchedTitlesMode != WatchedTitlesMode.SHOW, now.hidePlanToWatch, now.hideWatching).none { it } ->
        stringResource(R.string.settings_fold_nothing)
    else -> stringResource(R.string.settings_fold_changed)
}

internal fun homeExtrasChanged(now: LayoutSettingsUiState) = differs(
    pagesAsTheyCome, now, { it.catalogTypeSuffixEnabled }, { it.homeImdbRatingsVisibility }, { it.heroDescriptionAutoScrollEnabled }
)

internal fun continueExtrasChanged(now: LayoutSettingsUiState) = differs(
    pagesAsTheyCome, now, { it.useEpisodeThumbnailsInCw }, { it.cwEpisodesLeftEnabled }, { it.nextUpFromFurthestEpisode },
    { it.showUnairedNextUp }, { it.continueWatchingSortMode }
)

internal fun posterExtrasChanged(now: LayoutSettingsUiState) =
    differs(pagesAsTheyCome, now, { it.alwaysShowLandscapeClearlogo }, { it.addonLandscapeBackdropLogo }, { it.showLibraryBadge })

@Composable
internal fun spoilersLabel(now: LayoutSettingsUiState): String {
    val ratings = now.detailImdbRatingsVisibility != DetailImdbRatingsVisibility.SHOW_ALL
    return stringResource(
        when {
            now.blurUnwatchedEpisodes && ratings -> R.string.settings_spoilers_both
            now.blurUnwatchedEpisodes -> R.string.settings_spoilers_pictures
            ratings -> R.string.settings_spoilers_ratings
            else -> R.string.scout_picks_off
        }
    )
}

@Composable
internal fun detailTrailersLabel(now: LayoutSettingsUiState): String = when {
    !AppFeaturePolicy.inAppTrailerPlaybackEnabled || !(now.detailPageTrailerAutoplayEnabled || now.trailerContinueFromHome) ->
        stringResource(R.string.settings_trailers_on_request)
    now.trailerContinueFromHome -> stringResource(R.string.settings_trailers_from_home)
    else -> stringResource(R.string.settings_trailers_by_itself)
}

internal fun detailExtrasChanged(now: LayoutSettingsUiState) = differs(
    pagesAsTheyCome, now, { it.detailButtonLabels }, { it.episodeOptionsOverlayStyle }, { it.episodeSynopsisUnderRow },
    { it.randomEpisodeEnabled }, { it.preferExternalMetaAddonDetail }, { it.showFullReleaseDate }
)

/** How many of the fixes are not as Arc comes. */
internal fun playbackFixesChanged(now: PlayerSettings, releaseDecoder: Boolean, zeroDoviLevel5: Boolean): Int =
    listOf<(PlayerSettings) -> Any?>(
        { it.streamAutoPlayEagerReadyEnabled }, { it.rememberAudioDelayPerDevice },
        { it.effectiveTunnelingEnabled }, { it.useSystemPassthrough }, { it.dtsHdTvPassthrough }, { it.libassRenderMode },
        { it.libassRenderScale }, { it.afrSettleDelaySeconds }, { it.dv5ToDv81Enabled }, { it.injectHdr10MetadataOnStrip },
        { it.mpvHardwareDecodeMode }, { it.mpvDirectDecodeMode }, { it.mpvHi10pGnextSoftwareFallbackEnabled }
    ).count { it(asItComes) != it(now) } + (if (releaseDecoder) 1 else 0) + (if (zeroDoviLevel5) 1 else 0)

@Composable
internal fun PlaybackFixesDialogs(dialog: PlaybackDialog?, settings: PlayerSettings, onUpdate: PlaybackSettingsUpdate, onDismiss: () -> Unit) {
    if (dialog == null) return
    AudioSettingsDialogs(dialog, settings, onUpdate, onDismiss)
    SubtitleSettingsDialogs(dialog, settings, onUpdate, onDismiss)
    VideoSettingsDialogs(dialog, settings, onUpdate, onDismiss)
}

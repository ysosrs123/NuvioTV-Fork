package com.nuvio.tv.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.data.local.MenuButton
import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.RemoteButtonMap
import com.nuvio.tv.ui.streamchoice.ReasonText

/** What a shut section is set to, in a word or two. Null where no single setting speaks for the whole section. */
@Composable
internal fun playbackSectionState(
    section: PlaybackSection,
    settings: PlayerSettings,
    p2pEnabled: Boolean,
    remoteButtons: RemoteButtonMap,
    menuButton: MenuButton?,
    viewingStyle: ViewingStyle?
): String? {
    val external = settings.playerPreference == PlayerPreference.EXTERNAL
    return when (section) {
        PlaybackSection.PLAYER -> playerPreferenceLabel(settings.playerPreference)
        PlaybackSection.STREAM_SELECTION -> viewingStyle?.let { ReasonText.styleName(LocalContext.current.resources, it) }
        PlaybackSection.UP_NEXT -> onOffLabel(settings.streamAutoPlayNextEpisodeEnabled)
        PlaybackSection.SKIP_SEGMENTS -> if (external) null else onOffLabel(settings.skipIntroEnabled)
        PlaybackSection.REMOTE_BUTTONS -> stringResource(
            if (remoteButtons == RemoteButtonMap.DEFAULT && menuButton == null) R.string.layout_preset_standard else R.string.layout_custom
        )
        PlaybackSection.AUDIO -> if (external) null else audioLanguageLabel(settings.preferredAudioLanguage)
        PlaybackSection.SUBTITLES ->
            if (external && !settings.externalPlayerForwardSubtitles) null else subtitleLanguageLabel(settings.subtitleStyle)
        PlaybackSection.BUFFER_NETWORK -> stringResource(
            if (bufferingByHand(settings)) R.string.settings_by_hand else R.string.playback_net_connections_auto
        )
        PlaybackSection.P2P -> onOffLabel(p2pEnabled)
        PlaybackSection.PLAYER_INTERFACE, PlaybackSection.VIDEO -> null
    }
}

@Composable
internal fun layoutSectionState(
    section: LayoutSection,
    uiState: LayoutSettingsUiState,
    calendarInMenu: Boolean?
): String? = when (section) {
    LayoutSection.CALENDAR -> calendarInMenu?.let { onOffLabel(it) }
    LayoutSection.CONTINUE_WATCHING ->
        if (uiState.continueWatchingEnabled) {
            cwCardStyleLabel(uiState.continueWatchingCardStyle) + " · " + cwClickActionLabel(uiState.continueWatchingClickAction)
        } else {
            onOffLabel(false)
        }
    LayoutSection.FOCUSED_POSTER -> onOffLabel(uiState.focusedPosterBackdropExpandEnabled)
    LayoutSection.POSTER_CARD -> posterWidthOptions().firstOrNull { it.value == uiState.posterCardWidthDp }?.label
        ?: stringResource(R.string.layout_custom)
    LayoutSection.CARD_DEPTH -> onOffLabel(uiState.cardDepthStyle.enabled)
    LayoutSection.CUSTOM_POSTERS -> onOffLabel(uiState.customPosterUrlPattern.isNotBlank())
    LayoutSection.HOME_LAYOUT, LayoutSection.HOME_CONTENT, LayoutSection.SIDEBAR,
    LayoutSection.DETAIL_PAGE, LayoutSection.STREAMS -> null
}

@Composable
internal fun onOffLabel(on: Boolean): String = stringResource(if (on) R.string.scout_picks_on else R.string.scout_picks_off)

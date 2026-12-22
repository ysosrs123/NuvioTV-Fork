package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.PlayerControlAction
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.ui.v2.player.V2PlayerActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SubtitlesToggleTest {
    private val english = TrackInfo(0, "English", "en")
    private val french = TrackInfo(1, "French", "fr")
    private val forcedEnglish = TrackInfo(2, "English forced", "en", isForced = true)
    private val addonGerman = Subtitle("de1", "https://example.com/de.srt", "de", "Subs", null)

    private fun state(
        tracks: List<TrackInfo> = listOf(english, french),
        selected: Int = -1,
        addons: List<Subtitle> = emptyList(),
        selectedAddon: Subtitle? = null,
        server: List<TrackInfo> = emptyList(),
        style: SubtitleStyleSettings = SubtitleStyleSettings(preferredLanguage = "en")
    ) = PlayerUiState(
        subtitleTracks = tracks,
        selectedSubtitleTrackIndex = selected,
        addonSubtitles = addons,
        selectedAddonSubtitle = selectedAddon,
        serverSubtitleTracks = server,
        subtitleStyle = style
    )

    @Test fun `a showing track turns off and is kept to restore`() {
        val toggle = subtitlesToggle(state(selected = 1), restore = null)
        assertEquals(SubtitlesToggle.Off(french), toggle)
    }

    @Test fun `a showing add-on subtitle turns off and is kept to restore`() {
        val toggle = subtitlesToggle(state(addons = listOf(addonGerman), selectedAddon = addonGerman), restore = null)
        assertEquals(SubtitlesToggle.Off(addonGerman), toggle)
    }

    @Test fun `the last choice comes back before the preferred language`() {
        assertEquals(SubtitlesToggle.OnTrack(french), subtitlesToggle(state(), restore = french))
        val addon = subtitlesToggle(state(addons = listOf(addonGerman)), restore = addonGerman)
        assertEquals(SubtitlesToggle.OnAddon(addonGerman), addon)
    }

    @Test fun `a last choice that is gone falls back to the preferred language`() {
        val gone = TrackInfo(7, "Gone", "it")
        assertEquals(SubtitlesToggle.OnTrack(english), subtitlesToggle(state(), restore = gone))
        assertEquals(SubtitlesToggle.OnTrack(english), subtitlesToggle(state(), restore = addonGerman))
    }

    @Test fun `the language chosen before turning off wins over the main preference`() {
        val style = SubtitleStyleSettings(preferredLanguage = "en", preferredLanguageBeforeOff = "fr")
        assertEquals(SubtitlesToggle.OnTrack(french), subtitlesToggle(state(style = style), restore = null))
    }

    @Test fun `forced tracks are skipped and add-ons fill a missing language`() {
        val tracks = listOf(forcedEnglish, french)
        val style = SubtitleStyleSettings(preferredLanguage = "de")
        val toggle = subtitlesToggle(state(tracks = tracks, addons = listOf(addonGerman), style = style), restore = null)
        assertEquals(SubtitlesToggle.OnAddon(addonGerman), toggle)
        val noMatch = subtitlesToggle(state(tracks = tracks, style = style), restore = null)
        assertEquals(SubtitlesToggle.OnTrack(french), noMatch)
    }

    @Test fun `server tracks are read by their selected flag`() {
        val serverTracks = listOf(english.copy(isSelected = true), french)
        assertEquals(SubtitlesToggle.Off(serverTracks[0]), subtitlesToggle(state(server = serverTracks), restore = null))
        val off = listOf(english, french)
        assertEquals(SubtitlesToggle.OnTrack(french), subtitlesToggle(state(server = off), restore = french))
    }

    @Test fun `nothing to turn on is unavailable`() {
        val toggle = subtitlesToggle(state(tracks = listOf(forcedEnglish)), restore = null)
        assertSame(SubtitlesToggle.Unavailable, toggle)
    }

    @Test fun `off then on returns the same track`() {
        var restore: Any? = null
        val off = subtitlesToggle(state(selected = 1), restore) as SubtitlesToggle.Off
        restore = off.restore
        assertEquals(SubtitlesToggle.OnTrack(french), subtitlesToggle(state(), restore))
    }

    @Test fun `only the subtitles control has a hold`() {
        var held = 0
        val actions = V2PlayerActions(
            playPause = {}, playNext = {}, seekToStart = {}, episodes = {}, sources = {}, audio = {},
            subtitles = {}, speed = {}, aspect = {}, engine = {}, report = {}, more = {}, external = {},
            info = {}, stats = {}, interaction = {}, hide = {}, subtitlesHold = { held++ }
        )
        playerControlHold(PlayerControlAction.SUBTITLES, actions)!!.invoke()
        assertEquals(1, held)
        for (action in PlayerControlAction.entries - PlayerControlAction.SUBTITLES) {
            assertNull(action.name, playerControlHold(action, actions))
        }
    }

    @Test fun `language matching uses the base language`() {
        assertEquals(true, remoteLanguageMatches("en-US", "en"))
        assertEquals(true, remoteLanguageMatches("eng", "en"))
        assertEquals(false, remoteLanguageMatches("fr", "en"))
        assertEquals(false, remoteLanguageMatches(null, "en"))
        assertEquals(false, remoteLanguageMatches("en", "e"))
    }
}

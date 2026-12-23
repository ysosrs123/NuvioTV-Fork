package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.SubtitleStyleSettings
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Test

/** A title's remembered subtitle pick, or Off, wins over Prefer SDH: auto select runs only when nothing is remembered. */
class RememberedSubtitleWinsTest {
    private val selectionFile = "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerTrackSelectionKt"

    private fun runtimeWith(tracks: List<TrackInfo>, selected: Int) = mockk<PlayerRuntimeController>(relaxed = true) {
        every { _uiState } returns MutableStateFlow(
            PlayerUiState(
                subtitleStyle = SubtitleStyleSettings(preferredLanguage = "en", preferSdhSubtitles = true),
                subtitleTracks = tracks,
                selectedSubtitleTrackIndex = selected
            )
        )
        every { hasScannedTextTracksOnce } returns true
        every { autoSubtitleSelected } returns false
    }

    private val standardSelected = listOf(
        TrackInfo(index = 0, name = "English", language = "en", isSelected = true),
        TrackInfo(index = 1, name = "English SDH", language = "en", isSdh = true)
    )

    @Before fun stub() = mockkStatic(selectionFile)

    @After fun clear() = unmockkStatic(selectionFile)

    private fun PlayerRuntimeController.stubSwitching() {
        every { selectSubtitleTrack(any()) } just Runs
        every { disableSubtitles() } just Runs
        every { keepSubtitlesOff() } just Runs
    }

    @Test fun `with nothing remembered Prefer SDH picks the SDH track`() {
        val runtime = runtimeWith(standardSelected, selected = 0).apply { stubSwitching() }
        every { runtime.isUserExplicitSubtitleSelection } returns false
        runtime.tryAutoSelectPreferredSubtitleFromAvailableTracks()
        verify { runtime.selectSubtitleTrack(1) }
    }

    @Test fun `a remembered pick is left alone`() {
        val runtime = runtimeWith(standardSelected, selected = 0).apply { stubSwitching() }
        every { runtime.isUserExplicitSubtitleSelection } returns true
        runtime.tryAutoSelectPreferredSubtitleFromAvailableTracks()
        verify(exactly = 0) { runtime.selectSubtitleTrack(any()) }
        verify(exactly = 0) { runtime.disableSubtitles() }
    }

    @Test fun `a remembered Off is restored as the user's choice and not replaced`() {
        val off = standardSelected.map { it.copy(isSelected = false) }
        val runtime = runtimeWith(off, selected = -1).apply { stubSwitching() }
        every { runtime.persistedTrackPreference } returns PlayerRuntimeController.TrackPreference(
            subtitle = PlayerRuntimeController.RememberedSubtitleSelection.Disabled
        )
        every { runtime.pendingEngineSwitchTrackPreference } returns null
        runtime.applyPersistedTrackPreference(emptyList(), off)
        verify { runtime.isUserExplicitSubtitleSelection = true }
        every { runtime.isUserExplicitSubtitleSelection } returns true
        runtime.tryAutoSelectPreferredSubtitleFromAvailableTracks()
        verify(exactly = 0) { runtime.selectSubtitleTrack(any()) }
    }

    private fun runtimeWithRememberedOff(tracks: List<TrackInfo>) = runtimeWith(tracks, selected = -1).apply {
        stubSwitching()
        every { persistedTrackPreference } returns PlayerRuntimeController.TrackPreference(
            subtitle = PlayerRuntimeController.RememberedSubtitleSelection.Disabled
        )
        every { pendingEngineSwitchTrackPreference } returns null
    }

    @Test fun `a remembered Off waits for the file's tracks when the add-on search finishes first`() {
        val runtime = runtimeWithRememberedOff(emptyList())
        runtime.applyPersistedTrackPreference(emptyList(), emptyList())
        verify { runtime.keepSubtitlesOff() }
        verify {
            runtime.persistedTrackPreference = match {
                it?.subtitle == PlayerRuntimeController.RememberedSubtitleSelection.Disabled
            }
        }
        runtime.applyPersistedTrackPreference(emptyList(), standardSelected)
        verify { runtime.disableSubtitles() }
    }

    @Test fun `a remembered Off is settled once the tracks are known and none shows`() {
        val runtime = runtimeWithRememberedOff(emptyList())
        runtime.applyPersistedTrackPreference(emptyList(), standardSelected.map { it.copy(isSelected = false) })
        verify { runtime.keepSubtitlesOff() }
        verify { runtime.persistedTrackPreference = null }
    }

    @Test fun `a remembered Off also takes away an add-on subtitle that was already showing`() {
        val runtime = runtimeWithRememberedOff(emptyList())
        runtime._uiState.value = runtime._uiState.value.copy(selectedAddonSubtitle = mockk(relaxed = true))
        runtime.applyPersistedTrackPreference(emptyList(), emptyList())
        verify { runtime.disableSubtitles() }
    }
}

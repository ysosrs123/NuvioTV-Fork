package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.domain.model.Subtitle
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.Runs
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** An add-on marked forced only in its label is a forced add-on, and Prefer SDH never ranks it first. */
class AddonForcedLabelTest {
    private val selectionFile = "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerTrackSelectionKt"
    private val mpvFile = "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerMpvKt"
    private val syncFile = "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerAutomaticSubtitleSyncKt"

    private fun addon(id: String, label: String?, lang: String = "en") =
        Subtitle(id = id, url = "https://subs.example/$id.srt", lang = lang, addonName = "Addon", addonLogo = null, label = label)

    @Before fun stub() = mockkStatic(selectionFile, mpvFile, syncFile)

    @After fun clear() = unmockkStatic(selectionFile, mpvFile, syncFile)

    /** Runs auto select with only [addons] and [internal] tracks, and returns the add-on it picked (null if none). */
    private fun pickedAddon(
        addons: List<Subtitle>,
        internal: List<TrackInfo> = emptyList(),
        languages: Pair<String, String?> = "en" to null,
        preferSdh: Boolean = true
    ): Subtitle? {
        val runtime = mockk<PlayerRuntimeController>(relaxed = true) {
            every { _uiState } returns MutableStateFlow(
                PlayerUiState(
                    subtitleStyle = SubtitleStyleSettings(
                        preferredLanguage = languages.first,
                        secondaryPreferredLanguage = languages.second,
                        preferSdhSubtitles = preferSdh
                    ),
                    subtitleTracks = internal,
                    addonSubtitles = addons,
                    isLoadingAddonSubtitles = false
                )
            )
            every { hasScannedTextTracksOnce } returns true
            every { autoSubtitleSelected } returns false
            every { isUserExplicitSubtitleSelection } returns false
            every { mpvView } returns mockk(relaxed = true)
        }
        every { runtime.isUsingMpvEngine() } returns true
        every { runtime.maybeRunAutomaticSubtitleSync(any()) } just Runs
        val picked = slot<Subtitle>()
        every { runtime.selectAddonSubtitle(capture(picked)) } just Runs
        every { runtime.selectSubtitleTrack(any()) } just Runs
        every { runtime.disableSubtitles() } just Runs
        runtime.tryAutoSelectPreferredSubtitleFromAvailableTracks()
        return if (picked.isCaptured) picked.captured else null
    }

    private val forcedSdh = addon("a", "English [CC] (Forced)")
    private val plainSdh = addon("b", "English SDH")
    private val plain = addon("c", "English")

    @Test fun `a label that says forced marks the add-on as forced`() {
        assertTrue(addonSubtitleIsForced(forcedSdh))
        assertTrue(addonSubtitleIsForced(addon("x", "English FORCED")))
        assertFalse(addonSubtitleIsForced(plainSdh))
        assertFalse(addonSubtitleIsForced(plain))
        assertFalse(addonSubtitleIsForced(addon("y", null)))
    }

    @Test fun `Prefer SDH picks the plain SDH add-on over a forced one`() {
        assertEquals(plainSdh, pickedAddon(listOf(forcedSdh, plain, plainSdh)))
    }

    @Test fun `Prefer SDH still picks a plain SDH add-on over a standard one`() {
        assertEquals(plainSdh, pickedAddon(listOf(plain, plainSdh)))
    }

    @Test fun `a forced SDH add-on is not moved ahead of the standard one`() {
        assertEquals(plain, pickedAddon(listOf(plain, forcedSdh)))
    }

    @Test fun `the same holds when an add-on in a higher ranked language beats the file's track`() {
        val french = TrackInfo(index = 0, name = "French", language = "fr")
        val picked = pickedAddon(
            addons = listOf(forcedSdh, plain, plainSdh),
            internal = listOf(french),
            languages = "en" to "fr"
        )
        assertEquals(plainSdh, picked)
    }

    @Test fun `forced counts only as a whole word`() {
        assertTrue(addonSubtitleIsForced(addon("a", "English (Forced)")))
        assertTrue(addonSubtitleIsForced(addon("eng.forced", null)))
        assertFalse(addonSubtitleIsForced(addon("b", "Enforced")))
        assertFalse(addonSubtitleIsForced(addon("c", "unforced edit")))
    }
}

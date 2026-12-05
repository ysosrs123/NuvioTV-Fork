package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.SubtitleStyleSettings
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test

/** With Prefer SDH: language first (1st, 2nd, 3rd), then SDH before standard inside that language. */
class SubtitleSdhSelectionTest {
    private val runtime = mockk<PlayerRuntimeController>(relaxed = true) {
        every { _uiState } returns MutableStateFlow(PlayerUiState(subtitleStyle = SubtitleStyleSettings()))
    }

    private fun track(index: Int, language: String, kind: String = "") = TrackInfo(
        index = index,
        name = listOf("Track ${index + 1}", kind).filter { it.isNotEmpty() }.joinToString(" "),
        language = language,
        isForced = kind == "forced",
        isSdh = kind == "sdh"
    )

    private fun pick(vararg spec: Pair<String, String>, preferSdh: Boolean = true, targets: List<String> = listOf("en", "fr", "de")) =
        runtime.findBestInternalSubtitleTrackIndex(
            subtitleTracks = spec.mapIndexed { index, (language, kind) -> track(index, language, kind) },
            targets = targets,
            normalOnly = true,
            preferSdh = preferSdh
        )

    @Test fun `SDH beats standard in the same language`() {
        assertEquals(1, pick("en" to "", "en" to "sdh"))
    }

    @Test fun `the language comes before SDH`() {
        assertEquals(1, pick("fr" to "sdh", "en" to ""))
        assertEquals(0, pick("en" to "", "fr" to "sdh"))
    }

    @Test fun `SDH beats standard in the second and third language`() {
        assertEquals(1, pick("fr" to "", "fr" to "sdh"))
        assertEquals(2, pick("it" to "", "de" to "", "de" to "sdh"))
    }

    @Test fun `a forced track is never the SDH choice`() {
        assertEquals(2, pick("en" to "forced", "de" to "", "en" to "sdh"))
        assertEquals(1, pick("en" to "forced", "fr" to ""))
    }

    @Test fun `with Prefer SDH off the first full track is picked as before`() {
        assertEquals(0, pick("en" to "sdh", "en" to "", preferSdh = false))
        assertEquals(0, pick("en" to "", "en" to "sdh", preferSdh = false))
    }

    @Test fun `SDH of the wrong regional variant does not beat the right variant`() {
        val tracks = listOf(
            TrackInfo(index = 0, name = "Portuguese (Portugal)", language = "pt"),
            TrackInfo(index = 1, name = "Portuguese (Brazil) SDH", language = "pt", isSdh = true)
        )
        assertEquals(0, runtime.findBestInternalSubtitleTrackIndex(tracks, listOf("pt"), normalOnly = true, preferSdh = true))
    }
}

package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Subtitle
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSubtitleEvalGateTest {

    private fun inputs(
        addonSubtitles: List<Subtitle> = emptyList(),
        isLoadingAddonSubtitles: Boolean = false,
        textTracksScanned: Boolean = true,
        playerReady: Boolean = true,
        autoSubtitleSelected: Boolean = false,
        targets: List<String> = listOf("en"),
        useForcedSubtitles: Boolean = false,
        preferredAudioLanguages: List<String> = listOf("en"),
        streamUrl: String = "https://example.test/a.mkv"
    ) = AutoSubtitleEvalInputs(
        streamUrl = streamUrl,
        targets = targets,
        useForcedSubtitles = useForcedSubtitles,
        preferSdh = false,
        preferAddonSubtitles = false,
        preferredAudioLanguages = preferredAudioLanguages,
        selectedAudioTrack = null,
        subtitleTracks = emptyList(),
        selectedSubtitleTrackIndex = -1,
        addonSubtitles = addonSubtitles,
        selectedAddonSubtitle = null,
        isLoadingAddonSubtitles = isLoadingAddonSubtitles,
        textTracksScanned = textTracksScanned,
        playerReady = playerReady,
        autoSubtitleSelected = autoSubtitleSelected,
        userSelectedSubtitle = false,
        serverBurnedInSubtitle = false
    )

    private fun subtitle(id: String, lang: String) =
        Subtitle(id = id, url = "https://example.test/$id.srt", lang = lang, addonName = "test", addonLogo = null)

    @Test
    fun `the first tick evaluates`() {
        assertTrue(AutoSubtitleEvalGate().shouldEvaluate(inputs()))
    }

    @Test
    fun `ticks with nothing changed do not evaluate again`() {
        val gate = AutoSubtitleEvalGate()
        assertTrue(gate.shouldEvaluate(inputs()))
        repeat(1000) { assertFalse(gate.shouldEvaluate(inputs())) }
    }

    @Test
    fun `waiting on the first frame evaluates when it arrives and then stops`() {
        val gate = AutoSubtitleEvalGate()
        assertTrue(gate.shouldEvaluate(inputs(textTracksScanned = false)))
        assertFalse(gate.shouldEvaluate(inputs(textTracksScanned = false)))
        assertTrue(gate.shouldEvaluate(inputs(textTracksScanned = true)))
        assertFalse(gate.shouldEvaluate(inputs(textTracksScanned = true)))
    }

    @Test
    fun `late add-on subtitles evaluate when they arrive`() {
        val gate = AutoSubtitleEvalGate()
        assertTrue(gate.shouldEvaluate(inputs(isLoadingAddonSubtitles = true)))
        assertFalse(gate.shouldEvaluate(inputs(isLoadingAddonSubtitles = true)))
        assertTrue(gate.shouldEvaluate(inputs(isLoadingAddonSubtitles = false)))
        assertFalse(gate.shouldEvaluate(inputs(isLoadingAddonSubtitles = false)))
        assertTrue(gate.shouldEvaluate(inputs(addonSubtitles = listOf(subtitle("1", "en")))))
        assertFalse(gate.shouldEvaluate(inputs(addonSubtitles = listOf(subtitle("1", "en")))))
    }

    @Test
    fun `add-ons arriving one at a time each evaluate`() {
        val gate = AutoSubtitleEvalGate()
        val first = listOf(subtitle("1", "fr"))
        val second = first + subtitle("2", "en")
        assertTrue(gate.shouldEvaluate(inputs(addonSubtitles = first)))
        assertFalse(gate.shouldEvaluate(inputs(addonSubtitles = first)))
        assertTrue(gate.shouldEvaluate(inputs(addonSubtitles = second)))
    }

    @Test
    fun `a changed language preference evaluates`() {
        val gate = AutoSubtitleEvalGate()
        assertTrue(gate.shouldEvaluate(inputs()))
        assertTrue(gate.shouldEvaluate(inputs(targets = listOf("de"))))
    }

    @Test
    fun `a changed preferred audio language evaluates with forced subtitles and no subtitle language`() {
        val gate = AutoSubtitleEvalGate()
        fun tick(audio: List<String>) = gate.shouldEvaluate(
            inputs(targets = emptyList(), useForcedSubtitles = true, preferredAudioLanguages = audio)
        )
        assertTrue(tick(listOf("en")))
        assertFalse(tick(listOf("en")))
        assertTrue(tick(listOf("ja", "en")))
        assertFalse(tick(listOf("ja", "en")))
    }

    @Test
    fun `loading the same stream again evaluates once and then stops`() {
        val gate = AutoSubtitleEvalGate()
        assertTrue(gate.shouldEvaluate(inputs()))
        assertFalse(gate.shouldEvaluate(inputs()))
        gate.reset()
        assertTrue(gate.shouldEvaluate(inputs()))
        assertFalse(gate.shouldEvaluate(inputs()))
    }

    @Test
    fun `every MPV load resets the gate before the file is handed over`() {
        val folder = File(
            listOf(File("src/main"), File("app/src/main")).first { it.isDirectory },
            "java/com/nuvio/tv/ui/screens/player"
        )
        val events = File(folder, "PlayerRuntimeControllerMpvEvents.kt").readText()
        val register = events.substringAfter("PlayerRuntimeController.registerMpvEventRelay(").substringBefore("\n}")
        assertTrue(register.contains("autoSubtitleEvalGate.reset()"))
        assertEquals(1, Regex("view\\.setMedia\\(").findAll(events).count())
        assertTrue(events.substringBefore("view.setMedia(").trimEnd().endsWith("autoSubtitleEvalGate.reset()"))

        val loads = File(folder, "PlayerRuntimeControllerMpv.kt").readText().split("view.setMedia(")
        assertEquals(3, loads.size)
        loads.dropLast(1).forEach { assertTrue(it.contains("registerMpvEventRelay(view)")) }
    }

    @Test
    fun `a decision that changes the selection evaluates once more then stops`() {
        val gate = AutoSubtitleEvalGate()
        assertTrue(gate.shouldEvaluate(inputs()))
        assertTrue(gate.shouldEvaluate(inputs(autoSubtitleSelected = true)))
        assertFalse(gate.shouldEvaluate(inputs(autoSubtitleSelected = true)))
    }

    @Test
    fun `a new stream evaluates and reset forces the next tick`() {
        val gate = AutoSubtitleEvalGate()
        assertTrue(gate.shouldEvaluate(inputs()))
        assertTrue(gate.shouldEvaluate(inputs(streamUrl = "https://example.test/b.mkv")))
        gate.reset()
        assertTrue(gate.shouldEvaluate(inputs(streamUrl = "https://example.test/b.mkv")))
    }
}

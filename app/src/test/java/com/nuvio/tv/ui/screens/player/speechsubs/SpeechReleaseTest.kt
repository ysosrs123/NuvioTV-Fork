package com.nuvio.tv.ui.screens.player.speechsubs

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.player.PlayerEvent
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController
import com.nuvio.tv.ui.screens.player.SpeechSubtitlesUi
import com.nuvio.tv.ui.screens.player.onSpeechSubtitleEvent
import com.nuvio.tv.ui.screens.player.startSpeechSubtitlesWatch
import com.nuvio.tv.ui.screens.settings.SETTINGS_SEARCH_ENTRIES
import com.nuvio.tv.ui.screens.settings.inThisBuild
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SpeechReleaseTest {
    private val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        .resolve("com/nuvio/tv/ui/screens")
    private val rows = setOf(R.string.speech_subs_settings_title, R.string.speech_subs_model_title)

    @Before
    fun setUp() = mockkObject(SpeechRelease, SpeechHardware)

    @After
    fun tearDown() = unmockkObject(SpeechRelease, SpeechHardware)

    private fun build(has: Boolean) {
        every { SpeechRelease.available } returns has
        every { SpeechHardware.isCapable(any()) } returns true
    }

    /** A box where the viewer had switched subtitles from speech on and nothing else stands in the way. */
    private fun switchedOnContext(): Context {
        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { prefs.getBoolean(any(), any()) } answers { if (firstArg<String>() == "switched_on") true else secondArg() }
        val dir = Files.createTempDirectory("speech").toFile()
        return mockk(relaxed = true) {
            every { getSharedPreferences(any(), any()) } returns prefs
            every { filesDir } returns dir
            every { applicationContext } returns this@mockk
            every { getSystemService(Context.ACTIVITY_SERVICE) } returns mockk<ActivityManager>(relaxed = true)
        }
    }

    @Test
    fun `this build does not have subtitles from speech and only the test property brings them back`() {
        assertFalse(SpeechRelease.RELEASED)
        assertFalse(SpeechRelease.availableWith(SpeechRelease.RELEASED, null))
        assertFalse(SpeechRelease.availableWith(SpeechRelease.RELEASED, ""))
        assertFalse(SpeechRelease.availableWith(SpeechRelease.RELEASED, "0"))
        assertTrue(SpeechRelease.availableWith(SpeechRelease.RELEASED, "1"))
        assertTrue(SpeechRelease.availableWith(released = true, property = null))
    }

    @Test
    fun `a box that had it switched on gets nothing while it is not in the build`() {
        val context = switchedOnContext()
        build(has = false)
        assertFalse(ParakeetModel.isSwitchedOn(context))
        assertFalse(ParakeetModel.isReady(context))
        assertFalse(ParakeetModel.download(context))
        ParakeetModel.startDownload(context)
        assertFalse(ParakeetModel.state.value.switchedOn)
        assertFalse(ParakeetModel.state.value.downloading)
        assertFalse(ParakeetModel.directory(context).exists())

        build(has = true)
        assertTrue(ParakeetModel.isSwitchedOn(context))
    }

    @Test
    fun `the model is never loaded while it is not in the build`() {
        build(has = false)
        val refused = runCatching { ParakeetRecognizer(File("none"), 1) }.exceptionOrNull()
        assertTrue(refused is IllegalStateException)
    }

    @Test
    fun `the player neither watches nor answers the subtitle panel while it is not in the build`() {
        build(has = false)
        val controller = mockk<PlayerRuntimeController>(relaxed = true)
        controller.startSpeechSubtitlesWatch()
        controller.onSpeechSubtitleEvent(PlayerEvent.SpeechSubtitles.Select)
        controller.onSpeechSubtitleEvent(PlayerEvent.SpeechSubtitles.Download(agreed = true))
        verify(exactly = 0) { controller.scope }
        verify(exactly = 0) { controller._uiState }
        assertFalse(SpeechSubtitlesUi().offered || SpeechSubtitlesUi().active || SpeechSubtitlesUi().askDownload)
    }

    @Test
    fun `settings search hides exactly the two speech rows and the property brings them back`() {
        val without = SETTINGS_SEARCH_ENTRIES.filter { it.inThisBuild(speechSubtitles = false) }
        assertEquals(rows, (SETTINGS_SEARCH_ENTRIES - without.toSet()).map { it.title }.toSet())
        assertEquals(SETTINGS_SEARCH_ENTRIES, SETTINGS_SEARCH_ENTRIES.filter { it.inThisBuild(speechSubtitles = true) })
    }

    @Test
    fun `the settings rows, search and credits ask whether it is in the build`() {
        fun source(path: String) = root.resolve(path).readText().replace("\r\n", "\n")
        assertTrue(
            "speechSubtitleSettingsItems(enabled: Boolean) {\n    if (!SpeechRelease.available) return\n" in
                source("settings/SpeechSubtitleSettingsItems.kt")
        )
        assertTrue("it.inThisBuild(SpeechRelease.available)" in source("settings/SettingsSearchContent.kt"))
        assertTrue(
            Regex("""speech_subs_body\),\s*url = ParakeetUrl\s*\)\.takeIf \{ SpeechRelease\.available }""")
                .containsMatchIn(source("settings/LicensesAttributionsScreen.kt"))
        )
    }
}

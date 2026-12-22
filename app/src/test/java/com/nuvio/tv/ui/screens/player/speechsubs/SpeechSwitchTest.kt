package com.nuvio.tv.ui.screens.player.speechsubs

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files

class SpeechSwitchTest {
    @Before
    fun inThisBuild() {
        mockkObject(SpeechRelease)
        every { SpeechRelease.available } returns true
    }

    @After
    fun tearDown() = unmockkObject(SpeechRelease)

    private fun context(): Context {
        val values = HashMap<String, Boolean>()
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { editor.putBoolean(any(), any()) } answers { values[firstArg()] = secondArg(); editor }
        val prefs = mockk<SharedPreferences>()
        every { prefs.getBoolean(any(), any()) } answers { values[firstArg()] ?: secondArg() }
        every { prefs.edit() } returns editor
        val dir = Files.createTempDirectory("speech").toFile()
        return mockk(relaxed = true) {
            every { getSharedPreferences(any(), any()) } returns prefs
            every { filesDir } returns dir
            every { applicationContext } returns this@mockk
            every { getSystemService(any<String>()) } returns null
        }
    }

    @Test
    fun `subtitles from speech start switched off and are never ready while off`() {
        val context = context()
        assertFalse(ParakeetModel.isSwitchedOn(context))
        assertFalse(ParakeetModel.isReady(context))
        ParakeetModel.publish(context)
        assertFalse(ParakeetModel.state.value.switchedOn)
    }

    @Test
    fun `the switch is remembered and published`() {
        val context = context()
        ParakeetModel.setSwitchedOn(context, true)
        assertTrue(ParakeetModel.isSwitchedOn(context))
        assertTrue(ParakeetModel.state.value.switchedOn)
        ParakeetModel.setSwitchedOn(context, false)
        assertFalse(ParakeetModel.state.value.switchedOn)
    }

    @Test
    fun `no download starts while the switch is off`() {
        val context = context()
        ParakeetModel.startDownload(context)
        assertFalse(ParakeetModel.state.value.downloading)
    }
}

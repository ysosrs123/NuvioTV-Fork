package com.nuvio.tv.ui.screens.scout.ask

import com.nuvio.tv.core.scout.ask.AskProvider
import org.junit.Assert.assertEquals
import org.junit.Test

class OneKeyJobsTest {

    @Test
    fun `openrouter alone runs everything`() {
        assertEquals(OneKeyJobs(subtitles = true, scout = true, everything = true), oneKeyJobs(setOf(AskProvider.OPENROUTER), AskProvider.OPENROUTER))
    }

    @Test
    fun `scout on another ai drops the scout row and the every feature title`() {
        assertEquals(
            OneKeyJobs(subtitles = true, scout = false, everything = false),
            oneKeyJobs(setOf(AskProvider.OPENROUTER, AskProvider.GROQ), AskProvider.GROQ)
        )
    }

    @Test
    fun `a direct key keeps some languages off openrouter`() {
        assertEquals(
            OneKeyJobs(subtitles = true, scout = true, everything = false),
            oneKeyJobs(setOf(AskProvider.OPENROUTER, AskProvider.CHATGPT), AskProvider.OPENROUTER)
        )
    }

    @Test
    fun `chatgpt and gemini keys take every subtitle language`() {
        assertEquals(
            OneKeyJobs(subtitles = false, scout = false, everything = false),
            oneKeyJobs(setOf(AskProvider.OPENROUTER, AskProvider.CHATGPT, AskProvider.GEMINI), AskProvider.GEMINI)
        )
    }

    @Test
    fun `with no key saved the openrouter row comes first`() {
        assertEquals(AskProvider.OPENROUTER, AskUiState().selected)
    }
}

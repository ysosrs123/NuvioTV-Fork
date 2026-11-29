package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleCacheFileNameTest {
    @Test
    fun subtitlesWithTheSameLanguageAndNameGetTheirOwnFiles() {
        val names = (0 until 3).map { subtitleCacheFileName(it, "en", "English - OpenSubtitles", "srt") }

        assertEquals(3, names.toSet().size)
        assertEquals("0_en_English_-_OpenSubtitles.srt", names.first())
    }

    @Test
    fun aLongNameKeepsItsExtension() {
        val name = subtitleCacheFileName(12, "pt-BR", "x".repeat(300), "vtt")

        assertTrue(name.endsWith(".vtt"))
        assertTrue(name.length <= 104)
    }

    @Test
    fun charactersAFileNameCannotCarryAreReplaced() {
        assertEquals("1_en_a_b_c.ass", subtitleCacheFileName(1, "en", "a/b:c", "ass"))
    }
}

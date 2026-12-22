package com.nuvio.tv.core.streamrules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrustedLinesTest {

    private fun state(style: ViewingStyle, settings: TrustedSettings = TrustedSettings(), line: TrustedLine) =
        TrustedLines.states(style, settings).first { it.line == line }

    @Test
    fun `lines follow the style, with Asian and Anime always offered`() {
        assertTrue(state(ViewingStyle.HOME_CINEMA, line = TrustedLine.REMUX).on)
        assertFalse(state(ViewingStyle.HOME_CINEMA, line = TrustedLine.WEB).usedByStyle)
        assertTrue(state(ViewingStyle.HOME_CINEMA, line = TrustedLine.ASIAN).on)
        assertTrue(state(ViewingStyle.HOME_CINEMA, line = TrustedLine.ANIME).on)
        assertFalse(state(ViewingStyle.RECOMMENDED, line = TrustedLine.GOOD_SMALL_FILES).usedByStyle)
        assertTrue(state(ViewingStyle.DATA_SAVER, line = TrustedLine.GOOD_SMALL_FILES).on)
        assertTrue(TrustedLines.states(ViewingStyle.CUSTOM, TrustedSettings()).none { it.on })
    }

    @Test
    fun `switching a line off switches off every list it covers, and the main switch turns all off`() {
        val off = TrustedLines.switchedOff(TrustedSettings(), TrustedLine.ANIME, true)
        assertEquals(setOf(TrustedList.ANIME_BLURAY, TrustedList.ANIME_WEB), off)
        assertFalse(state(ViewingStyle.ANIME, TrustedSettings(switchedOff = off), TrustedLine.ANIME).on)
        assertTrue(TrustedLines.switchedOff(TrustedSettings(switchedOff = off), TrustedLine.ANIME, false).isEmpty())
        assertTrue(TrustedLines.states(ViewingStyle.HOME_CINEMA, TrustedSettings(enabled = false)).none { it.on })
    }

    @Test
    fun `the group list shows the lines in use, best tier first, each group once`() {
        val groups = TrustedLines.groups(TrustedLines.states(ViewingStyle.HOME_CINEMA, TrustedSettings()))
        val framestor = groups.first { it.name == "FraMeSToR" }
        assertEquals(TrustedLine.REMUX, framestor.line)
        assertEquals(1, framestor.tier)
        assertEquals(groups.size, groups.map { it.name.lowercase() }.distinct().size)
        assertTrue(groups.zipWithNext().all { (a, b) -> a.tier <= b.tier })
        assertTrue(groups.none { it.line == TrustedLine.GOOD_SMALL_FILES })
    }

    @Test
    fun `known low quality steps push down, hide, don't mind`() {
        assertEquals(Choice.NEVER, TrustedLines.nextLowQuality(null))
        assertEquals(Choice.DONT_MIND, TrustedLines.nextLowQuality(Choice.NEVER))
        assertNull(TrustedLines.nextLowQuality(Choice.DONT_MIND))
    }
}

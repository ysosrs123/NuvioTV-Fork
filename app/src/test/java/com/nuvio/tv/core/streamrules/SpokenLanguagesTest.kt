package com.nuvio.tv.core.streamrules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenLanguagesTest {
    private fun named(text: String) = SpokenLanguageReader.read(text).named

    @Test
    fun `languages are read from the tags of a release`() {
        val expected = mapOf(
            "The.Octonauts.S01E01.FRENCH.1080p.WEB.x264-FRATERNiTY.mkv" to setOf("fr"),
            "Octonauts (2010) - S01E01 [NF WEBDL-1080p 8bit h264 EAC3 2.0][EN+AR]-POWER.mkv" to setOf("en", "ar"),
            "Show.S01E05.Pilot.FRENCH.1080p.WEB-DL.x264-GRP" to setOf("fr"),
            "Octonauts.S01.FRENCH.1080p.WEB" to setOf("fr"),
            "Film.2020.TRUEFRENCH.1080p.WEB.H264" to setOf("fr"),
            "Film.2020.VFF.1080p.WEB.H264" to setOf("fr"),
            "Film.2020.1080p.VFQ.WEB.H264" to setOf("fr"),
            "Film.2020.iTALiAN.1080p.WEB.H264-GRP" to setOf("it"),
            "Film.2020.1080p.WEB-DL.iTA.AC3.x264-GRP" to setOf("it"),
            "Film.2020.iTA-ENG.1080p.BluRay.x264-GRP" to setOf("it", "en"),
            "Film.2020.CASTELLANO.1080p.WEB-DL.x264-GRP" to setOf("es"),
            "Film.2020.1080p.WEB-DL.SPANISH.AC3-GRP" to setOf("es"),
            "Film.2020.1080p.WEB-DL.LATiNO.AC3-GRP" to setOf("la"),
            "Film.2020.DUBLADO.1080p.WEB-DL.x264-GRP" to setOf("pt"),
            "Film.2020.DUTCH.1080p.WEB.h264-GRP" to setOf("nl"),
            "Film.2020.PL.1080p.WEB-DL.x264-KiT" to setOf("pl"),
            "Film.2020.LEKTOR.PL.1080p.WEB-DL.x264" to setOf("pl"),
            "Film.2020.1080p.WEB-DL.PL.DUBBING.x264-KiT" to setOf("pl"),
            "Film.2020.RUSSiAN.1080p.WEB.h264" to setOf("ru"),
            "Film.2020.1080p.WEB-DL.RUS.x264" to setOf("ru"),
            "Film.2020.Hindi.Dubbed.1080p.WEBRip.x264" to setOf("hi"),
            "Film.2020.SWEDiSH.1080p.WEB.H264" to setOf("sv"),
            "Film.2020.TURKISH.1080p.WEB.H264" to setOf("tr"),
            "Film.2020.1080p.WEB-DL.TR.DUBLAJ.H264" to setOf("tr"),
            "Film.2020.KOREAN.1080p.WEB.H264" to setOf("ko"),
            "Film.2020.JAPANESE.1080p.WEB.H264" to setOf("ja"),
            "Film.2020.GERMAN.1080p.WEB.H264" to setOf("de")
        )
        for ((name, languages) in expected) assertEquals(name, languages, named(name))
    }

    @Test
    fun `titles, episode titles and groups are not languages`() {
        for (name in listOf(
            "The.Italian.Job.2003.1080p.BluRay.x264-GRP", "2003 - The Italian Job 1080p BluRay",
            "Polish.Wedding.1998.1080p.WEB-DL.x264", "The.French.Dispatch.2021.2160p.WEB-DL.x265",
            "The.Danish.Girl.2015.1080p.BluRay.x264", "The.Spanish.Prisoner.1997.720p.BluRay", "It.2017.1080p.BluRay.x264",
            "Greek.S02E03.1080p.WEB-DL.x264", "Show.S01E05.The.French.Connection.1080p.WEB-DL.x264-GRP",
            "Show.S01E05.The.Dutch.1080p.WEB-DL.x264-GRP", "SHOW.S01E05.THE.GERMAN.DOCTOR.1080P.WEB-DL.X264-GRP",
            "Film.2020.1080p.WEB-DL.H264-DAN"
        )) assertEquals(name, emptySet<String>(), named(name))
        assertEquals(setOf("fr"), named("Chinese.Puzzle.2013.FRENCH.1080p.BluRay.x264"))
    }

    @Test
    fun `subtitles are not sound`() {
        for (name in listOf(
            "Film.2020.VOSTFR.1080p.WEB.H264", "Film.2020.SUBFRENCH.1080p.WEB.H264", "Film.2020.PLSUB.1080p.WEB-DL.x264",
            "Film.2020.NAPISY.PL.1080p.WEB-DL.x264", "Film.2020.NLSUBBED.1080p.WEB.h264", "Film.2020.SWESUB.1080p.WEB.H264",
            "Film.2020.LEGENDADO.1080p.WEB-DL.x264", "Film.2020.1080p.WEB-DL.SUB.ITA.x264", "Film.2020.1080p.WEB-DL.French.Subs.x264",
            "Film.2020.NORDiC.1080p.WEB-DL.H.264-NORViNE", "🎥 WEB-DL 🎞️ HEVC 💬 French | German"
        )) assertFalse(name, SpokenLanguageReader.read(name).foreignTo(setOf("en")))
        assertEquals(setOf("en"), named("🎥 BluRay REMUX 🎧 DTS-HD MA 🌎 English📝 French | German"))
    }

    @Test
    fun `more than one track, or another mention, speaks for a source`() {
        for (text in listOf(
            "Film.2020.MULTi.VFF.1080p.WEB.H264", "Film.2020.GERMAN.DL.1080p.WEB.H264", "Film.2020.FRENCH.DUAL.1080p.WEB.H264",
            "Film.2020.FRENCH.1080p.WEB.H264\n🗣️ English / French"
        )) assertFalse(text, SpokenLanguageReader.read(text).foreignTo(setOf("en")))
        assertFalse(SpokenLanguageReader.read(StreamRulesFixtures.stream("Film.2020.FRENCH.1080p.WEB.H264").copy(description = "🔊 🇫🇷 🇬🇧")).foreignTo(setOf("en")))
        assertTrue(SpokenLanguageReader.read(StreamRulesFixtures.stream("Film.2020.FRENCH.1080p.WEB.H264")).foreignTo(setOf("en")))
    }

    @Test
    fun `regions of a language are one language`() {
        assertEquals("pt", spokenCode("pt-br"))
        assertEquals("es", spokenCode("la"))
        assertEquals("es", spokenCode("es-419"))
        assertEquals("zh", spokenCode("zh-CN"))
        assertEquals("zh", spokenCode("cn"))
        assertFalse(SpokenLanguageReader.read("Film.2020.1080p.WEB-DL.LATiNO.AC3-GRP").foreignTo(setOf("es")))
    }
}

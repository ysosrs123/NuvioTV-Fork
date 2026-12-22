package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.streamrules.StreamRulesFixtures.GB
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.stream
import com.nuvio.tv.data.local.StreamAutoPlayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MoreLanguagesTest {

    @Test
    fun `Indian languages are read from full names and from runs of codes`() {
        assertEquals(setOf("ta"), MoreLanguages.read("film.2024.1080p.web-dl.tamil.ddp5.1.h.264-grp"))
        assertEquals(setOf("ta", "te", "ml", "kn"), MoreLanguages.read("film.2024.1080p.web-dl.[hin-tam-tel-mal-kan].ddp5.1"))
        assertEquals(setOf("ta", "te"), MoreLanguages.read("film 2024 1080p web-dl tam + tel + hin aac"))
        val traits = StreamReader.read(stream("Film.2024.1080p.WEB-DL.Hindi.Telugu.DDP5.1.H.264-GRP"))
        assertTrue("hi" in traits.languages && "te" in traits.languages)
    }

    @Test
    fun `a lone three letter code or a name in the title is not read as a language`() {
        assertFalse("ml" in MoreLanguages.read("mal.2023.1080p.web-dl.h.264-grp"))
        assertFalse("bn" in MoreLanguages.read("ben.is.back.2018.1080p.bluray"))
        assertFalse("fi" in MoreLanguages.read("fin.2024.720p.web"))
        assertTrue("tr" in MoreLanguages.read("film.2024.1080p.web-dl.turkish.aac"))
    }

    @Test
    fun `original audio comes first by default, and the viewer can turn that off`() {
        val korean = stream("Drama.S01E01.1080p.WEB-DL.Korean.AAC2.0.H.264-GRP", sizeBytes = 2 * GB)
        val dubbed = stream("Drama.S01E01.1080p.WEB-DL.English.AAC2.0.H.264-GRP", sizeBytes = 2 * GB)
        val rules = StreamRules(style = ViewingStyle.HD_1080, choices = StylePresets.defaultChoices(ViewingStyle.HD_1080),
            autoPlay = AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM))
        assertEquals(korean, StreamChoice.rank(listOf(dubbed, korean), rules, originalLanguage = "ko").shown.first().stream)
        val off = rules.copy(choices = rules.choices + (Trait.OriginalLanguage to Choice.DONT_MIND))
        assertEquals(dubbed, StreamChoice.rank(listOf(dubbed, korean), off, originalLanguage = "ko").shown.first().stream)
    }
}

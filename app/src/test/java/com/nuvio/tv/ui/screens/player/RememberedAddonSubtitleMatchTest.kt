package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RememberedAddonSubtitleMatchTest {
    private data class Sub(val addon: String, val id: String, val lang: String, val fromStream: Boolean = false)

    private fun find(pool: List<Sub>, loaded: Boolean = true, language: String = "en", rememberedId: String = "ep1-en") =
        RememberedAddonSubtitleMatch.find(
            pool = pool,
            addonName = "OpenSubs",
            id = rememberedId,
            language = language,
            allowLanguageMatch = loaded,
            addonOf = { it.addon },
            idOf = { it.id },
            languageMatches = { sub, wanted -> sub.lang == wanted },
            isStreamProvided = { it.fromStream },
            rememberedText = rememberedId,
            textOf = { it.id }
        )

    @Test fun theExactPickWins() {
        val pool = listOf(Sub("OpenSubs", "ep2-en", "en"), Sub("OpenSubs", "ep1-en", "en"))
        assertEquals(pool[1] to RememberedAddonMatchKind.EXACT, find(pool))
    }

    @Test fun theNextEpisodeKeepsTheSameAddOnInTheSameLanguage() {
        val pool = listOf(Sub("Other", "x", "en"), Sub("OpenSubs", "ep2-fr", "fr"), Sub("OpenSubs", "ep2-en", "en"))
        assertEquals(pool[2] to RememberedAddonMatchKind.SAME_ADDON_LANGUAGE, find(pool))
    }

    @Test fun anotherAddOnInTheSameLanguageIsUsedWhenTheFirstHasNone() {
        val pool = listOf(Sub("OpenSubs", "ep2-fr", "fr"), Sub("Other", "x", "en"))
        assertEquals(pool[1] to RememberedAddonMatchKind.ANY_ADDON_LANGUAGE, find(pool))
    }

    @Test fun anAddOnSubtitleIsPreferredOverOneThatCameWithTheStream() {
        val pool = listOf(Sub("Stream", "s", "en", fromStream = true), Sub("Other", "x", "en"))
        assertEquals(pool[1] to RememberedAddonMatchKind.ANY_ADDON_LANGUAGE, find(pool))
    }

    @Test fun theStreamsOwnSubtitleIsUsedWhenNoAddOnHasTheLanguage() {
        val pool = listOf(Sub("Stream", "s", "en", fromStream = true), Sub("Other", "x", "fr"))
        assertEquals(pool[0] to RememberedAddonMatchKind.ANY_ADDON_LANGUAGE, find(pool))
    }

    @Test fun fullSubtitlesStayFullWhenTheFirstOfferIsForcedOnly() {
        val pool = listOf(Sub("OpenSubs", "ep2-en-forced", "en"), Sub("OpenSubs", "ep2-en", "en"))
        assertEquals(pool[1] to RememberedAddonMatchKind.SAME_ADDON_LANGUAGE, find(pool))
    }

    @Test fun aForcedPickStaysForced() {
        val pool = listOf(Sub("OpenSubs", "ep2-en", "en"), Sub("OpenSubs", "ep2-en.forced", "en"))
        assertEquals(
            pool[1] to RememberedAddonMatchKind.SAME_ADDON_LANGUAGE,
            find(pool, rememberedId = "ep1-en.forced")
        )
    }

    @Test fun aSubtitleWithOtherFlagsIsStillUsedWhenItIsTheOnlyOne() {
        val pool = listOf(Sub("OpenSubs", "ep2-en-sdh", "en"))
        assertEquals(pool[0] to RememberedAddonMatchKind.SAME_ADDON_LANGUAGE, find(pool))
    }

    @Test fun flagsAreReadAsWholeWords() {
        assertEquals(0, RememberedAddonSubtitleMatch.variantFlags("chicago-s01e02-english"))
        assertEquals(1, RememberedAddonSubtitleMatch.variantFlags("x_FORCED.srt"))
        assertEquals(2, RememberedAddonSubtitleMatch.variantFlags("en.sdh.srt"))
        assertEquals(0, RememberedAddonSubtitleMatch.variantFlags("https://subs.example/hi/ep2.srt"))
    }

    @Test fun noSubtitleInTheLanguageLeavesTheNormalChoice() {
        assertNull(find(listOf(Sub("OpenSubs", "ep2-fr", "fr"))))
    }

    @Test fun whileTheListLoadsOnlyTheExactPickCounts() {
        assertNull(find(listOf(Sub("OpenSubs", "ep2-en", "en")), loaded = false))
    }

    @Test fun aBlankRememberedLanguageMatchesNothingLoose() {
        assertNull(find(listOf(Sub("OpenSubs", "ep2-en", "")), language = ""))
    }
}

package com.nuvio.tv.core.scout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

class ScoutRegionTest {
    private val today = LocalDate.of(2026, 11, 14)
    private val english = Locale.forLanguageTag("en-US")

    @Test
    fun `the box's region wins over the app language, which only stands in when the box has none`() {
        assertEquals("ES", scoutRegion(scoutBoxRegion(Locale.forLanguageTag("es-ES")), english))
        assertEquals("PT", scoutRegion(scoutBoxRegion(Locale.forLanguageTag("pt-PT")), Locale.forLanguageTag("pt-BR")))
        assertEquals("AU", scoutRegion(null, Locale.forLanguageTag("en-AU")))
        assertEquals("", scoutRegion(null, Locale.forLanguageTag("en")))
    }

    @Test
    fun `a chosen region overrides the box and invalid choices are ignored`() {
        assertEquals("US", scoutRegion("US", "AU", english))
        assertEquals("US", scoutRegion("us", "AU", english))
        assertEquals("US", scoutRegion(" us ", "AU", english))
        assertEquals("AU", scoutRegion(null, "AU", english))
        assertEquals("AU", scoutRegion("", "AU", english))
        assertEquals("AU", scoutRegion("USA", "AU", english))
        assertEquals("AU", scoutRegion("1A", "AU", english))
        assertEquals("AU", scoutRegion("U1", "AU", english))
        assertNull(scoutRegionOverride(""))
        assertNull(scoutRegionOverride("USA"))
        assertNull(scoutRegionOverride("1A"))
        assertNull(scoutRegionOverride("U1"))
        assertEquals("US", scoutRegionOverride("us"))
        assertEquals("US", scoutRegionOverride(" us "))
    }

    @Test
    fun `active region override flows through scoutRegion() for country page and indirect callers`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("en-AU"))
            setScoutRegionOverride("us")
            assertEquals("US", scoutRegion())
            setScoutRegionOverride("")
            assertEquals("AU", scoutRegion())
        } finally {
            setScoutRegionOverride(null)
            Locale.setDefault(before)
        }
    }

    @Test
    fun `a Spanish box with the app in English reads Spanish ratings`() {
        val ratings = mapOf("ES" to "12", "US" to "PG-13")
        assertEquals("12", scoutCertification(scoutRegion("ES", english), ratings::get))
        assertEquals("PG-13", scoutCertification(scoutRegion(null, english), ratings::get))
        assertEquals("PG-13", scoutCertification(scoutRegion(null, Locale.forLanguageTag("en")), ratings::get))
        assertEquals("PG-13", scoutCertification(scoutRegion("FR", english), ratings::get))
        assertNull(scoutCertification("FR", mapOf("DE" to "6")::get))
    }

    @Test
    fun `family night rates by the box's region and falls back as before`() {
        assertEquals("DE" to "6", scoutFamilyRating(ScoutSide.MOVIE, scoutRegion("DE", english)))
        assertEquals("GB" to "PG", scoutFamilyRating(ScoutSide.SERIES, scoutRegion(null, Locale.forLanguageTag("en-GB"))))
        assertEquals("US" to "PG", scoutFamilyRating(ScoutSide.MOVIE, scoutRegion(null, Locale.forLanguageTag("en"))))
        val movie = ScoutAnswers(family = true).slice(today, scoutRegion("DE", english)).movie
        assertEquals("DE", movie?.certificationCountry)
        assertEquals("6", movie?.certificationLte)
    }

    @Test
    fun `From country follows the box's region and is named in the app's language`() {
        val tune = ScoutAnswers(tunes = setOf(ScoutTune.FROM_COUNTRY))
        assertEquals("ES", tune.slice(today, scoutRegion("ES", english)).movie?.withOriginCountry)
        assertEquals("Spain", scoutRegionName("ES", english))
        assertEquals("España", scoutRegionName("ES", Locale.forLanguageTag("es-ES")))
        assertEquals("Portugal", scoutRegionName(scoutRegion("PT", Locale.forLanguageTag("pt-BR")), english))
    }

    @Test
    fun `with no box region the old country from the app language is kept`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("en-AU"))
            assertEquals("AU", ScoutAnswers(tunes = setOf(ScoutTune.FROM_COUNTRY)).slice(today).movie?.withOriginCountry)
            assertEquals("AU", scoutRegion())
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `ready-made mixes follow the box's region`() {
        assertEquals(ScoutOccasion.THANKSGIVING, ScoutReadyMixes.inSeason(today, scoutRegion("US", Locale.forLanguageTag("en-AU")))?.occasion)
        assertNull(ScoutReadyMixes.inSeason(today, scoutRegion("AU", english)))
        val world = ScoutReadyMixes.tab(ScoutReadyTab.WORLD, false, today, scoutRegion("NZ", english))
        assertEquals(ScoutMixFrom.AUSTRALIA_NZ, world.first().recipe?.from)
    }

    @Test
    fun `a US override on an Australian box makes Thanksgiving local`() {
        val region = scoutRegion("US", "AU", english)
        assertEquals("US", region)
        assertEquals(ScoutOccasion.THANKSGIVING, ScoutReadyMixes.inSeason(today, region)?.occasion)
    }

    @Test
    fun `a US override on an Australian box keeps AACTA out of local awards and acclaim`() {
        val region = scoutRegion("US", "AU", english)
        assertTrue(scoutRelevantAwards(region, emptyMap()).none { it.sliceId == "award_aacta" })
        assertTrue(scoutRelevantAwards("AU", emptyMap()).any { it.sliceId == "award_aacta" })

        val slices = ScoutSlices.inGroup(ScoutSliceGroup.ACCLAIM)
        val aacta = slices.firstOrNull { it.id == "award_aacta" }
        val other = slices.firstOrNull { it.id != "award_aacta" }
        assertNotNull(aacta)
        assertNotNull(other)
        val orderedUs = scoutAcclaimOrder(listOf(other!!, aacta!!), region)
        assertEquals(listOf(other.id, aacta.id), orderedUs.map { it.id })
        val orderedAu = scoutAcclaimOrder(listOf(other, aacta), "AU")
        assertEquals(listOf(aacta.id, other.id), orderedAu.map { it.id })
    }

    @Test
    fun `region choices are ISO countries with display names sorted by name`() {
        val choices = scoutRegionChoices(Locale.US)
        assertTrue(choices.isNotEmpty())
        assertEquals("United States", choices.toMap()["US"])
        val labels = choices.map { it.second }
        assertEquals(labels.sortedBy { it.lowercase(Locale.ROOT) }, labels)
    }
}

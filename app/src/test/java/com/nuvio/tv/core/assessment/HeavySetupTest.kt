package com.nuvio.tv.core.assessment

import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.ContentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeavySetupTest {
    private val BIG = 100_000L

    private fun addon(id: String, catalogs: Int, streams: Boolean, enabled: Boolean = true) = Addon(
        id = id, name = id, version = "1", description = null, logo = null, baseUrl = "https://$id",
        catalogs = List(catalogs) { CatalogDescriptor(type = ContentType.MOVIE, id = "c$it", name = "c$it") },
        types = listOf(ContentType.MOVIE),
        resources = if (streams) listOf(AddonResource("stream", listOf("movie"), null)) else emptyList(),
        enabled = enabled
    )

    @Test fun `limits follow the box size and big boxes have none`() {
        assertEquals(HeavySetup.Limits(150, 8), HeavySetup.limits(913))
        assertEquals(HeavySetup.Limits(300, 15), HeavySetup.limits(1_900))
        assertNull(HeavySetup.limits(3_900))
        assertNull(HeavySetup.limits(0))
    }

    @Test fun `counts only add-ons that are switched on`() {
        val counts = HeavySetup.counts(listOf(addon("a", 100, true), addon("b", 50, false), addon("c", 900, true, enabled = false)))
        assertEquals(HeavySetup.Counts(addons = 2, catalogues = 150, streamAddons = 1), counts)
    }

    @Test fun `the KTC set-up is heavy on catalogues and very heavy`() {
        val check = HeavySetup.check(HeavySetup.Counts(96, 1_535, 20), 913, BIG)
        assertEquals(setOf(HeavySetup.Reason.CATALOGUES, HeavySetup.Reason.STREAM_ADDONS), check.reasons)
        assertTrue(check.veryHeavy)
    }

    @Test fun `just over a limit is heavy but not very heavy`() {
        val check = HeavySetup.check(HeavySetup.Counts(10, 310, 3), 1_900, BIG)
        assertEquals(setOf(HeavySetup.Reason.CATALOGUES), check.reasons)
        assertFalse(check.veryHeavy)
    }

    @Test fun `a big box with room in its allowance has no box limit`() {
        assertFalse(HeavySetup.check(HeavySetup.Counts(96, 3_000, 40), 3_900, BIG).heavy)
    }

    @Test fun `the notice shows once and again only after another quarter`() {
        val first = HeavySetup.check(HeavySetup.Counts(20, 400, 3), 1_900, BIG)
        assertTrue(HeavySetup.shouldShowNotice(first, 0, 0, shownBefore = false))
        assertFalse(HeavySetup.shouldShowNotice(first, 400, 3, shownBefore = true))
        val grown = HeavySetup.check(HeavySetup.Counts(25, 499, 3), 1_900, BIG)
        assertFalse(HeavySetup.shouldShowNotice(grown, 400, 3, shownBefore = true))
        val quarter = HeavySetup.check(HeavySetup.Counts(25, 500, 3), 1_900, BIG)
        assertTrue(HeavySetup.shouldShowNotice(quarter, 400, 3, shownBefore = true))
    }

    @Test fun `the notice never shows when the set-up fits`() {
        val fine = HeavySetup.check(HeavySetup.Counts(5, 40, 2), 913, BIG)
        assertFalse(HeavySetup.shouldShowNotice(fine, 0, 0, shownBefore = false))
    }

    @Test fun `a big box warns when the catalogues fill Arc's own memory allowance`() {
        val streamer = HeavySetup.check(HeavySetup.Counts(30, 3_155, 6), 3_900, allowanceMb = 512)
        assertEquals(setOf(HeavySetup.Reason.CATALOGUES), streamer.reasons)
        assertEquals(HeavySetup.Ceiling.APP, streamer.ceiling)
        assertEquals(1_024, streamer.catalogueLimit)
        assertTrue(streamer.veryHeavy)
        assertFalse(HeavySetup.check(HeavySetup.Counts(30, 900, 40), 3_900, allowanceMb = 512).heavy)
    }

    @Test fun `on a small box the lower box limit still applies`() {
        val fire = HeavySetup.check(HeavySetup.Counts(9, 400, 3), 1_900, allowanceMb = 384)
        assertEquals(HeavySetup.Ceiling.BOX, fire.ceiling)
        assertEquals(300, fire.catalogueLimit)
        assertTrue(fire.heavy)
    }
}

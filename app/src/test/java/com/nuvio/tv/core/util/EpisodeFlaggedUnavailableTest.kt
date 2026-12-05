package com.nuvio.tv.core.util

import com.nuvio.tv.data.mediaserver.ServerItemRef
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeFlaggedUnavailableTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-30T10:00:00Z"), ZoneId.of("Australia/Sydney"))
    private val addon = "tt1:2:5"
    private val server = ServerItemRef("jf1", "abc123").encode()

    private fun flagged(id: String, available: Boolean?, released: String?) =
        isEpisodeFlaggedUnavailable(id, available, released, clock)

    @Test
    fun `addon flag is ignored once a timestamped release has passed`() {
        assertFalse(flagged(addon, false, "2026-11-27T05:00:00.000Z"))
    }

    @Test
    fun `addon flag holds while a timestamped release is still ahead`() {
        assertTrue(flagged(addon, false, "2026-11-30T10:00:01Z"))
        assertTrue(flagged(addon, false, "2026-12-04T05:00:00.000Z"))
    }

    @Test
    fun `date only release gives way from utc midnight the next day`() {
        assertFalse(flagged(addon, false, "2026-11-27"))
        assertFalse(flagged(addon, false, "2026-11-29"))
        assertTrue(flagged(addon, false, "2026-11-30"))
        assertTrue(flagged(addon, false, "2026-12-01"))
    }

    @Test
    fun `us date only episode in australia waits for the next utc day`() {
        val sydney = ZoneId.of("Australia/Sydney")
        fun at(local: String) = Clock.fixed(ZonedDateTime.parse("$local+11:00[Australia/Sydney]").toInstant(), sydney)
        assertTrue(isEpisodeFlaggedUnavailable(addon, false, "2026-11-30", at("2026-11-30T11:00:00")))
        assertTrue(isEpisodeFlaggedUnavailable(addon, false, "2026-11-30", at("2026-12-01T10:59:00")))
        assertFalse(isEpisodeFlaggedUnavailable(addon, false, "2026-11-30", at("2026-12-01T11:00:00")))
    }

    @Test
    fun `us date only episode in new york gives way the evening of its day`() {
        val newYork = ZoneId.of("America/New_York")
        fun at(local: String) = Clock.fixed(ZonedDateTime.parse("$local-05:00[America/New_York]").toInstant(), newYork)
        assertTrue(isEpisodeFlaggedUnavailable(addon, false, "2026-11-30", at("2026-11-30T09:00:00")))
        assertTrue(isEpisodeFlaggedUnavailable(addon, false, "2026-11-30", at("2026-11-30T18:59:00")))
        assertFalse(isEpisodeFlaggedUnavailable(addon, false, "2026-11-30", at("2026-11-30T19:00:00")))
        assertFalse(isEpisodeFlaggedUnavailable(addon, false, "2026-11-30", at("2026-12-01T09:00:00")))
    }

    @Test
    fun `full timestamp gives way at its exact time in any zone`() {
        val release = "2026-12-01T01:00:00Z"
        for (zone in listOf("Australia/Sydney", "America/New_York")) {
            val id = ZoneId.of(zone)
            assertTrue(isEpisodeFlaggedUnavailable(addon, false, release, Clock.fixed(Instant.parse("2026-12-01T00:59:00Z"), id)))
            assertFalse(isEpisodeFlaggedUnavailable(addon, false, release, Clock.fixed(Instant.parse("2026-12-01T01:00:00Z"), id)))
        }
    }

    @Test
    fun `shared aired check keeps counting date only releases from utc midnight`() {
        assertEquals(true, isEpisodeReleaseAired("2026-11-30", clock))
    }

    @Test
    fun `addon flag holds when the release is blank or unreadable`() {
        assertTrue(flagged(addon, false, null))
        assertTrue(flagged(addon, false, "  "))
        assertTrue(flagged(addon, false, "soon"))
    }

    @Test
    fun `missing media server episode stays flagged after it aired`() {
        assertTrue(flagged(server, false, "2026-11-27T05:00:00.0000000Z"))
        assertTrue(flagged(server, false, null))
        assertFalse(flagged(server, true, "2026-11-27T05:00:00.0000000Z"))
    }

    @Test
    fun `available or missing flag is never flagged`() {
        assertFalse(flagged(addon, true, null))
        assertFalse(flagged(addon, null, "2026-12-04"))
        assertFalse(flagged(addon, true, "2026-12-04"))
    }

    @Test
    fun `only a flagged media server episode counts as missing`() {
        assertTrue(isServerEpisodeMissing(server, false))
        assertFalse(isServerEpisodeMissing(server, null))
        assertFalse(isServerEpisodeMissing(addon, false))
    }
}

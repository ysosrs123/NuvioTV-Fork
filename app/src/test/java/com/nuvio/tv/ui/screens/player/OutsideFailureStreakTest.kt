package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutsideFailureStreakTest {
    @Test
    fun onlyProvenOutsideCausesBlockSend() {
        assertFalse(OutsideFailureStreak.blocksSend(PlayerErrorCause.ProviderNotice))
        assertTrue(OutsideFailureStreak.blocksSend(PlayerErrorCause.ServerRefused))
        assertTrue(OutsideFailureStreak.blocksSend(PlayerErrorCause.Limit))
        assertFalse(OutsideFailureStreak.blocksSend(PlayerErrorCause.ServerUnreachable))
        assertFalse(OutsideFailureStreak.blocksSend(PlayerErrorCause.ServerSilent))
        assertFalse(OutsideFailureStreak.blocksSend(PlayerErrorCause.BoxCannotDecode))
    }

    @Test
    fun aServerFaultKeepsSendAndARefusalDoesNot() {
        listOf(500, 502, 503, 504, 520, 599).forEach {
            assertFalse("HTTP $it", OutsideFailureStreak.blocksSend(PlayerErrorCause.ServerRefused, it))
        }
        listOf(401, 403, 404, 410, 451).forEach {
            assertTrue("HTTP $it", OutsideFailureStreak.blocksSend(PlayerErrorCause.ServerRefused, it))
        }
        assertTrue(OutsideFailureStreak.blocksSend(PlayerErrorCause.Limit, 429))

        val streak = OutsideFailureStreak()
        val fault = PlayerErrorCard(PlayerErrorCause.ServerRefused, "t", "m", null, httpStatus = 500)
        assertTrue(fault.applySendRule("addon:a", streak).sendAllowed)
        assertFalse(fault.copy(httpStatus = 403).applySendRule("addon:a", streak).sendAllowed)
        assertFalse(fault.copy(httpStatus = null).applySendRule("addon:a", streak).sendAllowed)
    }

    @Test
    fun aServerFaultDoesNotCountTowardsTheStreak() {
        val streak = OutsideFailureStreak()
        val fault = PlayerErrorCard(PlayerErrorCause.ServerRefused, "t", "m", null, httpStatus = 502)
        val refused = fault.copy(httpStatus = 403)
        listOf("a", "b", "c").forEach { HeldFailoverCard.hold(it, "d", fault, streak) }
        assertFalse(refused.applySendRule("d", streak).sendAllowed)
    }

    @Test
    fun linksOfOneAddonCountAsOneSource() {
        val key = OutsideFailureStreak.sourceKey("Torrentio", "https://a/1")
        assertEquals(key, OutsideFailureStreak.sourceKey(" torrentio ", "https://b/2"))
        assertNotEquals(key, OutsideFailureStreak.sourceKey("Comet", "https://a/1"))

        val streak = OutsideFailureStreak()
        fun fails(addon: String, link: String) =
            streak.record(PlayerErrorCause.ProviderNotice, OutsideFailureStreak.sourceKey(addon, link), "tt1", link)
        assertFalse(fails("Torrentio", "https://a/1"))
        assertFalse(fails("Torrentio", "https://a/2"))
        assertFalse(fails("Comet", "https://c/1"))
        assertFalse(fails("Torrentio", "https://a/3"))
        assertTrue(fails("MediaFusion", "https://m/1"))
    }

    @Test
    fun fiveLinksOfOneAddonOnOneTitleBringSendBack() {
        val streak = OutsideFailureStreak()
        val refused = PlayerErrorCard(PlayerErrorCause.ServerRefused, "t", "m", null, httpStatus = 403)
        fun fails(n: Int, title: String = "tt1") =
            refused.applySendRule("addon:aiostreams", streak, title, link = "https://a/$n")

        (1..4).forEach { assertFalse("link $it", fails(it).sendAllowed) }
        assertFalse(fails(4).sendAllowed)
        assertEquals("links=4 sources=1", fails(2).counted)
        val fifth = fails(5)
        assertTrue(fifth.sendAllowed)
        assertEquals("links=5 sources=1", fifth.counted)
    }

    @Test
    fun fiveLinksSpreadOverTwoTitlesStayBlocked() {
        val streak = OutsideFailureStreak()
        val refused = PlayerErrorCard(PlayerErrorCause.ServerRefused, "t", "m", null, httpStatus = 403)
        (1..3).forEach { assertFalse(refused.applySendRule("addon:a", streak, "tt1", link = "https://a/$it").sendAllowed) }
        val last = (4..5).map { refused.applySendRule("addon:a", streak, "tt2", link = "https://a/$it") }.last()
        assertFalse(last.sendAllowed)
        assertEquals("links=2 sources=1", last.counted)
    }

    @Test
    fun aServerFaultIsNotOneOfTheFiveLinks() {
        val streak = OutsideFailureStreak()
        val refused = PlayerErrorCard(PlayerErrorCause.ServerRefused, "t", "m", null, httpStatus = 403)
        val fault = refused.copy(httpStatus = 503)
        (1..4).forEach { refused.applySendRule("addon:a", streak, "tt1", link = "https://a/$it") }
        HeldFailoverCard.hold("https://a/5", "d", fault, streak, "addon:a", "tt1")
        fault.applySendRule("addon:a", streak, "tt1", link = "https://a/6")
        assertEquals("links=4 sources=1", refused.applySendRule("addon:a", streak, "tt1", link = "https://a/4").counted)
    }

    @Test
    fun linksWithNoAddonStillComeBackAtThree() {
        val streak = OutsideFailureStreak()
        val refused = PlayerErrorCard(PlayerErrorCause.ServerRefused, "t", "m", null, httpStatus = 403)
        fun fails(n: Int): PlayerErrorCard {
            val link = "https://server/$n"
            return refused.applySendRule(sendStreakKey("Jellyfin", link, serverStream = true, live = false), streak, "tt1", link)
        }
        assertFalse(fails(1).sendAllowed)
        assertFalse(fails(2).sendAllowed)
        val third = fails(3)
        assertTrue(third.sendAllowed)
        assertEquals("links=3 sources=3", third.counted)
    }

    @Test
    fun aLinkWithNoAddonCountsOnItsOwn() {
        val one = OutsideFailureStreak.sourceKey(null, "https://a/1")
        assertNotEquals(one, OutsideFailureStreak.sourceKey("  ", "https://a/2"))
        assertNotEquals(one, OutsideFailureStreak.sourceKey("https://a/1", null))

        val streak = OutsideFailureStreak()
        assertFalse(streak.record(PlayerErrorCause.ServerRefused, OutsideFailureStreak.sourceKey(null, "https://a/1")))
        assertFalse(streak.record(PlayerErrorCause.ServerRefused, OutsideFailureStreak.sourceKey(null, "https://a/1")))
        assertFalse(streak.record(PlayerErrorCause.ServerRefused, OutsideFailureStreak.sourceKey(null, "https://a/2")))
        assertTrue(streak.record(PlayerErrorCause.ServerRefused, OutsideFailureStreak.sourceKey(null, "https://a/3")))
    }

    @Test
    fun linksArcGetsItselfKeepTheirOwnKey() {
        val a = "https://a/1"
        val b = "https://a/2"
        fun key(name: String?, link: String, server: Boolean = false, live: Boolean = false) =
            sendStreakKey(name, link, serverStream = server, live = live)

        assertEquals(key("Torrentio", a), key("Torrentio", b))
        assertNotEquals(key("Jellyfin · Home", a, server = true), key("Jellyfin · Home", b, server = true))
        assertNotEquals(key("My playlist", a, live = true), key("My playlist", b, live = true))
        assertNotEquals(key("TorBox Instant", a), key("TorBox Instant", b))
        assertNotEquals(key(" real-debrid instant ", a), key("Real-Debrid Instant", b))
        assertNotEquals(key(null, a), key(null, b))
        assertEquals(key("TorBox", a), key("TorBox", b))
    }

    @Test
    fun theCardCarriesWhatWasCounted() {
        val streak = OutsideFailureStreak()
        val refused = PlayerErrorCard(PlayerErrorCause.ServerRefused, "t", "m", null, httpStatus = 403)
        refused.applySendRule("addon:a", streak, "tt1", link = "https://a/1")
        refused.applySendRule("addon:a", streak, "tt1", link = "https://a/2")
        val blocked = refused.applySendRule("addon:a", streak, "tt1", link = "https://a/3")
        assertFalse(blocked.sendAllowed)
        assertEquals("links=3 sources=1", blocked.counted)

        refused.applySendRule("addon:b", streak, "tt1", link = "https://b/1")
        val back = refused.applySendRule("addon:c", streak, "tt1", link = "https://c/1")
        assertTrue(back.sendAllowed)
        assertEquals("links=5 sources=3", back.counted)

        val fault = refused.copy(httpStatus = 500).applySendRule("addon:d", streak, "tt1", link = "https://d/1")
        assertEquals(null, fault.counted)
    }

    @Test
    fun aHeldCardCountsItsLinkOnce() {
        val streak = OutsideFailureStreak()
        val refused = PlayerErrorCard(PlayerErrorCause.ServerRefused, "t", "m", null, httpStatus = 404)
        val held = HeldFailoverCard.hold("https://a/1", "d", refused, streak, "addon:a", "tt1")
        assertEquals("links=1 sources=1", held.forEnd("https://a/1", "d", streak)!!.counted)
    }

    @Test
    fun leavingTheTitleStartsAgain() {
        val streak = OutsideFailureStreak()
        streak.record(PlayerErrorCause.ServerRefused, "addon:a", "tt1")
        streak.record(PlayerErrorCause.ServerRefused, "addon:b", "tt1")
        assertFalse(streak.record(PlayerErrorCause.ServerRefused, "addon:c", "tt2"))
        assertFalse(streak.record(PlayerErrorCause.ServerRefused, "addon:a", "tt2"))
        assertTrue(streak.record(PlayerErrorCause.ServerRefused, "addon:b", "tt2"))
        assertFalse(streak.record(PlayerErrorCause.ServerRefused, "addon:b", "tt1"))
    }

    @Test
    fun sendComesBackAfterThreeDifferentSourcesInARow() {
        val streak = OutsideFailureStreak()
        assertFalse(streak.record(PlayerErrorCause.ServerRefused, "a"))
        assertFalse(streak.record(PlayerErrorCause.ServerRefused, "a"))
        assertFalse(streak.record(PlayerErrorCause.ServerRefused, "b"))
        assertTrue(streak.record(PlayerErrorCause.ServerRefused, "c"))
    }

    @Test
    fun anotherCauseOrAPlayingSourceStartsAgain() {
        val streak = OutsideFailureStreak()
        streak.record(PlayerErrorCause.ServerRefused, "a")
        streak.record(PlayerErrorCause.ServerRefused, "b")
        assertFalse(streak.record(PlayerErrorCause.Limit, "c"))
        streak.record(PlayerErrorCause.Limit, "d")
        streak.reset()
        assertFalse(streak.record(PlayerErrorCause.Limit, "e"))
    }
}

package com.nuvio.tv.ui.screens.player

import android.content.Context
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import com.nuvio.tv.R
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProvenOutsideSendRuleTest {
    private val context = mockk<Context> {
        every { getString(any()) } returns "text"
        every { getString(any(), *anyVararg()) } returns "text with values"
    }

    private fun card(cause: PlayerErrorCause, proven: Boolean = false) =
        PlayerErrorCard(cause, "t", "m", null, proven = proven)

    @Test
    fun sourceCausesLoseSendUntilThreeSourcesFailTheSameWay() {
        listOf(
            PlayerErrorCause.SlowDelivery,
            PlayerErrorCause.TorrentDead,
            PlayerErrorCause.TorrentSlow,
            PlayerErrorCause.TorrentFewSeeds,
            PlayerErrorCause.EmptyPlaylist,
            PlayerErrorCause.NoRanges,
            PlayerErrorCause.SlowEverywhere,
        ).forEach { cause ->
            val streak = OutsideFailureStreak()
            val failed = card(cause)
            assertFalse(cause.key, failed.applySendRule("addon:a", streak, "tt1", link = "https://a/1").sendAllowed)
            assertFalse(cause.key, failed.applySendRule("addon:b", streak, "tt1", link = "https://b/1").sendAllowed)
            assertTrue(cause.key, failed.applySendRule("addon:c", streak, "tt1", link = "https://c/1").sendAllowed)
        }
    }

    @Test
    fun viewerSideCausesNeverGetSendBack() {
        listOf(
            card(PlayerErrorCause.StorageFull, proven = true),
            card(PlayerErrorCause.BoxTooSlow, proven = true),
            card(PlayerErrorCause.BoxCannotDecode, proven = true),
        ).forEach { failed ->
            val streak = OutsideFailureStreak()
            val last = (1..6).map { failed.applySendRule("addon:$it", streak, "tt1", link = "https://$it/1") }.last()
            assertFalse(failed.cause.key, last.sendAllowed)
            assertEquals(VIEWER_SIDE_COUNTED, last.counted)
        }
    }

    @Test
    fun aViewerSideCardDoesNotCountTowardsASourceStreak() {
        val streak = OutsideFailureStreak()
        HeldFailoverCard.hold("https://a/1", "e", card(PlayerErrorCause.StorageFull, proven = true), streak, "addon:a", "tt1")
        HeldFailoverCard.hold("https://b/1", "e", card(PlayerErrorCause.StorageFull, proven = true), streak, "addon:b", "tt1")
        assertFalse(card(PlayerErrorCause.TorrentDead).applySendRule("addon:c", streak, "tt1", link = "https://c/1").sendAllowed)
    }

    @Test
    fun unprovenSlownessAndDecoderTroubleKeepSend() {
        assertTrue(card(PlayerErrorCause.SourceSlow).applySendRule("addon:a", OutsideFailureStreak()).sendAllowed)
        assertFalse(card(PlayerErrorCause.SourceSlow, proven = true).applySendRule("addon:a", OutsideFailureStreak()).sendAllowed)
        assertTrue(card(PlayerErrorCause.BoxCannotDecode).applySendRule("addon:a", OutsideFailureStreak()).sendAllowed)
        assertTrue(card(PlayerErrorCause.ScreenRate).applySendRule("addon:a", OutsideFailureStreak()).sendAllowed)
    }

    @Test
    fun aSilentOrUnreachableServerGetsSendBackAfterThreeSources() {
        listOf(PlayerErrorCause.ServerSilent, PlayerErrorCause.ServerUnreachable).forEach { cause ->
            val streak = OutsideFailureStreak()
            assertFalse(card(cause).applySendRule("addon:a", streak, "tt1").sendAllowed)
            assertFalse(card(cause).applySendRule("addon:b", streak, "tt1").sendAllowed)
            assertTrue(card(cause).applySendRule("addon:c", streak, "tt1").sendAllowed)
        }
    }

    @Test
    fun theStartCardIsProvenOnlyBelowHalfTheFilmRate() {
        val film = 8_000_000L
        val halfOrLess = slowSourceCard(context, bytesLoaded = 4_000_000L, elapsedMs = 20_000L, filmBitsPerSecond = film, source = "S")
        assertTrue(halfOrLess.proven)
        val nearly = slowSourceCard(context, bytesLoaded = 15_000_000L, elapsedMs = 20_000L, filmBitsPerSecond = film, source = "S")
        assertFalse(nearly.proven)
        assertTrue(nearly.applySendRule("addon:a", OutsideFailureStreak()).sendAllowed)
        val ownEngine = slowSourceCard(context, 4_000_000L, 20_000L, film, "S", ownEngine = true)
        assertFalse("Arc's own Usenet or torrent engine proves nothing about the source", ownEngine.proven)
    }

    @Test
    fun a509IsALimitAndLosesSend() {
        val card = httpErrorCard(context, 509, "Source")!!
        assertEquals(PlayerErrorCause.Limit, card.cause)
        assertEquals(HttpCardText.Bandwidth, httpCardText(509))
        assertFalse(card.applySendRule("addon:a", OutsideFailureStreak()).sendAllowed)
        assertFalse(OutsideFailureStreak.blocksSend(PlayerErrorCause.ServerRefused, 503))
    }

    @Test
    fun a429NamesHowLongTheServiceAskedToWait() {
        val card = httpErrorCard(context, 429, "Source", retryAfterSeconds = 1859L)!!
        assertEquals("Source · HTTP 429 · Retry-After 31 min", card.facts)
        assertEquals("Source · HTTP 429", httpErrorCard(context, 429, "Source")!!.facts)
        assertEquals("Source · HTTP 503", httpErrorCard(context, 503, "Source", retryAfterSeconds = 60L)!!.facts)
    }

    @Test
    fun theDecoderCardNamesARareProfile() {
        val format = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265).setCodecs("hvc1.4.10.L153.B0")
            .setWidth(1920).setHeight(1080).build()
        val card = boxCannotDecodeCard(context, format, "Source", fromWatchdog = true, proven = true)
        assertEquals("Source · 1920 × 1080 · HEVC Range Extensions", card.facts)
        assertTrue(card.viewerSide())
        val tenBit = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).setCodecs("avc1.6E0028")
            .setWidth(1920).setHeight(1080).build()
        assertEquals("Source · 1920 × 1080 · H.264 10-bit", boxCannotDecodeCard(context, tenBit, "Source", fromWatchdog = true).facts)
    }

    /** Arc's own torrent cache or downloads may fill the storage: unless Arc's share is small, Send stays. */
    @Test
    fun fullStorageIsTheBoxsOnlyWhenArcHoldsLittle() {
        assertTrue(storageFullCard(context, boxFull = false).applySendRule("addon:a", OutsideFailureStreak()).sendAllowed)
        assertFalse(storageFullCard(context, boxFull = true).applySendRule("addon:a", OutsideFailureStreak()).sendAllowed)
    }

    @Test
    fun neutralCardsNeverSayTheSourceIsNotWorking() {
        assertTrue(card(PlayerErrorCause.SlowDelivery).blockedHintIsNeutral())
        assertTrue(card(PlayerErrorCause.TorrentSlow).blockedHintIsNeutral())
        assertTrue(card(PlayerErrorCause.StorageFull, proven = true).blockedHintIsNeutral())
        assertTrue(card(PlayerErrorCause.SlowEverywhere).blockedHintIsNeutral())
        assertFalse(card(PlayerErrorCause.TorrentDead).blockedHintIsNeutral())
        assertFalse(card(PlayerErrorCause.Limit).blockedHintIsNeutral())
    }

    /** Report 1218: a notice, not a block, when the screen has no rate for the film. */
    @Test
    fun aScreenRateCardKeepsSendWithItsOwnNotice() {
        assertEquals(R.string.report_check_hint_screen_rate, card(PlayerErrorCause.ScreenRate).checkHintRes())
        assertEquals(R.string.report_check_hint, card(PlayerErrorCause.SlowDelivery).checkHintRes())
        assertEquals(
            R.string.report_check_blocked_hint,
            card(PlayerErrorCause.ScreenRate).copy(sendAllowed = false).checkHintRes()
        )
    }
}

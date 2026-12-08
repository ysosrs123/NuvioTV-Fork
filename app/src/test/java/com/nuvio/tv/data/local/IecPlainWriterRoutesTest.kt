package com.nuvio.tv.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IecPlainWriterRoutesTest {

    private val day = 24L * 60 * 60 * 1000
    private val now = 1_800_000_000_000L
    private val fw = "formuler/z11promax:11/RP1A/1:user/release-keys"
    private val route = "type:hdmi|name:z11 pro max"

    private fun live(entries: Set<String>, fingerprint: String = fw, nowMs: Long = now, version: Int = 1678) =
        liveIecPlainWriterEntries(entries, fingerprint, nowMs, version).mapNotNull { iecPlainWriterRouteOf(it) }

    @Test
    fun savedRoute_staysOnTheSameFirmwareAndBuild() {
        val saved = withIecPlainWriterRoute(emptySet(), route, fw, now, 1678)
        assertEquals(listOf(route), live(saved, nowMs = now + 13 * day))
    }

    @Test
    fun savedRoute_runsOutAfterFourteenDaysAFirmwareUpdateOrAnAppUpdate() {
        val saved = withIecPlainWriterRoute(emptySet(), route, fw, now, 1678)
        assertTrue(live(saved, nowMs = now + 15 * day).isEmpty())
        assertTrue(live(saved, fingerprint = "formuler/z11promax:11/RP1A/2:user/release-keys").isEmpty())
        assertTrue(live(saved, version = 1690).isEmpty())
    }

    @Test
    fun oldOrBrokenEntries_areDropped() {
        assertTrue(live(setOf(route, "x;y;$fw;$route", "")).isEmpty())
    }

    @Test
    fun savingAgain_replacesTheRouteAndKeepsTheNewestEight() {
        var saved = emptySet<String>()
        for (i in 0 until 10) saved = withIecPlainWriterRoute(saved, "type:hdmi|name:r$i", fw, now + i, 1678)
        saved = withIecPlainWriterRoute(saved, "type:hdmi|name:r5", fw, now + 20, 1678)

        val routes = live(saved, nowMs = now + 30)
        assertEquals(IEC_PLAIN_WRITER_ROUTES_KEPT, routes.size)
        assertEquals(1, routes.count { it == "type:hdmi|name:r5" })
        assertTrue("type:hdmi|name:r1" !in routes)
        assertTrue("type:hdmi|name:r9" in routes)
    }
}

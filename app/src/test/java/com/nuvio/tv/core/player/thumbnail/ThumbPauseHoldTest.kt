package com.nuvio.tv.core.player.thumbnail

import com.nuvio.tv.data.repository.PlaybackReportLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbPauseHoldTest {

    @Test
    fun `a playing film's decode stays under the buffer ceiling, a held pause may use the room up to the hard spare`() {
        assertEquals(3_300L, MemoryGovernor.addressSpaceCeilingFor(loadingHeld = false, softCeilingMb = 3_300L, limitMb = 4_096L))
        assertEquals(3_796L, MemoryGovernor.addressSpaceCeilingFor(loadingHeld = true, softCeilingMb = 3_300L, limitMb = 4_096L))
        assertEquals(2_772L, MemoryGovernor.addressSpaceCeilingFor(loadingHeld = true, softCeilingMb = 2_560L, limitMb = 3_072L))
        assertEquals(1_800L, MemoryGovernor.addressSpaceCeilingFor(loadingHeld = true, softCeilingMb = 1_800L, limitMb = 2_000L))
    }

    @Test
    fun `the inbox 838 case fits once the pause holds loading`() {
        val vm = 3_250L
        val charge = DecodeTier.SW_4K.addressSpaceMb.toLong()
        assertTrue(vm + charge > MemoryGovernor.addressSpaceCeilingFor(false, 3_300L, 4_096L))
        assertFalse(vm + charge > MemoryGovernor.addressSpaceCeilingFor(true, 3_300L, 4_096L))
    }

    @Test
    fun `a held pause funds a decode only for a 32-bit app on a box that is not low-RAM`() {
        assertTrue(MemoryGovernor.pausedHoldFunds(lowRam = false, is64Bit = false))
        assertFalse(MemoryGovernor.pausedHoldFunds(lowRam = true, is64Bit = false))
        assertFalse(MemoryGovernor.pausedHoldFunds(lowRam = false, is64Bit = true))
        val mem = MemoryGovernor.Meminfo(availableMb = 300L, swapTotalMb = 0L, swapFreeMb = 0L)
        assertFalse(MemoryGovernor.decodeVerdict(mem, DecodeTier.SW_4K.rssMb.toLong(), funded = false, lowRam = false).allowed)
        assertTrue(MemoryGovernor.decodeVerdict(mem, DecodeTier.SW_4K.rssMb.toLong(), funded = true, lowRam = false).allowed)
    }

    @Test
    fun `nothing stored and memory refusing every decode for a while hides the 0 percent chip and the empty frame`() {
        val span = MEMORY_HELD_SPAN_MS
        assertEquals(0, thumbProgressPercent(done = 0, total = 45, refusedRun = MEMORY_HELD_REFUSALS - 1, refusingForMs = span))
        assertEquals(0, thumbProgressPercent(done = 0, total = 45, refusedRun = MEMORY_HELD_REFUSALS, refusingForMs = span - 1))
        assertNull(thumbProgressPercent(done = 0, total = 45, refusedRun = MEMORY_HELD_REFUSALS, refusingForMs = span))
        assertEquals(8, thumbProgressPercent(done = 4, total = 45, refusedRun = 10, refusingForMs = span))
        assertEquals(99, thumbProgressPercent(done = 45, total = 45, refusedRun = 0, refusingForMs = 0))
        assertNull(thumbProgressPercent(done = 3, total = 0, refusedRun = 0, refusingForMs = 0))
        assertFalse(heldForMemory(nothingStored = false, refusedRun = 50, refusingForMs = span))
    }

    @Test
    fun `refusals in a quick burst do not hide, a decode that starts starts the count again`() {
        val r = MemoryRefusals()
        repeat(5) { r.refused(nowMs = 1_000L + it * 100L) }
        assertFalse(r.held(nothingStored = true, nowMs = 1_500L))
        assertTrue(r.held(nothingStored = true, nowMs = 1_000L + MEMORY_HELD_SPAN_MS))
        assertNull(r.progress(done = 0, total = 45, nowMs = 1_000L + MEMORY_HELD_SPAN_MS))
        r.reset()
        assertFalse(r.held(nothingStored = true, nowMs = 1_000L + MEMORY_HELD_SPAN_MS))
        repeat(3) { r.refused(nowMs = 50_000L + it) }
        assertFalse(r.held(nothingStored = true, nowMs = 50_000L + MEMORY_HELD_SPAN_MS - 1))
    }

    @Test
    fun `the refusal that makes the run held says so once, so the paused chip is read again`() {
        val r = MemoryRefusals()
        assertFalse(r.refused(nowMs = 0L))
        assertFalse(r.refused(nowMs = 5_000L))
        assertTrue(r.refused(nowMs = MEMORY_HELD_SPAN_MS))
        assertFalse(r.refused(nowMs = MEMORY_HELD_SPAN_MS + 5_000L))
        assertNull(r.progress(done = 0, total = 135, nowMs = MEMORY_HELD_SPAN_MS + 5_000L))
    }

    @Test
    fun `a short seek keeps the hold while memory still refuses, a quiet minute lets the next scrub try again`() {
        val r = MemoryRefusals()
        repeat(4) { r.refused(nowMs = it * 5_000L) }
        val last = 15_000L
        r.newScrub(nowMs = last + 2_000L)
        assertTrue(r.held(nothingStored = true, nowMs = last + 2_000L))
        r.newScrub(nowMs = last + MEMORY_HELD_FORGET_MS)
        assertFalse(r.held(nothingStored = true, nowMs = last + MEMORY_HELD_FORGET_MS))
        assertEquals(0, r.progress(done = 0, total = 135, nowMs = last + MEMORY_HELD_FORGET_MS))
    }

    @Test
    fun `both decode checks give a held pause the same address space room`() {
        val vm = 3_250L
        listOf(DecodeTier.SW_4K, DecodeTier.SW_UP_TO_1080P).forEach { tier ->
            val charge = tier.addressSpaceMb.toLong()
            assertTrue(vm + charge <= MemoryGovernor.addressSpaceCeilingFor(true, 3_300L, 4_096L))
        }
    }

    @Test
    fun `a report keeps the lines that say why thumbnails wait`() {
        val kept = PlaybackReportLog.keep(
            listOf(
                "12-04 21:17:01.100 I/SeekThumbnails( 4321): 4K session: strongBox=false lowRam=false",
                "12-04 21:17:02.100 D/SeekThumbnails( 4321): slot=40 P2 deferred (x6): 32-bit address space 3250 MB + 85 > 3300",
                "12-04 21:17:03.100 D/SeekThumbnails( 4321): 4K pause cap on: 60 MB (wanted 60) of 150 MB read-ahead",
                "12-04 21:17:04.100 D/SeekThumbnails( 4321): 4K-E reserve off: no picture in 60 s with the room reserved",
                "12-04 21:17:05.100 D/SeekThumbnails( 4321): slot=41 P2 kf@2460000ms",
                "12-04 21:17:06.100 I/BufferMemory( 4321): BUFFER_MEMORY: budget grew to 444 MB (built 203, box 512) availMb=470 thresholdMb=120 swapFreeMb=0",
                "12-04 21:17:07.100 I/BufferMemory( 4321): BUFFER_MEMORY: address space usedMb=3290 ceilingMb=3300 reusableMb=0 roomCapMb=314 budgetMb=444 freedMb=0"
            )
        )
        assertEquals(6, kept.size)
        assertTrue(kept.none { "kf@" in it })
    }
}

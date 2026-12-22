package com.nuvio.tv.core.player.thumbnail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbContainersTest {
    private fun stream(packet: Int, syncAt: Int, packets: Int = 24) =
        ByteArray(packet * packets).also { b -> for (i in 0 until packets) b[i * packet + syncAt] = 0x47 }

    @Test fun namesBluRayAndPlainTransportStreams() {
        assertEquals("m2ts", ThumbContainers.describe(stream(192, 4)))
        assertEquals("MPEG-TS", ThumbContainers.describe(stream(188, 0)))
    }

    @Test fun anythingElseIsNotNamed() {
        assertNull(ThumbContainers.describe(ByteArray(8192)))
        assertNull(ThumbContainers.describe(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())))
        assertNull(ThumbContainers.describe(stream(188, 0, packets = 3)))
    }
}

class PausedLightVerdictTest {
    private val swapRefused = GovernorVerdict(false, "SwapFree 20 MB < 64", 20L)
    private val pausedBox = MemoryGovernor.Meminfo(availableMb = 420, swapTotalMb = 800, swapFreeMb = 20)

    @Test fun aPausedFilmsSwapDoesNotHoldAnHdDecodeWithRoomLeft() {
        assertTrue(MemoryGovernor.pausedLightVerdict(swapRefused, pausedBox, DecodeTier.SW_UP_TO_1080P, 100).allowed)
    }

    @Test fun notFor4KNorWithoutRoomNorForOtherRefusals() {
        assertFalse(MemoryGovernor.pausedLightVerdict(swapRefused, pausedBox, DecodeTier.SW_4K, 100).allowed)
        assertFalse(MemoryGovernor.pausedLightVerdict(swapRefused, MemoryGovernor.Meminfo(300, 800, 20),
            DecodeTier.SW_UP_TO_1080P, 100).allowed)
        val floor = GovernorVerdict(false, "MemAvailable below the floor")
        assertFalse(MemoryGovernor.pausedLightVerdict(floor, pausedBox, DecodeTier.SW_UP_TO_1080P, 0).allowed)
    }
}

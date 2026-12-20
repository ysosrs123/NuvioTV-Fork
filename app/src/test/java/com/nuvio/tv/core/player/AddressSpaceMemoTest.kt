package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Test

class AddressSpaceMemoTest {
    private val mb = 1024L * 1024L

    @Test
    fun aFilmOpenedAgainReusesWhatTheLastPlayerGaveBack() {
        val memo = AddressSpaceMemo()
        // First player: 790 MB held at 3390 MB of address space.
        assertEquals(0L, memo.reusableBytes(790 * mb, 3390))
        // Player closed and a new one opened: nothing held yet, the address space only fell to 3280 MB.
        assertEquals(680 * mb, memo.reusableBytes(0L, 3280))
        // As the new buffer fills the kept range, the address space stays put and the room shrinks with it.
        assertEquals(380 * mb, memo.reusableBytes(300 * mb, 3280))
    }

    @Test
    fun whatTheAddressSpaceReallyReturnedIsNotCounted() {
        val memo = AddressSpaceMemo()
        memo.reusableBytes(790 * mb, 3390)
        // Everything given back to the system: nothing left to reuse.
        assertEquals(0L, memo.reusableBytes(0L, 2600))
    }

    @Test
    fun growthElsewhereIsNotTakenForKeptRoom() {
        val memo = AddressSpaceMemo()
        memo.reusableBytes(790 * mb, 3390)
        memo.reusableBytes(0L, 2700)
        // Something else grew by 500 MB after the buffer was returned: still only the 100 MB kept then.
        assertEquals(100 * mb, memo.reusableBytes(0L, 3200))
    }
}

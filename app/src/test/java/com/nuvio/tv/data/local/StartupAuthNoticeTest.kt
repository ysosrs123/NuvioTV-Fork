package com.nuvio.tv.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupAuthNoticeTest {
    @Test
    fun theRestoreNoticeStaysLongEnoughToReadOnATv() {
        assertEquals(3_200L, StartupAuthNotice.NUVIO.shownForMs)
        assertEquals(3_200L, StartupAuthNotice.TRAKT.shownForMs)
        assertTrue(StartupAuthNotice.TRAKT_RESTORED.shownForMs >= 8_000L)
        assertTrue(StartupAuthNotice.TRAKT_APP_CHANGED.shownForMs >= 8_000L)
    }
}

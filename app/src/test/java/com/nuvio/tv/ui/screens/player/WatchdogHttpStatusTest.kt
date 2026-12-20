package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchdogHttpStatusTest {

    @Test
    fun aRefusalStillFailingNamesTheServer() {
        assertEquals(503, watchdogHttpStatus(503, loadStillFailing = true))
    }

    @Test
    fun aRefusalTheLoaderGotPastIsNotTheCause() {
        assertNull(watchdogHttpStatus(503, loadStillFailing = false))
    }

    @Test
    fun noRefusalNoStatus() {
        assertNull(watchdogHttpStatus(null, loadStillFailing = true))
    }
}

package com.nuvio.tv.ui.screens.settings

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsSearchShelfTest {
    @Test fun `the words are read once and are there at once the next time`() = runTest {
        val shelf = SettingsSearchShelf<String>()
        var reads = 0
        val on = StandardTestDispatcher(testScheduler)
        assertNull(shelf.find(listOf("en")))
        repeat(2) { assertEquals(listOf("Sound"), shelf.make(listOf("en"), on) { reads++; listOf("Sound") }) }
        assertEquals(1, reads)
        assertEquals(listOf("Sound"), shelf.find(listOf("en")))
    }

    @Test fun `another language or other settings in reach are read anew`() = runTest {
        val shelf = SettingsSearchShelf<String>()
        val on = StandardTestDispatcher(testScheduler)
        shelf.make(listOf("en"), on) { listOf("Sound") }
        assertNull(shelf.find(listOf("de")))
        assertEquals(listOf("Ton"), shelf.make(listOf("de"), on) { listOf("Ton") })
        assertNull(shelf.find(listOf("en")))
    }
}

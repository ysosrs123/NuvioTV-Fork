package com.nuvio.tv.ui.v2

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AppWideValueTest {

    @Test
    fun `a snapshot state made after a snapshot was taken cannot be read there`() {
        val earlier = Snapshot.takeSnapshot()
        try {
            val plain = mutableStateOf(1)
            assertThrows(IllegalStateException::class.java) { earlier.enter { plain.value } }
        } finally {
            earlier.dispose()
        }
    }

    @Test
    fun `an app-wide value made after a snapshot was taken can be read there`() {
        val earlier = Snapshot.takeSnapshot()
        try {
            val safe = AppWideValue(2)
            assertEquals(2, earlier.enter { safe.value })
        } finally {
            earlier.dispose()
        }
    }

    @Test
    fun `a change made inside a composition snapshot that started first is kept`() {
        val composing = Snapshot.takeMutableSnapshot()
        try {
            val safe = AppWideValue(0)
            composing.enter { safe.update { it + 1 } }
            composing.apply().check()
            assertEquals(1, safe.value)
        } finally {
            composing.dispose()
        }
    }

    @Test
    fun `counting up and down from several places ends where it started`() {
        val players = AppWideValue(0)
        repeat(3) { players.update { it + 1 } }
        repeat(3) { players.update { it - 1 } }
        assertEquals(0, players.value)
    }
}

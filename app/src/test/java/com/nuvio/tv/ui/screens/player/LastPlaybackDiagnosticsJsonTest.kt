package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.player.LastPlaybackDiagnostics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LastPlaybackDiagnosticsJsonTest {

    @Test
    fun conversionCountsPerModeSurviveTheRoundTrip() {
        val saved = LastPlaybackDiagnostics(dv7RpuDrops = 3, dvRpusByMode = "1:14,2:1200", result = "Played")
        val restored = LastPlaybackDiagnostics.fromJson(saved.toJson())
        assertEquals("1:14,2:1200", restored.dvRpusByMode)
        assertEquals(3, restored.dv7RpuDrops)
        assertEquals(saved, restored)
    }

    @Test
    fun noConversionCountsStayNull() {
        assertNull(LastPlaybackDiagnostics.fromJson(LastPlaybackDiagnostics().toJson()).dvRpusByMode)
    }

    @Test
    fun aRecordSavedBeforeTheFieldExistedStillParses() {
        val old = LastPlaybackDiagnostics.fromJson("""{"dv7RpuDrops":2,"dvSourceProfile":"7","result":"Played"}""")
        assertNull(old.dvRpusByMode)
        assertEquals(2, old.dv7RpuDrops)
        assertEquals("7", old.dvSourceProfile)
        assertEquals("Played", old.result)
    }
}

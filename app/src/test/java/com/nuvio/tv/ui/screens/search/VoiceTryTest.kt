package com.nuvio.tv.ui.screens.search

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTryTest {
    @Test
    fun aTryThatHeardNothingSaysSo() {
        val voice = VoiceTry()
        voice.start(1_000L)
        voice.ready()
        voice.rms(-2f)
        voice.rms(1.25f)
        voice.rms(0f)
        assertEquals(
            "Voice try: error 7 after 2010 ms, ready yes, speech heard no, peak level 1.3 dB, partial results 0",
            voice.line("error 7", 3_010L)
        )
    }

    @Test
    fun aNewTryStartsClean() {
        val voice = VoiceTry()
        voice.start(1_000L)
        voice.speech()
        voice.partial()
        voice.rms(5f)
        voice.start(5_000L)
        assertEquals(
            "Voice try: result 2 words after 500 ms, ready no, speech heard no, peak level none, partial results 0",
            voice.line("result 2 words", 5_500L)
        )
    }
}

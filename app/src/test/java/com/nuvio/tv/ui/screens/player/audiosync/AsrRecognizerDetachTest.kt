package com.nuvio.tv.ui.screens.player.audiosync

import com.nuvio.tv.ui.screens.player.audiosync.asr.AsrSyncEngine
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AsrRecognizerDetachTest {

    private val cues = List(30) { line -> Triple(20_000L + line * 3_000L, 21_500L + line * 3_000L, "word$line other$line") }

    private fun segment(frame: Int) = FloatArray(SileroVad.CHUNK_SAMPLES * 10) { frame.toFloat() }

    @Test
    fun detachingWithNothingRunningIsImmediate() {
        val engine = AsrSyncEngine(SpeechTimeline(), onLock = {})
        engine.setRecognizer { emptyList() }
        assertTrue(engine.detachRecognizer(0L))
        engine.release()
    }

    @Test
    fun detachingWaitsForTheRecognitionInFlightAndNoneStartsAfterIt() {
        val entered = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val calls = AtomicInteger()
        val engine = AsrSyncEngine(SpeechTimeline(), onLock = {})
        engine.setRecognizer {
            calls.incrementAndGet()
            entered.countDown()
            finish.await(5, TimeUnit.SECONDS)
            emptyList()
        }
        engine.startSession(SubtitleSpeechTrack.fromCues(cues), emptyList())
        engine.expectReferences(60_000L)
        engine.offerSegment(100, segment(100))
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        assertFalse(engine.detachRecognizer(100L), "a recognition is still running with the model")
        finish.countDown()
        assertTrue(engine.detachRecognizer(5_000L))
        engine.offerSegment(200, segment(200))
        Thread.sleep(300)
        engine.release()
        assertEquals(1, calls.get())
    }
}

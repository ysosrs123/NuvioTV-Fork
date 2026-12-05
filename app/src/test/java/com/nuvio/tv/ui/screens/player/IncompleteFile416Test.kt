package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncompleteFile416Test {
    private val link = "https://cdn.example/dl/film.mkv?token=1"
    private val held = 7_127_016_504L
    private val wanted = 82_946_531_157L

    @Test
    fun `a 416 past the length the same server gave is the provider's incomplete copy`() {
        val watch = RefusalWatch()
        watch.onAnswer(206, hadRange = true, nowMs = 1L, url = link, rangeStart = 0L, answerLength = held)
        watch.onAnswer(416, hadRange = true, nowMs = 2L, url = link, rangeStart = wanted)
        val evidence = watch.evidence(3L)
        assertTrue(evidence.pastEnd416)
        assertEquals(held, evidence.serverLength)
        assertEquals(wanted, evidence.requestedStart)
        assertFalse(evidence.rangeless416)
    }

    @Test
    fun `the 416's own total counts as the server's length`() {
        val watch = RefusalWatch()
        val total = RefusalWatch.answerLengthOf(416, "bytes */$held", null)
        watch.onAnswer(416, hadRange = true, nowMs = 1L, url = link, rangeStart = wanted, answerLength = total)
        assertTrue(watch.evidence(2L).pastEnd416)
    }

    @Test
    fun `a 416 inside the length, or with no length known, proves nothing`() {
        val inside = RefusalWatch()
        inside.onAnswer(206, hadRange = true, nowMs = 1L, url = link, rangeStart = 0L, answerLength = held)
        inside.onAnswer(416, hadRange = true, nowMs = 2L, url = link, rangeStart = 1_000L)
        assertFalse(inside.evidence(3L).pastEnd416)

        val unknown = RefusalWatch()
        unknown.onAnswer(416, hadRange = true, nowMs = 1L, url = link, rangeStart = wanted)
        assertFalse(unknown.evidence(2L).pastEnd416)
    }

    @Test
    fun `a length from another link is not used`() {
        val watch = RefusalWatch()
        watch.onAnswer(200, hadRange = false, nowMs = 1L, url = "https://subs.example/a.srt", answerLength = 50_000L)
        watch.onAnswer(416, hadRange = true, nowMs = 2L, url = link, rangeStart = 1_000_000L)
        assertFalse(watch.evidence(3L).pastEnd416)
    }

    @Test
    fun `one 416 inside the file takes the proof away`() {
        val watch = RefusalWatch()
        watch.onAnswer(206, hadRange = true, nowMs = 1L, url = link, rangeStart = 0L, answerLength = held)
        watch.onAnswer(416, hadRange = true, nowMs = 2L, url = link, rangeStart = wanted)
        watch.onAnswer(416, hadRange = true, nowMs = 3L, url = link, rangeStart = 5_000L)
        assertFalse(watch.evidence(4L).pastEnd416)
    }

    @Test
    fun `a new start forgets the lengths`() {
        val watch = RefusalWatch()
        watch.onAnswer(206, hadRange = true, nowMs = 1L, url = link, rangeStart = 0L, answerLength = held)
        watch.reset()
        watch.onAnswer(416, hadRange = true, nowMs = 2L, url = link, rangeStart = wanted)
        assertFalse(watch.evidence(3L).pastEnd416)
    }

    @Test
    fun `range starts and lengths are read from the headers`() {
        assertEquals(82_946_531_157L, RefusalWatch.rangeStartOf("bytes=82946531157-82946793300"))
        assertEquals(500L, RefusalWatch.rangeStartOf("bytes=500-"))
        assertNull(RefusalWatch.rangeStartOf("bytes=-4194304"))
        assertNull(RefusalWatch.rangeStartOf("bytes=0-1,5-9"))
        assertNull(RefusalWatch.rangeStartOf(null))
        assertEquals(held, RefusalWatch.answerLengthOf(206, "bytes 0-262143/$held", "262144"))
        assertEquals(held, RefusalWatch.answerLengthOf(200, null, "$held"))
        assertNull(RefusalWatch.answerLengthOf(206, "bytes 0-262143/*", "262144"))
        assertNull(RefusalWatch.answerLengthOf(404, null, "120"))
    }

    @Test
    fun `the incomplete copy gets its own card and no more tries`() {
        val evidence = RefusalEvidence(pastEnd416 = true, serverLength = held, requestedStart = wanted)
        assertEquals(PlayerErrorCause.ServerRefused, PlayerErrorCauses.forHttpStatus(416, evidence))
        assertEquals(HttpCardText.Incomplete, httpCardText(416, evidence))
        assertEquals("7.1 GB", incompleteFileHeld(evidence))
        assertTrue(isIncompleteFileAnswer(416, evidence))
        assertFalse(isIncompleteFileAnswer(416, RefusalEvidence.NONE))
        assertFalse(isIncompleteFileAnswer(404, evidence))
        assertNull(incompleteFileHeld(RefusalEvidence.NONE))
    }

    @Test
    fun `a box's own server never gets the incomplete card`() {
        val evidence = RefusalEvidence(pastEnd416 = true, serverLength = held, requestedStart = wanted)
            .forStream(ownAddress = true, serverOrLive = false)
        assertFalse(evidence.pastEnd416)
        assertNull(PlayerErrorCauses.forHttpStatus(416, evidence))
    }

    @Test
    fun `a 416 exactly at the end is not proof`() {
        val watch = RefusalWatch()
        watch.onAnswer(206, hadRange = true, nowMs = 1L, url = link, rangeStart = 0L, answerLength = held)
        watch.onAnswer(416, hadRange = true, nowMs = 2L, url = link, rangeStart = held)
        assertFalse(watch.evidence(3L).pastEnd416)
    }

    @Test
    fun `the engines on this box are never judged by their current size`() {
        val local = "http://127.0.0.1:8090/usenet/film.mkv"
        val watch = RefusalWatch()
        watch.onAnswer(206, hadRange = true, nowMs = 1L, url = local, rangeStart = 0L, answerLength = 1_000_000L)
        watch.onAnswer(416, hadRange = true, nowMs = 2L, url = local, rangeStart = 5_000_000L,
            answerLength = RefusalWatch.answerLengthOf(416, "bytes */1000000", null))
        assertFalse(watch.evidence(3L).pastEnd416)
    }

    @Test
    fun `media server and live streams keep growing, so their end is not final`() {
        val watch = RefusalWatch()
        watch.onAnswer(206, hadRange = true, nowMs = 1L, url = link, rangeStart = 0L, answerLength = held)
        watch.onAnswer(416, hadRange = true, nowMs = 2L, url = link, rangeStart = wanted)
        watch.growingSource = true
        assertFalse(watch.evidence(3L).pastEnd416)
        watch.growingSource = false
        val evidence = watch.evidence(4L)
        assertTrue(evidence.pastEnd416)
        assertFalse(evidence.forStream(ownAddress = false, serverOrLive = true).pastEnd416)
        watch.growingSource = true
        watch.reset()
        assertFalse(watch.growingSource)
    }

    @Test
    fun `the loader stops retrying only a 416 past a remote copy's end`() {
        val evidence = RefusalEvidence(pastEnd416 = true, serverLength = held, requestedStart = wanted)
        assertTrue(RefusalWatch.loaderStopsOn416(416, link, evidence))
        assertFalse(RefusalWatch.loaderStopsOn416(416, "http://127.0.0.1:8090/x", evidence))
        assertFalse(RefusalWatch.loaderStopsOn416(416, "http://localhost:8090/x", evidence))
        assertFalse(RefusalWatch.loaderStopsOn416(416, link, RefusalEvidence.NONE))
        assertFalse(RefusalWatch.loaderStopsOn416(404, link, evidence))
    }

    @Test
    fun `without the provider's size the card stays the general one`() {
        assertEquals(HttpCardText.Fault, httpCardText(416, RefusalEvidence(pastEnd416 = true)))
    }
    @Test
    fun `before the first frame a 416 in the last bytes is a copy cut short`() {
        val length = 22_852_786_108L
        val tail = 22_852_714_945L
        var shown = false
        val watch = RefusalWatch(firstFrameShown = { shown })
        watch.onAnswer(206, hadRange = true, nowMs = 1L, url = link, rangeStart = 0L, answerLength = length)
        watch.onAnswer(416, hadRange = true, nowMs = 2L, url = link, rangeStart = tail)
        val evidence = watch.evidence(3L)
        assertTrue(evidence.pastEnd416)
        assertEquals(tail, evidence.requestedStart)
        assertTrue(isIncompleteFileAnswer(416, evidence))
        assertEquals(PlayerErrorCauses.sizeText(tail), incompleteFileHeld(evidence))

        shown = true
        val playing = RefusalWatch(firstFrameShown = { shown })
        playing.onAnswer(206, hadRange = true, nowMs = 1L, url = link, rangeStart = 0L, answerLength = length)
        playing.onAnswer(416, hadRange = true, nowMs = 2L, url = link, rangeStart = tail)
        assertFalse(playing.evidence(3L).pastEnd416)
    }

    @Test
    fun `near the end means the last 8 MB of a file larger than that`() {
        val mb = 1024L * 1024L
        assertTrue(RefusalWatch.startsNearEnd(held - 8 * mb, held))
        assertTrue(RefusalWatch.startsNearEnd(held - 1L, held))
        assertFalse(RefusalWatch.startsNearEnd(held - 8 * mb - 1L, held))
        assertFalse(RefusalWatch.startsNearEnd(held, held))
        assertFalse(RefusalWatch.startsNearEnd(1_000L, 4 * mb))
        assertFalse(RefusalWatch.startsNearEnd(null, held))
        assertFalse(RefusalWatch.startsNearEnd(held - 1L, null))
    }

    @Test
    fun `a 416 deeper inside the file still proves nothing before the first frame`() {
        val watch = RefusalWatch(firstFrameShown = { false })
        watch.onAnswer(206, hadRange = true, nowMs = 1L, url = link, rangeStart = 0L, answerLength = held)
        watch.onAnswer(416, hadRange = true, nowMs = 2L, url = link, rangeStart = held / 2)
        assertFalse(watch.evidence(3L).pastEnd416)
    }

    @Test
    fun `a direct-play file on a media server has a fixed end`() {
        val evidence = RefusalEvidence(
            quietLongPause = true,
            answeredBefore = true,
            pastEnd416 = true,
            serverLength = held,
            requestedStart = wanted
        )
        val directPlay = evidence.forStream(ownAddress = false, serverOrLive = true, growing = false)
        assertTrue(directPlay.pastEnd416)
        assertEquals(held, directPlay.serverLength)
        assertFalse(directPlay.quietLongPause)
        assertFalse(directPlay.answeredBefore)
        assertFalse(evidence.forStream(ownAddress = false, serverOrLive = true, growing = true).pastEnd416)
        assertEquals("7.1 GB", incompleteFileHeld(directPlay))
    }
    @Test
    fun `a media server file counts as cut only while the start reads its index`() {
        var shown = false
        val watch = RefusalWatch(firstFrameShown = { shown })
        watch.endFixedUntilFirstFrame = true
        watch.onAnswer(206, hadRange = true, nowMs = 1L, url = link, rangeStart = 0L, answerLength = held)
        watch.onAnswer(416, hadRange = true, nowMs = 2L, url = link, rangeStart = wanted)
        assertTrue(watch.evidence(3L).pastEnd416)

        shown = true
        val recording = RefusalWatch(firstFrameShown = { shown })
        recording.endFixedUntilFirstFrame = true
        recording.onAnswer(206, hadRange = true, nowMs = 1L, url = link, rangeStart = 0L, answerLength = held)
        recording.onAnswer(416, hadRange = true, nowMs = 2L, url = link, rangeStart = wanted)
        assertFalse(recording.evidence(3L).pastEnd416)
        recording.reset()
        assertFalse(recording.endFixedUntilFirstFrame)
    }
}

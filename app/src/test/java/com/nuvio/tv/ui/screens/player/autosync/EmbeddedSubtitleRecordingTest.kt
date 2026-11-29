package com.nuvio.tv.ui.screens.player.autosync

import androidx.media3.extractor.ExtractorsFactory
import com.nuvio.tv.ui.screens.player.SubtitleSyncCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedSubtitleRecordingTest {
    @Test
    fun stoppingDropsTheLinesCollectedSoFar() {
        val source = "https://host/recording-test/stopped.mkv"
        EmbeddedSubtitleRecording.resume(source)
        EmbeddedSubtitleCueStore.reset(source)
        recordCues(source)
        assertEquals(1, EmbeddedSubtitleCueStore.candidateTracks(source, "en").size)

        EmbeddedSubtitleRecording.stop(source)

        assertTrue(EmbeddedSubtitleRecording.isStopped(source))
        assertTrue(EmbeddedSubtitleCueStore.candidateTracks(source, "en").isEmpty())
    }

    @Test
    fun openingTheStreamAgainCollectsAgain() {
        val source = "https://host/recording-test/reopened.mkv"
        EmbeddedSubtitleRecording.stop(source)

        AutoSyncExtractorsFactory(ExtractorsFactory { emptyArray() }, source)

        assertFalse(EmbeddedSubtitleRecording.isStopped(source))
    }

    @Test
    fun onlyTheNewestStoppedStreamsAreRemembered() {
        val sources = (0 until 6).map { "https://host/recording-test/many-$it.mkv" }

        sources.forEach(EmbeddedSubtitleRecording::stop)

        assertFalse(EmbeddedSubtitleRecording.isStopped(sources.first()))
        assertTrue(EmbeddedSubtitleRecording.isStopped(sources.last()))
    }

    private fun recordCues(source: String) {
        repeat(3) { index ->
            EmbeddedSubtitleCueStore.record(
                sourceKey = source,
                trackKey = "media3:1",
                language = "en",
                label = null,
                selectionFlags = 0,
                roleFlags = 0,
                cue = SubtitleSyncCue(
                    startTimeMs = index * 2_000L,
                    endTimeMs = index * 2_000L + 1_000L,
                    text = "Line $index",
                ),
            )
        }
    }
}

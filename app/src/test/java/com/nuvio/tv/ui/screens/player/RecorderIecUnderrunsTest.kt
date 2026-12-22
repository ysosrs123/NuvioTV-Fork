package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.report.RECORDER_UNKNOWN
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecorderIecUnderrunsTest {

    private val queued = ArrayList<Runnable>()
    private var key: Int? = 1
    private var count = 4

    private val reads = NativeAudioReads(
        trackKey = { key },
        read = { count to null },
        run = { queued += it }
    )

    @Test
    fun `off the passthrough path there is no reading and no read starts`() {
        assertNull(recorderIecUnderruns(iecActive = false, reads = reads))
        assertTrue(queued.isEmpty())
    }

    @Test
    fun `the first sample is unmeasured until the queued read has run`() {
        assertEquals(RECORDER_UNKNOWN, recorderIecUnderruns(iecActive = true, reads = reads))
        assertEquals(1, queued.size)

        queued.removeAt(0).run()

        assertEquals(4, recorderIecUnderruns(iecActive = true, reads = reads))
    }

    @Test
    fun `a count from the previous track is not reported for the new one`() {
        recorderIecUnderruns(iecActive = true, reads = reads)
        queued.removeAt(0).run()
        key = 2

        assertEquals(RECORDER_UNKNOWN, recorderIecUnderruns(iecActive = true, reads = reads))
    }

    @Test
    fun `the sink reads the native underrun count only inside a background read`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val dir = File(root, "com/nuvio/tv/ui/screens/player")
        val sink = File(dir, "PlaybackSpeedAwareAudioSink.kt").readText()

        assertTrue(sink.contains("fun iecUnderruns(): Int? = recorderIecUnderruns(monitor.iecActive(), recorderReads)"))

        val call = Regex("""nativeAudioTrackUnderrunCount\(\)""")
        dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            file.readLines().forEach { line ->
                if (!call.containsMatchIn(line)) return@forEach
                val allowed = line.contains("fun nativeAudioTrackUnderrunCount") ||
                    line.trimStart().startsWith("read = {")
                assertTrue("${file.name}: $line", allowed)
            }
        }
        assertFalse(sink.contains("fun nativeAudioTrackUnderrunCount"))
    }
}

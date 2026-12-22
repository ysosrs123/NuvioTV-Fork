package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvDisplayPacingTest {

    @Test
    fun `a matched film rate is paced to the mode rate`() {
        val pacing = MpvAfrPacing.decide(displayHz = 23.976025f, filmFps = 23.976f, property = null)
        assertEquals(23.976025, pacing!!.displayFps, 0.0001)
        assertEquals("23.976025", MpvAfrPacing.displayFpsOverride(pacing))
    }

    @Test
    fun `whole multiples of the film rate count as a match`() {
        assertNotNull(MpvAfrPacing.decide(50f, 25f, null))
        assertNotNull(MpvAfrPacing.decide(59.94f, 29.97f, null))
        assertNotNull(MpvAfrPacing.decide(24f, 23.976f, null))
    }

    @Test
    fun `no frame rate matching for this film keeps the old timing`() {
        assertNull(MpvAfrPacing.decide(0f, 23.976f, null))
        assertNull(MpvAfrPacing.decide(23.976f, 0f, null))
    }

    @Test
    fun `a mode that does not fit the film keeps the old timing`() {
        assertNull(MpvAfrPacing.decide(60f, 23.976f, null))
        assertNull(MpvAfrPacing.decide(24f, 25f, null))
        assertNull(MpvAfrPacing.decide(144f, 23.976f, null))
    }

    @Test
    fun `a retry of the same stream keeps its pacing when the probe comes back empty`() {
        val memory = MpvAfrMemory("https://host/film.mkv", 23.976025f, 23.976f)
        val pacing = MpvAfrPacing.decideForStart(0f, 0f, null, memory, "https://host/film.mkv", screenHz = 23.976025f)
        assertEquals(23.976025, pacing!!.displayFps, 0.0001)
    }

    @Test
    fun `a fresh match wins over the kept one`() {
        val memory = MpvAfrMemory("https://host/film.mkv", 23.976025f, 23.976f)
        val pacing = MpvAfrPacing.decideForStart(50f, 25f, null, memory, "https://host/film.mkv", screenHz = 50f)
        assertEquals(50.0, pacing!!.displayFps, 0.0001)
    }

    @Test
    fun `the kept pacing belongs to its own stream and screen rate`() {
        val memory = MpvAfrMemory("https://host/film.mkv", 23.976025f, 23.976f)
        assertNull(MpvAfrPacing.decideForStart(0f, 0f, null, memory, "https://host/other.mkv", 23.976025f))
        assertNull(MpvAfrPacing.decideForStart(0f, 0f, null, memory, "https://host/film.mkv", 59.94f))
        assertNull(MpvAfrPacing.decideForStart(0f, 0f, null, memory, "https://host/film.mkv", 0f))
        assertNull(MpvAfrPacing.decideForStart(0f, 0f, null, memory, "", 23.976025f))
        assertNull(MpvAfrPacing.decideForStart(0f, 0f, "0", memory, "https://host/film.mkv", 23.976025f))
        assertNull(MpvAfrPacing.decideForStart(0f, 0f, null, null, "https://host/film.mkv", 23.976025f))
    }

    @Test
    fun `the system property turns it off`() {
        assertNull(MpvAfrPacing.decide(23.976f, 23.976f, "0"))
        assertNull(MpvAfrPacing.decide(23.976f, 23.976f, " 0 "))
        assertNotNull(MpvAfrPacing.decide(23.976f, 23.976f, ""))
        assertNotNull(MpvAfrPacing.decide(23.976f, 23.976f, "1"))
    }

    @Test
    fun `sync mode follows the sound output`() {
        val pacing = MpvDisplayPacing(23.976)
        assertEquals("audio", MpvAfrPacing.videoSync(null, null))
        assertEquals("audio", MpvAfrPacing.videoSync(null, "spdif-eac3"))
        assertEquals("display-resample", MpvAfrPacing.videoSync(pacing, null))
        assertEquals("display-resample", MpvAfrPacing.videoSync(pacing, "floatp"))
        assertEquals("display-resample", MpvAfrPacing.videoSync(pacing, "s16"))
        assertEquals("display-vdrop", MpvAfrPacing.videoSync(pacing, "spdif-truehd"))
        assertEquals("0", MpvAfrPacing.displayFpsOverride(null))
    }

    @Test
    fun `timing figures are read from the property cache`() {
        val cache = MpvPropertyCache { 0L }
        cache.put(MpvCachedProperty.VIDEO_SYNC, "display-resample")
        cache.put(MpvCachedProperty.DISPLAY_FPS, 23.976)
        cache.put(MpvCachedProperty.ESTIMATED_DISPLAY_FPS, 59.94)
        cache.put(MpvCachedProperty.ESTIMATED_VF_FPS, 23.976)
        cache.put(MpvCachedProperty.CONTAINER_FPS, 23.976)
        cache.put(MpvCachedProperty.VSYNC_JITTER, 0.01234)
        cache.put(MpvCachedProperty.VSYNC_RATIO, 1.0)
        cache.put(MpvCachedProperty.MISTIMED_FRAME_COUNT, 3L)
        cache.put(MpvCachedProperty.VO_DELAYED_FRAME_COUNT, 1L)
        cache.put(MpvCachedProperty.FRAME_DROP_COUNT, 2L)
        val timing = MpvCachedProperty.frameTiming(cache)
        assertEquals(
            "sync=display-resample display=23.976 measured=59.940 film=23.976 container=23.976 " +
                "jitter=0.0123 ratio=1.000 mistimed=3 delayed=1 dropped=2",
            timing.line()
        )
    }

    @Test
    fun `figures mpv does not give read as dashes`() {
        val cache = MpvPropertyCache { 0L }
        cache.put(MpvCachedProperty.VIDEO_SYNC, "audio")
        cache.put(MpvCachedProperty.DISPLAY_FPS, 0.0)
        assertEquals(
            "sync=audio display=- measured=- film=- container=- jitter=- ratio=- mistimed=- delayed=- dropped=-",
            MpvCachedProperty.frameTiming(cache).line()
        )
    }

    @Test
    fun `every timing property is observed`() {
        listOf(
            "video-sync", "display-fps", "estimated-display-fps", "estimated-vf-fps", "container-fps",
            "vsync-jitter", "vsync-ratio", "mistimed-frame-count", "vo-delayed-frame-count", "frame-drop-count"
        ).forEach { assertTrue(it, it in MpvCachedProperty.all) }
    }

    @Test
    fun `timing lines come after the first seconds of play then every minute`() {
        val log = MpvFrameTimingLog()
        val timing = timing("display-resample")
        assertNull(log.lineDue("a", 0L, playing = true, timing = timing))
        assertNull(log.lineDue("a", 14_000L, playing = true, timing = timing))
        assertNotNull(log.lineDue("a", 15_000L, playing = true, timing = timing))
        assertNull(log.lineDue("a", 30_000L, playing = true, timing = timing))
        assertNotNull(log.lineDue("a", 75_000L, playing = true, timing = timing))
    }

    @Test
    fun `a sync mode change is written at once`() {
        val log = MpvFrameTimingLog()
        log.lineDue("a", 0L, playing = true, timing = timing("display-resample"))
        assertNotNull(log.lineDue("a", 15_000L, playing = true, timing = timing("display-resample")))
        assertNotNull(log.lineDue("a", 16_000L, playing = true, timing = timing("audio")))
    }

    @Test
    fun `paused time and a new stream start the wait over`() {
        val log = MpvFrameTimingLog()
        assertNull(log.lineDue("a", 0L, playing = false, timing = timing("audio")))
        assertNull(log.lineDue("a", 20_000L, playing = true, timing = timing("audio")))
        assertNotNull(log.lineDue("a", 35_000L, playing = true, timing = timing("audio")))
        assertNull(log.lineDue("b", 40_000L, playing = true, timing = timing("audio")))
        assertNotNull(log.lineDue("b", 55_000L, playing = true, timing = timing("audio")))
    }

    private fun timing(sync: String) = MpvFrameTiming(
        videoSync = sync, displayFps = null, estimatedDisplayFps = null, estimatedVfFps = null, containerFps = null,
        vsyncJitter = null, vsyncRatio = null, mistimedFrames = null, delayedFrames = null, droppedFrames = null
    )
}

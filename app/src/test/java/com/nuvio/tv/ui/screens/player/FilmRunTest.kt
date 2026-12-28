package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmRunTest {

    @Test
    fun `standing on the first picture of an HDR film is a wait of its own`() {
        assertEquals(FilmRun.HDR, FilmRun.waitOf("hdr_hold"))
        assertEquals(FilmRun.FRAME_RATE, FilmRun.waitOf("frame_rate_switch"))
    }

    @Test
    fun `the film runs when its position moves, not when the player says it plays`() {
        val run = FilmRun(t0Ms = 1_000L, fromClick = true)
        run.waitBegan(FilmRun.FRAME_RATE, 4_400L)
        run.picture(5_400L)
        run.waitEnded(FilmRun.FRAME_RATE, 6_400L)
        run.waitBegan(FilmRun.SOUND, 6_400L)
        for (now in 6_400L..7_400L step 100L) run.sample(now, 0L, 1f)
        assertFalse(run.done)
        run.waitEnded(FilmRun.SOUND, 7_400L)
        for (now in 7_500L..7_600L step 100L) run.sample(now, now - 7_400L, 1f)
        assertTrue(run.done)
        assertEquals(
            "FILM_RUNNING: from=click pictureMs=4400 runningMs=6400 " +
                "waits=[frame_rate 2000 afterPicture 1000, sound_lead_in 1000 afterPicture 1000]",
            run.line()
        )
    }

    @Test
    fun `a jump to the resume point is not the film running`() {
        val run = FilmRun(0L, fromClick = false)
        run.picture(1_000L)
        run.sample(1_000L, 0L, 1f)
        run.sample(1_100L, 600_000L, 1f)
        run.sample(1_200L, 599_700L, 1f)
        run.sample(1_300L, 599_700L, 1f)
        assertFalse(run.done)
        run.sample(1_400L, 599_800L, 1f)
        run.sample(1_500L, 599_900L, 1f)
        assertEquals("FILM_RUNNING: from=start pictureMs=1000 runningMs=1300 waits=[]", run.line())
    }

    @Test
    fun `a stop in between starts the comparison again`() {
        val run = FilmRun(0L, fromClick = true)
        run.picture(1_000L)
        run.sample(1_000L, 0L, 1f)
        run.sample(1_100L, 100L, 1f)
        run.stoodStill()
        run.sample(3_000L, 150L, 1f)
        assertFalse(run.done)
        run.sample(3_100L, 250L, 1f)
        run.sample(3_200L, 350L, 1f)
        assertEquals(3_000L, run.runningAtMs)
    }

    @Test
    fun `a cushion counts from the hold on, and one of an earlier start not at all`() {
        val run = FilmRun(10_000L, fromClick = true)
        run.waited(FilmRun.CUSHION, 2_000L, 4_000L)
        run.waited(FilmRun.CUSHION, 0L, 0L)
        run.waited(FilmRun.CUSHION, 11_500L, 13_200L)
        run.picture(12_000L)
        run.sample(13_200L, 0L, 1f)
        run.sample(13_400L, 200L, 1f)
        assertEquals(
            "FILM_RUNNING: from=click pictureMs=2000 runningMs=3200 waits=[cushion 1700 afterPicture 1200]",
            run.line()
        )
    }

    @Test
    fun `sound that starts before the first picture waits for the picture`() {
        val run = FilmRun(0L, fromClick = true)
        run.sample(500L, 0L, 1f)
        run.sample(700L, 200L, 1f)
        assertFalse(run.done)
        run.picture(900L)
        assertTrue(run.done)
        assertEquals("FILM_RUNNING: from=click pictureMs=900 runningMs=500 waits=[]", run.line())
    }

    @Test
    fun `the film before, still playing while a link resolves, is not the new one running`() {
        val run = FilmRun(0L, fromClick = false)
        run.sample(100L, 50_000L, 1f)
        run.sample(400L, 50_300L, 1f)
        run.playerBuilt()
        run.picture(3_000L)
        assertFalse(run.done)
        run.sample(3_000L, 50_300L, 1f)
        run.sample(3_300L, 50_600L, 1f)
        assertEquals(3_000L, run.runningAtMs)
    }

    @Test
    fun `only the steps that hold a loaded film back are waits`() {
        assertEquals(FilmRun.FRAME_RATE, FilmRun.waitOf("afr_settle"))
        assertEquals(FilmRun.FRAME_RATE, FilmRun.waitOf("frame_rate_switch"))
        assertEquals(FilmRun.THUMBNAILS, FilmRun.waitOf("thumbnails_hold"))
        assertEquals(null, FilmRun.waitOf("media_source"))
    }
}

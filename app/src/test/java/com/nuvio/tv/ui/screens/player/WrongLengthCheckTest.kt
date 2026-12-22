package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.player.PlaceholderStreamPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WrongLengthCheckTest {

    private val minute = 60_000L

    private fun far(fileMin: Double, episodeMin: Long) =
        PlaceholderStreamPolicy.isFarLongerThanEpisode((fileMin * minute).toLong(), episodeMin * minute)

    @Test
    fun a79MinuteFileForA43MinuteEpisodeIsCalledOut() {
        assertTrue(far(79.0, 43))
    }

    @Test
    fun aDoubleEpisodeIsLeftAlone() {
        assertFalse(far(83.0, 43))
        assertFalse(far(86.0, 43))
        assertFalse(far(89.0, 43))
        assertFalse(far(120.0, 60))
        assertTrue(far(80.0, 43))
        assertTrue(far(91.0, 43))
    }

    @Test
    fun itNeedsBothOnePointSixTimesAnd25MinutesMore() {
        assertFalse(far(68.0, 43))
        assertTrue(far(69.0, 43))
        assertFalse(far(40.0, 22))
        assertFalse(far(54.0, 30))
        assertTrue(far(56.0, 30))
    }

    @Test
    fun aShortRuntimeIsNotJudged() {
        assertFalse(far(60.0, 15))
    }

    @Test
    fun onlyANumberedEpisodeOfASeriesCounts() {
        assertTrue(isEpisode("series", 1, 2))
        assertTrue(isEpisode("anime", 1, 2))
        assertFalse(isEpisode("movie", 1, 2))
        assertFalse(isEpisode("series", null, null))
        assertFalse(isEpisode(null, 1, 2))
    }
}

package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Meta
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MetaFetchRetryTest {
    private fun meta(videos: Int): Meta = mockk {
        every { this@mockk.videos } returns List(videos) { mockk(relaxed = true) }
    }

    @Test fun `a failed fetch is asked again`() {
        assertTrue(MetaFetchRetry.again(NetworkResult.Error("timeout"), "series"))
    }

    @Test fun `a final answer from every add-on is not asked again`() {
        assertFalse(MetaFetchRetry.again(NetworkResult.Error("none", NetworkResult.META_NOT_FOUND_CODE), "series"))
        assertFalse(MetaFetchRetry.again(NetworkResult.Error("enough", NetworkResult.SOURCE_SUFFICIENT_CODE), "series"))
    }

    @Test fun `a series without its episode list is asked again`() {
        assertTrue(MetaFetchRetry.again(NetworkResult.Success(meta(0)), "series"))
        assertTrue(MetaFetchRetry.again(NetworkResult.Success(meta(0)), "TV"))
    }

    @Test fun `a series with episodes or a film is done`() {
        assertFalse(MetaFetchRetry.again(NetworkResult.Success(meta(3)), "series"))
        assertFalse(MetaFetchRetry.again(NetworkResult.Success(meta(0)), "movie"))
    }

    @Test fun `it asks at most three times, the last after about ten seconds`() {
        assertEquals(3, MetaFetchRetry.waitsMs.size)
        assertEquals(10_000L, MetaFetchRetry.waitsMs.sum())
    }

    @Test fun `an answer for a title the player has moved on from is dropped`() {
        assertTrue(MetaFetchRetry.stillCurrent("tt1", "series", "tt1", "series"))
        assertFalse(MetaFetchRetry.stillCurrent("tt1", "series", "tt2", "series"))
        assertFalse(MetaFetchRetry.stillCurrent("tt1", "series", "tt1", "movie"))
        assertFalse(MetaFetchRetry.stillCurrent("tt1", "series", null, null))
    }
}

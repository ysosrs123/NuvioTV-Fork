package com.nuvio.tv.core.network

import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@UnstableApi
class StreamSweepUsenetTest {
    private val id = "0123456789abcdef0123456789abcdef0123456789abcdef"

    @Test
    fun `a built-in Usenet film is not swept`() {
        assertTrue(StreamSweepEngine.isBuiltInUsenetFilm("http://127.0.0.1:41234/stream/$id/Tulsa.King.S03E01.mkv"))
    }

    @Test
    fun `debrid and direct links are swept`() {
        assertFalse(StreamSweepEngine.isBuiltInUsenetFilm("https://download.example.test/dl/abc/Movie.mkv"))
        assertFalse(StreamSweepEngine.isBuiltInUsenetFilm("http://127.0.0.1:38211/stream/5f3c2a1b"))
        assertFalse(StreamSweepEngine.isBuiltInUsenetFilm(null))
        assertFalse(StreamSweepEngine.isBuiltInUsenetFilm(""))
    }
}

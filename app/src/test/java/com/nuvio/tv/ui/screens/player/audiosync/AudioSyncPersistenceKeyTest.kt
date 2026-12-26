package com.nuvio.tv.ui.screens.player.audiosync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** The key a found sync is saved under. */
class AudioSyncPersistenceKeyTest {
    private val firstLink = "https://one.example/dl/abc"
    private val secondLink = "https://two.example/dl/xyz"
    private val release = "Show.S01E02.1080p.WEB-DL-GRP.mkv"

    private fun key(filename: String?, link: String, sizeBytes: Long? = null, videoId: String? = "tt1:1:2") =
        AudioSyncFallback.stablePersistenceKey(videoId, filename, sizeBytes, link)

    @Test
    fun theSameFileUnderANewLinkKeepsItsSync() {
        assertEquals(key(release, firstLink), key(release, secondLink))
        assertEquals(key(release, firstLink, 4_000L), key(release, secondLink, 4_000L))
    }

    @Test
    fun aNameAnyFileCouldHaveFallsBackToTheLink() {
        for (name in listOf("video.mkv", "Movie.mp4", "stream_1.ts", "master.m3u8", "Show.S01E02.m3u8", "1080p.mkv", "12345.mkv")) {
            assertEquals(name, firstLink, key(name, firstLink, 4_000L))
        }
    }

    @Test
    fun aRealNameThatStartsWithAGenericWordIsKept() {
        for (name in listOf("Film.Noir.1999.mkv", "The.Source.mkv", "Main.Street.S01E01.mkv")) {
            assertNotEquals(name, firstLink, key(name, firstLink))
        }
    }

    @Test
    fun filesOfDifferentSizeAreDifferentFiles() {
        assertNotEquals(key(release, firstLink, 4_000L), key(release, firstLink, 5_000L))
        assertEquals(key(release, firstLink), key(release, firstLink, 0L))
    }

    @Test
    fun withoutAVideoOrANameTheLinkIsTheKey() {
        assertEquals(firstLink, key(release, firstLink, videoId = null))
        assertEquals(firstLink, key(null, firstLink))
        assertEquals(firstLink, key("  ", firstLink))
    }
}

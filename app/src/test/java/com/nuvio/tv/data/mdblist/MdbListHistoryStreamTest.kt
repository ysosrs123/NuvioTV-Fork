package com.nuvio.tv.data.mdblist

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.IdentityHashMap
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MdbListHistoryStreamTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun show(id: Long) = MdbListMedia(
        MdbListIds(imdb = "tt$id", tmdb = id, tvdb = id + 1, trakt = id + 2, mdblist = "m$id"),
        title = "Show $id", year = 2010, poster = "https://image.example/p/$id.jpg"
    )

    private fun episode(show: Long, season: Int, number: Int) = MdbListWatchedRecord(
        MdbListItemType.EPISODE, show(show), "2025-0${season % 9 + 1}-1${number % 9}T20:00:00Z", season, number,
        episodeTitle = "Episode $number", episodeTmdbId = show * 1_000 + number, episodeTvdbId = show * 2_000 + number
    )

    private fun sample() = MdbListSyncSnapshot(
        accountId = 42,
        watched = listOf(mdbListTestMovie(1), mdbListTestMovie(2)) +
            (1..3).flatMap { season -> (1..4).map { episode(100, season, it) } },
        playback = listOf(
            MdbListPlayback(7, MdbListItemType.EPISODE, show(100), 42.5f, MDBLIST_TEST_TIME, 4, 1, "Next", 101_001, null, 50),
            mdbListTestPlayback(progress = 12f)
        ),
        dropped = listOf(MdbListDroppedRecord(MdbListIds(imdb = "tt9"), season = 2)),
        activities = MdbListActivities(mapOf("watched_at" to MDBLIST_TEST_TIME, "paused_at" to null), MDBLIST_TEST_TIME),
        watermark = MDBLIST_TEST_TIME,
        checkedAtEpochMs = 1_000L,
        isInitialized = true,
        invalidatedBuckets = setOf(MdbListSyncBucket.RATINGS),
        library = MdbListLibrarySnapshot(
            lists = listOf(MdbListLibraryList(5, "Mine", private = false)),
            itemsByList = mapOf(
                MDBLIST_WATCHLIST_KEY to listOf(MdbListLibraryItem(MdbListItemType.SHOW, show(100), genres = listOf("Drama"))),
                "mdblist:list:5" to listOf(MdbListLibraryItem(MdbListItemType.SHOW, show(100), genres = listOf("Drama", "Crime")))
            ),
            addedOrders = mapOf("a" to mapOf("b" to listOf(MdbListLibraryOrderItem(MdbListItemType.SHOW, show(100).ids))))
        ),
        storageRevision = "rev-1",
        ratings = listOf(MdbListRatingRecord(MdbListItemType.SHOW, show(100), 8.0, MDBLIST_TEST_TIME))
    )

    private fun written(snapshot: MdbListSyncSnapshot): ByteArray =
        ByteArrayOutputStream().also { writeMdbListSnapshot(json, snapshot, it) }.toByteArray()

    @Test
    fun `the streamed file holds exactly the text saved before`() {
        val snapshot = sample()
        assertEquals(json.encodeToString(snapshot), String(written(snapshot), Charsets.UTF_8))
    }

    @Test
    fun `a streamed read gives the same history as reading the whole text`() {
        val text = json.encodeToString(sample())
        val whole = json.decodeFromString<MdbListSyncSnapshot>(text)
        val streamed = readMdbListSnapshot(json, text.byteInputStream())!!
        assertEquals(whole, streamed)
        assertEquals(sample(), streamed)
    }

    @Test
    fun `watched and progress answers are the same after a streamed read`() {
        val text = json.encodeToString(sample())
        val before = MdbListProgressProjection(json.decodeFromString<MdbListSyncSnapshot>(text))
        val after = MdbListProgressProjection(readMdbListSnapshot(json, text.byteInputStream())!!)
        assertEquals(before.watchedMovieIds, after.watchedMovieIds)
        assertEquals(before.watchedItems, after.watchedItems)
        assertEquals(before.watchedShowEpisodes, after.watchedShowEpisodes)
        assertEquals(before.showIdSiblings, after.showIdSiblings)
        assertEquals(before.progress, after.progress)
        assertEquals(before.nextUp(preferFurthest = true), after.nextUp(preferFurthest = true))
        assertEquals(before.nextUp(preferFurthest = false), after.nextUp(preferFurthest = false))
        for (id in listOf("tt1", "tt2", "tt100", "tt9")) {
            assertEquals(before.episodeProgress(id), after.episodeProgress(id))
            assertEquals(before.watchedEpisodeProgress(id), after.watchedEpisodeProgress(id))
            assertEquals(before.isHidden(id, 2), after.isHidden(id, 2))
            assertEquals(before.isWatched(id, 1, 3), after.isWatched(id, 1, 3))
            assertEquals(before.isWatched(id, null, null), after.isWatched(id, null, null))
        }
    }

    @Test
    fun `episodes of one show share one copy of the show after a read`() {
        val streamed = readMdbListSnapshot(json, written(sample()).inputStream())!!
        val episodes = streamed.watched.filter { it.type == MdbListItemType.EPISODE }
        episodes.forEach { assertSame(episodes.first().media, it.media) }
        assertSame(episodes.first().media, streamed.playback.first().media)
        assertSame(episodes.first().media, streamed.ratings!!.single().media)
        val items = streamed.library!!.itemsByList.values.flatten()
        items.forEach { assertSame(episodes.first().media, it.media) }
        assertSame(items[0].genres[0], items[1].genres[0])
    }

    @Test
    fun `values decoded outside a history read are not shared`() {
        val text = json.encodeToString(sample())
        val first = json.decodeFromString<MdbListSyncSnapshot>(text).watched.last().media
        val second = json.decodeFromString<MdbListSyncSnapshot>(text).watched.last().media
        assertEquals(first, second)
        assertTrue(first !== second)
    }

    @Test
    fun `damaged content reads as no history and a failing read still throws`() {
        assertNull(readMdbListSnapshot(json, """{"accountId":42,"watched":[{""".byteInputStream()))
        assertNull(readMdbListSnapshot(json, "not json".byteInputStream()))
        val failing = object : InputStream() {
            override fun read(): Int = throw IOException("disk gone")
        }
        try {
            readMdbListSnapshot(json, failing)
            fail("a failing read must not look like an empty history")
        } catch (expected: IOException) {
        }
    }

    @Test
    fun `a large history is read from a stream it never holds whole`() {
        val shows = 500
        val perShow = 100
        val source = GeneratedHistory(json, shows, perShow) { show, n -> episode(show.toLong(), n / 20 + 1, n % 20 + 1) }
        val streamed = readMdbListSnapshot(json, source)!!

        assertEquals(shows * perShow, streamed.watched.size)
        assertTrue("generated ${source.bytes} bytes", source.bytes > 12_000_000)
        assertTrue("largest read ${source.largestRead} bytes", source.largestRead <= GeneratedHistory.PIECE_LIMIT)
        val mediaCopies = IdentityHashMap<MdbListMedia, Unit>()
        streamed.watched.forEach { mediaCopies[it.media] = Unit }
        assertEquals(shows, mediaCopies.size)
        assertEquals(episode(7, 3, 5), streamed.watched[7 * perShow + 44])
    }

    /** A history written piece by piece as it is read, so no copy of the whole text exists anywhere. */
    private class GeneratedHistory(
        private val json: Json,
        private val shows: Int,
        private val perShow: Int,
        private val record: (show: Int, index: Int) -> MdbListWatchedRecord
    ) : InputStream() {
        var bytes = 0L
            private set
        var largestRead = 0
            private set
        private var next = 0
        private var piece = """{"accountId":42,"isInitialized":true,"watched":[""".toByteArray()
        private var at = 0
        private var finished = false

        private fun fill(): Boolean {
            while (at >= piece.size) {
                if (finished) return false
                val total = shows * perShow
                piece = when {
                    next < total -> {
                        val text = json.encodeToString(record(next / perShow, next % perShow))
                        (if (next == 0) text else ",$text").toByteArray().also { next++ }
                    }
                    else -> "]}".toByteArray().also { finished = true }
                }
                at = 0
            }
            return true
        }

        override fun read(): Int {
            if (!fill()) return -1
            bytes++
            return piece[at++].toInt() and 0xFF
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            largestRead = maxOf(largestRead, length)
            if (length == 0) return 0
            if (!fill()) return -1
            val count = minOf(length, piece.size - at)
            System.arraycopy(piece, at, buffer, offset, count)
            at += count
            bytes += count
            return count
        }

        companion object {
            const val PIECE_LIMIT = 1024 * 1024
        }
    }
}

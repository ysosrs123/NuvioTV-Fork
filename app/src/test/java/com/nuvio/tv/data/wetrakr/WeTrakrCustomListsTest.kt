package com.nuvio.tv.data.wetrakr

import com.nuvio.tv.core.tracking.TrackingRefreshIntent
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeTrakrCustomListsTest {
    private val now = 1_793_750_400_000L
    private val dune = WeTrakrListEntry(WeTrakrTitle(WeTrakrType.MOVIE, WeTrakrIds(wetrakr = 126, imdb = "tt15239678"), "Dune"))
    private val silo = WeTrakrListEntry(WeTrakrTitle(WeTrakrType.SHOW, WeTrakrIds(wetrakr = 900, imdb = "tt14688458"), "Silo"))
    private val stamps = mapOf("all" to "2026-11-03T00:00:00.000Z", "lists.all" to "2026-11-03T00:00:00.000Z")

    private class Remote(
        var stamps: Map<String, String>,
        var lists: List<WeTrakrCustomList> = emptyList(),
        var items: Map<Long, List<WeTrakrListEntry>?> = emptyMap()
    ) : WeTrakrSyncRemote {
        val calls = mutableListOf<String>()
        var failLists = false

        override suspend fun activities() = WeTrakrActivities(stamps)
        override suspend fun watchedMovies() = emptyList<WeTrakrWatchedMovie>()
        override suspend fun watchedEpisodes() = emptyList<WeTrakrWatchedEpisode>()
        override suspend fun list(list: WeTrakrList, target: String, since: String?) = emptyList<WeTrakrListEntry>()
        override suspend fun playback() = emptyList<WeTrakrPlayback>()
        override suspend fun journal(since: String) = WeTrakrJournalPage(emptyList(), null)
        override suspend fun showIds(showId: Long): WeTrakrIds? = null
        override suspend fun customLists(): List<WeTrakrCustomList> {
            calls += "lists"
            if (failLists) throw WeTrakrDecodingException()
            return lists
        }
        override suspend fun customListItems(list: WeTrakrCustomList): List<WeTrakrListEntry>? {
            calls += "items:${list.id}"
            return items[list.id]
        }
    }

    private fun synced(checked: Long?, lists: List<WeTrakrCustomList> = emptyList()) = WeTrakrSnapshot(
        accountId = 42,
        activities = stamps,
        journalMark = "2026-11-03T00:00:00.000Z",
        isInitialized = true,
        customLists = lists,
        customListsCheckedAtEpochMs = checked
    )

    @Test
    fun `the first sync after an update reads the lists even though nothing else moved`() = runTest {
        val remote = Remote(stamps, listOf(WeTrakrCustomList(7, "Mine", updatedAt = "a")), mapOf(7L to listOf(dune)))

        val next = WeTrakrSyncEngine(remote) { now }.synchronize(synced(checked = null))

        assertEquals(listOf(dune), next.customLists.single().items)
        assertEquals(now, next.customListsCheckedAtEpochMs)
    }

    @Test
    fun `when nothing moved no list is read`() = runTest {
        val remote = Remote(stamps)

        WeTrakrSyncEngine(remote) { now }.synchronize(synced(checked = now - 1_000))

        assertTrue(remote.calls.isEmpty())
    }

    @Test
    fun `only the list that changed downloads its items again`() = runTest {
        val held = listOf(
            WeTrakrCustomList(7, "Same", updatedAt = "a", items = listOf(dune)),
            WeTrakrCustomList(8, "Changed", updatedAt = "a", items = listOf(dune))
        )
        val remote = Remote(
            stamps + ("lists.all" to "2026-11-04T00:00:00.000Z"),
            listOf(WeTrakrCustomList(7, "Same", updatedAt = "a"), WeTrakrCustomList(8, "Changed", updatedAt = "b")),
            mapOf(8L to listOf(silo))
        )

        val next = WeTrakrSyncEngine(remote) { now }.synchronize(synced(now - 1_000, held))

        assertEquals(listOf("lists", "items:8"), remote.calls)
        assertEquals(listOf(dune), next.customLists[0].items)
        assertEquals(listOf(silo), next.customLists[1].items)
    }

    @Test
    fun `a dynamic list that refilled itself is noticed within a day`() = runTest {
        val remote = Remote(stamps, listOf(WeTrakrCustomList(7, "Dynamic", updatedAt = "b")), mapOf(7L to listOf(silo)))
        val held = listOf(WeTrakrCustomList(7, "Dynamic", updatedAt = "a", items = listOf(dune)))

        val next = WeTrakrSyncEngine(remote) { now }.synchronize(synced(now - 25L * 60 * 60 * 1_000, held))

        assertEquals(listOf(silo), next.customLists.single().items)
    }

    @Test
    fun `items added elsewhere show within the hour even when no stamp moved`() = runTest {
        val remote = Remote(stamps, listOf(WeTrakrCustomList(7, "Mine", updatedAt = "b")), mapOf(7L to listOf(dune, silo)))
        val held = listOf(WeTrakrCustomList(7, "Mine", updatedAt = "a", items = listOf(dune)))

        val next = WeTrakrSyncEngine(remote) { now }.synchronize(synced(now - 61L * 60 * 1_000, held))

        assertEquals(listOf(dune, silo), next.customLists.single().items)
    }

    @Test
    fun `a refresh the viewer asked for reads every list again even when its date did not change`() = runTest {
        val remote = Remote(stamps, listOf(WeTrakrCustomList(7, "Mine", updatedAt = "a")), mapOf(7L to listOf(dune, silo)))
        val held = listOf(WeTrakrCustomList(7, "Mine", updatedAt = "a", items = listOf(dune)))

        val automatic = WeTrakrSyncEngine(remote) { now }.synchronize(synced(now - 1_000, held))
        assertEquals(listOf(dune), automatic.customLists.single().items)

        val asked = WeTrakrSyncEngine(remote) { now }.synchronize(synced(now - 1_000, held), recheckLists = true)
        assertEquals(listOf(dune, silo), asked.customLists.single().items)
        assertTrue("items:7" in remote.calls)
    }

    @Test
    fun `a list whose order changed is read again even when its date did not move`() = runTest {
        val remote = Remote(
            stamps,
            listOf(WeTrakrCustomList(7, "Mine", updatedAt = "a", sortBy = "added", sortHow = "desc")),
            mapOf(7L to listOf(silo, dune))
        )
        val held = listOf(WeTrakrCustomList(7, "Mine", updatedAt = "a", items = listOf(dune, silo)))

        val next = WeTrakrSyncEngine(remote) { now }.synchronize(synced(now - 61L * 60 * 1_000, held))

        assertEquals(listOf(silo, dune), next.customLists.single().items)
    }

    private fun httpRemote(pageCount: Int, asked: MutableList<Triple<String?, String?, String?>>): WeTrakrHttpSyncRemote {
        val api = mockk<WeTrakrApiClient>()
        coEvery { api.get(any(), any(), any(), any()) } answers {
            val query = secondArg<Map<String, String>>()
            asked += Triple(query["sort_by"], query["sort_dir"], query["page"])
            val page = query.getValue("page").toInt()
            val rows = (1..100).joinToString(",") {
                """{"id":${page * 1000 + it},"type":"movie","title":"${query["sort_by"]} $page-$it"}"""
            }
            WeTrakrHttpResponse(200, "[$rows]", mapOf("X-Pagination-Page-Count" to pageCount.toString()))
        }
        return WeTrakrHttpSyncRemote(api, WeTrakrAuthScope(profileId = 1, generation = 1))
    }

    @Test
    fun `a list is read in the order its owner set`() = runTest {
        val asked = mutableListOf<Triple<String?, String?, String?>>()

        val items = httpRemote(pageCount = 17, asked)
            .customListItems(WeTrakrCustomList(7, "Mine", sortBy = "released", sortHow = "asc"))

        assertEquals(listOf("1", "2", "3").map { Triple("release_date", "asc", it) }, asked)
        assertEquals(300, items?.size)
        assertEquals("release_date 1-1", items?.first()?.title?.title)
    }

    @Test
    fun `a long list in manual order shows the titles added last first`() = runTest {
        val asked = mutableListOf<Triple<String?, String?, String?>>()

        val items = httpRemote(pageCount = 17, asked)
            .customListItems(WeTrakrCustomList(7, "Mine", sortBy = "rank", sortHow = "asc"))

        assertEquals(Triple("editor_rank", "asc", "1"), asked.first())
        assertEquals(listOf("1", "2", "3").map { Triple("added", "desc", it) }, asked.drop(1))
        assertEquals(300, items?.size)
        assertEquals("added 1-1", items?.first()?.title?.title)
    }

    @Test
    fun `a short list in manual order keeps that order`() = runTest {
        val asked = mutableListOf<Triple<String?, String?, String?>>()

        val items = httpRemote(pageCount = 3, asked)
            .customListItems(WeTrakrCustomList(7, "Mine", sortBy = "rank", sortHow = "asc"))

        assertEquals(listOf("1", "2", "3").map { Triple("editor_rank", "asc", it) }, asked)
        assertEquals(300, items?.size)
    }

    @Test
    fun `an order the items call does not take falls back to the manual one`() {
        assertEquals(WeTrakrItemOrder("editor_rank", "asc"), weTrakrItemOrder("random", "desc"))
        assertEquals(WeTrakrItemOrder("editor_rank", "asc"), weTrakrItemOrder(null, null))
        assertEquals(WeTrakrItemOrder("added", "desc"), weTrakrItemOrder("added", null))
        assertEquals(WeTrakrItemOrder("editor_rank", "desc"), weTrakrItemOrder("rank", "desc"))
    }

    @Test
    fun `only a refresh the viewer asked for rereads every list`() {
        assertTrue(rereadsCustomLists(TrackingRefreshIntent.USER_INITIATED))
        assertFalse(rereadsCustomLists(TrackingRefreshIntent.INVALIDATED))
        assertFalse(rereadsCustomLists(TrackingRefreshIntent.AUTOMATIC))
    }

    @Test
    fun `a mark or rating keeps the stamp shortcut and reads no list items`() = runTest {
        val remote = Remote(stamps, listOf(WeTrakrCustomList(7, "Mine", updatedAt = "a")), mapOf(7L to listOf(dune, silo)))
        val held = listOf(WeTrakrCustomList(7, "Mine", updatedAt = "a", items = listOf(dune)))

        val recheck = rereadsCustomLists(TrackingRefreshIntent.INVALIDATED)
        val next = WeTrakrSyncEngine(remote) { now }.synchronize(synced(now - 1_000, held), recheckLists = recheck)

        assertEquals(listOf(dune), next.customLists.single().items)
        assertTrue(remote.calls.none { it.startsWith("items:") })
    }

    @Test
    fun `a list that was deleted goes away`() = runTest {
        val remote = Remote(stamps + ("lists.all" to "2026-11-04T00:00:00.000Z"))
        val held = listOf(WeTrakrCustomList(7, "Gone", updatedAt = "a", items = listOf(dune)))

        val next = WeTrakrSyncEngine(remote) { now }.synchronize(synced(now - 1_000, held))

        assertTrue(next.customLists.isEmpty())
    }

    @Test
    fun `a list that can't be read comes back empty without stopping the others`() = runTest {
        val remote = Remote(
            stamps + ("lists.all" to "b"),
            listOf(WeTrakrCustomList(7, "Locked", updatedAt = "a"), WeTrakrCustomList(8, "Fine", updatedAt = "a")),
            mapOf(7L to null, 8L to listOf(dune))
        )

        val next = WeTrakrSyncEngine(remote) { now }.synchronize(synced(now - 1_000))

        assertTrue(next.customLists[0].items.isEmpty())
        assertEquals(listOf(dune), next.customLists[1].items)
    }

    @Test
    fun `a list that fails to load keeps its items and loads again on the next sync`() = runTest {
        val held = listOf(WeTrakrCustomList(7, "Mine", updatedAt = "a", items = listOf(dune)))
        val remote = Remote(
            stamps + ("lists.all" to "b"),
            listOf(WeTrakrCustomList(7, "Mine", updatedAt = "b")),
            mapOf(7L to null)
        )

        val failed = WeTrakrSyncEngine(remote) { now }.synchronize(synced(now - 1_000, held))
        assertEquals(listOf(dune), failed.customLists.single().items)

        remote.items = mapOf(7L to listOf(dune, silo))
        val later = now + 25L * 60 * 60 * 1_000
        val next = WeTrakrSyncEngine(remote) { later }.synchronize(failed)

        assertEquals(listOf(dune, silo), next.customLists.single().items)
        assertEquals("b", next.customLists.single().updatedAt)
    }

    @Test
    fun `a failure keeps the lists already held and the rest of the sync goes on`() = runTest {
        val remote = Remote(stamps + ("lists.all" to "b")).apply { failLists = true }
        val held = listOf(WeTrakrCustomList(7, "Mine", updatedAt = "a", items = listOf(dune)))

        val next = WeTrakrSyncEngine(remote) { now }.synchronize(synced(now - 1_000, held))

        assertEquals(held, next.customLists)
        assertEquals(now - 1_000, next.customListsCheckedAtEpochMs)
    }

    @Test
    fun `locked lists are left out`() {
        val lists = decodeWeTrakrCustomLists(
            """[{"id":7,"name":"Mine","privacy":"private","list_updated_at":"a","kind":"dynamic"},
                {"id":8,"name":"Locked","locked":true},{"name":"No id"},{"id":9,"name":" "}]"""
        )

        assertEquals(listOf(7L), lists.map { it.id })
        assertTrue(lists.single().isPrivate)
        assertEquals("a", lists.single().updatedAt)
    }

    @Test
    fun `only films and shows are kept from a list`() {
        val rows = Json.parseToJsonElement(
            """[{"type":"movie","id":1,"ids":{"imdb":"tt1000001"},"title":"Film","poster_path":"/f.jpg","list_item_created_at":"2026"},
                {"type":"show","id":2,"ids":{"imdb":"tt1000002"},"name":"Show"},
                {"type":"season","id":3,"ids":{"imdb":"tt3"}},
                {"type":"episode","id":4,"ids":{"imdb":"tt4"}},
                {"type":"person","id":5,"ids":{"imdb":"nm5"}}]"""
        ).jsonArray.map { it.jsonObject }

        val entries = decodeWeTrakrCustomListItems(rows)

        assertEquals(listOf("tt1000001", "tt1000002"), entries.map { it.title.ids.imdb })
        assertEquals(WeTrakrType.SHOW, entries[1].title.type)
        assertEquals("2026", entries[0].listedAt)
    }

    @Test
    fun `list entries show under their own tab in the list's order`() {
        val snapshot = synced(now, listOf(WeTrakrCustomList(7, "Mine", items = listOf(silo, dune))))
            .copy(lists = mapOf(WeTrakrList.PLANNING to listOf(dune)))

        val entries = snapshot.libraryEntries()

        val film = entries.single { it.imdbId == "tt15239678" }
        assertEquals(setOf("wetrakr:status:planning", "wetrakr:list:7"), film.listKeys)
        assertEquals(1, film.listRanks["wetrakr:list:7"])
        assertEquals(0, entries.single { it.imdbId == "tt14688458" }.listRanks["wetrakr:list:7"])
        assertFalse("wetrakr:status:planning" in entries.single { it.imdbId == "tt14688458" }.listKeys)
    }

    @Test
    fun `a title only on a custom list does not count as already there for a transfer`() {
        val snapshot = synced(now, listOf(WeTrakrCustomList(7, "Mine", items = listOf(silo, dune))))
            .copy(lists = mapOf(WeTrakrList.PLANNING to listOf(dune)))

        val kept = snapshot.libraryEntries().withoutWeTrakrCustomListOnly()

        assertEquals(listOf("tt15239678"), kept.map { it.imdbId })
    }

    @Test
    fun `old saved snapshots without lists still load`() {
        val snapshot = Json { ignoreUnknownKeys = true }.decodeFromString(WeTrakrSnapshot.serializer(), """{"accountId":42}""")

        assertTrue(snapshot.customLists.isEmpty())
        assertEquals(null, snapshot.customListsCheckedAtEpochMs)
    }
}

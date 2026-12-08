package com.nuvio.tv.data.mediaserver.mediabrowser

import com.nuvio.tv.data.mediaserver.ServerCapability
import com.nuvio.tv.data.mediaserver.ServerConnection
import com.nuvio.tv.data.mediaserver.ServerException
import com.nuvio.tv.data.mediaserver.ServerFailure
import com.nuvio.tv.data.mediaserver.ServerHomeRowLabel
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.data.mediaserver.ServerLibrary
import com.nuvio.tv.data.mediaserver.ServerMediaKind
import com.nuvio.tv.data.mediaserver.ServerSession
import com.nuvio.tv.data.mediaserver.ServerTitle
import com.nuvio.tv.data.mediaserver.emby.EmbyProvider
import com.nuvio.tv.data.mediaserver.jellyfin.JellyfinProvider
import com.nuvio.tv.data.mediaserver.silo.SiloProvider
import com.nuvio.tv.domain.model.ContentType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MediaBrowserHomeRowsTest {
    private val movies = ServerLibrary("lib-movies", "Movies", ServerMediaKind.MOVIE)
    private val shows = ServerLibrary("lib-shows", "TV Shows", ServerMediaKind.SERIES)
    private val anime = ServerLibrary("lib-anime", "Anime", ServerMediaKind.SERIES)
    private val kids = ServerLibrary("lib-kids", "Kids", ServerMediaKind.SERIES)

    private fun session(
        providerId: String,
        libraries: List<ServerLibrary> = listOf(movies, shows),
        address: String = "https://media.example.com"
    ) = ServerSession(
        connection = ServerConnection(
            id = "cabc",
            providerId = providerId,
            name = "Home",
            address = address,
            remoteServerId = "s1",
            remoteUserId = "u1",
            userName = "viewer",
            credentialRef = "k1",
            libraries = libraries
        ),
        token = "secret"
    )

    private val ServerTitle.itemId: String?
        get() = ServerItemRef.parse(preview.id)?.itemId

    private val TestHttp.serverRequests
        get() = requests.filterNot { it.url.encodedPath.endsWith("/System/Info/Public") }

    @Test
    fun rowsComeFromTheStoredLibrariesWithoutAskingTheServer() {
        val http = TestHttp()
        val jellyfin = JellyfinProvider(http.client, testIdentity)
        val mixed = ServerLibrary("lib-mixed", "Home videos and shows", ServerMediaKind.MIXED)

        val rows = jellyfin.homeRowsFor(session("jellyfin", listOf(movies, shows, mixed.copy(selected = false))).connection)!!

        assertTrue(http.requests.isEmpty())
        assertTrue(ServerCapability.HOME_ROWS in jellyfin.capabilities)
        assertEquals(listOf("nextup", "latest:lib-shows", "latest:lib-mixed"), rows.map { it.id })
        assertEquals(ServerHomeRowLabel.NEXT_UP, rows[0].label)
        assertEquals("", rows[0].title)
        assertNull(rows[0].libraryId)
        assertTrue(rows[0].skipsContinueWatching)
        assertFalse(rows[1].skipsContinueWatching)
        assertEquals("TV Shows", rows[1].title)
        assertEquals(ServerHomeRowLabel.RECENTLY_ADDED, rows[1].label)
        assertEquals("lib-shows", rows[1].libraryId)
        assertTrue(rows.all { it.kind == ServerMediaKind.SERIES })
    }

    @Test
    fun aServerWithoutShowLibrariesOffersNoRows() {
        val emby = EmbyProvider(TestHttp().client, testIdentity)

        assertTrue(emby.homeRowsFor(session("emby", listOf(movies)).connection)!!.isEmpty())
    }

    @Test
    fun aioStreamsServersOfferNoRowsAtAll() = runTest {
        val http = TestHttp { request ->
            when (request.url.encodedPath) {
                "/System/Info/Public" -> """{"Id": "s1", "Version": "10.10.0", "aiostreams": {"version": "2"}}"""
                else -> error("Unexpected request ${request.url}")
            }
        }
        val jellyfin = JellyfinProvider(http.client, testIdentity)
        val session = session("jellyfin")

        assertEquals(false, jellyfin.offersHomeRows(session))
        assertTrue(jellyfin.homeRowsFor(session.connection.copy(offersHomeRows = false))!!.isEmpty())
    }

    @Test
    fun aPlainServerOffersRowsAndAnUnreachableOneIsAskedLater() = runTest {
        val plain = JellyfinProvider(TestHttp { """{"Id": "s1", "Version": "10.10.3"}""" }.client, testIdentity)
        val down = JellyfinProvider(TestHttp(status = { 503 }, responder = { "" }).client, testIdentity)

        assertEquals(true, plain.offersHomeRows(session("jellyfin")))
        assertNull(down.offersHomeRows(session("jellyfin")))
    }

    @Test
    fun aioStreamsCatalogsStayEmpty() = runTest {
        val http = TestHttp { request ->
            when (request.url.encodedPath) {
                "/System/Info/Public" -> """{"Id": "s1", "Version": "10.10.0", "aiostreams": {"version": "2"}}"""
                else -> error("Unexpected request ${request.url}")
            }
        }

        assertTrue(JellyfinProvider(http.client, testIdentity).homeRowItems(session("jellyfin"), "latest:lib-shows").isEmpty())
        assertTrue(http.serverRequests.isEmpty())
    }

    @Test
    fun siloKeepsItsOwnRows() = runTest {
        val silo = SiloProvider(TestHttp().client, testIdentity)

        assertFalse(ServerCapability.HOME_ROWS in silo.capabilities)
        assertNull(silo.homeRowsFor(session("silo").connection))
        assertNull(silo.homeRows(session("silo")))
    }

    @Test
    fun jellyfinLatestEpisodesAreGroupedUnderTheirShow() = runTest {
        val http = TestHttp { JELLYFIN_LATEST }
        val jellyfin = JellyfinProvider(http.client, testIdentity)

        val titles = jellyfin.homeRowItems(session("jellyfin"), "latest:lib-shows")

        val url = http.serverRequests.single().url
        assertEquals("/Items/Latest", url.encodedPath)
        assertEquals("u1", url.queryParameter("userId"))
        assertEquals("lib-shows", url.queryParameter("parentId"))
        assertEquals("Episode", url.queryParameter("includeItemTypes"))
        assertEquals("true", url.queryParameter("groupItems"))
        assertEquals("40", url.queryParameter("limit"))
        assertEquals(listOf("series-severance", "series-bear", "series-andor"), titles.map { it.itemId })
        assertEquals(listOf("Severance", "The Bear", "Andor"), titles.map { it.preview.name })
        assertTrue(titles.all { it.preview.type == ContentType.SERIES })
        assertTrue(titles[1].preview.poster.orEmpty().contains("/Items/series-bear/Images/Primary"))
        assertEquals("tt11280740", titles[0].externalIds.imdb)
        assertNull(titles[1].externalIds.imdb)
    }

    @Test
    fun embyLatestEpisodesUseItsOwnPath() = runTest {
        val http = TestHttp { EMBY_LATEST }
        val emby = EmbyProvider(http.client, testIdentity)

        val titles = emby.homeRowItems(session("emby"), "latest:lib-shows")

        val url = http.serverRequests.single().url
        assertEquals("/emby/Users/u1/Items/Latest", url.encodedPath)
        assertNull(url.queryParameter("userId"))
        assertEquals("lib-shows", url.queryParameter("parentId"))
        assertEquals("Episode", url.queryParameter("includeItemTypes"))
        assertEquals("true", url.queryParameter("groupItems"))
        assertEquals(listOf("201", "305"), titles.map { it.itemId })
        assertEquals(listOf("Slow Horses", "Shogun"), titles.map { it.preview.name })
        assertTrue(titles[1].preview.poster.orEmpty().contains("/emby/Items/305/Images/Primary"))
    }

    @Test
    fun jellyfinNextUpAsksOnceWhenEveryShowLibraryIsTicked() = runTest {
        val http = TestHttp { JELLYFIN_NEXT_UP }
        val jellyfin = JellyfinProvider(http.client, testIdentity)

        val titles = jellyfin.homeRowItems(session("jellyfin", listOf(movies, shows, anime)), "nextup")

        val url = http.serverRequests.single().url
        assertEquals("/Shows/NextUp", url.encodedPath)
        assertEquals("u1", url.queryParameter("userId"))
        assertNull(url.queryParameter("parentId"))
        assertEquals("false", url.queryParameter("enableResumable"))
        assertEquals("40", url.queryParameter("limit"))
        assertEquals(listOf("series-bear", "series-frieren"), titles.map { it.itemId })
        assertEquals("The Bear", titles[0].preview.name)
        assertTrue(titles.none { it.preview.name == "Doors" || it.preview.name == "A Real Hero" })
    }

    @Test
    fun embyNextUpStaysInsideTheTickedLibrariesInWatchedOrder() = runTest {
        val http = TestHttp { request ->
            when (request.url.queryParameter("parentId")) {
                null -> EMBY_NEXT_UP_EVERYWHERE
                "lib-shows" -> EMBY_NEXT_UP_SHOWS
                else -> EMBY_NEXT_UP_KIDS
            }
        }
        val emby = EmbyProvider(http.client, testIdentity)
        val libraries = listOf(movies, shows, kids, anime.copy(selected = false))

        val titles = emby.homeRowItems(session("emby", libraries), "nextup")

        val urls = http.serverRequests.map { it.url }
        assertTrue(urls.all { it.encodedPath == "/emby/Shows/NextUp" && it.queryParameter("userId") == "u1" })
        assertEquals(setOf(null, "lib-shows", "lib-kids"), urls.map { it.queryParameter("parentId") }.toSet())
        assertEquals(listOf("410", "201", "305"), titles.map { it.itemId })
    }

    @Test
    fun nextUpIsCappedAtOneRow() = runTest {
        val many = (1..30).joinToString(",") { n ->
            """{"Id": "ep$n", "Type": "Episode", "SeriesId": "show$n", "SeriesName": "Show $n"}"""
        }
        val http = TestHttp { request ->
            val from = if (request.url.queryParameter("parentId") == "lib-anime") 100 else 0
            """{"Items": [${many.replace("show", "show${from}_")}]}"""
        }
        val jellyfin = JellyfinProvider(http.client, testIdentity)

        val titles = jellyfin.homeRowItems(session("jellyfin", listOf(shows, anime, kids.copy(selected = false))), "nextup")

        assertEquals(40, titles.size)
    }

    @Test
    fun nextUpWithNoTickedShowLibraryAsksNothing() = runTest {
        val http = TestHttp()
        val jellyfin = JellyfinProvider(http.client, testIdentity)

        val titles = jellyfin.homeRowItems(session("jellyfin", listOf(movies, shows.copy(selected = false))), "nextup")

        assertTrue(titles.isEmpty())
        assertTrue(http.serverRequests.isEmpty())
    }

    @Test
    fun anUnknownRowIsNotFound() = runTest {
        val jellyfin = JellyfinProvider(TestHttp().client, testIdentity)
        try {
            jellyfin.homeRowItems(session("jellyfin"), "/hubs/home/recentlyAdded")
            fail("Expected NOT_FOUND")
        } catch (error: ServerException) {
            assertEquals(ServerFailure.NOT_FOUND, error.failure)
        }
    }

    private companion object {
        val JELLYFIN_LATEST = """
            [
              {"Id": "series-severance", "Name": "Severance", "Type": "Series", "ChildCount": 3,
               "ProductionYear": 2022, "ProviderIds": {"Imdb": "tt11280740", "Tmdb": "95396"},
               "ImageTags": {"Primary": "tag-sev"}, "BackdropImageTags": ["bd-sev"]},
              {"Id": "ep-bear-301", "Name": "Tomorrow", "Type": "Episode", "SeriesId": "series-bear",
               "SeriesName": "The Bear", "SeriesPrimaryImageTag": "tag-bear", "ParentIndexNumber": 3, "IndexNumber": 1,
               "ProviderIds": {"Imdb": "tt30000001"}, "ImageTags": {"Primary": "tag-ep"},
               "ParentBackdropItemId": "series-bear", "ParentBackdropImageTags": ["bd-bear"],
               "UserData": {"Played": false, "PlaybackPositionTicks": 0}},
              {"Id": "season-andor-2", "Name": "Season 2", "Type": "Season", "SeriesId": "series-andor",
               "SeriesName": "Andor", "SeriesPrimaryImageTag": "tag-andor", "IndexNumber": 2, "ChildCount": 3},
              {"Id": "ep-bear-302", "Name": "Next", "Type": "Episode", "SeriesId": "series-bear",
               "SeriesName": "The Bear", "SeriesPrimaryImageTag": "tag-bear"}
            ]
        """.trimIndent()

        val EMBY_LATEST = """
            [
              {"Name": "Slow Horses", "ServerId": "s1", "Id": "201", "Type": "Series", "IsFolder": true,
               "ChildCount": 6, "ProductionYear": 2022, "ProviderIds": {"Tvdb": "393431"},
               "ImageTags": {"Primary": "a1"}, "UserData": {"UnplayedItemCount": 6, "Played": false}},
              {"Name": "Anjin", "ServerId": "s1", "Id": "9001", "Type": "Episode", "SeriesName": "Shogun",
               "SeriesId": "305", "SeasonId": "306", "SeriesPrimaryImageTag": "b2", "IndexNumber": 1,
               "ParentIndexNumber": 1, "ImageTags": {"Primary": "c3"}, "UserData": {"Played": false}}
            ]
        """.trimIndent()

        val JELLYFIN_NEXT_UP = """
            {"Items": [
              {"Id": "ep-bear-303", "Name": "Doors", "Type": "Episode", "SeriesId": "series-bear",
               "SeriesName": "The Bear", "SeriesPrimaryImageTag": "tag-bear", "ParentIndexNumber": 3, "IndexNumber": 3},
              {"Id": "ep-frieren-12", "Name": "A Real Hero", "Type": "Episode", "SeriesId": "series-frieren",
               "SeriesName": "Frieren", "SeriesPrimaryImageTag": "tag-frieren", "ParentIndexNumber": 1, "IndexNumber": 12}
            ], "TotalRecordCount": 2, "StartIndex": 0}
        """.trimIndent()

        val EMBY_NEXT_UP_EVERYWHERE = """
            {"Items": [
              {"Name": "Lesson 4", "Id": "9300", "Type": "Episode", "SeriesName": "Bluey", "SeriesId": "410"},
              {"Name": "Episode 9", "Id": "9200", "Type": "Episode", "SeriesName": "Frieren", "SeriesId": "500"},
              {"Name": "Failure's Contagious", "Id": "9100", "Type": "Episode", "SeriesName": "Slow Horses",
               "SeriesId": "201", "SeriesPrimaryImageTag": "a1", "IndexNumber": 2, "ParentIndexNumber": 1}
            ], "TotalRecordCount": 3}
        """.trimIndent()

        val EMBY_NEXT_UP_SHOWS = """
            {"Items": [
              {"Name": "Failure's Contagious", "Id": "9100", "Type": "Episode", "SeriesName": "Slow Horses", "SeriesId": "201"},
              {"Name": "Servants", "Id": "9400", "Type": "Episode", "SeriesName": "Shogun", "SeriesId": "305"}
            ]}
        """.trimIndent()

        val EMBY_NEXT_UP_KIDS = """
            {"Items": [{"Name": "Lesson 4", "Id": "9300", "Type": "Episode", "SeriesName": "Bluey", "SeriesId": "410"}]}
        """.trimIndent()
    }
}

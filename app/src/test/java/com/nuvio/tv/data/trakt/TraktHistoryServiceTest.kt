package com.nuvio.tv.data.trakt

import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.TraktAuthState
import com.nuvio.tv.data.remote.api.TraktApi
import com.nuvio.tv.data.remote.dto.trakt.TraktHistoryAddResponseDto
import com.nuvio.tv.data.remote.dto.trakt.TraktHistoryRemoveCountDto
import com.nuvio.tv.data.remote.dto.trakt.TraktHistoryRemoveResponseDto
import com.nuvio.tv.data.repository.TraktAuthService
import com.nuvio.tv.data.repository.TraktEpisodeMappingService
import com.nuvio.tv.data.repository.EpisodeMappingEntry
import com.nuvio.tv.data.repository.TraktEpisodeResolution
import com.nuvio.tv.data.remote.dto.trakt.TraktHistoryAddRequestDto
import com.nuvio.tv.domain.model.WatchProgress
import io.mockk.slot
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class TraktHistoryServiceTest {

    private class MemoryStorage(initial: TraktSyncSnapshot) : TraktSyncStorage {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }
        val payloads = mutableMapOf(1 to json.encodeToString(initial))
        override suspend fun load(profileId: Int): String? = payloads[profileId]
        override suspend fun save(profileId: Int, payload: String) {
            payloads[profileId] = payload
        }
        override suspend fun remove(profileId: Int) {
            payloads.remove(profileId)
        }
    }

    private val shawshankMovie = traktMovie("tt0111161", 278, 234, "The Shawshank Redemption", "2026-01-01T00:00:00Z")
    private val api = mockk<TraktApi>()
    private var activitiesCalls = 0
    private var activitiesGate: CompletableDeferred<Unit>? = null
    private var activitiesFailure: IOException? = null
    private val auth = mockk<TraktAuthService> {
        coEvery { getCurrentAuthState() } returns TraktAuthState(accessToken = "token", refreshToken = "refresh")
        coEvery { executeAuthorizedWriteRequest<Any>(any()) } coAnswers {
            firstArg<suspend (String) -> Response<Any>>().invoke("Bearer token")
        }
    }

    private fun service(
        snapshot: TraktSyncSnapshot,
        mapping: TraktEpisodeMappingService = mockk(relaxed = true)
    ): Pair<TraktHistoryService, TraktSyncRepository> {
        val profiles = mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) }
        val remote = mockk<TraktSyncRemote> {
            coEvery { fetchActivities() } coAnswers {
                activitiesCalls += 1
                activitiesGate?.await()
                activitiesFailure?.let { throw it }
                snapshot.activities ?: TraktSyncActivities()
            }
        }
        val repository = TraktSyncRepository(TraktSyncEngine(remote), MemoryStorage(snapshot), auth, profiles)
        val history = TraktHistoryService(
            mockk<Context>(relaxed = true),
            api,
            auth,
            mapping,
            mockk<TmdbService>(relaxed = true),
            repository
        )
        return history to repository
    }

    @Test
    fun `a removal Trakt did not confirm keeps the movie watched`() = runBlocking {
        coEvery { api.removeHistory(any(), any()) } returns Response.error(503, "".toResponseBody())
        val (history, repository) = service(
            TraktSyncSnapshot(
                schemaVersion = TRAKT_SNAPSHOT_SCHEMA_VERSION,
                isInitialized = true,
                activities = TraktSyncActivities(all = "2026-12-09T09:00:00.000Z"),
                watchedMovies = listOf(shawshankMovie)
            )
        )
        repository.ensureLoaded()

        history.removeFromHistory("tt0111161", null, null, null)

        assertTrue(repository.projection.value.isMovieWatched("tt0111161", null))
    }

    @Test
    fun `a season is written in Trakt numbering and episodes with an unknown number are left out`() = runBlocking {
        val mapping = mockk<TraktEpisodeMappingService> {
            coEvery { resolveTraktEpisode(any(), any(), any(), 2, 1, any()) } returns
                TraktEpisodeResolution.Mapped(EpisodeMappingEntry(1, 21))
            coEvery { resolveTraktEpisode(any(), any(), any(), 2, 2, any()) } returns TraktEpisodeResolution.Unavailable
        }
        val request = slot<TraktHistoryAddRequestDto>()
        coEvery { api.addHistory(any(), capture(request)) } returns Response.success(
            TraktHistoryAddResponseDto(added = TraktHistoryRemoveCountDto(episodes = 1))
        )
        val (history, repository) = service(
            TraktSyncSnapshot(
                schemaVersion = TRAKT_SNAPSHOT_SCHEMA_VERSION,
                isInitialized = true,
                activities = TraktSyncActivities(all = "2026-12-09T09:00:00.000Z")
            ),
            mapping
        )
        repository.ensureLoaded()

        history.markSeasonWatchedBatch(listOf(bleachEpisode(1), bleachEpisode(2)))

        val season = request.captured.shows!!.single().seasons!!.single()
        assertEquals(1, season.number)
        assertEquals(listOf(21), season.episodes!!.map { it.number })
        assertEquals(setOf(1 to 21), repository.projection.value.watchedShowEpisodes["tt0434665"])
    }

    private fun bleachEpisode(episode: Int) = WatchProgress(
        contentId = "tt0434665",
        contentType = "series",
        name = "Bleach",
        poster = null,
        backdrop = null,
        logo = null,
        videoId = "kitsu:12:$episode",
        season = 2,
        episode = episode,
        episodeTitle = null,
        position = 0L,
        duration = 0L,
        lastWatched = 0L
    )

    @Test
    fun `a confirmed removal is applied locally`() = runBlocking {
        coEvery { api.removeHistory(any(), any()) } returns Response.success(
            TraktHistoryRemoveResponseDto(deleted = TraktHistoryRemoveCountDto(movies = 1))
        )
        val (history, repository) = service(
            TraktSyncSnapshot(
                schemaVersion = TRAKT_SNAPSHOT_SCHEMA_VERSION,
                isInitialized = true,
                activities = TraktSyncActivities(all = "2026-12-09T09:00:00.000Z"),
                watchedMovies = listOf(shawshankMovie)
            )
        )
        repository.ensureLoaded()

        history.removeFromHistory("tt0111161", null, null, null)

        assertEquals(false, repository.projection.value.isMovieWatched("tt0111161", null))
    }

    @Test
    fun `removing a movie by tmdb id leaves a show with the same tmdb id alone`() = runBlocking {
        coEvery { api.deletePlayback(any(), any()) } returns Response.success(Unit)
        val movie = traktMovie("tt9999999", 1399, 1, "A Movie", "2026-01-01T00:00:00Z")
        val show = traktShow("tt0944947", 1399, 1390, "Game of Thrones", episodes = listOf())
        val (history, repository) = service(
            TraktSyncSnapshot(
                schemaVersion = TRAKT_SNAPSHOT_SCHEMA_VERSION,
                isInitialized = true,
                activities = TraktSyncActivities(all = "2026-12-09T09:00:00.000Z"),
                playback = listOf(
                    moviePlayback(11, movie.copy(media = movie.media.copy(ids = movie.media.ids.copy(imdb = null))), 30f, "2026-12-01T00:00:00Z"),
                    episodePlayback(22, show, 1, 2, 40f, "2026-12-02T00:00:00Z")
                )
            )
        )
        repository.ensureLoaded()

        history.removePlayback("tmdb:1399", null, null)

        coVerify(exactly = 1) { api.deletePlayback(any(), 11) }
        coVerify(exactly = 0) { api.deletePlayback(any(), 22) }
        assertEquals(listOf(22L), repository.state.value.snapshot.playback.map { it.id })
    }

    @Test
    fun `removing a session Trakt already listed does not wait for a sync`() = runBlocking {
        var callsAtDelete = -1
        coEvery { api.deletePlayback(any(), any()) } coAnswers {
            callsAtDelete = activitiesCalls
            Response.success(Unit)
        }
        val (history, repository) = service(
            TraktSyncSnapshot(
                schemaVersion = TRAKT_SNAPSHOT_SCHEMA_VERSION,
                isInitialized = true,
                activities = TraktSyncActivities(all = "2026-12-09T09:00:00.000Z"),
                playback = listOf(moviePlayback(11, shawshankMovie, 30f, "2026-12-01T00:00:00Z"))
            )
        )
        repository.ensureLoaded()

        history.removePlayback("tt0111161", null, null)

        assertEquals(0, callsAtDelete)
        assertTrue(repository.state.value.snapshot.playback.isEmpty())
    }

    @Test
    fun `a session only known locally is looked up on Trakt before it is removed`() = runBlocking {
        var callsAtDelete = -1
        coEvery { api.deletePlayback(any(), any()) } coAnswers {
            callsAtDelete = activitiesCalls
            Response.success(Unit)
        }
        val (history, repository) = service(
            TraktSyncSnapshot(
                schemaVersion = TRAKT_SNAPSHOT_SCHEMA_VERSION,
                isInitialized = true,
                activities = TraktSyncActivities(all = "2026-12-09T09:00:00.000Z"),
                playback = listOf(moviePlayback(-5, shawshankMovie, 30f, "2026-12-01T00:00:00Z"))
            )
        )
        repository.ensureLoaded()

        history.removePlayback("tt0111161", null, null)

        assertEquals(1, activitiesCalls)
        assertEquals(-1, callsAtDelete)
    }

    private val emptySnapshot = TraktSyncSnapshot(
        schemaVersion = TRAKT_SNAPSHOT_SCHEMA_VERSION,
        isInitialized = true,
        activities = TraktSyncActivities(all = "2026-12-09T09:00:00.000Z")
    )

    private val shawshankProgress = WatchProgress(
        contentId = "tt0111161",
        contentType = "movie",
        name = "The Shawshank Redemption",
        poster = null,
        backdrop = null,
        logo = null,
        videoId = "tt0111161",
        season = null,
        episode = null,
        episodeTitle = null,
        position = 1L,
        duration = 1L,
        lastWatched = ms("2026-12-09T10:00:00Z"),
        progressPercent = 100f
    )

    @Test
    fun `a watched tick shows while Trakt is asked and goes when the write fails`() = runBlocking {
        val (history, repository) = service(emptySnapshot)
        repository.ensureLoaded()
        var shownDuringWrite = false
        coEvery { api.addHistory(any(), any()) } coAnswers {
            shownDuringWrite = repository.projection.value.isMovieWatched("tt0111161", null)
            Response.error(503, "".toResponseBody())
        }

        assertThrows(IllegalStateException::class.java) {
            runBlocking { history.markAsWatched(shawshankProgress, "The Shawshank Redemption", 1994) }
        }

        assertTrue(shownDuringWrite)
        assertFalse(repository.projection.value.isMovieWatched("tt0111161", null))
    }

    @Test
    fun `a watched tick Trakt accepted stays`() = runBlocking {
        val (history, repository) = service(emptySnapshot)
        repository.ensureLoaded()
        coEvery { api.addHistory(any(), any()) } returns Response.success(
            TraktHistoryAddResponseDto(added = TraktHistoryRemoveCountDto(movies = 1))
        )

        history.markAsWatched(shawshankProgress, "The Shawshank Redemption", 1994)

        assertTrue(repository.projection.value.isMovieWatched("tt0111161", null))
    }

    @Test
    fun `an unwatched tick comes back when Trakt does not confirm the removal`() = runBlocking {
        val (history, repository) = service(emptySnapshot.copy(watchedMovies = listOf(shawshankMovie)))
        repository.ensureLoaded()
        var shownDuringWrite = true
        coEvery { api.removeHistory(any(), any()) } coAnswers {
            shownDuringWrite = repository.projection.value.isMovieWatched("tt0111161", null)
            Response.error(503, "".toResponseBody())
        }

        history.removeFromHistory("tt0111161", null, null, null)

        assertFalse(shownDuringWrite)
        assertTrue(repository.projection.value.isMovieWatched("tt0111161", null))
    }

    @Test
    fun `an unwatched episode tick uses the Trakt numbering`() = runBlocking {
        val mapping = mockk<TraktEpisodeMappingService> {
            coEvery { resolveTraktEpisode(any(), any(), any(), 2, 1, any()) } returns
                TraktEpisodeResolution.Mapped(EpisodeMappingEntry(1, 21))
        }
        val bleach = traktShow(
            "tt0434665", 30984, 30857, "Bleach",
            episodes = listOf(
                watchedEpisode(1, 21, "2026-12-01T00:00:00Z"),
                watchedEpisode(2, 1, "2026-12-02T00:00:00Z")
            )
        )
        val (history, repository) = service(emptySnapshot.copy(watchedShows = listOf(bleach)), mapping)
        repository.ensureLoaded()
        var duringWrite: Set<Pair<Int, Int>>? = null
        coEvery { api.removeHistory(any(), any()) } coAnswers {
            duringWrite = repository.projection.value.watchedShowEpisodes["tt0434665"]
            Response.error(503, "".toResponseBody())
        }

        history.removeFromHistory("tt0434665", "kitsu:12:1", 2, 1)

        assertEquals(setOf(2 to 1), duringWrite)
        assertEquals(setOf(1 to 21, 2 to 1), repository.projection.value.watchedShowEpisodes["tt0434665"])
    }

    @Test
    fun `an episode with no known Trakt number shows no unwatched tick`() = runBlocking {
        val mapping = mockk<TraktEpisodeMappingService> {
            coEvery { resolveTraktEpisode(any(), any(), any(), any(), any(), any()) } returns TraktEpisodeResolution.Unavailable
        }
        val bleach = traktShow("tt0434665", 30984, 30857, "Bleach", episodes = listOf(watchedEpisode(2, 1, "2026-12-02T00:00:00Z")))
        val (history, repository) = service(emptySnapshot.copy(watchedShows = listOf(bleach)), mapping)
        repository.ensureLoaded()

        history.removeFromHistory("tt0434665", "kitsu:12:1", 2, 1)

        coVerify(exactly = 0) { api.removeHistory(any(), any()) }
        assertEquals(setOf(2 to 1), repository.projection.value.watchedShowEpisodes["tt0434665"])
    }

    private fun sentEpisodes(
        watched: List<Int>,
        marked: List<Int>,
        paused: Int? = null,
        checkTimeoutMs: Long = 10_000L
    ): List<Int?> = runBlocking {
        val show = traktShow(
            "tt0434665", 30984, 30857, "Bleach",
            episodes = watched.map { watchedEpisode(2, it, "2026-06-10T20:00:00Z") }
        )
        val mapping = mockk<TraktEpisodeMappingService> {
            coEvery { resolveTraktEpisode(any(), any(), any(), any(), any(), any()) } returns TraktEpisodeResolution.Unchanged
        }
        val requests = mutableListOf<TraktHistoryAddRequestDto>()
        coEvery { api.addHistory(any(), capture(requests)) } returns Response.success(
            TraktHistoryAddResponseDto(added = TraktHistoryRemoveCountDto(episodes = 1))
        )
        val (history, repository) = service(
            TraktSyncSnapshot(
                schemaVersion = TRAKT_SNAPSHOT_SCHEMA_VERSION,
                isInitialized = true,
                activities = TraktSyncActivities(all = "2026-12-09T09:00:00.000Z"),
                watchedShows = listOf(show),
                ratings = emptyList(),
                playback = listOfNotNull(paused?.let { episodePlayback(22, show, 2, it, 40f, "2026-12-02T00:00:00Z") })
            ),
            mapping
        )
        repository.ensureLoaded()
        history.missingCheckTimeoutMs = checkTimeoutMs
        history.markSeasonWatchedBatch(marked.map(::bleachEpisode))
        requests.flatMap { it.shows.orEmpty() }.flatMap { it.seasons.orEmpty() }
            .flatMap { it.episodes.orEmpty() }.map { it.number }
    }

    @Test
    fun `marking several episodes sends only the ones Trakt does not have`() {
        assertEquals(listOf<Int?>(3), sentEpisodes(watched = listOf(1, 2), marked = listOf(1, 2, 3)))
    }

    @Test
    fun `marking several episodes Trakt already has sends nothing`() {
        assertEquals(emptyList<Int?>(), sentEpisodes(watched = listOf(1, 2), marked = listOf(1, 2)))
    }

    @Test
    fun `a watched episode with a paused replay is still sent`() {
        assertEquals(listOf<Int?>(2), sentEpisodes(watched = listOf(1, 2), marked = listOf(1, 2), paused = 2))
    }

    @Test
    fun `the last known history decides when Trakt cannot be asked`() {
        activitiesFailure = IOException("offline")
        assertEquals(listOf<Int?>(3), sentEpisodes(watched = listOf(1, 2), marked = listOf(1, 2, 3)))
    }

    @Test
    fun `the last known history decides when Trakt takes too long to answer`() {
        activitiesGate = CompletableDeferred()
        assertEquals(
            listOf<Int?>(3),
            sentEpisodes(watched = listOf(1, 2), marked = listOf(1, 2, 3), checkTimeoutMs = 50L)
        )
    }

    @Test
    fun `ticks for several episodes show before Trakt has said which ones it has`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        activitiesGate = gate
        val mapping = mockk<TraktEpisodeMappingService> {
            coEvery { resolveTraktEpisode(any(), any(), any(), any(), any(), any()) } returns TraktEpisodeResolution.Unchanged
        }
        coEvery { api.addHistory(any(), any()) } returns Response.success(
            TraktHistoryAddResponseDto(added = TraktHistoryRemoveCountDto(episodes = 2))
        )
        val (history, repository) = service(emptySnapshot.copy(ratings = emptyList()), mapping)
        repository.ensureLoaded()

        val marking = launch(Dispatchers.Default) {
            history.markSeasonWatchedBatch(listOf(bleachEpisode(1), bleachEpisode(2)))
        }
        withTimeout(5_000L) {
            while (repository.projection.value.watchedShowEpisodes["tt0434665"] != setOf(2 to 1, 2 to 2)) delay(10L)
        }
        coVerify(exactly = 0) { api.addHistory(any(), any()) }

        gate.complete(Unit)
        withTimeout(5_000L) { marking.join() }
        coVerify(exactly = 1) { api.addHistory(any(), any()) }
        assertEquals(setOf(2 to 1, 2 to 2), repository.projection.value.watchedShowEpisodes["tt0434665"])
    }
}

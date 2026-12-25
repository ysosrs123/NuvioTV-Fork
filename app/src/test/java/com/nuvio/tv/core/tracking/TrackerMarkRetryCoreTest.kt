package com.nuvio.tv.core.tracking

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerMarkRetryCoreTest {
    private class MemoryStore : PendingTrackerMarkStore {
        var marks = emptyList<PendingTrackerMark>()
        override fun read() = marks
        override fun write(marks: List<PendingTrackerMark>) { this.marks = marks }
    }

    private class FakeWriter(override val providerId: TrackingProviderId) : TrackingHistoryWriter {
        var fail = false
        val sent = mutableListOf<Pair<Int, TrackingHistoryItem>>()
        override suspend fun addToHistory(profileId: Int, items: Collection<TrackingHistoryItem>): TrackingMutationResult {
            if (fail) error("tracker down")
            items.forEach { sent += profileId to it }
            return TrackingMutationResult(attemptedCount = items.size)
        }
        override suspend fun removeFromHistory(profileId: Int, items: Collection<TrackingMediaReference>) =
            TrackingMutationResult(attemptedCount = items.size)
    }

    private val episode = TrackingMediaReference(
        kind = TrackingMediaKind.SHOW, title = "Show", ids = TrackingExternalIds(imdb = "tt1"),
        episode = TrackingEpisode(season = 1, number = 2)
    )
    private val failure = listOf(TrackingScrobbleFailure(TrackingProviderId.TRAKT, RuntimeException("502")))

    private fun setUp(now: Long = 1_000L, profile: Int = 1, connected: Boolean = true): Triple<MemoryStore, FakeWriter, TrackerMarkRetryCore> {
        val store = MemoryStore()
        val trakt = FakeWriter(TrackingProviderId.TRAKT)
        val core = TrackerMarkRetryCore(store, { if (it == TrackingProviderId.TRAKT) trakt else null }, { connected }, { profile }, { now })
        return Triple(store, trakt, core)
    }

    @Test fun aFailedEndOfEpisodeIsSentLaterAsWatchedWithItsOwnTime() = runTest {
        val (store, trakt, core) = setUp()
        core.noteFailedStops(1, TrackingScrobbleEvent(episode, 95.0), failure)
        assertEquals(1, store.marks.size)

        assertEquals(1, core.retry())
        assertEquals(listOf(1 to TrackingHistoryItem(episode, 1_000L)), trakt.sent)
        assertTrue(store.marks.isEmpty())
    }

    @Test fun aStopBeforeTheEndIsNotKept() = runTest {
        val (store, _, core) = setUp()
        core.noteFailedStops(1, TrackingScrobbleEvent(episode, 40.0), failure)
        core.noteFailedStops(1, TrackingScrobbleEvent(episode, 95.0, sessionless = true), failure)
        assertTrue(store.marks.isEmpty())
    }

    @Test fun theCreditsCountAsTheEnd() = runTest {
        val (store, _, core) = setUp()
        core.noteFailedStops(1, TrackingScrobbleEvent(episode, 72.0, contentEndPercent = 70.0), failure)
        assertEquals(1, store.marks.size)
    }

    @Test fun aSeriesWithoutAnEpisodeIsNeverMarkedWhole() = runTest {
        val (store, _, core) = setUp()
        core.noteFailedStops(1, TrackingScrobbleEvent(episode.copy(episode = null), 95.0), failure)
        assertTrue(store.marks.isEmpty())
    }

    @Test fun stillFailingCountsAnAttemptAndGivesUpAfterTheLimit() = runTest {
        val (store, trakt, core) = setUp()
        core.noteFailedStops(1, TrackingScrobbleEvent(episode, 95.0), failure)
        trakt.fail = true
        repeat(TrackerMarkRetryCore.MAX_ATTEMPTS) { core.retry() }
        assertEquals(TrackerMarkRetryCore.MAX_ATTEMPTS, store.marks.single().attempts)
        core.retry()
        assertTrue(store.marks.isEmpty())
    }

    @Test fun anotherProfileOrASignedOutTrackerWaits() = runTest {
        val (store, trakt, core) = setUp(profile = 2)
        core.noteFailedStops(1, TrackingScrobbleEvent(episode, 95.0), failure)
        assertEquals(0, core.retry())
        assertEquals(1, store.marks.size)
        assertTrue(trakt.sent.isEmpty())
    }

    @Test fun aMarkOutlivesAnEndedSignInAndGoesOnlyToTheSameAccount() = runTest {
        val store = MemoryStore()
        val trakt = FakeWriter(TrackingProviderId.TRAKT)
        var now = 1_000L
        var connected = false
        var signedIn: String? = null
        val core = TrackerMarkRetryCore(store, { trakt }, { connected }, { 1 }, { now }, { _, _, ended -> signedIn ?: "viewer".takeIf { ended } })
        core.noteFailedStops(1, TrackingScrobbleEvent(episode, 95.0), failure)
        assertEquals("viewer", store.marks.single().account)

        core.retry()
        now += TrackerMarkRetryCore.MAX_AGE_MS + 1
        connected = true
        assertEquals(0, core.retry())
        assertEquals(0, store.marks.single().attempts)

        signedIn = "viewer"
        assertEquals(1, core.retry())
        assertEquals(listOf(1 to TrackingHistoryItem(episode, 1_000L)), trakt.sent)

        core.noteFailedStops(1, TrackingScrobbleEvent(episode, 95.0), failure)
        signedIn = "someone-else"
        assertEquals(0, core.retry())
        assertTrue(store.marks.isEmpty())
    }

    @Test fun aLaterEndTheTrackerTookDropsTheKeptMark() = runTest {
        val (store, trakt, core) = setUp()
        core.noteFailedStops(1, TrackingScrobbleEvent(episode, 95.0), failure)
        core.noteFailedStops(1, TrackingScrobbleEvent(episode, 96.0), emptyList(), setOf(TrackingProviderId.SIMKL))
        assertEquals(1, store.marks.size)
        core.noteFailedStops(1, TrackingScrobbleEvent(episode, 97.0), emptyList(), setOf(TrackingProviderId.TRAKT))
        assertTrue(store.marks.isEmpty())
        assertEquals(0, core.retry())
        assertTrue(trakt.sent.isEmpty())
    }

    @Test fun theSameEpisodeIsKeptOnce() = runTest {
        val (store, _, core) = setUp()
        core.noteFailedStops(1, TrackingScrobbleEvent(episode, 95.0), failure)
        core.noteFailedStops(1, TrackingScrobbleEvent(episode, 99.0), failure)
        assertEquals(1, store.marks.size)
    }
}

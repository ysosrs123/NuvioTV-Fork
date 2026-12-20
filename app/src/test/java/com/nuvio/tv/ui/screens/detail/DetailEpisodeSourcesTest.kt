package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.data.local.WatchedItemsPreferences
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.repository.WatchProgressRepository
import com.nuvio.tv.profileManagerMock
import com.nuvio.tv.testWatchProgress
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DetailEpisodeSourcesTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val contentId = "tt_show"
    private val activeProfileIds = MutableStateFlow(1)
    private val ready = MutableStateFlow(false)
    private val profileManager = profileManagerMock(activeProfileIds, ready)

    private val episodeProgress = mapOf(
        1 to MutableStateFlow<Map<Pair<Int, Int>, WatchProgress>>(emptyMap()),
        3 to MutableStateFlow<Map<Pair<Int, Int>, WatchProgress>>(emptyMap())
    )
    private val watchedEpisodes = mapOf(1 to emptySet(), 3 to setOf(1 to 1))

    private val watchProgressRepository = mockk<WatchProgressRepository>(relaxed = true) {
        every { getAllEpisodeProgress(contentId, any<Int>()) } answers { episodeProgress.getValue(secondArg()) }
    }

    private val watchedItemsPreferences = mockk<WatchedItemsPreferences>(relaxed = true) {
        every { getWatchedEpisodesForContent(contentId, any()) } answers {
            flowOf(watchedEpisodes.getValue(secondArg<Int>()))
        }
    }

    @Test
    fun `episode sources tag local marks and partial progress through a switch to an empty profile`() =
        runTest(mainDispatcherRule.dispatcher) {
            val partial = testWatchProgress(
                contentId, "series", "Show", "$contentId:1:2", 1, 2, position = 600_000L, duration = 1_200_000L
            )
            val progress = mapOf((1 to 2) to partial)
            episodeProgress.getValue(3).value = progress
            val sources = DetailEpisodeSources(profileManager, watchedItemsPreferences, watchProgressRepository)
            val marks = record(sources.watchedEpisodes(contentId))
            val positions = record(sources.episodeProgress(contentId))
            runCurrent()
            assertTrue(marks.isEmpty() && positions.isEmpty())

            activeProfileIds.value = 3
            ready.value = true
            runCurrent()
            assertEquals(listOf(ProfileScoped(3, setOf(1 to 1) to progress)), marks)
            assertEquals(listOf(ProfileScoped(3, progress)), positions)

            activeProfileIds.value = 1
            runCurrent()
            val empty = emptyMap<Pair<Int, Int>, WatchProgress>()
            assertEquals(ProfileScoped(1, emptySet<Pair<Int, Int>>() to empty), marks.last())
            assertEquals(ProfileScoped(1, empty), positions.last())
        }

    private fun <T> TestScope.record(source: Flow<T>): List<T> {
        val seen = mutableListOf<T>()
        backgroundScope.launch { source.collect { seen += it } }
        return seen
    }
}

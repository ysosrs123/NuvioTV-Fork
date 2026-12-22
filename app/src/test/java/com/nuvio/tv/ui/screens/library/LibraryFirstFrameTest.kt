package com.nuvio.tv.ui.screens.library

import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.domain.model.LibraryEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LibraryFirstFrameTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private fun LibraryViewModelTestFixture.entry(name: String, listedAt: Long, vararg genres: String) = LibraryEntry(
        id = "tmdb:$name", type = "movie", name = name, poster = null, background = null, logo = null,
        description = null, releaseInfo = null, imdbRating = null, genres = genres.toList(), addonBaseUrl = null,
        listKeys = setOf(tab.key), listedAt = listedAt, trackingProviderId = "mdblist"
    )

    @Test
    fun `a second visit starts on the last library state without the loading screen`() = runTest {
        val first = LibraryViewModelTestFixture()
        first.items.value = listOf(first.entry("Alpha", 3), first.entry("Bravo", 2))
        runCurrent()
        val shown = first.viewModel.uiState.value.visibleItems.map { it.name }

        val second = LibraryViewModelTestFixture(memory = first.memory)
        val seeded = second.viewModel.uiState.value
        assertFalse(seeded.isLoading)
        assertEquals(shown, seeded.visibleItems.map { it.name })
    }

    @Test
    fun `the first visit and another profile still start loading`() = runTest {
        val first = LibraryViewModelTestFixture()
        first.items.value = listOf(first.entry("Alpha", 3))
        runCurrent()
        assertTrue(LibraryViewModelTestFixture().viewModel.uiState.value.isLoading)
        assertNull(first.memory.seed(2))
    }

    @Test
    fun `a seeded state drops dialogs, messages and pending work`() {
        val memory = LibraryStateMemory()
        memory.remember(1, LibraryUiState(
            isLoading = false, showManageDialog = true, pendingOperation = true, errorMessage = "Failed",
            transientMessage = "Saved", listEditorState = LibraryListEditorState(LibraryListEditorState.Mode.CREATE),
            resolvingCloudFileKey = "file", sortSelectionVersion = 4L, manageSelectedListKey = "list"
        ))
        val seeded = memory.seed(1)!!
        assertEquals(0L, seeded.sortSelectionVersion)
        assertNull(seeded.manageSelectedListKey)
        assertFalse(seeded.showManageDialog)
        assertFalse(seeded.pendingOperation)
        assertNull(seeded.errorMessage)
        assertNull(seeded.transientMessage)
        assertNull(seeded.listEditorState)
        assertNull(seeded.resolvingCloudFileKey)
    }

    @Test
    fun `a filtered library is not remembered, so the next visit starts unfiltered as before`() {
        val memory = LibraryStateMemory()
        memory.remember(1, LibraryUiState(isLoading = false))
        memory.remember(1, LibraryUiState(isLoading = false, selectedGenre = "Drama"))
        assertNull(memory.seed(1))
        memory.remember(1, LibraryUiState(isLoading = false, selectedWatchedFilter = LibraryWatchedFilter.WATCHED))
        assertNull(memory.seed(1))
    }

    @Test
    fun `a state still loading is not remembered`() {
        val memory = LibraryStateMemory()
        memory.remember(1, LibraryUiState(isLoading = true))
        assertNull(memory.seed(1))
    }

    @Test
    fun `filtering off the main thread gives the same titles as before`() = runTest {
        val onMain = LibraryViewModelTestFixture()
        val offMain = LibraryViewModelTestFixture(filterOnMain = false)
        for (f in listOf(onMain, offMain)) {
            f.items.value = listOf(f.entry("Zulu", 5, "Drama"), f.entry("Alpha", 9, "Comedy"), f.entry("Mike", 1, "Drama"))
        }
        runCurrent()
        val expected = onMain.viewModel.uiState.value.visibleItems.map { it.name }
        assertEquals(3, expected.size)
        val actual = withContext(Dispatchers.Default) {
            withTimeout(10_000) { offMain.viewModel.uiState.first { it.visibleItems.size == 3 } }
        }
        assertEquals(expected, actual.visibleItems.map { it.name })
        assertFalse(actual.isLoading)
    }

    @Test
    fun `building the view model reads the library off the calling thread`() = runTest {
        val caller = Thread.currentThread()
        val f = LibraryViewModelTestFixture(filterOnMain = false, observersOnMain = false)
        withContext(Dispatchers.Default) {
            withTimeout(10_000) { while (f.observerThreads.isEmpty()) kotlinx.coroutines.delay(5) }
        }
        assertTrue(f.observerThreads.none { it === caller })
    }

    @Test
    fun `cloud settings and the profile are watched on the main thread`() = runTest {
        val main = Thread.currentThread()
        val f = LibraryViewModelTestFixture(filterOnMain = false, observersOnMain = false)
        withContext(Dispatchers.Default) {
            withTimeout(10_000) { f.viewModel.uiState.first { it.listManagement != null && it.isSourceAvailable } }
        }
        runCurrent()
        assertEquals(listOf(main), f.cloudSettingsThreads.toList())

        f.viewModel.onOpenManageLists()
        f.profile.value = 2
        Thread.sleep(200)
        assertTrue(f.viewModel.uiState.value.showManageDialog)
        runCurrent()
        assertFalse(f.viewModel.uiState.value.showManageDialog)
    }

    @Test
    fun `the restored poster index skips the header rows`() {
        assertEquals(3, libraryPosterGridIndex(0, listActionsShown = false))
        assertEquals(4, libraryPosterGridIndex(0, listActionsShown = true))
        assertEquals(17, libraryPosterGridIndex(13, listActionsShown = true))
    }
}

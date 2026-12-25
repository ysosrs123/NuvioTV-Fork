package com.nuvio.tv.core.profile

import android.content.Context
import com.nuvio.tv.data.local.ContinueWatchingSnapshotStorage
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.domain.model.UserProfile
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class ActiveProfileUnpickedTest {
    private val dir = Files.createTempDirectory("profile-unpicked-").toFile()

    /** The active profile and whether nobody picked it, as one saved state. */
    private val saved = MutableStateFlow(2 to false)

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun TestScope.manager(): ProfileManager {
        val context = mockk<Context>(relaxed = true)
        every { context.filesDir } returns dir
        val store = mockk<ProfileDataStore>(relaxed = true) {
            every { activeProfileId } returns saved.map { it.first }
            every { activeProfileUnpicked } returns saved.map { it.second }
            every { profilesList } returns flowOf(listOf(UserProfile(1, "main", "#1E88E5")))
            every { hasEverSelectedProfile } returns flowOf(true)
            every { rememberLastProfileEnabled } returns flowOf(true)
            every { confirmExitEnabled } returns flowOf(false)
            every { startupSplashEnabled } returns flowOf(true)
        }
        coEvery { store.setActiveProfile(any()) } coAnswers { saved.value = firstArg<Int>() to false }
        return ProfileManager(
            store, mockk(relaxed = true), emptySet(), context, StandardTestDispatcher(testScheduler),
            ContinueWatchingSnapshotStorage(context)
        )
    }

    @Test
    fun `the main profile never shows as active before it is known that nobody picked it`() = runTest {
        val manager = manager()
        advanceUntilIdle()
        assertFalse(manager.activeProfileUnpicked.value)
        val seen = mutableListOf<Pair<Int, Boolean>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            manager.activeProfileId.collect { seen += it to manager.activeProfileUnpicked.value }
        }

        saved.value = 1 to true
        advanceUntilIdle()

        assertEquals(listOf(2 to false, 1 to true), seen)
    }

    @Test
    fun `a pick ends it at once`() = runTest {
        val manager = manager()
        saved.value = 1 to true
        advanceUntilIdle()
        assertTrue(manager.activeProfileUnpicked.value)

        assertTrue(manager.setActiveProfile(1))
        assertFalse(manager.activeProfileUnpicked.value)
        advanceUntilIdle()
        assertFalse(manager.activeProfileUnpicked.value)
    }

    @Test
    fun `it is still known after a restart`() = runTest {
        saved.value = 1 to true
        val manager = manager()
        assertTrue(manager.savedActiveProfileUnpicked())
        assertTrue(manager.activeProfileUnpicked.value)
    }
}

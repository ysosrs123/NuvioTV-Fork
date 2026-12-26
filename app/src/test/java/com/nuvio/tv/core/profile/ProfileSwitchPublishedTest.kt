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
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileSwitchPublishedTest {
    private val dir = Files.createTempDirectory("profile-switch-").toFile()
    private val saved = MutableStateFlow(1)

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun TestScope.manager(onSwitch: (Int) -> Unit): ProfileManager {
        val context = mockk<Context>(relaxed = true)
        every { context.filesDir } returns dir
        val store = mockk<ProfileDataStore>(relaxed = true) {
            every { activeProfileId } returns saved
            every { profilesList } returns flowOf(listOf(1, 5).map { UserProfile(it, "profile$it", "#1E88E5") })
            every { hasEverSelectedProfile } returns flowOf(true)
            every { rememberLastProfileEnabled } returns flowOf(false)
            every { confirmExitEnabled } returns flowOf(false)
            every { startupSplashEnabled } returns flowOf(true)
        }
        coEvery { store.setActiveProfile(any()) } coAnswers { onSwitch(firstArg()) }
        return ProfileManager(
            store, mockk(relaxed = true), emptySet(), context, StandardTestDispatcher(testScheduler),
            ContinueWatchingSnapshotStorage(context)
        )
    }

    @Test
    fun `a switch returns with the new number in place`() = runTest {
        val manager = manager { saved.value = it }
        advanceUntilIdle()
        assertTrue(manager.setActiveProfile(5))
        assertEquals(5, manager.activeProfileId.value)
        assertEquals(5, manager.resolvedActiveProfileId.value)
    }

    @Test
    fun `a switch whose number never arrives still returns`() = runTest {
        val manager = manager { }
        advanceUntilIdle()
        manager.setActiveProfile(5)
        assertEquals(1, manager.activeProfileId.value)
        assertEquals(2_000L, testScheduler.currentTime)
    }

    @Test
    fun `picking a profile that is gone says so and keeps the active one`() = runTest {
        val manager = manager { saved.value = it }
        advanceUntilIdle()
        assertFalse(manager.setActiveProfile(4))
        assertEquals(1, manager.activeProfileId.value)
        assertEquals(0L, testScheduler.currentTime)
    }
}

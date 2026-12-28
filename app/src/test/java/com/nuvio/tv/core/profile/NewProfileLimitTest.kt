package com.nuvio.tv.core.profile

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.core.ratinglimit.RatingLimit
import com.nuvio.tv.core.ratinglimit.RatingLimitGate
import com.nuvio.tv.core.ratinglimit.ratingLimitGate
import com.nuvio.tv.data.local.ContinueWatchingSnapshotStorage
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.domain.model.UserProfile
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class NewProfileLimitTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val steps = mutableListOf<String>()
    private var saves = true
    private val gate = mockk<RatingLimitGate> {
        every { forgetProfile(any()) } answers { steps += "forget ${firstArg<Int>()}" }
        every { saveForNewProfile(any(), any()) } answers { steps += "limit ${firstArg<Int>()}"; saves }
    }

    @Before
    fun setUp() {
        mockkStatic(::ratingLimitGate)
        every { ratingLimitGate(any()) } returns gate
    }

    @After
    fun tearDown() = unmockkStatic(::ratingLimitGate)

    private fun withManager(storeFails: Boolean = false, block: suspend (ProfileManager) -> Unit) = runBlocking {
        withTimeout(15_000) {
            val editor = mockk<SharedPreferences.Editor>(relaxed = true) { every { remove(any()) } returns this@mockk }
            val prefs = mockk<SharedPreferences>(relaxed = true) { every { edit() } returns editor }
            val context = mockk<Context>(relaxed = true) {
                every { filesDir } returns folder.root
                every { getSharedPreferences(any(), any()) } returns prefs
            }
            val entries = MutableStateFlow(listOf(UserProfile(1, "Main", "#1E88E5")))
            val data = mockk<ProfileDataStore>(relaxed = true) {
                every { profilesList } returns entries
                every { activeProfileId } returns MutableStateFlow(1)
                every { hasEverSelectedProfile } returns MutableStateFlow(true)
                every { rememberLastProfileEnabled } returns MutableStateFlow(false)
                every { confirmExitEnabled } returns MutableStateFlow(false)
                every { startupSplashEnabled } returns MutableStateFlow(true)
                coEvery { upsertProfile(any()) } answers {
                    if (storeFails) throw IOException("full")
                    steps += "listed ${firstArg<UserProfile>().id}"
                    entries.value = entries.value + firstArg<UserProfile>()
                }
            }
            val factory = mockk<ProfileDataStoreFactory>(relaxed = true) {
                every { historyGenerationChanges } returns MutableStateFlow(0L)
            }
            val manager = ProfileManager(data, factory, emptySet(), context, ContinueWatchingSnapshotStorage(context))
            try {
                manager.profiles.first { it.size == 1 }
                block(manager)
            } finally {
                val scope = ProfileManager::class.java.getDeclaredField("scope").apply { isAccessible = true }.get(manager) as CoroutineScope
                scope.coroutineContext[Job]!!.cancelAndJoin()
            }
        }
    }

    @Test
    fun `the limit is saved before the profile can be seen`() = withManager { manager ->
        assertNotNull(manager.createProfile("Mia", "#ffffff", ratingLimit = RatingLimit.PG))
        assertEquals(listOf("forget 2", "limit 2", "listed 2"), steps)
    }

    @Test
    fun `without the limit there is no profile`() = withManager { manager ->
        saves = false
        assertNull(manager.createProfile("Mia", "#ffffff", ratingLimit = RatingLimit.PG))
        assertEquals(listOf("forget 2", "limit 2"), steps)
        assertEquals(1, manager.profiles.value.size)
    }

    @Test
    fun `a profile that could not be saved leaves no limit behind`() = withManager(storeFails = true) { manager ->
        assertTrue(runCatching { manager.createProfile("Mia", "#ffffff", ratingLimit = RatingLimit.PG) }.isFailure)
        assertEquals(listOf("forget 2", "limit 2", "forget 2"), steps)
    }

    @Test
    fun `without a limit nothing is saved for it`() = withManager { manager ->
        assertNotNull(manager.createProfile("Mia", "#ffffff"))
        assertEquals(listOf("forget 2", "listed 2"), steps)
    }
}

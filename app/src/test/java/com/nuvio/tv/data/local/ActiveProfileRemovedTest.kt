package com.nuvio.tv.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.domain.model.UserProfile
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Files

/** The main profile takes the place of a removed one, but nobody picked it. */
class ActiveProfileRemovedTest {
    private val memory = TestPreferencesStore()
    private val store = run {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        every { context.filesDir } returns Files.createTempDirectory("active-removed-").toFile().apply { deleteOnExit() }
        every { context.getString(any(), *anyVararg()) } returns "Primary"
        ProfileDataStore(context, Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()).also {
            ProfileDataStore::class.java.getDeclaredField("dataStore").apply { isAccessible = true }.set(it, memory)
        }
    }
    private val active get() = memory.value[intPreferencesKey("active_profile_id")]
    private val unpicked get() = memory.value[booleanPreferencesKey("active_profile_unpicked")]

    private fun profiles(vararg ids: Int) = ids.map { UserProfile(it, "profile$it", "#1E88E5") }

    @Test
    fun `removed on another device`() = runTest {
        store.replaceAllProfiles(profiles(1, 2))
        store.setActiveProfile(2)
        store.replaceAllProfiles(profiles(1))
        assertEquals(1, active)
        assertEquals(true, unpicked)
    }

    @Test
    fun `removed on this box`() = runTest {
        store.replaceAllProfiles(profiles(1, 2))
        store.setActiveProfile(2)
        store.deleteProfile(2)
        assertEquals(1, active)
        assertEquals(true, unpicked)
    }

    @Test
    fun `a pick ends it`() = runTest {
        store.replaceAllProfiles(profiles(1, 2))
        store.setActiveProfile(2)
        store.deleteProfile(2)
        store.setActiveProfile(1)
        assertNull(unpicked)
    }

    @Test
    fun `removing another profile or a normal update asks nothing`() = runTest {
        store.replaceAllProfiles(profiles(1, 2, 3))
        store.setActiveProfile(2)
        store.deleteProfile(3)
        store.replaceAllProfiles(profiles(1, 2))
        assertEquals(2, active)
        assertNull(unpicked)
    }
}

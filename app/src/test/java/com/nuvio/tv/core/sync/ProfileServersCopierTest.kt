package com.nuvio.tv.core.sync

import com.nuvio.tv.core.backup.BackupUsenetSourceStore
import com.nuvio.tv.core.usenet.UsenetProvider
import com.nuvio.tv.core.usenet.UsenetSourceConfiguration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProfileServersCopierTest {
    private class FakeStore(
        override val available: Boolean = true,
        private val failOnUpdate: Boolean = false
    ) : BackupUsenetSourceStore {
        val values = mutableMapOf<Int, UsenetSourceConfiguration>()
        val unreadable = mutableSetOf<Int>()
        override var saveFailures = 0
        override fun read(profileId: Int) = values[profileId] ?: UsenetSourceConfiguration()
        override fun isUnreadable(profileId: Int) = profileId in unreadable
        override fun update(value: UsenetSourceConfiguration, profileId: Int) {
            if (failOnUpdate) saveFailures++ else values[profileId] = value
        }
        override fun awaitWrites() = Unit
    }

    private val source = UsenetSourceConfiguration(
        providers = listOf(UsenetProvider(id = "p1", name = "P", host = "news.example", username = "me"))
    )

    @Test
    fun switchOffCopiesNothing() {
        assertFalse(shouldCopyServers(copyProviderCredentials = false, targetHasRatingLimit = false))
    }

    @Test
    fun profileWithARatingLimitIsLeftOutWhileThatIsOn() {
        assertEquals(!LEAVE_SERVERS_OUT_OF_LIMITED_PROFILES, shouldCopyServers(true, true))
        assertTrue(shouldCopyServers(true, false))
    }

    @Test
    fun usenetIsCopiedToTheTarget() {
        val store = FakeStore().apply { values[1] = source }
        copyUsenetSources(store, 1, 2)
        assertEquals(source, store.values[2])
    }

    @Test
    fun saveFailureIsReported() {
        val store = FakeStore(failOnUpdate = true).apply { values[1] = source }
        try {
            copyUsenetSources(store, 1, 2)
            fail("expected a failure")
        } catch (_: IllegalStateException) {
        }
    }

    @Test
    fun unreadableSourceStopsTheCopy() {
        val store = FakeStore().apply { values[1] = source; unreadable += 1 }
        try {
            copyUsenetSources(store, 1, 2)
            fail("expected a failure")
        } catch (_: IllegalStateException) {
        }
        assertTrue(store.values[2] == null)
    }

    @Test
    fun boxWithoutUsenetCopiesNothing() {
        val store = FakeStore(available = false).apply { values[1] = source }
        copyUsenetSources(store, 1, 2)
        assertTrue(store.values[2] == null)
    }
}

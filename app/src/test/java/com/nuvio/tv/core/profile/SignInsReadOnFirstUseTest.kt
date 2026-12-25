package com.nuvio.tv.core.profile

import com.nuvio.tv.data.floppy.FloppyAuthPersistence
import com.nuvio.tv.data.floppy.FloppyAuthStore
import com.nuvio.tv.data.floppy.FloppyTrackingProvider
import com.nuvio.tv.data.mdblist.MdbListAuthPersistence
import com.nuvio.tv.data.mdblist.MdbListAuthStore
import com.nuvio.tv.data.mdblist.MdbListTokens
import com.nuvio.tv.data.mdblist.MdbListTrackingProvider
import com.nuvio.tv.data.wetrakr.WeTrakrAuthPersistence
import com.nuvio.tv.data.wetrakr.WeTrakrAuthStore
import com.nuvio.tv.data.wetrakr.WeTrakrTokens
import com.nuvio.tv.data.wetrakr.WeTrakrTrackingProvider
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.core.tracking.TrackingProviderRegistry
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInsReadOnFirstUseTest {
    private class Saved : WeTrakrAuthPersistence, MdbListAuthPersistence, FloppyAuthPersistence {
        val values = mutableMapOf<Int, String>()
        val reads = mutableListOf<Int>()
        override fun read(profileId: Int): String? {
            reads += profileId
            return values[profileId]
        }
        override fun write(profileId: Int, value: String?) {
            if (value == null) values.remove(profileId) else values[profileId] = value
        }
        override fun clear() = values.clear()
    }

    @Test
    fun creatingAStoreAndPassingItsStateOnReadsNothing() {
        val saved = Saved()
        val flows = listOf(WeTrakrAuthStore(saved).state, MdbListAuthStore(saved).state, FloppyAuthStore(saved).state)
        flows.forEach { flow -> flow.map { it } }
        assertEquals(emptyList<Int>(), saved.reads)
    }

    @Test
    fun theFirstValueIsAlreadyTheSavedSignIn() = runTest {
        val saved = Saved()
        val first = WeTrakrAuthStore(saved)
        assertTrue(first.authorize(TOKENS, first.scope()))

        assertTrue(WeTrakrAuthStore(saved).state.value.isAuthenticated)
        assertTrue(WeTrakrAuthStore(saved).state.first().isAuthenticated)
        assertEquals("access", WeTrakrAuthStore(saved).authorization()?.tokens?.accessToken)
    }

    @Test
    fun askingForTheAuthorizationFirstStillPublishesTheState() {
        val saved = Saved()
        MdbListAuthStore(saved).let { it.authorize(MDB_TOKENS, it.scope()) }
        val store = MdbListAuthStore(saved)
        saved.reads.clear()

        assertEquals("access", store.authorization()?.tokens?.accessToken)
        assertTrue(store.state.value.isAuthenticated)
        assertEquals(listOf(1), saved.reads)
    }

    @Test
    fun choosingAnotherProfileBeforeTheFirstReadOnlyReadsThatProfile() {
        val saved = Saved()
        WeTrakrAuthStore(saved).let { it.authorize(TOKENS, it.scope()) }
        val store = WeTrakrAuthStore(saved)
        saved.reads.clear()

        store.selectProfile(2)

        assertFalse(store.state.value.isAuthenticated)
        assertEquals(2, store.state.value.scope.profileId)
        assertEquals(listOf(2), saved.reads)
        store.selectProfile(1)
        assertTrue(store.state.value.isAuthenticated)
    }

    @Test
    fun choosingTheProfileItStartsWithReadsItOnce() {
        val saved = Saved()
        val store = FloppyAuthStore(saved)

        store.selectProfile(1)
        store.selectProfile(1)

        assertEquals(listOf(1), saved.reads)
        assertFalse(store.state.value.isAuthenticated)
        assertEquals(listOf(1), saved.reads)
    }

    @Test
    fun aSlowSecureStorageHoldsNeitherTheProvidersNorTheScreensFirstReads() {
        val saved = Saved()
        MdbListAuthStore(saved).let { it.authorize(MDB_TOKENS, it.scope()) }
        val opened = CountDownLatch(1)
        val slow = object : WeTrakrAuthPersistence, MdbListAuthPersistence, FloppyAuthPersistence {
            override fun read(profileId: Int): String? {
                opened.await()
                return saved.values[profileId]
            }
            override fun write(profileId: Int, value: String?) = Unit
            override fun clear() = Unit
        }
        val profiles = mockk<ProfileManager>(relaxed = true) { every { activeProfileId } returns MutableStateFlow(1) }
        val screenThread = Executors.newSingleThreadExecutor()
        val screen = CoroutineScope(screenThread.asCoroutineDispatcher())
        val seen = CopyOnWriteArrayList<Boolean>()
        val firstSeen = CountDownLatch(1)
        try {
            val drawn = screen.async {
                val weTrakr = WeTrakrAuthStore(slow, loadOn = Dispatchers.IO)
                val mdbList = MdbListAuthStore(slow, loadOn = Dispatchers.IO)
                val floppy = FloppyAuthStore(slow, loadOn = Dispatchers.IO)
                val providers = listOf(
                    WeTrakrTrackingProvider(weTrakr, profiles, mockk(relaxed = true)),
                    MdbListTrackingProvider(mdbList, profiles, mockk(relaxed = true)),
                    FloppyTrackingProvider(floppy, mockk(relaxed = true))
                )
                val registry = TrackingProviderRegistry(providers)
                providers.forEach { provider -> screen.launch { provider.isAuthenticated.collect { } } }
                screen.launch {
                    registry.provider(TrackingProviderId.MDBLIST)!!.isAuthenticated.collect {
                        seen += it
                        firstSeen.countDown()
                    }
                }
                repeat(3) { delay(20) }
                assertFalse(registry.isKnownAuthenticated(TrackingProviderId.MDBLIST))
                assertEquals(1, mdbList.scope().profileId)
                assertEquals(1, weTrakr.scope().profileId)
                assertEquals(1, floppy.scope().profileId)
                registry
            }
            val registry = runBlocking { withTimeout(5_000) { drawn.await() } }
            assertEquals(emptyList<Boolean>(), seen)

            opened.countDown()

            assertTrue(firstSeen.await(5, TimeUnit.SECONDS))
            assertEquals(true, seen.first())
            assertTrue(registry.isKnownAuthenticated(TrackingProviderId.MDBLIST))
        } finally {
            opened.countDown()
            screen.cancel()
            screenThread.shutdownNow()
        }
    }

    @Test
    fun theFlowIsMadeOnceAndFollowsChanges() {
        var made = 0
        val source = MutableStateFlow(1)
        val flow = FirstUseStateFlow {
            made++
            source
        }
        assertEquals(null, flow.valueIfMade)
        assertEquals(0, made)
        assertEquals(1, flow.value)
        assertEquals(1, flow.valueIfKnown())
        source.value = 2
        assertEquals(2, flow.value)
        assertEquals(listOf(2), flow.replayCache)
        assertEquals(1, made)
    }

    private companion object {
        val TOKENS = WeTrakrTokens(accessToken = "access", refreshToken = "refresh", expiresAtEpochMs = Long.MAX_VALUE)
        val MDB_TOKENS = MdbListTokens(accessToken = "access", refreshToken = "refresh", expiresAtEpochMs = Long.MAX_VALUE)
    }
}

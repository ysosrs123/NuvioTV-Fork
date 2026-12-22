package com.nuvio.tv.data.mediaserver.silo

import com.nuvio.tv.data.mediaserver.FakeServerProvider
import com.nuvio.tv.data.mediaserver.MemoryServerPersistence
import com.nuvio.tv.data.mediaserver.ServerConnection
import com.nuvio.tv.data.mediaserver.ServerException
import com.nuvio.tv.data.mediaserver.ServerFailure
import com.nuvio.tv.data.mediaserver.ServerLibrary
import com.nuvio.tv.data.mediaserver.ServerMediaKind
import com.nuvio.tv.data.mediaserver.ServerRepository
import com.nuvio.tv.data.mediaserver.ServerSignIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacySiloTest {
    private val legacy = ServerConnection(
        id = "csilo",
        providerId = LegacySilo.ID,
        name = "Silo Box",
        address = "http://192.168.1.20:8096",
        remoteServerId = "s1",
        remoteUserId = "u1",
        userName = "viewer",
        credentialRef = "k1",
        libraries = listOf(
            ServerLibrary("lib1", "Movies", ServerMediaKind.MOVIE, selected = false),
            ServerLibrary("lib2", "Shows", ServerMediaKind.SERIES, selected = true)
        ),
        displayName = "Popcorn"
    )
    private val other = legacy.copy(id = "cfake", providerId = "fake", name = "Den", credentialRef = "k2", displayName = null)
    private val native = FakeServerProvider(id = SiloNativeProvider.ID)
    private val fake = FakeServerProvider()

    private fun savedWithLegacy(): MemoryServerPersistence {
        val persistence = MemoryServerPersistence()
        val writer = ServerRepository(persistence, listOf(fake), CoroutineScope(Dispatchers.Unconfined))
        writer.store(legacy, token = "secret")
        writer.store(other, token = "other-token")
        return persistence
    }

    private fun reload(persistence: MemoryServerPersistence) =
        ServerRepository(persistence, listOf(fake, native), CoroutineScope(Dispatchers.Unconfined))

    @Test
    fun aSavedOldStyleSiloLoadsAndStaysUntilTheViewerActs() {
        val persistence = savedWithLegacy()
        val repository = reload(persistence)

        val connection = repository.connection("csilo")!!
        assertNull(repository.provider(connection))
        assertEquals(listOf("csilo", "cfake"), repository.uiState.value.connections.map { it.id })
        assertEquals(listOf("cfake"), repository.enabledConnections().map { it.id })
        assertEquals(ServerFailure.AUTH_REQUIRED, repository.uiState.value.failures["csilo"])
        assertNull(repository.uiState.value.failures["cfake"])
        assertEquals("silo · Popcorn", repository.sourceLabel(connection))
        assertTrue(repository.authHeadersFor("http://192.168.1.20:8096/Videos/1/stream").isEmpty())

        repository.setEnabled("cfake", false)
        val again = reload(persistence)
        again.ensureLoaded()
        assertEquals(listOf("csilo", "cfake"), again.uiState.value.connections.map { it.id })
        assertEquals("secret", again.session("csilo")?.token)
    }

    @Test
    fun callsOnAnOldStyleSiloFailWithoutReachingAnyServer() = runTest {
        val repository = reload(savedWithLegacy())

        val error = runCatching { repository.call("csilo") { provider, session -> provider.libraries(session) } }
            .exceptionOrNull() as ServerException

        assertEquals(ServerFailure.UNSUPPORTED, error.failure)
    }

    @Test
    fun signingInWithSilosOwnSignInReplacesItAndKeepsItsChoices() = runTest {
        val repository = reload(savedWithLegacy())

        val signedIn = repository.connectWith(native, replacing = "csilo") {
            ServerSignIn("https://silo.example", "Silo Box", "srv", "u9", "viewer", "t1")
        }

        val connections = repository.uiState.value.connections
        assertFalse(connections.any(LegacySilo::isLegacy))
        assertEquals(setOf("cfake", signedIn.id), connections.map { it.id }.toSet())
        assertEquals(SiloNativeProvider.ID, signedIn.providerId)
        assertEquals("Popcorn", signedIn.shownName)
        assertEquals("t1", repository.session(signedIn.id)?.token)
        assertFalse(LegacySilo.needsNotice(connections, profileId = 1, shownProfiles = emptySet()))
    }

    @Test
    fun theNoticeShowsOnceForEachProfileWithAnOldStyleSilo() {
        val withLegacy = listOf(other, legacy)

        assertTrue(LegacySilo.needsNotice(withLegacy, profileId = 1, shownProfiles = emptySet()))
        assertFalse(LegacySilo.needsNotice(withLegacy, profileId = 1, shownProfiles = setOf("1")))
        assertTrue(LegacySilo.needsNotice(withLegacy, profileId = 2, shownProfiles = setOf("1")))
        assertFalse(LegacySilo.needsNotice(listOf(other), profileId = 1, shownProfiles = emptySet()))
        assertFalse(LegacySilo.needsNotice(withLegacy, profileId = null, shownProfiles = emptySet()))
        assertFalse(LegacySilo.needsNotice(emptyList(), profileId = 3, shownProfiles = emptySet()))
    }

    @Test
    fun onlyTheOldIdCountsAsOldStyle() {
        assertTrue(LegacySilo.isLegacy(legacy))
        assertFalse(LegacySilo.isLegacy(legacy.copy(providerId = SiloNativeProvider.ID)))
        assertFalse(LegacySilo.isLegacy(other))
    }
}

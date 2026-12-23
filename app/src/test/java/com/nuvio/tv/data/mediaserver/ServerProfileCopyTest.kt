package com.nuvio.tv.data.mediaserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerProfileCopyTest {
    private var counter = 0
    private val newId: (String) -> String = { prefix -> prefix + "new" + counter++ }

    private fun connection(id: String, provider: String = "jellyfin", server: String = "s-$id", user: String = "u1") =
        ServerConnection(
            id = id,
            providerId = provider,
            name = "Server $id",
            address = "https://$id.example",
            remoteServerId = server,
            remoteUserId = user,
            userName = "viewer",
            credentialRef = "ref-$id"
        )

    private fun stored(vararg connections: ServerConnection, syncEnabled: Boolean = false) = StoredServers(
        connections = connections.toList(),
        tokens = connections.associate { it.credentialRef to "token-${it.id}" },
        syncEnabled = syncEnabled
    )

    @Test
    fun emptyTargetTakesEveryServerWithoutItsSignIn() {
        val source = stored(connection("a"), connection("b", provider = "plex"), syncEnabled = true)
        val merged = mergeCopiedServers(source, StoredServers(), newId)!!
        assertEquals(listOf("a", "b"), merged.connections.map { it.id })
        assertTrue(merged.connections.none { it.credentialRef.startsWith("ref-") })
        assertTrue(merged.tokens.isEmpty())
        assertTrue(merged.syncEnabled)
        assertNull(merged.syncedKeys)
    }

    @Test
    fun serverTheTargetAlreadyHasIsKeptAsItIs() {
        val source = stored(connection("a"), connection("b"))
        val target = stored(connection("a2", server = "s-a"), syncEnabled = false)
            .copy(syncedKeys = listOf("x"))
        val merged = mergeCopiedServers(source, target, newId)!!
        assertEquals(listOf("a2", "b"), merged.connections.map { it.id })
        assertEquals("token-a2", merged.tokens["ref-a2"])
        assertFalse(merged.syncEnabled)
        assertEquals(listOf("x"), merged.syncedKeys)
    }

    @Test
    fun clashingIdGetsANewOne() {
        val source = stored(connection("a", server = "one"))
        val target = stored(connection("a", server = "two"))
        val merged = mergeCopiedServers(source, target, newId)!!
        assertEquals(2, merged.connections.size)
        assertEquals(2, merged.connections.map { it.id }.toSet().size)
        assertNotEquals("a", merged.connections.last().id)
    }

    @Test
    fun nothingToAddGivesNull() {
        val source = stored(connection("a"))
        assertNull(mergeCopiedServers(source, stored(connection("a2", server = "s-a")), newId))
        assertNull(mergeCopiedServers(StoredServers(), StoredServers(), newId))
    }

    private fun repositoryWith(persistence: MemoryServerPersistence) = ServerRepository(
        persistence = persistence,
        providers = emptyList(),
        scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
    )

    private fun write(persistence: MemoryServerPersistence, profileId: Int, value: StoredServers) {
        persistence.write(profileId, kotlinx.serialization.json.Json.encodeToString(StoredServers.serializer(), value))
    }

    private fun read(persistence: MemoryServerPersistence, profileId: Int): StoredServers =
        kotlinx.serialization.json.Json.decodeFromString(StoredServers.serializer(), persistence.read(profileId)!!)

    @Test
    fun copyToAProfileThatIsNotLoadedWritesServersWithoutTokens() {
        val persistence = MemoryServerPersistence()
        write(persistence, 1, stored(connection("a")))
        val repository = repositoryWith(persistence)

        assertTrue(repository.copyConnections(1, 2))

        val copied = read(persistence, 2)
        assertEquals(listOf("a"), copied.connections.map { it.id })
        assertTrue(copied.tokens.isEmpty())
        assertEquals("token-a", read(persistence, 1).tokens["ref-a"])
        assertFalse(repository.copyConnections(1, 2))
    }

    @Test
    fun copyIntoTheLoadedProfileAsksForSignInAndKeepsItsOwnServers() {
        val persistence = MemoryServerPersistence()
        write(persistence, 1, stored(connection("a")))
        write(persistence, 2, stored(connection("own", server = "other")))
        val repository = repositoryWith(persistence)
        repository.selectProfile(2)

        assertTrue(repository.copyConnections(1, 2))

        val state = repository.uiState.value
        assertEquals(listOf("own", "a"), state.connections.map { it.id })
        assertEquals(ServerFailure.AUTH_REQUIRED, state.failures["a"])
        assertNull(state.failures["own"])
        assertNull(repository.session("a"))
        assertEquals("token-own", repository.session("own")?.token)
        assertEquals(listOf("own", "a"), read(persistence, 2).connections.map { it.id })
        assertFalse(read(persistence, 2).pendingPush)
    }

    @Test
    fun unreadableSourceStopsTheCopy() {
        val persistence = MemoryServerPersistence()
        write(persistence, 1, stored(connection("a")))
        persistence.unreadable += 1
        val repository = repositoryWith(persistence)
        val failed = runCatching { repository.copyConnections(1, 2) }.isFailure
        assertTrue(failed)
        assertNull(persistence.values[2])
    }

    @Test
    fun withSignIns_copiedServersKeepTheirSignInUnderTheirNewReference() {
        val source = stored(connection("a"), connection("b", provider = "plex"))
        val merged = mergeCopiedServers(source, StoredServers(), newId, withSignIns = true)!!
        merged.connections.forEach { copied ->
            assertNotEquals("ref-${copied.id}", copied.credentialRef)
            assertEquals("token-${copied.id}", merged.tokens[copied.credentialRef])
        }
        assertEquals(2, merged.tokens.size)
    }

    @Test
    fun withSignIns_aServerTheTargetHasKeepsItsOwnSignIn() {
        val source = stored(connection("a"), connection("b"))
        val target = stored(connection("a2", server = "s-a"))
        val merged = mergeCopiedServers(source, target, newId, withSignIns = true)!!
        assertEquals("token-a2", merged.tokens["ref-a2"])
        val copiedB = merged.connections.single { it.id == "b" }
        assertEquals("token-b", merged.tokens[copiedB.credentialRef])
        assertFalse(merged.tokens.containsValue("token-a"))
    }

    @Test
    fun withSignIns_aServerSignedOutAtTheSourceStaysSignedOut() {
        val source = stored(connection("a")).copy(tokens = emptyMap())
        val merged = mergeCopiedServers(source, StoredServers(), newId, withSignIns = true)!!
        assertTrue(merged.tokens.isEmpty())
    }

    @Test
    fun withSignIns_aServerTheTargetIsSignedOutOfIsSignedIn() {
        val source = stored(connection("a"))
        val target = stored(connection("a2", server = "s-a")).copy(tokens = emptyMap())
        val merged = mergeCopiedServers(source, target, newId, withSignIns = true)!!
        assertEquals(listOf("a2"), merged.connections.map { it.id })
        assertEquals(mapOf("ref-a2" to "token-a"), merged.tokens)
        assertNull(mergeCopiedServers(source, target, newId))
    }

    @Test
    fun withSignIns_nothingToAddGivesNullWhenBothAreSignedOut() {
        val source = stored(connection("a")).copy(tokens = emptyMap())
        val target = stored(connection("a2", server = "s-a")).copy(tokens = emptyMap())
        assertNull(mergeCopiedServers(source, target, newId, withSignIns = true))
    }

    @Test
    fun withSignIns_theLoadedProfileNoLongerAsksForThatSignIn() {
        val persistence = MemoryServerPersistence()
        write(persistence, 1, stored(connection("a")))
        write(persistence, 2, stored(connection("a2", server = "s-a")).copy(tokens = emptyMap()))
        val repository = repositoryWith(persistence)
        repository.selectProfile(2)
        assertEquals(ServerFailure.AUTH_REQUIRED, repository.uiState.value.failures["a2"])

        assertTrue(repository.copyConnections(1, 2, withSignIns = true))

        assertNull(repository.uiState.value.failures["a2"])
        assertEquals("token-a", repository.session("a2")?.token)
        assertEquals("token-a", read(persistence, 2).tokens["ref-a2"])
    }
}

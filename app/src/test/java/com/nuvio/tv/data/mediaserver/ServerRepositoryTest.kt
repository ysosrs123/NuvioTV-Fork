package com.nuvio.tv.data.mediaserver

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerRepositoryTest {
    private val persistence = MemoryServerPersistence()
    private val repository = ServerRepository(
        persistence = persistence,
        providers = emptyList(),
        scope = CoroutineScope(Dispatchers.Unconfined)
    )

    private fun connection(id: String, ref: String) = ServerConnection(
        id = id,
        providerId = "jellyfin",
        name = "Home",
        address = "http://192.168.1.10:8096",
        remoteServerId = "s1",
        remoteUserId = "u1",
        userName = "viewer",
        credentialRef = ref
    )

    @Test
    fun aCodeSignInForAKnownServerUserReplacesItsToken() = runTest {
        val provider = FakeServerProvider()
        val (repository, connection) = fakeServerRepository(provider)
        val ticket = ServerQuickConnect(
            address = "https://fake.example",
            serverName = "Box",
            serverId = "server-1",
            code = "123456",
            secret = "secret",
            expiresAtMs = Long.MAX_VALUE
        )

        val signedIn = repository.connectWithQuickConnect(provider, ticket)

        assertEquals(connection.id, signedIn.id)
        assertEquals(1, repository.uiState.value.connections.size)
        assertEquals("code-token", repository.session(connection.id)?.token)
    }

    @Test
    fun streamTestsGetTheSignInOnlyForLinksOnAConnectedServer() = runTest {
        val (repository, connection) = fakeServerRepository()

        assertEquals(mapOf("X-Test-Token" to "token"), repository.authHeadersFor("https://FAKE.example:443/Videos/42/stream?static=true"))
        assertEquals(emptyMap<String, String>(), repository.authHeadersFor("http://fake.example/Videos/42/stream"))
        assertEquals(emptyMap<String, String>(), repository.authHeadersFor("https://fake.example.evil.test/Videos/42/stream"))
        assertEquals(emptyMap<String, String>(), repository.authHeadersFor("not a link"))
        assertEquals(emptyMap<String, String>(), repository.authHeadersFor(null))

        repository.setEnabled(connection.id, false)
        assertEquals(emptyMap<String, String>(), repository.authHeadersFor("https://fake.example/Videos/42/stream"))
    }

    @Test
    fun newServersUseAddonMetadataAndASignInAgainKeepsTheChoice() = runTest {
        val provider = FakeServerProvider()
        val fresh = ServerRepository(MemoryServerPersistence(), listOf(provider), CoroutineScope(Dispatchers.Unconfined))

        val added = fresh.connect(provider, "https://fake.example", "viewer", "pw")
        assertTrue(added.useCatalogMetadata)
        assertTrue(fresh.connection(added.id)!!.useCatalogMetadata)

        val (existing, connection) = fakeServerRepository(provider)
        assertFalse(connection.useCatalogMetadata)
        val signedInAgain = existing.connect(provider, "https://fake.example", "viewer", "pw")
        assertEquals(connection.id, signedInAgain.id)
        assertFalse(existing.connection(connection.id)!!.useCatalogMetadata)
    }

    @Test
    fun spacesAroundTheUsernameAreIgnoredButThePasswordIsSentAsTyped() = runTest {
        val provider = FakeServerProvider()
        val fresh = ServerRepository(MemoryServerPersistence(), listOf(provider), CoroutineScope(Dispatchers.Unconfined))

        val added = fresh.connect(provider, "https://fake.example", "  viewer ", " pw ")

        assertEquals(listOf("viewer" to " pw "), provider.signIns)
        assertEquals("viewer", fresh.connection(added.id)!!.userName)
    }

    @Test
    fun anAcceptedCertificateIsStoredWithTheServerAndKeptOffTheAccount() = runTest {
        val provider = FakeServerProvider()
        val (repository, connection) = fakeServerRepository(provider)
        val fingerprint = "ab".repeat(32)

        repository.connect(provider, "https://fake.example", "viewer", "pw", acceptedCertificate = "fake.example" to fingerprint)

        assertEquals(mapOf("fake.example" to fingerprint), repository.connection(connection.id)?.tlsPins)
        assertTrue(com.nuvio.tv.core.network.ServerTrust.isServerHost("fake.example"))
        repository.setSyncEnabled(true)
        val snapshot = repository.syncSnapshot(repository.currentProfileId)!!
        assertTrue(repository.applySync(snapshot, snapshot.servers, snapshot.servers.map { it.key }.toSet()))
        assertEquals(mapOf("fake.example" to fingerprint), repository.connection(connection.id)?.tlsPins)

        repository.forgetCertificates(connection.id)
        assertTrue(repository.connection(connection.id)?.tlsPins.orEmpty().isEmpty())
    }

    private class ProfileProvider(private val base: FakeServerProvider = FakeServerProvider()) : ServerProvider by base {
        val seen = mapOf(
            "main" to listOf(ServerLibrary("1", "Films", ServerMediaKind.MOVIE), ServerLibrary("2", "Series", ServerMediaKind.SERIES)),
            "kids" to listOf(ServerLibrary("1", "Films", ServerMediaKind.MOVIE), ServerLibrary("3", "Kids", ServerMediaKind.MOVIE))
        )
        var librariesFail = false

        override suspend fun libraries(session: ServerSession): List<ServerLibrary> {
            if (librariesFail) throw ServerException(ServerFailure.UNREACHABLE)
            return seen.getValue(session.token)
        }

        override suspend fun homeRows(session: ServerSession): List<ServerHomeRow>? = listOf(ServerHomeRow(session.token, session.token, ServerMediaKind.MOVIE))
    }

    private suspend fun signedInAsMain(provider: ProfileProvider): Pair<ServerRepository, String> {
        val repository = ServerRepository(MemoryServerPersistence(), listOf(provider), CoroutineScope(Dispatchers.Unconfined))
        repository.store(connection("c1", "k1").copy(providerId = provider.id), "main")
        repository.refreshLibraries("c1")
        return repository to "c1"
    }

    @Test
    fun anotherProfileBringsItsOwnLibrariesAndHomeRows() = runTest {
        val (repository, id) = signedInAsMain(ProfileProvider())
        assertEquals(listOf("1", "2"), repository.connection(id)!!.libraries.map { it.id })
        repository.setLibrarySelected(id, "1", false)

        assertTrue(repository.switchUser(id) { _, _ -> "kids" })
        repository.refreshHomeRows(id)

        val now = repository.connection(id)!!
        assertEquals("kids", repository.session(id)?.token)
        assertEquals(listOf("1" to false, "3" to true), now.libraries.map { it.id to it.selected })
        assertEquals(listOf("kids"), now.homeRows.map { it.id })

        assertTrue(repository.switchUser(id) { _, _ -> "main" })
        assertEquals(listOf("1" to false, "2" to true), repository.connection(id)!!.libraries.map { it.id to it.selected })
    }

    @Test
    fun aLibraryKeepsItsSwitchPastAProfileThatCannotSeeIt() = runTest {
        val (repository, id) = signedInAsMain(ProfileProvider())
        val ticks = { repository.connection(id)!!.libraries.map { it.id to it.selected } }
        repository.setLibrarySelected(id, "2", false)

        repository.switchUser(id) { _, _ -> "kids" }
        assertEquals(listOf("1" to true, "3" to true), ticks())
        repository.refreshLibraries(id)
        repository.setLibrarySelected(id, "3", false)
        repository.switchUser(id) { _, _ -> "main" }
        assertEquals(listOf("1" to true, "2" to false), ticks())

        repository.setLibrarySelected(id, "2", true)
        repository.switchUser(id) { _, _ -> "kids" }
        assertEquals(listOf("1" to true, "3" to false), ticks())
        repository.switchUser(id) { _, _ -> "main" }
        assertEquals(listOf("1" to true, "2" to true), ticks())
    }

    @Test
    fun theSwitchOfAnUnseenLibraryIsStillKnownAfterARestart() = runTest {
        val provider = ProfileProvider()
        val saved = MemoryServerPersistence()
        val open = { ServerRepository(saved, listOf(provider), CoroutineScope(Dispatchers.Unconfined)) }
        val first = open()
        first.store(connection("c1", "k1").copy(providerId = provider.id), "main")
        first.refreshLibraries("c1")
        first.setLibrarySelected("c1", "2", false)
        first.switchUser("c1") { _, _ -> "kids" }

        val second = open()
        second.ensureLoaded()
        second.switchUser("c1") { _, _ -> "main" }

        assertEquals(listOf("1" to true, "2" to false), second.connection("c1")!!.libraries.map { it.id to it.selected })
    }

    @Test
    fun aWrongPinChangesNothing() = runTest {
        val (repository, id) = signedInAsMain(ProfileProvider())

        assertFalse(repository.switchUser(id) { _, _ -> null })

        assertEquals("main", repository.session(id)?.token)
        assertEquals(listOf("1", "2"), repository.connection(id)!!.libraries.map { it.id })
    }

    @Test
    fun theProfileStaysWhenTheLibrariesOfAnotherCannotBeRead() = runTest {
        val provider = ProfileProvider()
        val (repository, id) = signedInAsMain(provider)
        provider.librariesFail = true

        val failure = try {
            repository.switchUser(id) { _, _ -> "kids" }
            null
        } catch (error: ServerException) {
            error.failure
        }

        assertEquals(ServerFailure.UNREACHABLE, failure)
        assertEquals("main", repository.session(id)?.token)
        assertEquals(listOf("1", "2"), repository.connection(id)!!.libraries.map { it.id })
    }

    @Test
    fun theHomeRowsSwitchStaysOffThroughAccountSync() = runTest {
        val (repository, connection) = fakeServerRepository(FakeServerProvider())
        repository.store(connection.copy(offersHomeRows = true), token = "token")
        repository.setShowHomeRows(connection.id, false)

        repository.setSyncEnabled(true)
        val snapshot = repository.syncSnapshot(repository.currentProfileId)!!
        assertTrue(repository.applySync(snapshot, snapshot.servers, snapshot.servers.map { it.key }.toSet()))

        assertEquals(false, repository.connection(connection.id)?.showHomeRows)
        assertEquals(true, repository.connection(connection.id)?.offersHomeRows)
    }

    @Test
    fun siloServersStayOnTheDeviceThroughAccountSync() = runTest {
        val jellyfin = FakeServerProvider()
        val (repository, connection) = fakeServerRepository(jellyfin)
        val silo = connection.copy(id = "csilo", providerId = "silo", remoteServerId = "silo-1", credentialRef = "ksilo")
        repository.store(silo, "silo-token")
        repository.setSyncEnabled(true)

        val snapshot = repository.syncSnapshot(repository.currentProfileId)!!
        assertEquals(listOf(connection.id), snapshot.servers.map { it.id })

        assertTrue(repository.applySync(snapshot, emptyList(), emptySet()))
        assertEquals(listOf("csilo"), repository.uiState.value.connections.map { it.id })
        assertEquals("silo-token", repository.session("csilo")?.token)
    }

    @Test
    fun aServerLeftOutOfTheOfferedListIsNotDeletedByThePull() {
        repository.store(connection("c1", "k1"), "token-one")
        repository.store(connection("c2", "k2").copy(remoteServerId = "s2"), "token-two")
        repository.setSyncEnabled(true)
        val stored = persistence.values.getValue(1)
        persistence.values[1] = stored.replace(""""k2":"token-two"""", "").replace(",}", "}").replace("{,", "{")
        assertTrue(persistence.values.getValue(1) != stored)
        val reloaded = ServerRepository(persistence, emptyList(), CoroutineScope(Dispatchers.Unconfined))

        val snapshot = reloaded.syncSnapshot(1)!!
        assertEquals(listOf("c1"), snapshot.servers.map { it.id })
        assertTrue(reloaded.applySync(snapshot, emptyList(), emptySet()))

        assertEquals(listOf("c2"), reloaded.uiState.value.connections.map { it.id })
    }

    @Test
    fun keepsConnectionsAndTokensPerProfile() {
        repository.store(connection("c1", "k1"), "token-one")
        assertEquals("token-one", repository.session("c1")?.token)

        repository.selectProfile(2)
        assertNull(repository.connection("c1"))
        repository.store(connection("c2", "k2"), "token-two")

        repository.selectProfile(1)
        assertEquals(listOf("c1"), repository.uiState.value.connections.map { it.id })
        assertEquals("token-one", repository.session("c1")?.token)
        assertFalse(persistence.values.getValue(1).contains("token-two"))
    }

    @Test
    fun deviceIdIsSeparateForEachSecondaryProfile() {
        assertEquals("device-1", repository.profileDeviceId("device-1"))

        repository.selectProfile(2)
        assertEquals("device-1-p2", repository.profileDeviceId("device-1"))

        repository.selectProfile(3)
        assertEquals("device-1-p3", repository.profileDeviceId("device-1"))

        repository.selectProfile(1)
        assertEquals("device-1", repository.profileDeviceId("device-1"))
    }

    @Test
    fun removingAConnectionDropsItsToken() {
        repository.store(connection("c1", "k1"), "token-one")
        repository.remove("c1")

        assertNull(repository.session("c1"))
        assertFalse(persistence.values.getValue(1).contains("token-one"))
    }

    @Test
    fun replacingACredentialKeepsOnlyTheNewToken() {
        repository.store(connection("c1", "k1"), "old")
        repository.store(connection("c1", "k2"), "new", replacedCredential = "k1")

        assertEquals("new", repository.session("c1")?.token)
        assertFalse(persistence.values.getValue(1).contains("old"))
    }

    @Test
    fun profileRemovalAndAccountResetClearStoredServers() {
        repository.store(connection("c1", "k1"), "token-one")
        repository.selectProfile(2)
        repository.store(connection("c2", "k2"), "token-two")

        repository.removeProfile(1)
        assertFalse(persistence.values.containsKey(1))
        assertTrue(persistence.values.containsKey(2))

        repository.clearAllProfiles()
        assertTrue(persistence.values.isEmpty())
        assertTrue(repository.uiState.value.connections.isEmpty())
    }

    @Test
    fun cleanSourceTextIsTheDefaultAndFullIsRemembered() {
        repository.store(connection("c1", "k1"), "token-one")
        assertFalse(repository.uiState.value.fullSourceText)

        repository.setFullSourceText(true)
        assertTrue(repository.uiState.value.fullSourceText)

        val reloaded = ServerRepository(persistence, emptyList(), CoroutineScope(Dispatchers.Unconfined))
        reloaded.ensureLoaded()
        assertTrue(reloaded.uiState.value.fullSourceText)
    }

    @Test
    fun accountSyncIsOffByDefaultAndRememberedPerProfile() {
        repository.store(connection("c1", "k1"), "token-one")
        assertFalse(repository.uiState.value.syncEnabled)
        assertNull(repository.syncSnapshot(1))

        repository.setSyncEnabled(true)
        assertTrue(repository.uiState.value.syncEnabled)
        assertEquals(listOf("token-one"), repository.syncSnapshot(1)?.servers?.map { it.token })

        repository.selectProfile(2)
        assertFalse(repository.uiState.value.syncEnabled)
        assertNull(repository.syncSnapshot(2))

        val reloaded = ServerRepository(persistence, emptyList(), CoroutineScope(Dispatchers.Unconfined))
        reloaded.ensureLoaded()
        assertTrue(reloaded.uiState.value.syncEnabled)

        reloaded.clearAllProfiles()
        reloaded.ensureLoaded()
        assertFalse(reloaded.uiState.value.syncEnabled)
    }

    @Test
    fun syncedListIsNotAppliedWhileSyncIsOff() {
        repository.store(connection("c1", "k1"), "token-one")
        repository.setSyncEnabled(true)
        val snapshot = repository.syncSnapshot(1)!!
        repository.setSyncEnabled(false)

        assertFalse(repository.applySync(snapshot, emptyList(), emptySet()))
        assertEquals(listOf("c1"), repository.uiState.value.connections.map { it.id })
        assertEquals("token-one", repository.session("c1")?.token)
    }

    @Test
    fun continueWatchingImportIsOnByDefaultAndStaysOnTheDevice() {
        repository.store(connection("c1", "k1"), "token-one")
        assertTrue(repository.connection("c1")!!.importContinueWatching)

        repository.setImportContinueWatching("c1", false)
        repository.setSyncEnabled(true)
        val snapshot = repository.syncSnapshot(1)!!

        assertTrue(repository.applySync(snapshot, snapshot.servers.map { it.copy(name = "Renamed") }, snapshot.servers.map { it.key }.toSet()))
        val synced = repository.connection("c1")!!
        assertEquals("Renamed", synced.name)
        assertFalse(synced.importContinueWatching)

        val reloaded = ServerRepository(persistence, emptyList(), CoroutineScope(Dispatchers.Unconfined))
        assertFalse(reloaded.connection("c1")!!.importContinueWatching)
    }

    @Test
    fun disabledServersHaveNoSession() {
        repository.store(connection("c1", "k1"), "token-one")
        repository.setEnabled("c1", false)

        assertNull(repository.session("c1"))
        assertTrue(repository.enabledConnections().isEmpty())
    }

    @Test
    fun callsReportMissingAndDisabledServers() = runTest {
        repository.store(connection("c1", "k1"), "token-one")
        repository.setEnabled("c1", false)

        val missing = runCatching { repository.call("nope") { _, _ -> 1 } }.exceptionOrNull() as ServerException
        val disabled = runCatching { repository.call("c1") { _, _ -> 1 } }.exceptionOrNull() as ServerException

        assertEquals(ServerFailure.NOT_FOUND, missing.failure)
        assertEquals(ServerFailure.UNREACHABLE, disabled.failure)
    }

    @Test
    fun aSavedListThatCannotBeReadIsNotSavedOver() {
        repository.store(connection("c1", "k1"), "token-one")
        repository.store(connection("c2", "k2").copy(remoteServerId = "s2"), "token-two")
        val saved = persistence.values.getValue(1)
        persistence.unreadable += 1

        val reloaded = ServerRepository(persistence, emptyList(), CoroutineScope(Dispatchers.Unconfined))
        reloaded.ensureLoaded()
        assertTrue(reloaded.uiState.value.connections.isEmpty())
        reloaded.store(connection("c3", "k3").copy(remoteServerId = "s3"), "token-three")
        assertEquals(saved, persistence.values.getValue(1))

        persistence.unreadable -= 1
        val again = ServerRepository(persistence, emptyList(), CoroutineScope(Dispatchers.Unconfined))
        again.ensureLoaded()
        assertEquals(listOf("c1", "c2"), again.uiState.value.connections.map { it.id })
    }

    @Test
    fun theSavedListComesBackWhenItReadsAgainAndIsNeverSavedOver() {
        repository.store(connection("c1", "k1"), "token-one")
        repository.store(connection("c2", "k2").copy(remoteServerId = "s2"), "token-two")
        val saved = persistence.values.getValue(1)
        persistence.unreadable += 1
        val reloaded = ServerRepository(persistence, emptyList(), CoroutineScope(Dispatchers.Unconfined))
        reloaded.ensureLoaded()
        reloaded.store(connection("c3", "k3").copy(remoteServerId = "s3"), "token-three")
        assertEquals(saved, persistence.values.getValue(1))
        assertNull(reloaded.syncSnapshot(1))

        persistence.unreadable -= 1
        reloaded.ensureLoaded()
        assertEquals(saved, persistence.values.getValue(1))
        assertEquals(listOf("c1", "c2"), reloaded.uiState.value.connections.map { it.id })

        reloaded.store(connection("c3", "k3").copy(remoteServerId = "s3"), "token-three")
        val after = ServerRepository(persistence, emptyList(), CoroutineScope(Dispatchers.Unconfined))
        after.ensureLoaded()
        assertEquals(listOf("c1", "c2", "c3"), after.uiState.value.connections.map { it.id })
    }
}

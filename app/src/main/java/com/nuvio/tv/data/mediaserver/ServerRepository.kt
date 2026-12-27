package com.nuvio.tv.data.mediaserver

import android.util.Log
import com.nuvio.tv.core.network.ServerTrust
import com.nuvio.tv.core.profile.ProfileScopedCredentialStore
import com.nuvio.tv.data.mediaserver.plex.PlexProvider
import com.nuvio.tv.data.mediaserver.silo.SiloNativeProvider
import com.nuvio.tv.data.mediaserver.silo.LegacySilo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class AlternateAddressResult {
    SAVED,
    CLEARED,
    SAME_ADDRESS,
    OTHER_SERVER,
    UNREACHABLE,
    INVALID
}

data class ServersUiState(
    val connections: List<ServerConnection> = emptyList(),
    val failures: Map<String, ServerFailure> = emptyMap(),
    val revision: Int = 0,
    val syncEnabled: Boolean = false,
    val fullSourceText: Boolean = false,
    val showServerLogos: Boolean = true,
    /** The profile whose saved servers these are; null before any list is read. */
    val profileId: Int? = null
) {
    val enabledConnections: List<ServerConnection>
        get() = connections.filter { it.enabled && !LegacySilo.isLegacy(it) }
}

private fun originOf(url: String): String? {
    val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    val host = uri.host?.lowercase() ?: return null
    val port = if (uri.port != -1) uri.port else if (scheme == "https") 443 else 80
    return "$scheme://$host:$port"
}

class ServerRepository(
    private val persistence: ServerPersistence,
    val providers: List<ServerProvider>,
    private val scope: CoroutineScope,
    initialProfileId: Int = 1,
    private val isOnCurrentNetwork: (String) -> Boolean = { true },
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L }
) : ProfileScopedCredentialStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val mutableState = MutableStateFlow(ServersUiState())
    val uiState: StateFlow<ServersUiState> = mutableState.asStateFlow()

    @Volatile
    private var activeProfileId = initialProfileId

    @Volatile
    private var loadedProfileId: Int? = null
    @Volatile private var unreadableProfileId: Int? = null

    @Volatile
    private var generation = 0L
    private var tokens = emptyMap<String, String>()
    private var pendingPush = false
    private var syncedKeys: Set<String>? = null
    private var syncEnabled = false
    private var fullSourceText = false
    private var showServerLogos = true
    private var localVersion = 0L
    private val activeAddresses = ConcurrentHashMap<String, AddressChoice>()
    private val addressRefreshes = ConcurrentHashMap<String, Long>()
    private val renewLocks = ConcurrentHashMap<String, Mutex>()
    private val trustLock = Any()
    private val mutableLocalChanges = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    val localChanges: SharedFlow<Int> = mutableLocalChanges.asSharedFlow()

    val currentProfileId: Int
        get() = activeProfileId

    fun ensureLoaded() {
        val profileId = activeProfileId
        // A saved list that could not be opened is tried again until it opens; nothing is saved meanwhile.
        if (loadedProfileId != profileId || unreadableProfileId == profileId) load(profileId)
    }

    fun selectProfile(profileId: Int) {
        activeProfileId = profileId
        ensureLoaded()
    }

    fun profileDeviceId(clientId: String): String {
        val profileId = loadedProfileId ?: activeProfileId
        return if (profileId == 1) clientId else "$clientId-p$profileId"
    }

    fun connection(connectionId: String): ServerConnection? {
        ensureLoaded()
        return mutableState.value.connections.firstOrNull { it.id == connectionId }
    }

    /** [connectionId] as [profileId] stores it, or null while another profile's connections are loaded. */
    fun connection(connectionId: String, profileId: Int): ServerConnection? {
        ensureLoaded()
        val state = mutableState.value
        if (state.profileId != profileId) return null
        return state.connections.firstOrNull { it.id == connectionId }
    }

    fun enabledConnections(): List<ServerConnection> {
        ensureLoaded()
        return mutableState.value.enabledConnections
    }

    fun provider(connection: ServerConnection): ServerProvider? = providers.firstOrNull { it.id == connection.providerId }

    /**
     * Sign-in headers for a link on one of the connected servers, for the stream tests in settings.
     * Saved diagnostics keep server links without their token, so the token is added here at test time only.
     */
    fun authHeadersFor(url: String?): Map<String, String> {
        val target = url?.let(::originOf) ?: return emptyMap()
        val connection = mutableState.value.connections.firstOrNull { connection ->
            connection.enabled && listOfNotNull(connection.address, connection.alternateAddress, connection.lastGoodAddress)
                .any { originOf(it) == target }
        } ?: return emptyMap()
        val session = session(connection.id) ?: return emptyMap()
        return provider(connection)?.authHeaders(session).orEmpty()
    }

    fun sourceLabel(connection: ServerConnection): String =
        "${provider(connection)?.displayName ?: connection.providerId} · ${connection.shownName}"

    fun session(connectionId: String): ServerSession? {
        val connection = connection(connectionId)?.takeIf { it.enabled } ?: return null
        val token = synchronized(lock) { tokens[connection.credentialRef] } ?: return null
        return ServerSession(connection, token, activeAddress(connection))
    }

    fun activeAddress(connection: ServerConnection): String {
        val known = listOfNotNull(connection.address, connection.alternateAddress)
        val chosen = activeAddresses[connection.id]?.address?.takeIf { it in known } ?: connection.address
        val other = known.firstOrNull { it != chosen } ?: return chosen
        return if (!isSafeToUse(chosen) && isSafeToUse(other)) other else chosen
    }

    /** After a network change the first address is tried first again, unless it would send the sign-in unencrypted. */
    fun onNetworkChanged() {
        mutableState.value.connections.forEach { connection ->
            if (isSafeToUse(connection.address)) chooseAddress(connection.id, connection.address)
        }
    }

    private fun chooseAddress(connectionId: String, address: String) {
        activeAddresses[connectionId] = AddressChoice(address, clock())
    }

    /** While the second address is in use, one call every so often tries the first address again. */
    private fun firstAddressRetry(session: ServerSession): ServerSession? {
        val connection = session.connection
        if (session.address == connection.address || !isSafeToUse(connection.address)) return null
        val choice = activeAddresses[connection.id] ?: return null
        if (clock() - choice.atMs < FIRST_ADDRESS_RETRY_MS) return null
        chooseAddress(connection.id, choice.address)
        return ServerSession(connection, session.token, connection.address)
    }

    /** An unencrypted address is only used while it is on the network the box is connected to. */
    private fun isSafeToUse(address: String): Boolean {
        val url = address.toHttpUrlOrNull() ?: return false
        return url.isHttps || isOnCurrentNetwork(url.host)
    }

    suspend fun <T> call(
        connectionId: String,
        block: suspend (ServerProvider, ServerSession) -> T
    ): T = callWithProfile(connectionId, block).second

    /** As [call], with the profile whose connection answered; a profile switch meanwhile fails it as incomplete. */
    suspend fun <T> callWithProfile(
        connectionId: String,
        block: suspend (ServerProvider, ServerSession) -> T
    ): Pair<Int, T> {
        val connection = connection(connectionId) ?: throw ServerException(ServerFailure.NOT_FOUND)
        val startedGeneration = generation
        val callProfileId = loadedProfileId ?: activeProfileId
        if (!connection.enabled) throw ServerException(ServerFailure.UNREACHABLE)
        val session = session(connectionId) ?: throw ServerException(ServerFailure.AUTH_REQUIRED)
        val provider = provider(session.connection) ?: throw ServerException(ServerFailure.UNSUPPORTED)
        val connectLimit = connectLimitFor(connection)
        val first = firstAddressRetry(session)
        suspend fun runOnce(current: ServerSession): T = withContext(connectLimit) { block(provider, current) }.also {
            if (startedGeneration != generation || loadedProfileId != callProfileId) {
                throw ServerException(ServerFailure.INCOMPLETE)
            }
            setFailure(connectionId, null)
        }
        suspend fun run(current: ServerSession): T {
            val ready = if (provider.renewalDue(current)) renewAhead(provider, current) else current
            return try {
                runOnce(ready)
            } catch (error: ServerException) {
                if (error.failure != ServerFailure.AUTH_REQUIRED) throw error
                runOnce(renew(provider, ready, error) ?: throw error)
            }
        }
        return try {
            val result = try {
                if (first == null) run(session) else run(first).also { chooseAddress(connectionId, first.address) }
            } catch (error: ServerException) {
                val switched = if (error.network) switchAddress(provider, first ?: session) else null
                if (switched == null) {
                    if (error.network) refreshAddresses(provider, session)
                    throw error
                }
                run(switched)
            }
            callProfileId to result
        } catch (error: ServerException) {
            if (startedGeneration == generation &&
                (error.failure == ServerFailure.AUTH_REQUIRED || error.failure == ServerFailure.UNREACHABLE)
            ) {
                setFailure(connectionId, error.failure)
            }
            throw error
        }
    }

    /**
     * For a play already running: renews like [call], but carries on when the server list changes, uses [started]
     * when its connection is gone, and leaves the connection's failure state alone.
     */
    suspend fun <T> callForPlayback(started: ServerSession, block: suspend (ServerProvider, ServerSession) -> T): T {
        val session = session(started.connection.id) ?: started
        val provider = provider(session.connection) ?: throw ServerException(ServerFailure.UNSUPPORTED)
        val ready = if (provider.renewalDue(session)) renewAhead(provider, session) else session
        return try {
            block(provider, ready)
        } catch (error: ServerException) {
            if (error.failure != ServerFailure.AUTH_REQUIRED) throw error
            block(provider, renew(provider, ready, error) ?: throw error)
        }
    }

    private suspend fun renewAhead(provider: ServerProvider, session: ServerSession): ServerSession = try {
        renew(provider, session, null) ?: session
    } catch (error: ServerException) {
        if (error.failure == ServerFailure.AUTH_REQUIRED) throw error
        session
    }

    /** One renewal at a time per server; a call that waited uses the token the other one got. */
    private suspend fun renew(provider: ServerProvider, session: ServerSession, failure: ServerException?): ServerSession? {
        val connection = session.connection
        return renewLocks.getOrPut(connection.id) { Mutex() }.withLock {
            val stored = synchronized(lock) { tokens[connection.credentialRef] } ?: return@withLock null
            if (stored != session.token) return@withLock ServerSession(connection, stored, session.address)
            val renewed = provider.renewCredential(session, failure) ?: return@withLock null
            replaceToken(connection, session.token, renewed)
            ServerSession(connection, renewed, session.address)
        }
    }

    private fun replaceToken(connection: ServerConnection, previous: String, renewed: String) {
        if (loadedProfileId == null) return
        val updated = synchronized(lock) {
            if (tokens[connection.credentialRef] != previous) return
            (tokens + (connection.credentialRef to renewed)).also { tokens = it }
        }
        persist(mutableState.value.connections, updated)
    }

    /** With a second address set, a dead first address is given up on quickly so the switch happens sooner. */
    private fun connectLimitFor(connection: ServerConnection): CoroutineContext =
        if (connection.alternateAddress != null) ServerConnectTimeout(ALTERNATE_CONNECT_TIMEOUT_MS) else EmptyCoroutineContext

    private suspend fun switchAddress(provider: ServerProvider, session: ServerSession): ServerSession? {
        val connection = session.connection
        val alternate = connection.alternateAddress ?: return null
        val other = if (session.address == alternate) connection.address else alternate
        if (!isSafeToUse(other)) return null
        val location = withTimeoutOrNull(ADDRESS_PROBE_MS) { provider.locate(other) } ?: return null
        if (location.serverId != connection.remoteServerId) return null
        chooseAddress(connection.id, other)
        rememberGoodAddress(connection.id, other)
        return ServerSession(connection, session.token, other)
    }

    /** When no saved address answers, the server's account service may know where it is now; the next call uses that. */
    private suspend fun refreshAddresses(provider: ServerProvider, session: ServerSession) {
        val connection = session.connection
        val now = clock()
        if (addressRefreshes[connection.id]?.let { now - it < ADDRESS_REFRESH_MS } == true) return
        addressRefreshes[connection.id] = now
        val listed = try {
            withTimeoutOrNull(ADDRESS_REFRESH_WAIT_MS) { provider.listedAddresses(session) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        } ?: return
        val alternate = listed.alternateAddress ?: connection.alternateAddress?.takeIf { it != listed.address }
        if (listed.address == connection.address && alternate == connection.alternateAddress) return
        if (!isSafeToUse(listed.address) && alternate?.let(::isSafeToUse) != true) return
        activeAddresses.remove(connection.id)
        updateConnection(connection.id) { it.copy(address = listed.address, alternateAddress = alternate, lastGoodAddress = null) }
    }

    private fun rememberGoodAddress(connectionId: String, address: String) {
        val connections = mutableState.value.connections.map {
            if (it.id == connectionId) it.copy(lastGoodAddress = address) else it
        }
        persist(connections, synchronized(lock) { tokens })
        mutableState.update { it.copy(connections = connections) }
    }

    suspend fun setAlternateAddress(connectionId: String, input: String): AlternateAddressResult {
        val connection = connection(connectionId) ?: return AlternateAddressResult.INVALID
        if (input.isBlank()) {
            activeAddresses.remove(connectionId)
            updateConnection(connectionId) { it.copy(alternateAddress = null, lastGoodAddress = null) }
            return AlternateAddressResult.CLEARED
        }
        val provider = provider(connection) ?: return AlternateAddressResult.INVALID
        val location = withTimeoutOrNull(ADDRESS_PROBE_MS) { provider.locate(input) }
            ?: return AlternateAddressResult.UNREACHABLE
        if (location.serverId != connection.remoteServerId) return AlternateAddressResult.OTHER_SERVER
        if (location.address == connection.address) return AlternateAddressResult.SAME_ADDRESS
        updateConnection(connectionId) { it.copy(alternateAddress = location.address) }
        return AlternateAddressResult.SAVED
    }

    /** Saves a second address the server's account service listed, without asking it first: from home it may not answer. */
    fun setListedAlternateAddress(connectionId: String, address: String) {
        val connection = connection(connectionId) ?: return
        if (address.isBlank() || address == connection.address || address == connection.alternateAddress) return
        updateConnection(connectionId) { it.copy(alternateAddress = address) }
    }

    suspend fun connect(
        provider: ServerProvider,
        address: String,
        username: String,
        password: String,
        acceptedCertificate: Pair<String, String>? = null
    ): ServerConnection {
        acceptedCertificate?.let { (host, fingerprint) -> ServerTrust.allow(host, fingerprint) }
        return try {
            connect(provider, acceptedCertificate) { provider.signIn(address, username.trim(), password) }
        } finally {
            ServerTrust.clearPending()
        }
    }

    suspend fun connectWithQuickConnect(
        provider: ServerProvider,
        ticket: ServerQuickConnect,
        acceptedCertificate: Pair<String, String>? = null
    ): ServerConnection = try {
        connect(provider, acceptedCertificate) { provider.quickConnectSignIn(ticket) }
    } finally {
        ServerTrust.clearPending()
    }

    /**
     * Saves a sign-in made outside this repository. With [replacing], that connection's name and choices carry over
     * and it is removed once the new one is saved.
     */
    suspend fun connectWith(
        provider: ServerProvider,
        acceptedCertificate: Pair<String, String>? = null,
        replacing: String? = null,
        signInWith: suspend () -> ServerSignIn
    ): ServerConnection = try {
        acceptedCertificate?.let { (host, fingerprint) -> ServerTrust.allow(host, fingerprint) }
        val previous = replacing?.let(::connection)
        connect(provider, acceptedCertificate, previous, signInWith).also { connection ->
            if (previous != null && previous.id != connection.id) remove(previous.id)
        }
    } finally {
        ServerTrust.clearPending()
    }

    private suspend fun connect(
        provider: ServerProvider,
        acceptedCertificate: Pair<String, String>? = null,
        previous: ServerConnection? = null,
        signInWith: suspend () -> ServerSignIn
    ): ServerConnection {
        ensureLoaded()
        val startedGeneration = generation
        val profileId = loadedProfileId ?: activeProfileId
        val signIn = signInWith()
        val matching = mutableState.value.connections.firstOrNull {
            it.providerId == provider.id &&
                it.remoteServerId == signIn.serverId &&
                it.remoteUserId == signIn.userId
        }
        val existing = matching ?: previous?.carriedOver()
        val signedInOnAlternate = existing != null && existing.alternateAddress == signIn.address
        val draft = ServerConnection(
            id = matching?.id ?: newId("c"),
            providerId = provider.id,
            name = signIn.serverName,
            address = if (signedInOnAlternate) existing!!.address else signIn.address,
            remoteServerId = signIn.serverId,
            remoteUserId = signIn.userId,
            userName = signIn.userName,
            credentialRef = newId("k"),
            libraries = existing?.libraries.orEmpty(),
            enabled = true,
            useCatalogMetadata = existing?.useCatalogMetadata ?: true,
            importContinueWatching = existing?.importContinueWatching ?: true,
            autoPlayFirst = existing?.autoPlayFirst ?: false,
            syncedImportWatchState = existing?.syncedImportWatchState,
            alternateAddress = existing?.alternateAddress,
            tlsPins = existing?.tlsPins.orEmpty() + listOfNotNull(acceptedCertificate),
            displayName = existing?.displayName?.let { serverDisplayName(it, signIn.serverName) ?: "" }
        )
        val draftSession = ServerSession(draft, signIn.token, signIn.address)
        val libraries = provider.libraries(draftSession)
        val homeRows = homeRowsOrNull(provider, draftSession)
        val offersHomeRows = offersHomeRowsOrNull(provider, draftSession)
        if (startedGeneration != generation || profileId != loadedProfileId) {
            throw CancellationException("Server scope changed")
        }
        val connection = draft.withLibraries(existing, libraries, byName = matching == null && previous != null).copy(
            homeRows = homeRows ?: matching?.homeRows.orEmpty(),
            showHomeRows = existing?.showHomeRows ?: true,
            offersHomeRows = offersHomeRows ?: existing?.offersHomeRows
        )
        store(connection, signIn.token, replacedCredential = matching?.credentialRef)
        return connection
    }

    internal fun store(connection: ServerConnection, token: String, replacedCredential: String? = null) {
        ensureLoaded()
        val updatedTokens = synchronized(lock) {
            (tokens - listOfNotNull(replacedCredential)) + (connection.credentialRef to token)
        }
        save(
            mutableState.value.connections.filterNot { it.id == connection.id } + connection,
            updatedTokens
        )
        setFailure(connection.id, null)
    }

    suspend fun refreshLibraries(connectionId: String) {
        val libraries = call(connectionId) { provider, session -> provider.libraries(session) }
        val homeRows = call(connectionId) { provider, session -> homeRowsOrNull(provider, session) }
        val offersHomeRows = call(connectionId) { provider, session -> offersHomeRowsOrNull(provider, session) }
        updateConnection(connectionId) { connection ->
            connection.withLibraries(connection, libraries).copy(
                homeRows = homeRows ?: connection.homeRows,
                offersHomeRows = offersHomeRows ?: connection.offersHomeRows
            )
        }
    }

    /** Reads the server's own home rows again; they change with its settings and the profile in use. */
    suspend fun refreshHomeRows(connectionId: String) {
        val (homeRows, offersHomeRows) = call(connectionId) { provider, session ->
            homeRowsOrNull(provider, session) to offersHomeRowsOrNull(provider, session)
        }
        if (homeRows == null && offersHomeRows == null) return
        if (loadedProfileId == null) return
        var changed = false
        val state = mutableState.updateAndGet { state ->
            val connections = state.connections.map { connection ->
                if (connection.id != connectionId) return@map connection
                val updated = connection.copy(
                    homeRows = homeRows ?: connection.homeRows,
                    offersHomeRows = offersHomeRows ?: connection.offersHomeRows
                )
                if (updated == connection) return@map connection
                changed = true
                updated
            }
            if (changed) state.copy(connections = connections) else state
        }
        if (changed) persist(state.connections, synchronized(lock) { tokens })
    }

    private suspend fun homeRowsOrNull(provider: ServerProvider, session: ServerSession): List<ServerHomeRow>? = try {
        provider.homeRows(session)
    } catch (error: CancellationException) {
        throw error
    } catch (error: ServerException) {
        if (error.failure == ServerFailure.AUTH_REQUIRED) throw error
        Log.w(TAG, "Home rows not read: ${error.forLog()}")
        null
    }

    private suspend fun offersHomeRowsOrNull(provider: ServerProvider, session: ServerSession): Boolean? = try {
        provider.offersHomeRows(session)
    } catch (error: CancellationException) {
        throw error
    } catch (error: ServerException) {
        if (error.failure == ServerFailure.AUTH_REQUIRED) throw error
        null
    }

    fun setShowHomeRows(connectionId: String, show: Boolean) {
        updateConnection(connectionId) { it.copy(showHomeRows = show) }
    }

    fun setLibrarySelected(connectionId: String, libraryId: String, selected: Boolean) {
        updateConnection(connectionId) { connection ->
            connection.copy(
                libraries = connection.libraries.map {
                    if (it.id == libraryId) it.copy(selected = selected) else it
                }
            )
        }
    }

    fun setCatalogMetadata(connectionId: String, enabled: Boolean) {
        updateConnection(connectionId) { it.copy(useCatalogMetadata = enabled) }
    }

    fun setAutoPlayFirst(connectionId: String, enabled: Boolean) {
        updateConnection(connectionId) { it.copy(autoPlayFirst = enabled) }
    }

    fun setImportContinueWatching(connectionId: String, enabled: Boolean) {
        updateConnection(connectionId) { it.copy(importContinueWatching = enabled) }
    }

    fun setDisplayName(connectionId: String, input: String?) {
        val connection = connection(connectionId) ?: return
        val displayName = serverDisplayName(input, connection.name) ?: connection.displayName?.let { "" }
        if (displayName == connection.displayName) return
        updateConnection(connectionId) { it.copy(displayName = displayName) }
    }

    /**
     * Moves a sign-in to another Silo profile or Plex Home user. [pick] gives that user's token, or null when the PIN
     * is wrong. Each user may see other libraries, so theirs are read before anything is saved: when that fails, the
     * user before stays with their own list. A library keeps its switch, also past a user who cannot see it.
     */
    suspend fun switchUser(connectionId: String, pick: suspend (ServerProvider, ServerSession) -> String?): Boolean {
        val (token, libraries) = call(connectionId) { provider, session ->
            pick(provider, session)?.let { it to provider.libraries(ServerSession(session.connection, it, session.address)) }
        } ?: return false
        val connections = mutableState.value.connections.map {
            if (it.id == connectionId) it.withLibraries(it, libraries) else it
        }
        val connection = connections.firstOrNull { it.id == connectionId } ?: return false
        save(connections, synchronized(lock) { tokens } + (connection.credentialRef to token))
        setFailure(connectionId, null)
        return true
    }

    fun forgetCertificates(connectionId: String) {
        updateConnection(connectionId) { it.copy(tlsPins = emptyMap()) }
    }

    fun setEnabled(connectionId: String, enabled: Boolean) {
        updateConnection(connectionId) { it.copy(enabled = enabled) }
    }

    fun remove(connectionId: String) {
        val connection = connection(connectionId) ?: return
        activeAddresses.remove(connectionId)
        val session = session(connectionId)
        save(
            mutableState.value.connections.filterNot { it.id == connectionId },
            synchronized(lock) { tokens - connection.credentialRef }
        )
        setFailure(connectionId, null)
        if (session != null) {
            scope.launch {
                withContext(NonCancellable) {
                    withTimeoutOrNull(5_000L) {
                        runCatching { provider(connection)?.signOut(session) }
                    }
                }
            }
        }
    }

    fun setSyncEnabled(enabled: Boolean) {
        ensureLoaded()
        val profileId = loadedProfileId ?: return
        if (syncEnabled == enabled) return
        syncEnabled = enabled
        if (!enabled) syncedKeys = null
        persist(mutableState.value.connections, synchronized(lock) { tokens })
        mutableState.update { it.copy(syncEnabled = enabled) }
        if (enabled) mutableLocalChanges.tryEmit(profileId)
    }

    fun setFullSourceText(full: Boolean) {
        ensureLoaded()
        if (loadedProfileId == null || fullSourceText == full) return
        fullSourceText = full
        persist(mutableState.value.connections, synchronized(lock) { tokens })
        mutableState.update { it.copy(fullSourceText = full) }
    }

    fun setShowServerLogos(show: Boolean) {
        ensureLoaded()
        if (loadedProfileId == null || showServerLogos == show) return
        showServerLogos = show
        persist(mutableState.value.connections, synchronized(lock) { tokens })
        mutableState.update { it.copy(showServerLogos = show) }
    }

    fun syncSnapshot(profileId: Int): ServerSyncSnapshot? {
        ensureLoaded()
        // syncEnabled is not known while the saved list cannot be opened, and pushing would offer an incomplete list.
        if (loadedProfileId != profileId || !syncEnabled || unreadableProfileId == profileId) return null
        val currentTokens = synchronized(lock) { tokens }
        return ServerSyncSnapshot(
            profileId = profileId,
            version = localVersion,
            servers = mutableState.value.connections.filter { it.syncsToAccount }.mapNotNull { connection ->
                currentTokens[connection.credentialRef]?.let(connection::toSynced)
            },
            pendingPush = pendingPush,
            syncedKeys = syncedKeys
        )
    }

    fun applySync(snapshot: ServerSyncSnapshot, servers: List<SyncedServer>, keys: Set<String>): Boolean {
        if (!syncEnabled || loadedProfileId != snapshot.profileId || localVersion != snapshot.version) return false
        val current = mutableState.value.connections
        val currentByKey = current.associateBy { serverKey(it.providerId, it.remoteServerId, it.remoteUserId) }
        val currentTokens = synchronized(lock) { tokens }
        val usedIds = mutableSetOf<String>()
        val updatedTokens = mutableMapOf<String, String>()
        val connections = servers.map { server ->
            val local = currentByKey[server.key]
            val credentialRef = local?.credentialRef ?: newId("k")
            val id = local?.id ?: server.id.takeUnless { id -> current.any { it.id == id } || id in usedIds } ?: newId("c")
            usedIds += id
            updatedTokens[credentialRef] = server.token
            if (local != null && currentTokens[credentialRef] != server.token) setFailure(local.id, null)
            server.toConnection(id, credentialRef)
                .copy(
                    importContinueWatching = local?.importContinueWatching ?: true,
                    autoPlayFirst = local?.autoPlayFirst ?: false,
                    alternateAddress = local?.alternateAddress,
                    lastGoodAddress = local?.lastGoodAddress,
                    tlsPins = local?.tlsPins.orEmpty(),
                    homeRows = local?.homeRows.orEmpty(),
                    showHomeRows = local?.showHomeRows ?: true,
                    offersHomeRows = local?.offersHomeRows,
                    untickedUnseen = local?.untickedUnseen.orEmpty()
                )
        }
        val offered = snapshot.servers.mapTo(mutableSetOf()) { it.key }
        val deviceOnly = current.filter {
            it.id !in usedIds && (!it.syncsToAccount || serverKey(it.providerId, it.remoteServerId, it.remoteUserId) !in offered)
        }
        deviceOnly.forEach { connection ->
            currentTokens[connection.credentialRef]?.let { updatedTokens[connection.credentialRef] = it }
        }
        val allConnections = connections + deviceOnly
        (current.map { it.id } - usedIds - deviceOnly.map { it.id }.toSet()).forEach { setFailure(it, null) }
        pendingPush = false
        syncedKeys = keys
        if (allConnections == current && updatedTokens == currentTokens) {
            persist(current, currentTokens)
        } else {
            save(allConnections, updatedTokens, local = false)
        }
        return true
    }

    fun markPushed(snapshot: ServerSyncSnapshot) {
        if (!syncEnabled || loadedProfileId != snapshot.profileId) return
        syncedKeys = snapshot.servers.mapTo(mutableSetOf()) { it.key }
        if (localVersion == snapshot.version) pendingPush = false
        persist(mutableState.value.connections, synchronized(lock) { tokens })
    }

    /**
     * Adds the servers [sourceProfileId] is signed in to that [targetProfileId] is not, without their sign-in, so
     * the target asks for its own. False when there was nothing to add.
     */
    fun copyConnections(sourceProfileId: Int, targetProfileId: Int, withSignIns: Boolean = false): Boolean = synchronized(lock) {
        require(sourceProfileId != targetProfileId)
        val (source, sourceUnreadable) = readStored(sourceProfileId)
        check(!sourceUnreadable) { "Saved servers cannot be read" }
        if (loadedProfileId == targetProfileId && unreadableProfileId != targetProfileId) {
            val current = StoredServers(
                mutableState.value.connections,
                tokens,
                pendingPush,
                syncedKeys?.toList(),
                syncEnabled,
                fullSourceText,
                showServerLogos
            )
            val merged = mergeCopiedServers(source, current, ::newId, withSignIns) ?: return false
            syncEnabled = merged.syncEnabled
            fullSourceText = merged.fullSourceText
            showServerLogos = merged.showServerLogos
            save(merged.connections, merged.tokens, local = false)
            val unsigned = merged.connections.filter { it.enabled && merged.tokens[it.credentialRef] == null }
            val signedIn = merged.connections.filter { it.credentialRef !in current.tokens && it.credentialRef in merged.tokens }
            mutableState.update { state ->
                state.copy(
                    syncEnabled = syncEnabled,
                    fullSourceText = fullSourceText,
                    showServerLogos = showServerLogos,
                    failures = state.failures - signedIn.map { it.id }.toSet() + unsigned.associate { it.id to ServerFailure.AUTH_REQUIRED }
                )
            }
            return true
        }
        val (target, targetUnreadable) = readStored(targetProfileId)
        check(!targetUnreadable) { "Saved servers cannot be read" }
        val merged = mergeCopiedServers(source, target, ::newId, withSignIns) ?: return false
        persistence.write(targetProfileId, json.encodeToString(StoredServers.serializer(), merged))
        true
    }

    override fun removeProfile(profileId: Int) {
        runCatching { persistence.write(profileId, null) }
            .onFailure { Log.w(TAG, "Unable to remove server connections", it) }
        if (loadedProfileId == profileId) load(profileId)
    }

    override fun clearAllProfiles() {
        generation++
        synchronized(lock) { tokens = emptyMap() }
        loadedProfileId = null
        pendingPush = false
        syncedKeys = null
        syncEnabled = false
        fullSourceText = false
        showServerLogos = true
        runCatching { persistence.clear() }.onFailure { Log.w(TAG, "Unable to clear server storage", it) }
        mutableState.value = ServersUiState(revision = mutableState.value.revision + 1)
    }

    private fun load(profileId: Int) {
        val (stored, unreadable) = readStored(profileId)
        val wasUnreadable = unreadableProfileId == profileId && loadedProfileId == profileId
        if (unreadable) {
            if (!wasUnreadable) {
                Log.w(TAG, "SERVER_STORE: saved servers could not be read; not saving over them until they read again")
            }
            unreadableProfileId = profileId
            if (wasUnreadable) return
        } else {
            if (wasUnreadable) Log.i(TAG, "SERVER_STORE: saved servers read again")
            unreadableProfileId = null
        }
        generation++
        synchronized(lock) { tokens = stored.tokens }
        pendingPush = stored.pendingPush
        syncedKeys = stored.syncedKeys?.toSet()
        syncEnabled = stored.syncEnabled
        fullSourceText = stored.fullSourceText
        showServerLogos = stored.showServerLogos
        loadedProfileId = profileId
        // The connections and the profile they belong to change in one assignment.
        mutableState.value = ServersUiState(
            connections = stored.connections,
            revision = mutableState.value.revision + 1,
            syncEnabled = stored.syncEnabled,
            fullSourceText = stored.fullSourceText,
            showServerLogos = stored.showServerLogos,
            profileId = profileId.takeUnless { unreadable },
            failures = stored.connections
                .filter { it.enabled && (stored.tokens[it.credentialRef] == null || LegacySilo.isLegacy(it)) }
                .associate { it.id to ServerFailure.AUTH_REQUIRED }
        )
        publishTrust()
    }

    private fun publishTrust() = synchronized(trustLock) {
        val connections = mutableState.value.connections
        val pins = connections
            .flatMap { connection -> connection.tlsPins.entries }
            .groupBy({ it.key }, { it.value })
            .mapValues { it.value.toSet() }
        val hosts = connections
            .flatMap { listOfNotNull(it.address, it.alternateAddress) }
            .mapNotNull { it.toHttpUrlOrNull()?.host }
            .toSet()
        ServerTrust.update(pins, hosts)
    }

    private fun updateConnection(connectionId: String, transform: (ServerConnection) -> ServerConnection) {
        ensureLoaded()
        val connections = mutableState.value.connections.map { if (it.id == connectionId) transform(it) else it }
        save(connections, synchronized(lock) { tokens })
    }

    private fun save(connections: List<ServerConnection>, updatedTokens: Map<String, String>, local: Boolean = true) {
        val profileId = loadedProfileId ?: return
        val retained = updatedTokens.filterKeys { ref -> connections.any { it.credentialRef == ref } }
        if (local) {
            pendingPush = true
            localVersion++
        }
        persist(connections, retained)
        synchronized(lock) { tokens = retained }
        generation++
        mutableState.update { it.copy(connections = connections, revision = it.revision + 1) }
        publishTrust()
        if (local) mutableLocalChanges.tryEmit(profileId)
    }

    private fun persist(connections: List<ServerConnection>, currentTokens: Map<String, String>) {
        val profileId = loadedProfileId ?: return
        if (unreadableProfileId == profileId) {
            Log.w(TAG, "SERVER_STORE: save skipped, the saved servers cannot be read yet")
            return
        }
        val stored = StoredServers(
            connections,
            currentTokens,
            pendingPush,
            syncedKeys?.toList(),
            syncEnabled,
            fullSourceText,
            showServerLogos
        )
        runCatching {
            persistence.write(profileId, json.encodeToString(StoredServers.serializer(), stored))
        }.onFailure { Log.w(TAG, "Unable to save server connections", it) }
    }

    private fun setFailure(connectionId: String, failure: ServerFailure?) {
        mutableState.update { state ->
            if (state.failures[connectionId] == failure) return@update state
            val failures = if (failure == null) state.failures - connectionId else state.failures + (connectionId to failure)
            state.copy(failures = failures)
        }
    }

    /**
     * The saved list and whether it exists but cannot be opened now, from one read. A list that cannot be opened (a
     * keystore hiccup) is not taken as "no servers": saving the empty or synced-only list over it would wipe servers
     * that may read again. A list that can never be read is already removed by the store, and one that opens but
     * does not parse is replaced as before.
     */
    private fun readStored(profileId: Int): Pair<StoredServers, Boolean> {
        val text = runCatching { persistence.read(profileId) }
        val raw = text.getOrNull()
        if (raw == null) {
            val stored = text.isFailure || runCatching { persistence.stored(profileId) }.getOrDefault(true)
            return StoredServers() to stored
        }
        return (runCatching { json.decodeFromString(StoredServers.serializer(), raw) }.getOrNull() ?: StoredServers()) to false
    }

    /** The libraries as the server lists them now, with the switches of [previous]. [byName] when its ids may be other ones. */
    private fun ServerConnection.withLibraries(
        previous: ServerConnection?,
        current: List<ServerLibrary>,
        byName: Boolean = false
    ): ServerConnection {
        val before = previous?.libraries.orEmpty()
        val unseen = if (byName) emptySet() else previous?.untickedUnseen.orEmpty()
        val selection = unseen.associateWith { false } + before.associate { it.id to it.selected }
        val selectionByName = if (byName) before.associate { it.nameForMatching() to it.selected } else emptyMap()
        val unticked = if (byName) emptySet() else selection.filterValues { !it }.keys
        return copy(
            libraries = current.map { library ->
                library.copy(selected = selection[library.id] ?: selectionByName[library.nameForMatching()] ?: true)
            },
            untickedUnseen = unticked - current.map { it.id }.toSet()
        )
    }

    /** What a connection hands on to the sign-in that replaces it: its name as shown, its choices and certificates. */
    private fun ServerConnection.carriedOver(): ServerConnection = copy(
        displayName = shownName,
        alternateAddress = null,
        lastGoodAddress = null
    )

    private fun newId(prefix: String): String =
        prefix + (0 until 15).joinToString("") { Random.nextInt(16).toString(16) }

    private val ServerConnection.syncsToAccount: Boolean
        get() = providerId != LegacySilo.ID && providerId != SiloNativeProvider.ID && providerId != PlexProvider.ID

    private class AddressChoice(val address: String, val atMs: Long)

    private companion object {
        const val TAG = "ServerRepository"
        const val ADDRESS_PROBE_MS = 5_000L
        const val ADDRESS_REFRESH_MS = 5 * 60_000L
        const val ADDRESS_REFRESH_WAIT_MS = 15_000L
        const val ALTERNATE_CONNECT_TIMEOUT_MS = 4_000L
        const val FIRST_ADDRESS_RETRY_MS = 10 * 60_000L
    }
}

/**
 * A library's name to recognise it by when its id has changed. One half of a mixed library ends in Arc's own word for
 * films or series, which differs between languages and versions, so its kind stands there instead.
 */
internal fun ServerLibrary.nameForMatching(): String =
    if (id.endsWith(":${kind.contentType}") && " · " in name) name.substringBeforeLast(" · ").lowercase() + "\n" + kind.contentType
    else name.lowercase()

package com.nuvio.tv.data.mdblist

import com.nuvio.tv.core.tracking.TrackingRefreshGate
import com.nuvio.tv.core.tracking.TrackingRefreshIntent
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

class MdbListSyncRepository(
    private val storage: MdbListSyncStorage,
    private val auth: MdbListAuthStore,
    private val api: MdbListApiClient,
    private val activeProfileId: StateFlow<Int>,
    private val coroutineScope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val playerOpen: () -> Boolean = { false },
    private val encode: (MdbListSyncSnapshot, OutputStream) -> Unit = { snapshot, output ->
        writeMdbListSnapshot(defaultJson, snapshot, output)
    },
    private val ratingsEnabled: () -> Boolean = { false },
    private val remote: (MdbListAuthScope) -> MdbListSyncRemote = { MdbListHttpSyncRemote(api, it) }
) {
    private val json = defaultJson
    private val mutex = Mutex()
    private val gate = TrackingRefreshGate()
    private val mutableState = MutableStateFlow(MdbListSyncState())
    private val mutableProjection = MutableStateFlow(MdbListProgressState())
    val state = mutableState.asStateFlow()
    internal val progressState = mutableProjection.asStateFlow()
    internal val episodeCatalogue = MdbListEpisodeCatalogue(api, ::currentScope, now)

    init {
        coroutineScope.launch {
            combine(activeProfileId, auth.state) { profileId, authorization ->
                Triple(profileId, authorization.scope, authorization.user?.id)
            }.distinctUntilChanged().collectLatest {
                if (!matchesCurrent(mutableState.value.scope)) clearPublished()
                try {
                    ensureLoaded()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (matchesCurrent(auth.scope())) mutableState.value = MdbListSyncState(
                        scope = auth.scope(), error = error.toMdbListSyncError()
                    )
                }
            }
        }
    }

    fun currentScope(): MdbListAuthScope = auth.scope().also(::checkScope)

    fun currentSnapshot(): MdbListSyncSnapshot? = mutableState.value.takeIf { matchesCurrent(it.scope) }?.snapshot

    internal fun currentProjection(): MdbListProgressProjection = mutableProjection.value
        .takeIf { matchesCurrent(it.scope) && auth.state.value.isAuthenticated }?.projection ?: MdbListProgressProjection.Empty

    /**
     * Loads the persisted snapshot of the current account. Once it is in memory this returns at once:
     * the mutex is also held for the whole network sync, and readers only need the loaded snapshot.
     */
    suspend fun ensureLoaded(): MdbListSyncSnapshot? =
        loadedSnapshot() ?: withContext(dispatcher) { mutex.withLock { loadCurrent() } }

    private fun loadedSnapshot(): MdbListSyncSnapshot? {
        val authorization = auth.state.value
        if (!authorization.isAuthenticated) return null
        val accountId = authorization.user?.id ?: return null
        val scope = auth.scope()
        if (!matchesCurrent(scope)) return null
        val current = mutableState.value
        return current.snapshot?.takeIf { current.scope == scope && it.accountId == accountId }
    }

    fun refreshAsync(intent: TrackingRefreshIntent) {
        coroutineScope.launch { refresh(intent) }
    }

    suspend fun refresh(intent: TrackingRefreshIntent) = withContext(dispatcher) {
        val scope = auth.scope()
        gate.runIfNeeded(scope.generation, shouldRun = {
            auth.state.value.isAuthenticated && matchesCurrent(scope) && shouldRefresh(intent)
        }) {
            mutex.withLock {
                checkScope(scope)
                val attemptedAt = now()
                try {
                    if (auth.state.value.user?.id == null) api.refreshUser(scope)
                    val snapshot = loadCurrent() ?: return@withLock
                    mutableState.value = mutableState.value.copy(isLoading = true, error = null, attemptedAtEpochMs = attemptedAt)
                    val result = MdbListSyncEngine(remote(scope), now).synchronize(snapshot, ratingsEnabled())
                    commit(scope, result)
                    mutableState.value = mutableState.value.copy(attemptedAtEpochMs = attemptedAt)
                } catch (error: CancellationException) {
                    if (matchesCurrent(scope)) mutableState.value = mutableState.value.copy(isLoading = false)
                    throw error
                } catch (error: Exception) {
                    if (matchesCurrent(scope)) mutableState.value = mutableState.value.copy(
                        scope = scope,
                        isLoading = false,
                        error = error.toMdbListSyncError(),
                        retryAtEpochMs = (error as? MdbListApiException)?.retryAtEpochMs
                            ?: (attemptedAt + AUTOMATIC_INTERVAL_MS).takeIf { error is MdbListSaveMemoryException },
                        attemptedAtEpochMs = attemptedAt
                    )
                }
            }
        }
    }

    internal suspend fun <T> mutate(
        scope: MdbListAuthScope,
        block: suspend (MdbListSyncSnapshot) -> Pair<MdbListSyncSnapshot, T>
    ): T = withContext(dispatcher) {
        mutex.withLock {
            checkScope(scope)
            if (auth.state.value.user?.id == null) api.refreshUser(scope)
            val previous = loadCurrent() ?: throw MdbListAuthException(MdbListAuthError.AUTHORIZATION_REVOKED)
            val (next, result) = block(previous)
            if (next != previous) commit(scope, next)
            checkScope(scope)
            result
        }
    }

    internal suspend fun invalidate(scope: MdbListAuthScope, buckets: Set<MdbListSyncBucket>) {
        mutate(scope) { previous -> previous.copy(invalidatedBuckets = previous.invalidatedBuckets + buckets) to Unit }
    }

    private suspend fun loadCurrent(): MdbListSyncSnapshot? {
        val scope = auth.scope()
        checkScope(scope, requireAuthorization = false)
        val authorization = auth.state.value
        if (!authorization.isAuthenticated) {
            clearPublished()
            storage.remove(scope.profileId) { checkScope(scope, requireAuthorization = false) }
            return null
        }
        val accountId = authorization.user?.id ?: return null
        val current = mutableState.value
        if (current.scope == scope && current.snapshot?.accountId == accountId) return current.snapshot
        val persistedSnapshot = storage.loadStream(scope.profileId) { readMdbListSnapshot(json, it) }
            ?.takeIf { it.accountId == accountId }
        var snapshot = persistedSnapshot ?: MdbListSyncSnapshot(accountId)
        storage.loadPlayback(scope.profileId)
            ?.takeIf(String::isNotBlank)
            ?.let { storagePlayback ->
                decodePlaybackOverride(storagePlayback, persistedSnapshot, accountId)?.let { override ->
                    snapshot = snapshot.copy(playback = override.playback)
                    override.check?.let { check ->
                        snapshot = snapshot.copy(
                            activities = check.activities,
                            watermark = check.watermark,
                            checkedAtEpochMs = check.checkedAtEpochMs,
                            isInitialized = check.isInitialized,
                            invalidatedBuckets = check.invalidatedBuckets
                        )
                    }
                }
            }
        checkScope(scope)
        val projection = runCatching { MdbListProgressProjection(snapshot) }.getOrNull()
        val usable = if (projection != null) snapshot else MdbListSyncSnapshot(accountId)
        mutableProjection.value = MdbListProgressState(scope, projection ?: MdbListProgressProjection.Empty)
        mutableState.value = MdbListSyncState(scope, usable)
        return usable
    }

    private suspend fun commit(scope: MdbListAuthScope, snapshot: MdbListSyncSnapshot) {
        checkScope(scope)
        val previous = mutableState.value.snapshot
        val currentProjection = mutableProjection.value.projection
        val onlyPlaybackChanged = previous != null &&
            previous.watched === snapshot.watched &&
            previous.dropped === snapshot.dropped &&
            previous.ratings === snapshot.ratings &&
            previous.library === snapshot.library &&
            previous.invalidatedBuckets === snapshot.invalidatedBuckets &&
            previous.watermark == snapshot.watermark &&
            previous.activities === snapshot.activities &&
            previous.checkedAtEpochMs == snapshot.checkedAtEpochMs &&
            previous.isInitialized == snapshot.isInitialized &&
            previous.accountId == snapshot.accountId
        val historyUnchanged = previous != null &&
            previous.watched === snapshot.watched &&
            previous.dropped === snapshot.dropped &&
            previous.ratings === snapshot.ratings &&
            previous.library === snapshot.library &&
            previous.accountId == snapshot.accountId
        val storedSnapshot = if (historyUnchanged) {
            snapshot.copy(storageRevision = previous?.storageRevision)
        } else {
            snapshot.copy(storageRevision = UUID.randomUUID().toString())
        }
        val projection = if (previous != null && previous.watched === snapshot.watched &&
            previous.playback === snapshot.playback && previous.dropped === snapshot.dropped) {
            currentProjection
        } else if (onlyPlaybackChanged && currentProjection !== MdbListProgressProjection.Empty) {
            currentProjection.withUpdatedPlayback(snapshot.playback)
        } else MdbListProgressProjection(storedSnapshot)
        if (historyUnchanged) {
            val playbackPayload = json.encodeToString(
                MdbListPlaybackOverride(
                    accountId = storedSnapshot.accountId,
                    storageRevision = storedSnapshot.storageRevision,
                    playback = storedSnapshot.playback,
                    check = MdbListCheckState(
                        activities = storedSnapshot.activities,
                        watermark = storedSnapshot.watermark,
                        checkedAtEpochMs = storedSnapshot.checkedAtEpochMs,
                        isInitialized = storedSnapshot.isInitialized,
                        invalidatedBuckets = storedSnapshot.invalidatedBuckets
                    )
                )
            )
            storage.savePlayback(scope.profileId, playbackPayload) { checkScope(scope) }
        } else {
            try {
                storage.saveStream(scope.profileId, { checkScope(scope) }) { output -> encode(storedSnapshot, output) }
            } catch (_: OutOfMemoryError) {
                throw MdbListSaveMemoryException()
            }
        }
        checkScope(scope)
        mutableProjection.value = MdbListProgressState(scope, projection)
        mutableState.value = MdbListSyncState(scope, storedSnapshot)
    }

    private fun decodePlaybackOverride(
        payload: String,
        persistedSnapshot: MdbListSyncSnapshot?,
        accountId: Long
    ): MdbListPlaybackOverride? {
        val override = runCatching {
            json.decodeFromString<MdbListPlaybackOverride>(payload)
        }.getOrNull()
        if (override != null) {
            return override.takeIf {
                persistedSnapshot != null && override.accountId == accountId &&
                    override.storageRevision == persistedSnapshot.storageRevision
            }
        }
        return runCatching { json.decodeFromString<List<MdbListPlayback>>(payload) }.getOrNull()
            ?.takeIf { persistedSnapshot != null && persistedSnapshot.storageRevision == null }
            ?.let { MdbListPlaybackOverride(accountId, null, it) }
    }

    private fun shouldRefresh(intent: TrackingRefreshIntent): Boolean {
        val current = mutableState.value.takeIf { matchesCurrent(it.scope) } ?: return true
        val now = now()
        if (current.retryAtEpochMs?.let { it > now } == true) return false
        if (intent != TrackingRefreshIntent.AUTOMATIC) return true
        if (playerOpen()) return false
        if (current.error != null) return current.attemptedAtEpochMs?.let { now - it !in 0 until ERROR_RETRY_MS } ?: true
        if (current.snapshot?.invalidatedBuckets?.isNotEmpty() == true) return true
        return current.snapshot?.checkedAtEpochMs?.let { now - it !in 0 until AUTOMATIC_INTERVAL_MS } ?: true
    }

    private fun checkScope(scope: MdbListAuthScope, requireAuthorization: Boolean = true) {
        if (!matchesCurrent(scope)) throw CancellationException("MDBList account changed")
        if (requireAuthorization && !auth.state.value.isAuthenticated) {
            throw MdbListAuthException(MdbListAuthError.AUTHORIZATION_REVOKED)
        }
    }

    private fun matchesCurrent(scope: MdbListAuthScope?): Boolean =
        scope != null && scope.profileId == activeProfileId.value && auth.isCurrent(scope)

    private fun clearPublished() {
        mutableProjection.value = MdbListProgressState()
        mutableState.value = MdbListSyncState()
    }

    companion object {
        private val defaultJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        const val AUTOMATIC_INTERVAL_MS = 15L * 60 * 1_000
        const val ERROR_RETRY_MS = 60_000L
    }
}

/** Playback, and the last check when only that changed, kept apart so the history itself is not rewritten. */
@Serializable
private data class MdbListPlaybackOverride(
    val accountId: Long,
    val storageRevision: String? = null,
    val playback: List<MdbListPlayback>,
    val check: MdbListCheckState? = null
)

@Serializable
private data class MdbListCheckState(
    val activities: MdbListActivities? = null,
    val watermark: String? = null,
    val checkedAtEpochMs: Long? = null,
    val isInitialized: Boolean = false,
    val invalidatedBuckets: Set<MdbListSyncBucket> = emptySet()
)

/** The saved history read straight from [input]; null when it is damaged. A read that fails throws. */
@OptIn(ExperimentalSerializationApi::class)
internal fun readMdbListSnapshot(json: Json, input: InputStream): MdbListSyncSnapshot? = try {
    MdbListSharedValues.sharing { json.decodeFromStream<MdbListSyncSnapshot>(input) }
} catch (error: IOException) {
    throw error
} catch (_: Exception) {
    null
}

@OptIn(ExperimentalSerializationApi::class)
internal fun writeMdbListSnapshot(json: Json, snapshot: MdbListSyncSnapshot, output: OutputStream) {
    json.encodeToStream(snapshot, output)
}

internal class MdbListSaveMemoryException : Exception("Not enough memory to save MDBList data")

package com.nuvio.tv.data.repository

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.util.canonicalizeAddonUrl
import com.nuvio.tv.core.network.safeApiCall
import com.nuvio.tv.core.logging.redactLinksForLog
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.mapper.toDomain
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.repository.AddonRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import com.nuvio.tv.core.network.ADDON_REQUEST_TIMEOUT_MS
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.sync.AddonSyncService
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi

/**
 * Scoped @Singleton on the class, not only on the @Binds in RepositoryModule. The binding scopes
 * the AddonRepository *interface*; anything injecting AddonRepositoryImpl directly would otherwise
 * get its own instance, with its own manifest cache, refresh clock and installed-addons collector.
 */
@Singleton
class AddonRepositoryImpl(
    private val api: AddonApi,
    private val preferences: AddonPreferences,
    private val addonSyncService: AddonSyncService,
    private val authManager: AuthManager,
    private val context: Context,
    /**
     * The dispatcher backing syncScope, the manifest cache disk IO and installedAddonsFlow.
     * Injectable so tests can drive the flow and the background sweep on a test dispatcher
     * instead of racing real IO threads; production always gets Dispatchers.IO.
     */
    private val dispatcher: CoroutineDispatcher,
    /** Source of the refresh clock, injectable so the TTL policy can be tested without waiting. */
    private val clock: () -> Long,
    /** Optional disk-cache loader override for deterministic unit tests. */
    private val loadDiskManifests: (suspend () -> Map<String, Addon>?)? = null
) : AddonRepository {

    @Inject
    constructor(
        api: AddonApi,
        preferences: AddonPreferences,
        addonSyncService: AddonSyncService,
        authManager: AuthManager,
        @ApplicationContext context: Context
    ) : this(
        api = api,
        preferences = preferences,
        addonSyncService = addonSyncService,
        authManager = authManager,
        context = context,
        dispatcher = Dispatchers.IO,
        clock = System::currentTimeMillis
    )

    companion object {
        private const val TAG = "AddonRepository"
        private const val MANIFEST_CACHE_PREFS = "addon_manifest_cache"
        private const val MANIFEST_CACHE_KEY = "manifests_v2"
        private const val MANIFEST_CACHE_TTL_MS = 6 * 60 * 60 * 1000L
        private const val MANIFEST_CACHE_FILE = "addon-manifests.json"
        private const val MANIFEST_PERSIST_SETTLE_MS = 1_000L
        // An older cache above this is dropped unread: loading it as one string is what ran boxes out of memory.
        private const val LEGACY_CACHE_MAX_BYTES = 8L * 1024 * 1024
        internal const val LOCAL_ADD_GRACE_MS = 2 * 60 * 1000L
    }

    private val syncScope = CoroutineScope(SupervisorJob() + dispatcher)
    private var syncJob: Job? = null
    private val remoteSyncDepth = AtomicInteger(0)
    private val changedDuringSync = java.util.concurrent.atomic.AtomicBoolean(false)
    private val recentLocalAdds = ConcurrentHashMap<String, Long>()

    /** Counts overlapping pulls: each `true` needs its own `false`, so one pull ending does not clear another. */
    var isSyncingFromRemote: Boolean
        get() = remoteSyncDepth.get() > 0
        set(value) {
            if (value) {
                remoteSyncDepth.incrementAndGet()
            } else {
                val left = remoteSyncDepth.updateAndGet { (it - 1).coerceAtLeast(0) }
                if (left == 0 && changedDuringSync.compareAndSet(true, false)) schedulePush()
            }
        }

    // Canonicalisation lives in core.util - one implementation
    // shared with AddonPreferences and AddonSyncService.
    private fun canonicalizeUrl(url: String): String = canonicalizeAddonUrl(url)

    private fun normalizeUrl(url: String): String = canonicalizeUrl(url).lowercase()

    private fun triggerRemoteSync() {
        addonSyncService.markLocalChange()
        if (isSyncingFromRemote) {
            Log.d(TAG, "triggerRemoteSync: waits (syncing from remote)")
            changedDuringSync.set(true)
            return
        }
        schedulePush()
    }

    private fun schedulePush() {
        if (!authManager.isAuthenticated) {
            Log.d(TAG, "triggerRemoteSync: skipped (not authenticated, state=${authManager.authState.value})")
            return
        }
        Log.d(TAG, "triggerRemoteSync: scheduling push in 500ms")
        syncJob?.cancel()
        syncJob = syncScope.launch {
            delay(500)
            // The change belongs to the profile it was made in, which may no longer be the open one.
            if (!addonSyncService.hasUnsentChange()) return@launch
            val result = addonSyncService.pushToRemote()
            Log.d(TAG, "triggerRemoteSync: push result=${result.isSuccess} ${result.exceptionOrNull()?.message ?: ""}")
        }
    }

    private val gson = Gson()
    private val manifestCache = mutableMapOf<String, Addon>()
    private val manifestCacheLock = Any()
    private val manifestCacheRevision = MutableStateFlow(0L)
    private val _installedAddons = MutableStateFlow<List<Addon>>(emptyList())
    private val installedAddonsFlow: StateFlow<List<Addon>> = _installedAddons.asStateFlow()
    private val _installedAddonsLoaded = MutableStateFlow(false)
    override val installedAddonsLoaded: StateFlow<Boolean> = _installedAddonsLoaded.asStateFlow()
    @Volatile
    private var lastManifestRefreshAttemptTime = 0L
    private var manifestRefreshJob: Job? = null
    private val manifestRefreshLock = Any()

    // Completes once the on-disk manifest cache has been loaded, so the
    // installed-addons flow can gate its first evaluation on it rather than
    // racing to re-fetch every manifest during a cold start.
    private val diskCacheLoaded = CompletableDeferred<Unit>()

    // Serialises disk persistence so an older snapshot can never overwrite a
    // newer one and silently drop an addon from the cache.
    private val persistMutex = Mutex()

    // URLs whose manifest fetch failed; retried with backoff so a dropped
    // addon heals itself instead of waiting for a preference write or restart.
    private val failedManifestUrls = mutableSetOf<String>()
    private val failedManifestLock = Any()
    private var failedManifestRetryJob: Job? = null

    private fun isCacheStale(): Boolean =
        clock() - lastManifestRefreshAttemptTime > MANIFEST_CACHE_TTL_MS

    /**
     * Scheduling is serialised so that the staleness check, the timestamp and the job assignment
     * happen as one step. Without the lock two recomputations can each observe a stale clock and
     * an inactive job before either launched coroutine runs, and both sweep - the timestamp alone
     * cannot prevent that, because it is written on the dispatcher rather than at the call site.
     *
     * The attempt is recorded here rather than after the fetches complete, so the record does not
     * depend on the sweep finishing or on fetchAddon staying exception-free. The cost is that a
     * cancelled sweep still counts as an attempt; nothing cancels this job or syncScope today, so
     * that only arises at process death, where the field dies with the process anyway.
     *
     * The policy this encodes is a minimum interval between refresh *starts*, not a guarantee of
     * freshness for a period after one completes. A sweep that outlived the TTL would therefore be
     * eligible to run again as soon as it finished. Do not "fix" that by moving the assignment to
     * completion: on an all-failed sweep that reinstates the bug this exists to prevent.
     */
    private fun scheduleManifestRefresh(urls: List<String>) {
        if (urls.isEmpty()) {
            // Nothing to attempt, so nothing is recorded - otherwise enabling an addon straight
            // afterwards inherits a full TTL window it never had.
            Log.d(TAG, "Background manifest refresh skipped: no enabled addons")
            return
        }
        synchronized(manifestRefreshLock) {
            if (manifestRefreshJob?.isActive == true) return
            // Re-checked under the lock: the caller tested this before we got here.
            if (!isCacheStale()) return
            lastManifestRefreshAttemptTime = clock()
            manifestRefreshJob = syncScope.launch {
                val refreshed = urls.map { url ->
                    async {
                        // Bound each refresh so awaitAll() isn't held by the slowest
                        // (or a dead) addon for the full 60 s client read timeout.
                        withTimeoutOrNull(ADDON_REQUEST_TIMEOUT_MS) { fetchAddon(url) }
                            ?: NetworkResult.Error("Manifest refresh timed out: $url")
                    }
                }.awaitAll()
                // isCacheStale() is re-evaluated every time installedAddonsFlow's combine emits -
                // on any addon add, remove, rename, enable or disable, and on any manifest cache
                // mutation - so leaving the clock unset after a failed sweep makes each of those
                // schedule another full fetch of every addon, indefinitely, while offline or
                // while an addon is down. Manifests that are missing entirely are recovered by
                // the cache-miss path above, which does not consult this clock, so waiting out
                // the TTL here only delays refreshing manifests that are already cached and
                // usable.
                if (refreshed.any { it is NetworkResult.Success }) {
                    Log.d(TAG, "Background manifest refresh completed")
                } else {
                    Log.w(TAG, "Background manifest refresh failed for all ${urls.size} addon(s)")
                }
            }
        }
    }

    private fun scheduleFailedManifestRetry(urls: List<String>) {
        if (urls.isEmpty()) return
        synchronized(failedManifestLock) {
            failedManifestUrls.addAll(urls.map { canonicalizeUrl(it) })
            if (failedManifestRetryJob?.isActive == true) return
            failedManifestRetryJob = syncScope.launch {
                val backoffsMs = longArrayOf(30_000L, 120_000L, 600_000L)
                for (delayMs in backoffsMs) {
                    delay(delayMs)
                    val toRetry = synchronized(failedManifestLock) { failedManifestUrls.toList() }
                    if (toRetry.isEmpty()) break
                    toRetry.forEach { url ->
                        val ok = withTimeoutOrNull(ADDON_REQUEST_TIMEOUT_MS) {
                            fetchAddon(url) is NetworkResult.Success
                        } ?: false
                        if (ok) {
                            synchronized(failedManifestLock) { failedManifestUrls.remove(url) }
                            Log.d(TAG, "Recovered addon manifest on retry url=${url.redactLinksForLog()}")
                        }
                    }
                    if (synchronized(failedManifestLock) { failedManifestUrls.isEmpty() }) break
                }
            }
        }
    }

    override suspend fun refreshAllManifests() {
        val urls = preferences.installedAddonUrls.first()
        if (urls.isEmpty()) return
        val enabledByUrl = preferences.addonEnabledStates.first()
            .mapKeys { (url, _) -> canonicalizeUrl(url) }
        coroutineScope {
            urls.mapNotNull { url ->
                val canonical = canonicalizeUrl(url)
                if (enabledByUrl[canonical] == false) return@mapNotNull null
                async {
                    withTimeoutOrNull(ADDON_REQUEST_TIMEOUT_MS) { fetchAddon(url) }
                }
            }.awaitAll()
        }
        lastManifestRefreshAttemptTime = clock()
    }

    private val manifestFile: AddonManifestFile? by lazy {
        runCatching { AddonManifestFile(File(context.filesDir, MANIFEST_CACHE_FILE), gson) }.getOrNull()
    }
    private val persistQueued = AtomicBoolean(false)
    @Volatile
    private var legacyCacheDropped = false

    private suspend fun loadManifestCacheFromDisk() = kotlinx.coroutines.withContext(dispatcher) {
        try {
            val file = manifestFile
            val saved = file?.takeIf { it.exists() }
            val cached = loadDiskManifests?.invoke()
                ?: if (saved != null) saved.read() else readLegacyManifestCache()
            if (cached == null) return@withContext
            synchronized(manifestCacheLock) {
                manifestCache.putAll(cached)
            }
            bumpManifestCacheRevision()
            if (saved != null) ArcSetupSize.manifestCacheBytes = saved.sizeBytes() else persistManifestCacheToDisk()
            Log.d(TAG, "Loaded ${cached.size} cached manifests from disk")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load manifest cache from disk", e)
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "Manifest cache too large to load, fetching manifests again")
        }
    }

    private fun readLegacyManifestCache(): Map<String, Addon>? {
        val bytes = runCatching {
            File(context.applicationInfo.dataDir, "shared_prefs/$MANIFEST_CACHE_PREFS.xml").length()
        }.getOrDefault(0L)
        if (bytes > LEGACY_CACHE_MAX_BYTES) {
            Log.w(TAG, "Dropping the old manifest cache unread (${bytes shr 20} MB)")
            dropLegacyManifestCache()
            return null
        }
        val json = context.getSharedPreferences(MANIFEST_CACHE_PREFS, Context.MODE_PRIVATE)
            .getString(MANIFEST_CACHE_KEY, null) ?: return null
        val type = object : TypeToken<Map<String, Addon>>() {}.type
        return gson.fromJson(json, type)
    }

    private fun dropLegacyManifestCache() {
        if (legacyCacheDropped) return
        legacyCacheDropped = true
        runCatching { context.deleteSharedPreferences(MANIFEST_CACHE_PREFS) }
    }

    /** Changes that land close together (a refresh of every addon) are written once. */
    private fun persistManifestCacheToDisk() {
        if (!persistQueued.compareAndSet(false, true)) return
        syncScope.launch {
            delay(MANIFEST_PERSIST_SETTLE_MS)
            persistMutex.withLock {
                persistQueued.set(false)
                try {
                    val file = manifestFile ?: return@withLock
                    val snapshot = synchronized(manifestCacheLock) { manifestCache.toMap() }
                    file.write(snapshot)
                    dropLegacyManifestCache()
                    ArcSetupSize.manifestCacheBytes = file.sizeBytes()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to persist manifest cache to disk", e)
                } catch (e: OutOfMemoryError) {
                    Log.w(TAG, "Out of memory persisting the manifest cache, skipped")
                }
            }
        }
    }

    /** Each list comes with whether it is the loaded one, so [installedAddonsLoaded] never runs ahead of it. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeInstalledAddonsSource(): Flow<Pair<List<Addon>, Boolean>> =
        combine(
            preferences.installedAddonUrls,
            preferences.userSetNames,
            preferences.addonEnabledStates,
            manifestCacheRevision
        ) { urls, names, enabledStates, _ -> Triple(urls, names, enabledStates) }
        .flatMapLatest { (urls, userNames, enabledStates) ->
            flow {
                if (urls.isEmpty()) {
                    emit(emptyList<Addon>() to true)
                    return@flow
                }

                // Wait for the on-disk manifest cache before the first evaluation,
                // so a cold start reads cached manifests instead of racing to
                // re-fetch every addon at once.
                diskCacheLoaded.await()

                val enabledByUrl = enabledStates.mapKeys { (url, _) -> canonicalizeUrl(url) }
                val cached = urls.mapNotNull { url ->
                    val canonical = canonicalizeUrl(url)
                    val enabled = enabledByUrl[canonical] ?: true
                    getCachedManifest(canonical)
                        ?.copy(enabled = enabled)
                        ?: if (!enabled) placeholderAddon(canonical, userNames, enabled) else null
                }
                val hasCacheMiss = urls.any { url ->
                    val canonical = canonicalizeUrl(url)
                    (enabledByUrl[canonical] ?: true) && getCachedManifest(canonical) == null
                }
                // The cached list counts as loaded once no enabled addon is missing or one enabled addon is usable.
                val cachedReady = !hasCacheMiss || cached.any { it.enabled }
                if (cached.isNotEmpty()) {
                    emit(applyDisplayNames(cached, userNames, enabledByUrl) to cachedReady)
                }
                if (hasCacheMiss) {
                    val failedUrls = java.util.concurrent.CopyOnWriteArrayList<String>()
                    val fresh = coroutineScope {
                        urls.map { url ->
                            async {
                                val canonical = canonicalizeUrl(url)
                                val enabled = enabledByUrl[canonical] ?: true
                                if (!enabled) {
                                    return@async getCachedManifest(canonical)
                                        ?.copy(enabled = false)
                                        ?: placeholderAddon(canonical, userNames, enabled = false)
                                }
                                val cachedManifest = getCachedManifest(canonical)
                                if (cachedManifest != null) {
                                    cachedManifest.copy(enabled = enabled)
                                } else when (val result = fetchAddon(url)) {
                                    is NetworkResult.Success -> result.data.copy(enabled = enabled)
                                    else -> {
                                        // Enabled addon whose manifest fetch failed: keep it
                                        // visible as a placeholder instead of dropping it, and
                                        // schedule a retry. The placeholder carries no stream
                                        // resource, so it stays inert in stream fetching until
                                        // the real manifest lands and bumps the cache revision.
                                        failedUrls.add(canonical)
                                        placeholderAddon(canonical, userNames, enabled = true)
                                    }
                                }
                            }
                        }.awaitAll()
                    }

                    if (fresh != cached || !cachedReady) {
                        emit(applyDisplayNames(fresh, userNames, enabledByUrl) to true)
                    }
                    if (failedUrls.isNotEmpty()) {
                        scheduleFailedManifestRetry(failedUrls.toList())
                    }
                } else if (isCacheStale() && urls.isNotEmpty()) {
                    scheduleManifestRefresh(
                        urls.filter { url -> enabledByUrl[canonicalizeUrl(url)] ?: true }
                    )
                }
            }.flowOn(dispatcher)
        }
        .onEach { (addons, _) -> ArcSetupSize.noteAddons(addons); com.nuvio.tv.core.assessment.HeavySetup.note(addons) }

    // After every field above: both can run before the constructor has finished.
    init {
        syncScope.launch {
            try {
                loadManifestCacheFromDisk()
            } finally {
                diskCacheLoaded.complete(Unit)
            }
        }
        syncScope.launch {
            observeInstalledAddonsSource().collect { (addons, markLoaded) ->
                _installedAddons.value = addons
                if (markLoaded) _installedAddonsLoaded.value = true
            }
        }
    }

    override fun getInstalledAddons(): Flow<List<Addon>> = installedAddonsFlow

    override fun savedAddonCount(): Flow<Int> =
        preferences.installedAddonUrls.map { it.size }.distinctUntilChanged()

    override suspend fun fetchAddon(baseUrl: String): NetworkResult<Addon> {
        val cleanBaseUrl = canonicalizeUrl(baseUrl)
        val queryStart = cleanBaseUrl.indexOf('?')
        val basePath = if (queryStart >= 0) cleanBaseUrl.substring(0, queryStart).trimEnd('/') else cleanBaseUrl
        val baseQuery = if (queryStart >= 0) cleanBaseUrl.substring(queryStart) else ""
        val manifestUrl = "$basePath/manifest.json$baseQuery"

        return when (val result = safeApiCall(context) { api.getManifest(manifestUrl) }) {
            is NetworkResult.Success -> {
                val addon = result.data.toDomain(cleanBaseUrl)
                if (putCachedManifestIfChanged(cleanBaseUrl, addon)) {
                    Log.d(TAG, "Updated addon manifest cache url=${cleanBaseUrl.redactLinksForLog()} version=${addon.version} configVersion=${addon.configVersion}")
                }
                NetworkResult.Success(addon)
            }
            is NetworkResult.Error -> {
                Log.w(TAG, "Failed to fetch addon manifest for url=$manifestUrl code=${result.code} message=${result.message}".redactLinksForLog())
                result
            }
            NetworkResult.Loading -> NetworkResult.Loading
        }
    }

    override suspend fun addAddon(url: String) {
        val cleanUrl = canonicalizeUrl(url)
        if (!preferences.addAddon(cleanUrl)) return
        recentLocalAdds[normalizeUrl(cleanUrl)] = clock()
        triggerRemoteSync()
    }

    override suspend fun removeAddon(url: String) {
        val cleanUrl = canonicalizeUrl(url)
        if (!preferences.removeAddon(cleanUrl)) return
        if (removeCachedManifest(cleanUrl)) {
            persistManifestCacheToDisk()
            bumpManifestCacheRevision()
        }
        triggerRemoteSync()
    }

    override suspend fun setAddonOrder(urls: List<String>) {
        if (!preferences.setAddonOrder(urls)) return
        triggerRemoteSync()
    }

    override suspend fun reorderAddons(urls: List<String>) {
        if (!preferences.reorderAddons(urls)) return
        triggerRemoteSync()
    }

    override suspend fun setAddonEnabled(url: String, enabled: Boolean) {
        val cleanUrl = canonicalizeUrl(url)
        if (!preferences.setAddonEnabled(cleanUrl, enabled)) return
        if (enabled && getCachedManifest(cleanUrl) == null) {
            fetchAddon(cleanUrl)
        }
        triggerRemoteSync()
    }

    suspend fun reconcileWithRemoteAddonUrls(
        remoteUrls: List<String>,
        removeMissingLocal: Boolean = true
    ) {
        val normalizedRemote = remoteUrls
            .map { canonicalizeUrl(it) }
            .filter { it.isNotBlank() }
            .distinctBy { normalizeUrl(it) }
        val remoteSet = normalizedRemote.map { normalizeUrl(it) }.toSet()

        val initialLocalUrls = preferences.installedAddonUrls.first()
        val initialLocalSet = initialLocalUrls.map { normalizeUrl(it) }.toSet()
        val shouldRemoveMissingLocal = if (removeMissingLocal && normalizedRemote.isEmpty() && initialLocalUrls.isNotEmpty()) {
            Log.w(
                TAG,
                "reconcileWithRemoteAddonUrls: remote list empty while local has ${initialLocalUrls.size} entries; preserving local addons"
            )
            false
        } else {
            removeMissingLocal
        }

     
        val localByNormalized = linkedMapOf<String, String>()
        initialLocalUrls.forEach { url ->
            localByNormalized.putIfAbsent(normalizeUrl(url), canonicalizeUrl(url))
        }

        val remoteOrdered = normalizedRemote.map { remote ->
            localByNormalized[normalizeUrl(remote)] ?: remote
        }

        val now = clock()
        recentLocalAdds.entries.removeAll { now - it.value >= LOCAL_ADD_GRACE_MS }
        val localOnly = initialLocalUrls
            .map { canonicalizeUrl(it) }
            .filter { normalizeUrl(it) !in remoteSet }
        val finalList = if (shouldRemoveMissingLocal) {
            // An addon installed here a moment ago may not have reached the server yet.
            remoteOrdered + localOnly.filter { recentLocalAdds.containsKey(normalizeUrl(it)) }
        } else {
            remoteOrdered + localOnly
        }

        if (shouldRemoveMissingLocal) {
            val removedAny = localOnly
                .filter { !recentLocalAdds.containsKey(normalizeUrl(it)) }
                .fold(false) { removed, url -> removeCachedManifest(url) || removed }
            if (removedAny) {
                persistManifestCacheToDisk()
                bumpManifestCacheRevision()
            }
        }


        val currentCanonical = initialLocalUrls.map { canonicalizeUrl(it) }
        if (finalList != currentCanonical) {
            preferences.setAddonOrder(finalList)
        }
        addonSyncService.listTakenOver()
    }

    private fun placeholderAddon(
        url: String,
        userSetNames: Map<String, String>,
        enabled: Boolean
    ): Addon {
        val canonical = canonicalizeUrl(url)
        val displayName = (userSetNames[canonical] ?: userSetNames[url])?.takeIf { it.isNotBlank() }
            ?: addonPlaceholderName(canonical)
        return Addon(
            id = canonical,
            name = displayName,
            displayName = displayName,
            version = "",
            description = null,
            logo = null,
            baseUrl = canonical,
            catalogs = emptyList(),
            types = emptyList(),
            rawTypes = emptyList(),
            resources = emptyList(),
            enabled = enabled
        )
    }

    private fun applyDisplayNames(
        addons: List<Addon>,
        userSetNames: Map<String, String>,
        enabledStates: Map<String, Boolean>
    ): List<Addon> {
        val withUserNames = addons.map { addon ->
            val canonical = canonicalizeUrl(addon.baseUrl)
            val userSetName = userSetNames[canonical] ?: userSetNames[addon.baseUrl]
            val enabled = enabledStates[canonical] ?: addon.enabled
            if (!userSetName.isNullOrBlank() && userSetName != addon.name) {
                addon.copy(displayName = userSetName, enabled = enabled)
            } else {
                addon.copy(enabled = enabled)
            }
        }

        val unrenamed = withUserNames.filter { it.displayName == it.name }
        val nameCounts = mutableMapOf<String, Int>()
        for (addon in unrenamed) {
            nameCounts[addon.name] = (nameCounts[addon.name] ?: 0) + 1
        }

        val nameCounters = mutableMapOf<String, Int>()
        return withUserNames.map { addon ->
            if (addon.displayName != addon.name) {
                addon
            } else if ((nameCounts[addon.name] ?: 0) <= 1) {
                addon
            } else {
                val occurrence = (nameCounters[addon.name] ?: 0) + 1
                nameCounters[addon.name] = occurrence
                if (occurrence == 1) {
                    addon
                } else {
                    addon.copy(displayName = "${addon.name} ($occurrence)")
                }
            }
        }
    }

    private fun getCachedManifest(url: String): Addon? =
        synchronized(manifestCacheLock) { manifestCache[url] }

    private fun putCachedManifestIfChanged(url: String, addon: Addon): Boolean {
        val changed = synchronized(manifestCacheLock) {
            val existing = manifestCache[url]
            if (existing == null || hasManifestChanged(existing, addon)) {
                manifestCache[url] = addon
                true
            } else {
                false
            }
        }
        if (changed) {
            persistManifestCacheToDisk()
            bumpManifestCacheRevision()
        }
        return changed
    }

    private fun removeCachedManifest(url: String): Boolean =
        synchronized(manifestCacheLock) {
            manifestCache.remove(url) != null
        }

    private fun bumpManifestCacheRevision() {
        // scheduleManifestRefresh fetches every addon in parallel and each success can call
        // this through putCachedManifestIfChanged, so a plain read-modify-write can lose an
        // increment and with it one re-emission of installedAddonsFlow.
        manifestCacheRevision.update { it + 1 }
    }

    private fun hasManifestChanged(existing: Addon, incoming: Addon): Boolean =
        existing.id != incoming.id ||
            existing.name != incoming.name ||
            existing.version != incoming.version ||
            existing.description != incoming.description ||
            existing.logo != incoming.logo ||
            existing.background != incoming.background ||
            existing.baseUrl != incoming.baseUrl ||
            existing.catalogs != incoming.catalogs ||
            existing.types != incoming.types ||
            existing.rawTypes != incoming.rawTypes ||
            existing.resources != incoming.resources ||
            existing.idPrefixes != incoming.idPrefixes ||
            existing.behaviorHints != incoming.behaviorHints ||
            existing.stremioAddonsConfig != incoming.stremioAddonsConfig ||
            existing.manifestLanguage != incoming.manifestLanguage ||
            existing.configVersion != incoming.configVersion
}

/** The host only: the path and query of an add-on address often hold the user's own configuration. */
internal fun addonPlaceholderName(url: String): String {
    val authority = url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        .substringAfterLast('@')
    val host = if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
    return host.ifBlank { "Add-on" }
}

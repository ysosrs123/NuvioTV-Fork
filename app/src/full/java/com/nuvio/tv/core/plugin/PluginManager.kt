package com.nuvio.tv.core.plugin

import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.plugin.cloudstream.toNuvioType
import com.nuvio.tv.core.plugin.cloudstream.tvTypeFromString
import com.nuvio.tv.core.plugin.cloudstream.ExternalExtensionLoader
import com.nuvio.tv.core.plugin.cloudstream.ExternalExtensionRunner
import com.nuvio.tv.core.plugin.cloudstream.defaultExtensionEnabled
import com.nuvio.tv.core.plugin.cloudstream.ExternalRepoParser
import com.nuvio.tv.data.local.PluginDataStore
import com.nuvio.tv.data.local.PluginSyncProfile
import com.nuvio.tv.domain.model.ExternalPluginEntry
import com.nuvio.tv.domain.model.LocalScraperResult
import com.nuvio.tv.domain.model.NewRepoProviders
import com.nuvio.tv.domain.model.PluginManifest
import com.nuvio.tv.domain.model.PluginRepository
import com.nuvio.tv.domain.model.RemotePluginInfo
import com.nuvio.tv.domain.model.RepositoryType
import com.nuvio.tv.domain.model.ScraperInfo
import com.nuvio.tv.domain.model.ScraperManifestInfo
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.scraperIdFromPluginBingeGroup
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "PluginManager"
// Scrapers are network-bound, not CPU-bound. Running more concurrently lets slow
// providers overlap with fast ones instead of batching in groups of 5. OkHttp's
// dispatcher + the providers' own internal parallelism stay the real bottleneck.
private const val MAX_CONCURRENT_SCRAPERS = 10
private const val SMALL_BOX_SCRAPERS = 3
private const val MEDIUM_BOX_SCRAPERS = 6
private const val SMALL_BOX_MB = 1_536L
private const val MEDIUM_BOX_MB = 2_560L

/**
 * Scrapers run at once for a box of [totalRamMb]. Each running scraper holds its own pages, threads and listeners; ten
 * at once on a box under 1.5 GB filled Arc's memory allowance and froze the screen.
 * Unknown memory keeps the full count.
 */
internal fun pluginScraperConcurrency(totalRamMb: Long): Int = when {
    totalRamMb <= 0L -> MAX_CONCURRENT_SCRAPERS
    totalRamMb < SMALL_BOX_MB -> SMALL_BOX_SCRAPERS
    totalRamMb < MEDIUM_BOX_MB -> MEDIUM_BOX_SCRAPERS
    else -> MAX_CONCURRENT_SCRAPERS
}

/** Extension providers run at once: each one fans out to its own extractors, so a small box runs one at a time. */
internal fun extensionProvidersAtOnce(totalRamMb: Long): Int = when {
    totalRamMb <= 0L -> 4
    totalRamMb < SMALL_BOX_MB -> 1
    totalRamMb < MEDIUM_BOX_MB -> 2
    else -> 4
}

internal val deviceTotalRamMb: Long by lazy {
    runCatching {
        com.nuvio.tv.core.usenet.BuiltInUsenet.totalMemoryBytes(java.io.File("/proc/meminfo").readLines().asSequence())
    }.getOrDefault(0L) / (1024L * 1024L)
}

private val deviceScraperConcurrency: Int by lazy { pluginScraperConcurrency(deviceTotalRamMb) }
private const val MAX_RESULT_ITEMS = 150
private const val MAX_RESPONSE_SIZE = 5 * 1024 * 1024L
// Outer safety-net timeout for scrapers. The runner now internally caps loadLinks
// at 60s and returns partial links. This outer cap only fires if the runner hangs
// outside of loadLinks (e.g. slow TMDB enrichment, slow search). Generous to avoid
// cancelling the runner's coroutine before it can return accumulated links.
private const val SCRAPER_TIMEOUT_MS = 120_000L
private const val MAX_SEARCH_SUMMARIES = 12

internal fun scrapersDroppedFromRepo(
    scrapers: List<ScraperInfo>,
    repoId: String,
    listedIds: Set<String>
): List<ScraperInfo> = scrapers.filter { it.repositoryId == repoId && it.id !in listedIds }

internal fun isRepositoryRefreshDueAtStartup(
    repo: PluginRepository,
    installedScrapers: Int,
    nowMs: Long,
    minAgeMs: Long
): Boolean = nowMs - repo.lastUpdated !in 0 until minAgeMs || installedScrapers < repo.scraperCount

/** After a finished download the count is what got installed, so a scraper that keeps failing waits for the age rule. */
internal fun settledScraperCount(repo: PluginRepository, installedScrapers: Int): Int =
    minOf(repo.scraperCount, installedScrapers)
private const val MANIFEST_SUFFIX = "/manifest.json"
private val pluginUserAgent = "NuvioTV/${BuildConfig.VERSION_NAME.ifBlank { "dev" }}"

@Singleton
class PluginManager @Inject constructor(
    private val dataStore: PluginDataStore,
    private val runtime: PluginRuntime,
    private val pluginSyncService: com.nuvio.tv.core.sync.PluginSyncService,
    private val authManager: com.nuvio.tv.core.auth.AuthManager,
    private val externalRepoParser: ExternalRepoParser,
    private val externalExtensionLoader: ExternalExtensionLoader,
    private val externalExtensionRunner: ExternalExtensionRunner
) {
    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()
    
    private val manifestAdapter = moshi.adapter(PluginManifest::class.java)
    
    private val httpClient = OkHttpClient.Builder()
        .dns(com.nuvio.tv.core.network.IPv4FirstDns())
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(((b.toInt() shr 4) and 0xF).toString(16))
            sb.append((b.toInt() and 0xF).toString(16))
        }
        return sb.toString()
    }

    /**
     * Normalize custom protocol schemes to https://.
     * External repos often use schemes like "cloudstreamrepo://" or "stremio://".
     */
    private fun sanitizeScheme(url: String): String {
        val trimmed = url.trim()
        // Replace any non-http(s) scheme with https://
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd > 0) {
            val scheme = trimmed.substring(0, schemeEnd).lowercase()
            if (scheme != "http" && scheme != "https") {
                return "https://${trimmed.substring(schemeEnd + 3)}"
            }
        }
        return trimmed
    }

    /**
     * Check if the input looks like a short code rather than a URL.
     * Short codes are alphanumeric strings without slashes, dots (other than in a domain),
     * or protocol schemes — e.g. "abcd", "1234".
     */
    private fun isShortCode(input: String): Boolean {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return false
        // Has a scheme → not a short code
        if (trimmed.contains("://")) return false
        // Has path separators or dots → likely a URL or domain
        if (trimmed.contains("/") || trimmed.contains(".")) return false
        // Only alphanumeric + hyphens + underscores → short code
        return trimmed.all { it.isLetterOrDigit() || it == '-' || it == '_' }
    }

    /**
     * Resolve a short code by following the redirect from cutt.ly/{code}.
     * Returns the resolved URL or null if resolution fails.
     */
    private fun resolveShortCode(code: String): String? {
        return try {
            // Use a client that does NOT follow redirects so we can read the Location header
            val noRedirectClient = httpClient.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()

            val request = Request.Builder()
                .url("https://cutt.ly/$code")
                .header("User-Agent", pluginUserAgent)
                .build()

            noRedirectClient.newCall(request).execute().use { response ->
                if (response.code in 301..302) {
                    val location = response.header("Location")
                    if (!location.isNullOrBlank()) {
                        Log.d(TAG, "Short code '$code' resolved to: $location")
                        return sanitizeScheme(location)
                    }
                }
                // Some shorteners return 200 with a meta refresh or JS redirect
                // Try following redirects as fallback
                Log.d(TAG, "Short code '$code' returned ${response.code}, trying with redirects")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to resolve short code '$code': ${e.message}")
            null
        } ?: try {
            // Fallback: follow redirects and see where we end up
            val request = Request.Builder()
                .url("https://cutt.ly/$code")
                .header("User-Agent", pluginUserAgent)
                .build()

            httpClient.newCall(request).execute().use { response ->
                val finalUrl = response.request.url.toString()
                if (finalUrl != "https://cutt.ly/$code" && response.isSuccessful) {
                    Log.d(TAG, "Short code '$code' resolved via redirect chain to: $finalUrl")
                    sanitizeScheme(finalUrl)
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Fallback resolve for short code '$code' failed: ${e.message}")
            null
        }
    }

    private fun canonicalizeManifestUrl(url: String): String {
        val trimmed = sanitizeScheme(url).trimEnd('/')
        return if (trimmed.endsWith(MANIFEST_SUFFIX, ignoreCase = true)) {
            trimmed
        } else {
            "$trimmed$MANIFEST_SUFFIX"
        }
    }

    /**
     * Canonicalize a URL for deduplication. For NuvioTV-style URLs (that don't end in .json),
     * appends /manifest.json. For URLs already ending in .json (external repos), keeps them as-is.
     */
    private fun canonicalizeRepoUrl(url: String): String {
        val trimmed = sanitizeScheme(url).trimEnd('/')
        // If URL already ends with a .json file, it's likely an external repo URL — keep as-is
        if (trimmed.substringAfterLast("/").endsWith(".json", ignoreCase = true)) {
            return trimmed
        }
        // Otherwise canonicalize as NuvioTV manifest
        return canonicalizeManifestUrl(trimmed)
    }

    private fun normalizeUrl(url: String): String = canonicalizeRepoUrl(url).lowercase()
    
    // Single-flight map to prevent duplicate scraper executions
    private val inFlightScrapers = ConcurrentHashMap<String, kotlinx.coroutines.Deferred<List<LocalScraperResult>>>()
    
    // Semaphore to limit concurrent scrapers
    private val scraperSemaphore = Semaphore(deviceScraperConcurrency)

    
    @OptIn(ExperimentalCoroutinesApi::class)
    private val pluginDispatcher: CoroutineDispatcher =
        Executors.newFixedThreadPool(deviceScraperConcurrency) { runnable ->
            Thread({
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                runnable.run()
            }, "plugin-worker").apply {
                isDaemon = true
            }
        }.asCoroutineDispatcher()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val scraperOrchestrationDispatcher: CoroutineDispatcher =
        Dispatchers.IO.limitedParallelism(deviceScraperConcurrency)
    
    // Flow of all repositories
    val repositories: Flow<List<PluginRepository>> = dataStore.repositories
    
    // Flow of all scrapers belonging to an installed repository (excludes orphaned rows)
    val scrapers: Flow<List<ScraperInfo>> = combine(
        dataStore.scrapers,
        dataStore.repositories
    ) { scraperList, repoList ->
        val repoIds = repoList.mapTo(HashSet(repoList.size)) { it.id }
        scraperList.filter { it.repositoryId in repoIds }
    }
    
    // Flow of plugins enabled state
    val pluginsEnabled: Flow<Boolean> = dataStore.pluginsEnabled

    val syncedReposToReview: Flow<Set<String>> = dataStore.syncedReposToReview

    private val _lastOutcomes = MutableStateFlow<Map<String, PluginRunOutcome>>(emptyMap())
    val lastOutcomes: StateFlow<Map<String, PluginRunOutcome>> = _lastOutcomes.asStateFlow()
    private val _searchSummaries = MutableStateFlow<Map<String, PluginSearchSummary>>(emptyMap())
    private val searchAliases = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun aliasSearch(contentKey: String, tmdbId: String, mediaType: String, season: Int?, episode: Int?) {
        searchAliases[contentKey] = runKey(tmdbId, mediaType, season, episode)
    }

    fun searchSummary(contentKey: String): Flow<PluginSearchSummary?> =
        _searchSummaries.map { summaries -> searchAliases[contentKey]?.let { summaries[it] } }

    private fun runKey(tmdbId: String, mediaType: String, season: Int?, episode: Int?) =
        "$tmdbId:${mediaType.lowercase()}:${season ?: ""}:${episode ?: ""}"

    private val summaryRuns = java.util.concurrent.ConcurrentHashMap<String, Any>()

    private fun startSummary(key: String, total: Int) {
        _searchSummaries.update { current ->
            (current - key).entries.toList().takeLast(MAX_SEARCH_SUMMARIES - 1).associate { it.key to it.value } +
                (key to PluginSearchSummary(total = total, outcomes = emptyList()))
        }
    }

    private fun record(key: String, outcome: PluginRunOutcome) {
        _lastOutcomes.update { it + (outcome.scraperId to outcome) }
        _searchSummaries.update { current ->
            val summary = current[key] ?: return@update current
            current + (key to summary.copy(outcomes = summary.outcomes.filter { it.scraperId != outcome.scraperId } + outcome))
        }
    }

    private suspend fun runAndRecord(
        key: String,
        scraper: ScraperInfo,
        tmdbId: String,
        mediaType: String,
        season: Int?,
        episode: Int?,
        linksDueAtMs: Long?
    ): List<LocalScraperResult> {
        val problems = PluginRunProblems(linksDueAtMs)
        try {
            val results = withContext(problems) {
                executeScraperWithSingleFlight(scraper, tmdbId, mediaType, season, episode)
            }
            record(key, problems.outcome(scraper.id, results.size))
            return results
        } catch (e: CancellationException) {
            record(key, PluginRunOutcome(scraper.id, PluginRunState.STOPPED))
            throw e
        }
    }

    suspend fun acknowledgeSyncedRepos() = dataStore.clearSyncedReposToReview()

    suspend fun acknowledgeSyncedRepo(repoId: String) = dataStore.clearSyncedReposToReview(setOf(repoId))

    private fun NewRepoProviders.startOff(count: Int): Boolean = when (this) {
        NewRepoProviders.NORMAL -> false
        NewRepoProviders.OFF_IF_SEVERAL -> count > 1
        NewRepoProviders.ALL_OFF -> true
    }

    val groupStreamsByRepository: Flow<Boolean> = dataStore.groupStreamsByRepository
    
    private val syncScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO
    )

    var isSyncingFromRemote = false

    /** Prevents concurrent reconciliation from StartupSyncService and AccountViewModel */
    private val reconcileMutex = Mutex()

    @Volatile
    private var pendingPushAfterSync = false

    /**
     * Call after setting isSyncingFromRemote = false to push any changes
     * that were made during reconciliation (e.g. repo removals).
     */
    fun flushPendingSync() {
        if (pendingPushAfterSync) {
            pendingPushAfterSync = false
            Log.d(TAG, "flushPendingSync: firing deferred push")
            triggerRemoteSync()
        }
    }

    /** Drops a deferred push from a plugin pull that was cancelled before it finished. */
    fun discardPendingSync() {
        pendingPushAfterSync = false
    }

    private var syncJob: kotlinx.coroutines.Job? = null

    private fun triggerRemoteSync() {
        if (isSyncingFromRemote) {
            Log.d(TAG, "triggerRemoteSync: skipped (syncing from remote), will push after sync")
            pendingPushAfterSync = true
            return
        }
        pluginSyncService.markLocalChange()
        if (!authManager.isAuthenticated) {
            Log.d(TAG, "triggerRemoteSync: skipped (not authenticated, state=${authManager.authState.value})")
            return
        }
        Log.d(TAG, "triggerRemoteSync: scheduling push in 500ms")
        syncJob?.cancel()
        val pinnedProfileId = PluginSyncProfile.current()
        syncJob = syncScope.launch(pinnedProfileId?.let(::PluginSyncProfile) ?: kotlin.coroutines.EmptyCoroutineContext) {
            kotlinx.coroutines.delay(500)
            if (!pluginSyncService.hasUnsentChange()) return@launch
            val result = pluginSyncService.pushToRemote()
            Log.d(TAG, "triggerRemoteSync: push result=${result.isSuccess} ${result.exceptionOrNull()?.message ?: ""}")
        }
    }

    // Combined flow of enabled scrapers
    val enabledScrapers: Flow<List<ScraperInfo>> = combine(
        scrapers,
        pluginsEnabled
    ) { scraperList, enabled ->
        if (enabled) scraperList.filter { it.enabled } else emptyList()
    }
    
    /**
     * Add a new repository from manifest URL.
     * Auto-detects format: tries NuvioTV manifest first, then external repo format.
     */
    suspend fun addRepository(
        manifestUrl: String,
        providers: NewRepoProviders = NewRepoProviders.NORMAL
    ): Result<PluginRepository> =
        reconcileMutex.withLock { addRepositoryLocked(manifestUrl, providers) }

    private suspend fun addRepositoryLocked(
        manifestUrl: String,
        providers: NewRepoProviders
    ): Result<PluginRepository> = withContext(Dispatchers.IO) {
        try {
            // Resolve short codes (e.g. "abcd", "1234") via cutt.ly redirect
            val resolvedUrl = if (isShortCode(manifestUrl)) {
                Log.d(TAG, "Input looks like a short code: '$manifestUrl'")
                resolveShortCode(manifestUrl.trim())
                    ?: return@withContext Result.failure(
                        Exception("Failed to resolve short code: $manifestUrl")
                    )
            } else {
                sanitizeScheme(manifestUrl).trimEnd('/')
            }

            val sanitizedUrl = resolvedUrl.trimEnd('/')
            val existingRepository = dataStore.repositories.first()
                .find { normalizeUrl(it.url) == normalizeUrl(sanitizedUrl) }
            if (existingRepository != null) {
                return@withContext Result.success(existingRepository)
            }
            val filename = sanitizedUrl.substringAfterLast("/")
            val isExplicitJsonFile = filename.endsWith(".json", ignoreCase = true)
                    && !filename.equals("manifest.json", ignoreCase = true)

            // If the URL points to a specific .json file (not manifest.json),
            // try external format first to avoid a wasted 404 on the NuvioTV path.
            if (isExplicitJsonFile) {
                Log.d(TAG, "URL ends in .json — trying external format first: $sanitizedUrl")
                val externalResult = externalRepoParser.tryParse(sanitizedUrl)
                if (externalResult != null) {
                    return@withContext addExternalRepository(sanitizedUrl, externalResult, providers)
                }
            }

            // Try NuvioTV format (with canonicalized /manifest.json URL)
            val canonicalManifestUrl = canonicalizeManifestUrl(sanitizedUrl)
            Log.d(TAG, "Trying NuvioTV manifest: $canonicalManifestUrl")

            val manifest = fetchManifest(canonicalManifestUrl)
            if (manifest != null) {
                return@withContext addNuvioRepository(canonicalManifestUrl, manifest, providers)
            }

            // If we haven't tried external format yet, try it now
            if (!isExplicitJsonFile) {
                Log.d(TAG, "NuvioTV manifest not found, trying external format: $sanitizedUrl")
                val externalResult = externalRepoParser.tryParse(sanitizedUrl)
                if (externalResult != null) {
                    return@withContext addExternalRepository(sanitizedUrl, externalResult, providers)
                }
            }

            val refused = externalRepoParser.refusedStatus(sanitizedUrl)
            Result.failure(
                Exception(
                    if (refused != null) "The repository's host refused the request (HTTP $refused)"
                    else "Failed to parse repository: unrecognized format"
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add repository: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Add a repository with a type hint from Supabase sync.
     * Skips wrong detection paths when the type is already known,
     * making reconciliation faster and more resilient to network issues.
     */
    private suspend fun addRepositoryWithTypeHint(
        manifestUrl: String,
        typeHint: RepositoryType?,
        providers: NewRepoProviders
    ): Result<PluginRepository> = withContext(Dispatchers.IO) {
        try {
            val sanitizedUrl = sanitizeScheme(manifestUrl).trimEnd('/')

            when (typeHint) {
                RepositoryType.EXTERNAL_DEX -> {
                    Log.d(TAG, "addRepositoryWithTypeHint: EXTERNAL_DEX hint, trying external format: $sanitizedUrl")
                    val externalResult = externalRepoParser.tryParse(sanitizedUrl)
                    if (externalResult != null) {
                        return@withContext addExternalRepository(sanitizedUrl, externalResult, providers)
                    }
                    // Hint was wrong or parse failed — fall through to auto-detect
                    Log.w(TAG, "addRepositoryWithTypeHint: EXTERNAL_DEX hint failed, falling back to auto-detect")
                }
                RepositoryType.NUVIO_JS -> {
                    Log.d(TAG, "addRepositoryWithTypeHint: NUVIO_JS hint, trying manifest: $sanitizedUrl")
                    val canonicalManifestUrl = canonicalizeManifestUrl(sanitizedUrl)
                    val manifest = fetchManifest(canonicalManifestUrl)
                    if (manifest != null) {
                        return@withContext addNuvioRepository(canonicalManifestUrl, manifest, providers)
                    }
                    Log.w(TAG, "addRepositoryWithTypeHint: NUVIO_JS hint failed, falling back to auto-detect")
                }
                null -> { /* No hint — use auto-detect */ }
            }

            // Fall back to full auto-detection
            addRepositoryLocked(sanitizedUrl, providers)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add repository with hint: ${e.message}", e)
            Result.failure(e)
        }
    }

    private suspend fun addNuvioRepository(
        canonicalManifestUrl: String,
        manifest: PluginManifest,
        providers: NewRepoProviders
    ): Result<PluginRepository> {
        val existingRepo = dataStore.repositories.first()
            .find { normalizeUrl(it.url) == normalizeUrl(canonicalManifestUrl) }
        if (existingRepo != null) {
            Log.d(TAG, "NuvioTV repository already exists: ${existingRepo.name} (${existingRepo.url})")
            return Result.success(existingRepo)
        }

        val repo = PluginRepository(
            id = UUID.randomUUID().toString(),
            name = manifest.name,
            url = canonicalManifestUrl,
            enabled = true,
            lastUpdated = System.currentTimeMillis(),
            scraperCount = manifest.scrapers.size,
            type = RepositoryType.NUVIO_JS
        )

        dataStore.addRepository(repo)
        downloadJsScrapers(repo.id, canonicalManifestUrl, manifest.scrapers, startOff = providers.startOff(manifest.scrapers.size))
        settleJsScraperCount(repo.id)

        Log.d(TAG, "NuvioTV repository added: ${repo.name} with ${manifest.scrapers.size} scrapers")
        triggerRemoteSync()
        return Result.success(repo)
    }

    private suspend fun addExternalRepository(
        repoUrl: String,
        parseResult: com.nuvio.tv.core.plugin.cloudstream.ExternalRepoParseResult,
        providers: NewRepoProviders
    ): Result<PluginRepository> {
        // Prevent duplicate repos by URL
        val existingRepo = dataStore.repositories.first()
            .find { normalizeUrl(it.url) == normalizeUrl(repoUrl) }
        if (existingRepo != null) {
            Log.d(TAG, "External repository already exists: ${existingRepo.name} (${existingRepo.url})")
            return Result.success(existingRepo)
        }

        if (parseResult.plugins.isEmpty()) {
            return Result.failure(Exception("The repository's extension list could not be read"))
        }

        val repo = PluginRepository(
            id = UUID.randomUUID().toString(),
            name = parseResult.name,
            url = repoUrl,
            description = parseResult.description,
            enabled = true,
            lastUpdated = System.currentTimeMillis(),
            scraperCount = parseResult.plugins.size,
            type = RepositoryType.EXTERNAL_DEX
        )

        dataStore.addRepository(repo)
        val installed = downloadDexExtensions(repo.id, parseResult.plugins, startOff = providers.startOff(parseResult.plugins.size))
        if (installed == 0) {
            dataStore.removeRepository(repo.id)
            return Result.failure(Exception("None of the repository's extensions could be downloaded"))
        }
        val savedRepo = repo.copy(scraperCount = installed)
        dataStore.updateRepository(savedRepo)

        Log.d(TAG, "External repository added: ${repo.name} with $installed of ${parseResult.plugins.size} extensions")
        triggerRemoteSync()
        return Result.success(savedRepo)
    }
    
    /**
     * Remove a repository and its scrapers
     */
    suspend fun removeRepository(repoId: String) =
        reconcileMutex.withLock { removeRepositoryLocked(repoId) }

    private suspend fun removeRepositoryLocked(repoId: String) {
        val scraperList = dataStore.scrapers.first()
        val repo = dataStore.repositories.first().find { it.id == repoId }

        // Remove all scrapers from this repo
        scraperList.filter { it.repositoryId == repoId }.forEach { scraper ->
            if (scraper.type == RepositoryType.EXTERNAL_DEX || repo?.type == RepositoryType.EXTERNAL_DEX) {
                externalExtensionLoader.deleteExtension(scraper.id)
            } else {
                dataStore.deleteScraperCode(scraper.id)
            }
        }

        // Remove scrapers from list
        val updatedScrapers = scraperList.filter { it.repositoryId != repoId }
        dataStore.saveScrapers(updatedScrapers)

        // Remove repository
        dataStore.removeRepository(repoId)
        dataStore.clearSyncedReposToReview(setOf(repoId))

        // Push synchronously when user-initiated (not during reconciliation)
        // to prevent the next sync pull from re-adding the removed repo
        if (!isSyncingFromRemote) pluginSyncService.markLocalChange()
        if (!isSyncingFromRemote && authManager.isAuthenticated) {
            Log.d(TAG, "removeRepository: pushing removal to remote synchronously")
            pluginSyncService.pushToRemote()
        } else if (isSyncingFromRemote) {
            pendingPushAfterSync = true
        }
    }

    
    /**
     * Reconcile local plugin repos with the remote list from Supabase.
     * @param remotePlugins list of remote plugin info (URL + optional type hint)
     * @param removeMissingLocal if true, remove local repos not in the remote list
     */
    suspend fun reconcileWithRemoteRepoUrls(
        remotePlugins: List<RemotePluginInfo>,
        removeMissingLocal: Boolean = true
    ) = reconcileMutex.withLock {
        val normalizedRemote = remotePlugins
            .map { it.copy(url = canonicalizeRepoUrl(it.url)) }
            .filter { it.url.isNotEmpty() }
            .distinctBy { normalizeUrl(it.url) }
        val remoteUrlSet = normalizedRemote.map { normalizeUrl(it.url) }.toSet()

        val changeWaiting = pendingPushAfterSync
        val initialLocalRepos = dataStore.repositories.first()
        val initialLocalByNormalizedUrl = initialLocalRepos.associateBy { normalizeUrl(it.url) }
        val shouldRemoveMissingLocal = if (removeMissingLocal && normalizedRemote.isEmpty() && initialLocalRepos.isNotEmpty()) {
            Log.w(
                TAG,
                "reconcileWithRemoteRepoUrls: remote list empty while local has ${initialLocalRepos.size} repos; preserving local plugins"
            )
            false
        } else {
            removeMissingLocal
        }

        if (shouldRemoveMissingLocal) {
            initialLocalRepos
                .filter { normalizeUrl(it.url) !in remoteUrlSet }
                .forEach { repo ->
                    Log.d(TAG, "reconcile: removing local repo not in remote: ${repo.name} (${repo.url})")
                    removeRepositoryLocked(repo.id)
                }
        }

        normalizedRemote.forEach { remotePlugin ->
            if (initialLocalByNormalizedUrl[normalizeUrl(remotePlugin.url)] == null) {
                val typeHint = remotePlugin.repoType?.let {
                    try { RepositoryType.valueOf(it) } catch (_: Exception) { null }
                }
                val result = addRepositoryWithTypeHint(remotePlugin.url, typeHint, NewRepoProviders.ALL_OFF)
                result.getOrNull()?.let { dataStore.markSyncedRepoToReview(it.id) }
                if (result.isFailure) {
                    Log.e(TAG, "reconcile: failed to add repo ${remotePlugin.url}: ${result.exceptionOrNull()?.message}")
                }
            }
        }

        val currentRepos = dataStore.repositories.first()
        val currentByNormalizedUrl = currentRepos.associateBy { normalizeUrl(it.url) }
        val remoteOrderedRepos = normalizedRemote
            .mapNotNull { currentByNormalizedUrl[normalizeUrl(it.url)] }
        val extras = currentRepos
            .filter { normalizeUrl(it.url) !in remoteUrlSet }

        val initialIds = initialLocalRepos.map { it.id }.toSet()
        val addedMeanwhile = extras.filter { it.id !in initialIds }
        val reordered = remoteOrderedRepos + if (shouldRemoveMissingLocal) addedMeanwhile else extras
        if (reordered.map { it.id } != currentRepos.map { it.id }) {
            dataStore.saveRepositories(reordered)
        }
        pruneOrphanedScrapersLocked(reordered)
        // What this did to the list is the account's doing, not a change to send back.
        pendingPushAfterSync = changeWaiting || addedMeanwhile.isNotEmpty()
        pluginSyncService.listTakenOver(
            missing = normalizedRemote.filter { normalizeUrl(it.url) !in currentByNormalizedUrl }.map { it.url }
        )
    }

    private suspend fun deleteScraperArtifact(scraper: ScraperInfo) {
        if (scraper.type == RepositoryType.EXTERNAL_DEX) {
            externalExtensionLoader.deleteExtension(scraper.id)
        } else {
            dataStore.deleteScraperCode(scraper.id)
        }
    }

    // Repositories, scrapers and the deletes all use one profile: a profile switch between the reads
    // would otherwise count every scraper of the new profile as orphaned.
    private suspend fun pruneOrphanedScrapersLocked(
        repositories: List<PluginRepository>? = null
    ) {
        if (com.nuvio.tv.data.local.PluginSyncProfile.current() != null) {
            pruneOrphanedScrapersForProfile(repositories)
            return
        }
        val profileId = dataStore.writableProfileId() ?: return
        withContext(com.nuvio.tv.data.local.PluginSyncProfile(profileId)) {
            pruneOrphanedScrapersForProfile(repositories)
        }
    }

    private suspend fun pruneOrphanedScrapersForProfile(repositories: List<PluginRepository>?) {
        val validRepoIds = (repositories ?: dataStore.repositories.first())
            .mapTo(HashSet()) { it.id }
        // An unreadable repository list also reads as empty; removing the last repository already removes its scrapers.
        if (validRepoIds.isEmpty()) return
        val currentScrapers = dataStore.scrapers.first()
        val orphaned = currentScrapers.filter { it.repositoryId !in validRepoIds }
        if (orphaned.isEmpty()) return
        Log.w(TAG, "Pruning ${orphaned.size} orphaned scraper(s) with no matching repository")
        orphaned.forEach { deleteScraperArtifact(it) }
        dataStore.saveScrapers(currentScrapers.filter { it.repositoryId in validRepoIds })
    }

    private suspend fun pruneScrapersRemovedFromManifest(
        existingScrapers: MutableList<ScraperInfo>,
        repoId: String,
        manifestScraperIds: Set<String>
    ) {
        // An empty list is treated as a bad answer, so it never costs the user their providers.
        if (manifestScraperIds.isEmpty()) return
        val removed = scrapersDroppedFromRepo(existingScrapers, repoId, manifestScraperIds)
        if (removed.isEmpty()) return

        Log.w(
            TAG,
            "Pruning ${removed.size} scraper(s) removed from repository $repoId manifest"
        )
        removed.forEach { deleteScraperArtifact(it) }
        val removedIds = removed.mapTo(HashSet()) { it.id }
        existingScrapers.removeAll {
            it.repositoryId == repoId && it.id in removedIds
        }
    }

    /** Convenience overload for plain URL lists (no type hints) */
    @JvmName("reconcileWithRemoteRepoUrlStrings")
    suspend fun reconcileWithRemoteRepoUrls(
        remoteUrls: List<String>,
        removeMissingLocal: Boolean = true
    ) {
        reconcileWithRemoteRepoUrls(
            remotePlugins = remoteUrls.map { RemotePluginInfo(url = it) },
            removeMissingLocal = removeMissingLocal
        )
    }
    
    /**
     * Refresh a repository - re-download manifest and scrapers
     */
    suspend fun refreshRepository(repoId: String): Result<Unit> =
        withContext(PluginSyncProfile(dataStore.activeListOwnerId())) {
            reconcileMutex.withLock { refreshRepositoryLocked(repoId) }
        }

    /**
     * Refresh every installed repository once per process, like addon manifests are
     * refreshed on startup. Runs sequentially because scraper writes replace the
     * whole list and concurrent repository downloads would drop each other's rows.
     *
     * All of it stays with one profile: a list is read before the downloads and saved after them, so a
     * profile switch in between would put one profile's list into the other's.
     */
    suspend fun refreshAllRepositories() {
        val profileId = dataStore.activeListOwnerId()
        withContext(PluginSyncProfile(profileId)) { refreshRepositoriesOf(profileId) }
    }

    private suspend fun refreshRepositoriesOf(profileId: Int) {
        reconcileMutex.withLock { pruneOrphanedScrapersLocked() }
        val now = System.currentTimeMillis()
        val activeScrapers = scrapers.first()
        val repos = dataStore.repositories.first()
            .filter { repo ->
                // A download cut off before its count was settled leaves rows missing: retry those early.
                isRepositoryRefreshDueAtStartup(
                    repo = repo,
                    installedScrapers = activeScrapers.count { scraper -> scraper.repositoryId == repo.id },
                    nowMs = now,
                    minAgeMs = STARTUP_REFRESH_MIN_AGE_MS
                )
            }
        Log.d(TAG, "Startup plugin refresh: ${repos.size} repositories")
        for (repo in repos) {
            // The viewer has moved on to another list; the rest is due again at the next start.
            if (dataStore.activeListOwnerId() != profileId) return
            // Lock per repository so a long sweep does not block add/remove/toggle for minutes.
            // Providers a repository added since the last refresh arrive off, as from a synced repository.
            reconcileMutex.withLock { refreshRepositoryLocked(repo.id, newProvidersOff = true) }
        }
    }

    private suspend fun refreshRepositoryLocked(repoId: String, newProvidersOff: Boolean = false): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val repo = dataStore.repositories.first().find { it.id == repoId }
                ?: return@withContext Result.failure(Exception("Repository not found"))

            if (repo.type == RepositoryType.EXTERNAL_DEX) {
                return@withContext refreshExternalRepository(repo, newProvidersOff)
            }

            val manifest = fetchManifest(repo.url)
                ?: return@withContext Result.failure(Exception("Failed to fetch manifest"))

            // Update repository
            val updatedRepo = repo.copy(
                name = manifest.name,
                lastUpdated = System.currentTimeMillis(),
                scraperCount = manifest.scrapers.size
            )
            dataStore.updateRepository(updatedRepo)

            // Re-download scrapers
            downloadJsScrapers(repo.id, repo.url, manifest.scrapers, startOff = newProvidersOff)
            settleJsScraperCount(repo.id)

            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to refresh repository: ${e.message}", e)
            Result.failure(e)
        }
    }

    private suspend fun refreshExternalRepository(repo: PluginRepository, newProvidersOff: Boolean = false): Result<Unit> {
        val parseResult = externalRepoParser.tryParse(repo.url)
            ?: return Result.failure(Exception("Failed to parse external repository"))
        if (parseResult.plugins.isEmpty()) {
            return Result.failure(Exception("The repository's extension list could not be read"))
        }

        val installed = downloadDexExtensions(repo.id, parseResult.plugins, startOff = newProvidersOff)
        if (installed == 0) {
            return Result.failure(Exception("None of the repository's extensions could be downloaded"))
        }
        if (parseResult.complete) {
            removeScrapersDroppedFromRepo(
                repo.id,
                parseResult.plugins.map { "${repo.id}:${it.internalName}" }.toSet()
            )
        }

        val updatedRepo = repo.copy(
            name = parseResult.name,
            lastUpdated = System.currentTimeMillis(),
            scraperCount = installed
        )
        dataStore.updateRepository(updatedRepo)

        return Result.success(Unit)
    }

    private suspend fun settleJsScraperCount(repoId: String) {
        val repo = dataStore.repositories.first().find { it.id == repoId } ?: return
        val installed = dataStore.scrapers.first().count { it.repositoryId == repoId }
        val settled = settledScraperCount(repo, installed)
        if (settled != repo.scraperCount) {
            dataStore.updateRepository(repo.copy(scraperCount = settled))
        }
    }

    private suspend fun removeScrapersDroppedFromRepo(repoId: String, listedIds: Set<String>) {
        val all = dataStore.scrapers.first()
        val dropped = scrapersDroppedFromRepo(all, repoId, listedIds)
        if (dropped.isEmpty()) return
        dropped.forEach { deleteScraperArtifact(it) }
        val droppedIds = dropped.map { it.id }.toSet()
        dataStore.saveScrapers(all.filter { it.id !in droppedIds })
        Log.d(TAG, "Removed ${dropped.size} providers no longer listed by repo $repoId")
    }
    
    /**
     * Toggle scraper enabled state
     */
    suspend fun toggleScraper(scraperId: String, enabled: Boolean) =
        changeScrapers { scraper ->
            if (scraper.id == scraperId) scraper.copy(enabled = enabled) else scraper
        }

    suspend fun setProvidersForRepo(repoId: String, enabledIds: Set<String>) =
        changeScrapers { scraper ->
            if (scraper.repositoryId == repoId) scraper.copy(enabled = scraper.id in enabledIds) else scraper
        }

    /**
     * Toggle all scrapers belonging to a repository
     */
    suspend fun toggleAllScrapersForRepo(repoId: String, enabled: Boolean) =
        changeScrapers { scraper ->
            if (scraper.repositoryId == repoId) scraper.copy(enabled = enabled) else scraper
        }

    /**
     * A viewer's choice waits for a refresh that is downloading, or that refresh would save over it. It belongs to
     * the profile it was made in and goes through even when the page closes meanwhile.
     */
    private suspend fun changeScrapers(change: (ScraperInfo) -> ScraperInfo) {
        val profileId = dataStore.writableProfileId() ?: return
        withContext(NonCancellable + PluginSyncProfile(profileId)) {
            reconcileMutex.withLock { dataStore.saveScrapers(dataStore.scrapers.first().map(change)) }
        }
    }

    /**
     * Toggle plugins globally enabled
     */
    suspend fun setPluginsEnabled(enabled: Boolean) {
        dataStore.setPluginsEnabled(enabled)
    }

    suspend fun setGroupStreamsByRepository(enabled: Boolean) {
        dataStore.setGroupStreamsByRepository(enabled)
    }

    /**
     * Remember a plugin provider the user actually played.
     * The most-played provider then starts before the others, and its binge group
     * lets autoplay continue that same provider on the next episode.
     */
    fun recordPluginProviderPlay(stream: Stream) {
        recordPluginProviderPlay(stream.behaviorHints?.bingeGroup)
    }

    fun recordPluginProviderPlay(bingeGroup: String?) {
        val scraperId = scraperIdFromPluginBingeGroup(bingeGroup) ?: return
        syncScope.launch {
            runCatching { dataStore.recordPluginProviderPlay(scraperId) }
                .onFailure { error -> Log.w(TAG, "Failed to record plugin provider play", error) }
        }
    }

    private suspend fun scrapersInRunOrder(
        scrapers: List<ScraperInfo>,
        priorityBingeGroup: String?
    ): List<ScraperInfo> {
        if (scrapers.size < 2) return scrapers
        val stats = runCatching { dataStore.pluginProviderPlayStats() }.getOrElse { emptyMap() }
        return scrapers.orderForPluginPlayback(
            id = { it.id },
            priorityBingeGroup = priorityBingeGroup,
            stats = stats
        )
    }

    /**
     * Execute all enabled scrapers for a given media
     */
    suspend fun executeScrapers(
        tmdbId: String,
        mediaType: String,
        season: Int? = null,
        episode: Int? = null,
        priorityBingeGroup: String? = null
    ): List<LocalScraperResult> = coroutineScope {
        if (!dataStore.pluginsEnabled.first()) {
            return@coroutineScope emptyList()
        }
        
        val enabledScraperList = scrapersInRunOrder(
            enabledScrapers.first().filter { it.supportsType(mediaType) },
            priorityBingeGroup
        )
        
        if (enabledScraperList.isEmpty()) {
            return@coroutineScope emptyList()
        }
        
        Log.d(TAG, "Executing ${enabledScraperList.size} scrapers for $mediaType:$tmdbId")

        // Preload all extractors from EXTERNAL_DEX repos before any scraper runs
        val dexScraperIds = enabledScraperList
            .filter { it.type == RepositoryType.EXTERNAL_DEX }
            .map { it.id }
        if (dexScraperIds.isNotEmpty()) {
            // Also load ALL dex scrapers from the same repos (not just enabled ones)
            // since extractors can live in any .cs3 file
            val allDexIds = scrapers.first()
                .filter { it.type == RepositoryType.EXTERNAL_DEX }
                .map { it.id }
            withContext(Dispatchers.IO) {
                externalExtensionLoader.ensureExtractorsLoaded(allDexIds)
            }
        }

        val results = enabledScraperList.mapIndexed { index, scraper ->
            async(scraperOrchestrationDispatcher) {
                if (index > 0) {
                    kotlinx.coroutines.delay(index * 60L)
                }
                executeScraperWithSingleFlight(scraper, tmdbId, mediaType, season, episode)
            }
        }.awaitAll()
        
        results.flatten()
            .distinctBy { it.url }
            .take(MAX_RESULT_ITEMS)
    }
    
    /**
     * Execute all enabled scrapers and emit results as each scraper completes.
     * Returns a Flow that emits (scraperName, results) pairs.
     */
    fun executeScrapersStreaming(
        tmdbId: String,
        mediaType: String,
        season: Int? = null,
        episode: Int? = null,
        priorityBingeGroup: String? = null,
        preferredPluginOnly: Boolean = false,
        linkTimeLimitMs: Long? = null
    ): Flow<Pair<ScraperInfo, List<LocalScraperResult>>> = channelFlow {
        val enabledList = enabledScrapers.first().filter { it.supportsType(mediaType) }
        
        if (enabledList.isEmpty() || !dataStore.pluginsEnabled.first()) {
            return@channelFlow
        }

        val stats = runCatching { dataStore.pluginProviderPlayStats() }.getOrElse { emptyMap() }
        val plan = enabledList.planPluginRun(
            id = { it.id },
            priorityBingeGroup = priorityBingeGroup,
            stats = stats,
            preferredOnly = preferredPluginOnly
        )
        val preferred = plan.preferred
        val summaryKey = runKey(tmdbId, mediaType, season, episode)
        startSummary(summaryKey, plan.others.size + if (preferred != null) 1 else 0)
        val run = Any().also { summaryRuns[summaryKey] = it }
        val linksDueAtMs = linkTimeLimitMs?.let { System.currentTimeMillis() + it }
        try {
            if (preferred != null) {
                Log.d(TAG, "Trying preferred plugin first: ${preferred.name}")
                preloadDexExtractors(listOf(preferred))
                val results = try {
                    runAndRecord(summaryKey, preferred, tmdbId, mediaType, season, episode, linksDueAtMs)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.e(TAG, "Preferred plugin ${preferred.name} failed: ${error.message}")
                    emptyList()
                }
                if (results.isNotEmpty()) {
                    Log.d(TAG, "Preferred plugin ${preferred.name} returned ${results.size}; skipping ${plan.others.size} scrapers")
                    startSummary(summaryKey, 1)
                    record(summaryKey, PluginRunOutcome(preferred.id, PluginRunState.FOUND, results.size))
                    send(preferred to results)
                    return@channelFlow
                }
                Log.d(TAG, "Preferred plugin ${preferred.name} returned nothing; running ${plan.others.size} other scrapers")
            } else {
                Log.d(TAG, "Streaming execution of ${plan.others.size} scrapers for $mediaType:$tmdbId")
            }

            preloadDexExtractors(plan.others)
            coroutineScope {
                launchPluginScrapers(
                    summaryKey = summaryKey,
                    scrapers = plan.others,
                    tmdbId = tmdbId,
                    mediaType = mediaType,
                    season = season,
                    episode = episode,
                    linksDueAtMs = linksDueAtMs
                ) { scraper, results ->
                    send(scraper to results)
                }
            }
        } finally {
            // A newer search for the same title owns the summary now.
            if (summaryRuns.remove(summaryKey, run)) {
                val planned = listOfNotNull(preferred?.id) + plan.others.map { it.id }
                _searchSummaries.update { current ->
                    val summary = current[summaryKey] ?: return@update current
                    current + (summaryKey to summary.withUnfinishedStopped(planned))
                }
            }
        }
    }

    private suspend fun preloadDexExtractors(scrapers: List<ScraperInfo>) {
        if (scrapers.none { it.type == RepositoryType.EXTERNAL_DEX }) return
        val allDexIds = this.scrapers.first()
            .filter { it.type == RepositoryType.EXTERNAL_DEX }
            .map { it.id }
        if (allDexIds.isEmpty()) return
        withContext(Dispatchers.IO) {
            externalExtensionLoader.ensureExtractorsLoaded(allDexIds)
        }
    }

    private fun CoroutineScope.launchPluginScrapers(
        summaryKey: String,
        scrapers: List<ScraperInfo>,
        tmdbId: String,
        mediaType: String,
        season: Int?,
        episode: Int?,
        linksDueAtMs: Long?,
        onResult: suspend (ScraperInfo, List<LocalScraperResult>) -> Unit
    ) {
        scrapers.forEachIndexed { index, scraper ->
            launch(scraperOrchestrationDispatcher) {
                if (index > 0) {
                    kotlinx.coroutines.delay(index * 60L)
                }
                try {
                    val results = runAndRecord(summaryKey, scraper, tmdbId, mediaType, season, episode, linksDueAtMs)
                    if (results.isNotEmpty()) onResult(scraper, results)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Scraper ${scraper.name} failed in streaming: ${e.message}")
                }
            }
        }
    }
    
    /**
     * Execute a single scraper with single-flight deduplication
     */
    private suspend fun executeScraperWithSingleFlight(
        scraper: ScraperInfo,
        tmdbId: String,
        mediaType: String,
        season: Int?,
        episode: Int?
    ): List<LocalScraperResult> {
        val cacheKey = "${scraper.id}:$tmdbId:$mediaType:$season:$episode"
        
        return runSingleFlight(
            flights = inFlightScrapers,
            key = cacheKey,
            fallback = emptyList(),
            onFailure = { e -> Log.e(TAG, "Scraper ${scraper.name} failed: ${e.message}") }
        ) {
            scraperSemaphore.withPermit {
                executeScraper(scraper, tmdbId, mediaType, season, episode)
            }
        }
    }
    
    /**
     * Execute a single scraper, dispatching by type.
     */
    suspend fun executeScraper(
        scraper: ScraperInfo,
        tmdbId: String,
        mediaType: String,
        season: Int?,
        episode: Int?
    ): List<LocalScraperResult> {
        return when (scraper.type) {
            RepositoryType.EXTERNAL_DEX -> executeExternalDexScraper(scraper, tmdbId, mediaType, season, episode)
            RepositoryType.NUVIO_JS -> executeJsScraper(scraper, tmdbId, mediaType, season, episode)
        }
    }

    private suspend fun executeJsScraper(
        scraper: ScraperInfo,
        tmdbId: String,
        mediaType: String,
        season: Int?,
        episode: Int?
    ): List<LocalScraperResult> {
        return try {
            val code = dataStore.getScraperCode(scraper.id)
            if (code.isNullOrBlank()) {
                Log.w(TAG, "No code found for scraper: ${scraper.name}")
                return emptyList()
            }

            // Debug: confirm which exact JS code is running on-device.
            try {
                val sha = sha256Hex(code)
                val bytes = code.toByteArray(Charsets.UTF_8).size
                val hasHrefliLogs = code.contains("[UHDMovies][Hrefli]", ignoreCase = false) ||
                    code.contains("[Hrefli]", ignoreCase = false)
                Log.d(
                    TAG,
                    "Scraper code loaded: ${scraper.name}(${scraper.id}) bytes=$bytes sha256=${sha.take(12)} hrefliLogs=$hasHrefliLogs"
                )
            } catch (_: Exception) {
                // ignore
            }

            val settings = dataStore.getScraperSettings(scraper.id)
            
            Log.d(TAG, "Executing scraper: ${scraper.name}")
            val results = withTimeoutOrNull(SCRAPER_TIMEOUT_MS) {
                // Run plugin JS on the dedicated low-priority pool so a buggy
                // scraper can't burn cores at the expense of ExoPlayer / UI.
                withContext(pluginDispatcher) {
                    runtime.executePlugin(
                        code = code,
                        tmdbId = tmdbId,
                        mediaType = jsPluginMediaType(mediaType, scraper.supportedTypes, season, episode),
                        season = season,
                        episode = episode,
                        scraperId = scraper.id,
                        scraperSettings = settings
                    )
                }
            }

            if (results == null) {
                Log.w(TAG, "Scraper ${scraper.name} timed out after ${SCRAPER_TIMEOUT_MS}ms")
                currentCoroutineContext()[PluginRunProblems]?.note(PluginRunReason.TIMEOUT)
                return emptyList()
            }

            Log.d(TAG, "Scraper ${scraper.name} returned ${results.size} results")
            results.map { it.copy(provider = scraper.name) }

        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Scraper ${scraper.name} hit its own time limit")
            currentCoroutineContext()[PluginRunProblems]?.note(PluginRunReason.TIMEOUT)
            emptyList()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.e(TAG, "Failed to execute scraper ${scraper.name}: ${e.message}", e)
            currentCoroutineContext()[PluginRunProblems]?.noteFailure(e)
            emptyList()
        }
    }

    private suspend fun executeExternalDexScraper(
        scraper: ScraperInfo,
        tmdbId: String,
        mediaType: String,
        season: Int?,
        episode: Int?
    ): List<LocalScraperResult> {
        return try {
            Log.d(TAG, "Executing DEX scraper: ${scraper.name}")
            val results = withTimeoutOrNull(SCRAPER_TIMEOUT_MS) {
                // DEX (.cs3) scrapers run arbitrary Kotlin from external repos.
                // Wrap on the low-priority pool for the same reason as the JS
                // path: keep their CPU footprint out of ExoPlayer's way.
                withContext(pluginDispatcher) {
                    externalExtensionRunner.execute(scraper.id, tmdbId, mediaType, season, episode)
                }
            }
            if (results == null) {
                Log.w(TAG, "DEX scraper ${scraper.name} timed out after ${SCRAPER_TIMEOUT_MS}ms")
                currentCoroutineContext()[PluginRunProblems]?.note(PluginRunReason.TIMEOUT)
                return emptyList()
            }
            Log.d(TAG, "DEX scraper ${scraper.name} returned ${results.size} results")
            results.map { it.copy(provider = scraper.name) }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.e(TAG, "Failed to execute DEX scraper ${scraper.name}: ${e.message}", e)
            currentCoroutineContext()[PluginRunProblems]?.noteFailure(e)
            emptyList()
        }
    }
    
    /**
     * Test a scraper with sample data, returning results along with diagnostic steps.
     */
    suspend fun testScraper(scraperId: String): Result<Pair<List<LocalScraperResult>, TestDiagnostics>> {
        val diagnostics = TestDiagnostics()
        val scraper = dataStore.scrapers.first().find { it.id == scraperId }
        if (scraper == null) {
            diagnostics.addStep("Scraper '$scraperId' not found in datastore")
            return Result.failure(Exception("Scraper not found"))
        }

        diagnostics.addStep("Scraper: ${scraper.name} (type=${scraper.type})")

        // Use a popular movie for testing (The Matrix - 603)
        val testTmdbId = "603"
        val testMediaType = if (scraper.supportsType("movie")) "movie" else "series"
        diagnostics.addStep("Test: TMDB $testTmdbId ($testMediaType)")

        // Preload extractors from ALL .cs3 files in the same repo(s)
        if (scraper.type == RepositoryType.EXTERNAL_DEX) {
            val allDexIds = dataStore.scrapers.first()
                .filter { it.type == RepositoryType.EXTERNAL_DEX }
                .map { it.id }
            withContext(Dispatchers.IO) {
                externalExtensionLoader.ensureExtractorsLoaded(allDexIds, diagnostics)
            }
        }

        val testSeason = if (testMediaType == "movie") null else 1
        val testEpisode = if (testMediaType == "movie") null else 1

        return try {
            val results = when (scraper.type) {
                RepositoryType.EXTERNAL_DEX -> {
                    externalExtensionRunner.executeWithDiagnostics(
                        scraper.id, testTmdbId, testMediaType, testSeason, testEpisode, diagnostics
                    )
                }
                RepositoryType.NUVIO_JS -> {
                    diagnostics.addStep("Executing JS scraper...")
                    executeScraper(scraper, testTmdbId, testMediaType, testSeason, testEpisode)
                }
            }
            diagnostics.addStep("Result: ${results.size} streams")
            Result.success(results to diagnostics)
        } catch (e: Exception) {
            diagnostics.addStep("Exception: ${e.javaClass.simpleName}: ${e.message}")
            Result.success(emptyList<LocalScraperResult>() to diagnostics)
        }
    }
    
    private suspend fun fetchManifest(url: String): PluginManifest? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", pluginUserAgent)
                .header("Cache-Control", "no-cache")
                .build()
            
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.e(TAG, "Failed to fetch manifest: ${response.code}")
                    return@withContext null
                }

                val body = response.body?.string() ?: return@withContext null
                manifestAdapter.fromJson(body)
            }
            
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching manifest: ${e.message}", e)
            null
        }
    }
    
    private suspend fun downloadJsScrapers(
        repoId: String,
        manifestUrl: String,
        scraperInfos: List<ScraperManifestInfo>,
        startOff: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val baseUrl = manifestUrl.substringBeforeLast("/")
        val manifestScraperIds = scraperInfos.mapTo(HashSet()) { "$repoId:${it.id}" }
        val existingScrapers = dataStore.scrapers.first().toMutableList()
        val existingRepoScrapers = existingScrapers.filter { it.repositoryId == repoId }
        val retainedRepoScrapers = existingRepoScrapers.filter { it.id in manifestScraperIds }
        val repoStateScrapers = retainedRepoScrapers.ifEmpty { existingRepoScrapers }
        val repoDisabled = repoStateScrapers.any {
            it.manifestEnabled && !PluginSafety.isVideoEasyScraper(it.id, it.name, it.filename)
        } && repoStateScrapers.none { it.enabled }
        
        scraperInfos.forEach { info ->
            try {
                val codeUrl = if (info.filename.startsWith("http")) {
                    info.filename
                } else {
                    "$baseUrl/${info.filename}"
                }
                
                // Check response size before downloading
                val headRequest = Request.Builder()
                    .url(codeUrl)
                    .head()
                    .header("Cache-Control", "no-cache")
                    .build()
                
                val contentLength = httpClient.newCall(headRequest).execute().use { headResponse ->
                    headResponse.header("Content-Length")?.toLongOrNull() ?: 0
                }
                
                if (contentLength > MAX_RESPONSE_SIZE) {
                    Log.w(TAG, "Scraper ${info.name} too large: $contentLength bytes")
                    return@forEach
                }
                
                // Download code
                val codeRequest = Request.Builder()
                    .url(codeUrl)
                    .header("User-Agent", pluginUserAgent)
                    .header("Cache-Control", "no-cache")
                    .build()
                
                val code = httpClient.newCall(codeRequest).execute().use { codeResponse ->
                    if (!codeResponse.isSuccessful) {
                        Log.e(TAG, "Failed to download scraper ${info.name}: ${codeResponse.code}")
                        return@forEach
                    }

                    codeResponse.body?.string() ?: return@forEach
                }

                try {
                    val sha = sha256Hex(code)
                    val hasHrefliLogs = code.contains("[UHDMovies][Hrefli]", ignoreCase = false) ||
                        code.contains("[Hrefli]", ignoreCase = false)
                    Log.d(
                        TAG,
                        "Downloaded scraper code: ${info.name}(${info.id}) bytes=${code.toByteArray(Charsets.UTF_8).size} sha256=${sha.take(12)} hrefliLogs=$hasHrefliLogs url=$codeUrl"
                    )
                } catch (_: Exception) {
                    // ignore
                }
                
                // Create scraper info
                val scraperId = "$repoId:${info.id}"
                val existingScraper = existingScrapers.firstOrNull { it.id == scraperId }
                val defaultEnabled = !startOff && !repoDisabled && info.enabled &&
                    !PluginSafety.isVideoEasyScraper(
                        scraperId = info.id,
                        scraperName = info.name,
                        filename = info.filename
                    )
                val scraper = ScraperInfo(
                    id = scraperId,
                    repositoryId = repoId,
                    name = info.name,
                    description = info.description ?: "",
                    version = info.version,
                    filename = info.filename,
                    supportedTypes = info.supportedTypes,
                    enabled = existingScraper?.enabled ?: defaultEnabled,
                    manifestEnabled = info.enabled,
                    logo = info.logo,
                    contentLanguage = info.contentLanguage ?: emptyList(),
                    formats = info.formats
                )
                
                // Save code
                dataStore.saveScraperCode(scraperId, code)
                
                // Update scraper list
                existingScrapers.removeAll { it.id == scraperId }
                existingScrapers.add(scraper)
                
                Log.d(TAG, "Downloaded scraper: ${info.name}")
                
            } catch (e: Exception) {
                Log.e(TAG, "Error downloading scraper ${info.name}: ${e.message}", e)
            }
        }

        pruneScrapersRemovedFromManifest(existingScrapers, repoId, manifestScraperIds)
        dataStore.saveScrapers(existingScrapers)
    }

    /**
     * Download .cs3 DEX extensions in parallel and register them as scrapers.
     * Uses a semaphore to limit concurrent downloads and avoid overwhelming
     * the network. Scrapers are saved incrementally in batches.
     */
    private suspend fun downloadDexExtensions(
        repoId: String,
        plugins: List<ExternalPluginEntry>,
        startOff: Boolean = false
    ): Int = withContext(Dispatchers.IO) {
        val existingScrapers = dataStore.scrapers.first().toMutableList()
        val existingRepoScrapers = existingScrapers.filter { it.repositoryId == repoId }
        val repoDisabled = existingRepoScrapers.any { it.manifestEnabled } &&
            existingRepoScrapers.none { it.enabled }
        val downloadSemaphore = Semaphore(MAX_PARALLEL_DOWNLOADS)
        val newScrapers = java.util.Collections.synchronizedList(mutableListOf<ScraperInfo>())

        // Download all extensions in parallel with limited concurrency
        val jobs = plugins.map { plugin ->
            async {
                downloadSemaphore.withPermit {
                    try {
                        val scraperId = "$repoId:${plugin.internalName}"

                        val file = externalExtensionLoader.downloadExtension(scraperId, plugin.url)
                        if (file == null) {
                            Log.e(TAG, "Failed to download extension: ${plugin.name}")
                            return@withPermit
                        }
                        externalExtensionLoader.evictCache(scraperId)

                        val supportedTypes = plugin.tvTypes
                            ?.mapNotNull { tvTypeFromString(it) }
                            ?.map { it.toNuvioType() }
                            ?.distinct()
                            ?.ifEmpty { listOf("movie", "tv") }
                            ?: listOf("movie", "tv")

                        val scraper = ScraperInfo(
                            id = scraperId,
                            repositoryId = repoId,
                            name = plugin.name,
                            description = plugin.description ?: "",
                            version = plugin.version.toString(),
                            filename = plugin.url,
                            supportedTypes = supportedTypes,
                            enabled = existingScrapers.firstOrNull { it.id == scraperId }?.enabled
                                ?: (!startOff && !repoDisabled && defaultExtensionEnabled(plugin.status, plugin.tvTypes)),
                            manifestEnabled = plugin.status == 1,
                            logo = plugin.iconUrl,
                            contentLanguage = listOfNotNull(plugin.language?.trim()?.takeIf { it.isNotEmpty() }),
                            formats = null,
                            type = RepositoryType.EXTERNAL_DEX,
                            tags = plugin.tvTypes.orEmpty()
                        )

                        newScrapers.add(scraper)
                        Log.d(TAG, "Downloaded DEX extension: ${plugin.name} (${file.length()} bytes)")
                    } catch (e: Exception) {
                        Log.e(TAG, "Error downloading extension ${plugin.name}: ${e.message}", e)
                    }
                }
            }
        }

        jobs.awaitAll()

        // Merge new scrapers into existing list
        val newScraperIds = newScrapers.map { it.id }.toSet()
        existingScrapers.removeAll { it.id in newScraperIds }
        existingScrapers.addAll(newScrapers)
        dataStore.saveScrapers(existingScrapers)

        Log.d(TAG, "Downloaded ${newScrapers.size}/${plugins.size} extensions for repo $repoId")
        newScrapers.size
    }

    companion object {
        private const val MAX_PARALLEL_DOWNLOADS = 10
        private const val STARTUP_REFRESH_MIN_AGE_MS = 6 * 60 * 60 * 1000L
    }
}

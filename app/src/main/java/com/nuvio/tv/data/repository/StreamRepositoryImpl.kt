package com.nuvio.tv.data.repository

import android.content.Context
import android.util.Log
import com.nuvio.tv.R
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.network.safeAddonApiCall
import com.nuvio.tv.core.logging.redactLinksForLog
import com.nuvio.tv.core.debrid.DebridStreamPresentation
import com.nuvio.tv.core.debrid.LocalDebridAvailabilityService
import com.nuvio.tv.core.plugin.PluginManager
import com.nuvio.tv.core.plugin.pluginSearchKey
import com.nuvio.tv.domain.model.pluginBingeGroup
import com.nuvio.tv.core.plugin.resolvePluginSeasonEpisode
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.core.usenet.BuiltInUsenetService
import com.nuvio.tv.core.usenet.UnplayableReleases
import com.nuvio.tv.core.usenet.UsenetSearchTracker
import com.nuvio.tv.core.usenet.UsenetSourceConfiguration
import com.nuvio.tv.core.usenet.UsenetSourceSettings
import com.nuvio.tv.core.usenet.UsenetPreferenceFilter
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.mapper.toDomain
import com.nuvio.tv.data.mediaserver.ServerException
import com.nuvio.tv.data.mediaserver.ServerFailure
import com.nuvio.tv.data.mediaserver.ServerStreamSource
import com.nuvio.tv.data.mediaserver.ServerStreams
import com.nuvio.tv.data.mediaserver.messageRes
import com.nuvio.tv.data.mediaserver.serverFailure
import com.nuvio.tv.data.mediaserver.serverSourceLogLine
import com.nuvio.tv.data.mediaserver.serverSourceOutcome
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.core.formatcheck.FormatCheckStore
import com.nuvio.tv.core.formatcheck.FormatCheckStreamRules
import com.nuvio.tv.core.formatcheck.FormatFamily
import com.nuvio.tv.core.formatcheck.StreamAction
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.domain.model.LocalScraperResult
import com.nuvio.tv.domain.model.PluginRepository
import com.nuvio.tv.domain.model.ProxyHeaders
import com.nuvio.tv.domain.model.ScraperInfo
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.core.streams.supportsStreamResource
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.SkippedAddon
import com.nuvio.tv.domain.repository.StreamRepository
import com.nuvio.tv.core.health.AddonHealthModel
import com.nuvio.tv.core.health.AddonHealthStore
import com.nuvio.tv.core.health.HealthOutcome
import com.nuvio.tv.core.health.HealthRecord
import com.nuvio.tv.core.util.canonicalizeAddonUrl
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URLEncoder
import java.security.MessageDigest
import javax.inject.Inject

private const val TAG = "StreamRepositoryImpl"

/** Deadline for loading one media server's streams. */
private const val SERVER_SOURCE_FETCH_TIMEOUT_MS = 15_000L
/** How much longer a server may take before its links are given up, once the search has gone on without it. */
private const val SERVER_LATE_LIMIT_MS = 45_000L
private const val SERVER_LATE_RETRY_MS = 500L
private const val PLUGIN_LINK_DELIVERY_MARGIN_MS = 1_500L
private const val PLUGIN_ICON_SIZE = "128"


class StreamRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: AddonApi,
    private val addonRepository: AddonRepository,
    private val pluginManager: PluginManager,
    private val profileManager: ProfileManager,
    private val debridSettingsDataStore: DebridSettingsDataStore,
    private val tmdbService: TmdbService,
    private val debridStreamPresentation: DebridStreamPresentation,
    private val localDebridAvailabilityService: LocalDebridAvailabilityService,
    private val healthStore: AddonHealthStore,
    private val usenetSourceSettings: UsenetSourceSettings,
    private val builtInUsenetService: dagger.Lazy<BuiltInUsenetService>,
    private val serverStreams: ServerStreams,
    private val playerSettingsDataStore: PlayerSettingsDataStore
) : StreamRepository {

    /**
     * Per-addon deadline for a single stream fetch, from the Addon response timeout
     * setting (60s by default). Without one each addon inherits only the shared
     * client's connect(30s) + read(60s) budget. It must not be short: aggregators
     * such as AIOStreams only answer once every source behind them has answered or
     * hit its own timeout, so a short deadline throws away their whole result when
     * one upstream service is slow or down. Results stream out as each addon lands,
     * so a slow addon never holds back the others.
     */
    private suspend fun pluginSearchTimeoutMs(): Long {
        val seconds = try {
            playerSettingsDataStore.playerSettings.first().pluginSearchTimeoutSeconds
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlayerSettings.DEFAULT_PLUGIN_SEARCH_TIMEOUT_SECONDS
        }
        return seconds * 1_000L
    }

    private suspend fun addonStreamTimeoutMs(): Long {
        val seconds = try {
            playerSettingsDataStore.playerSettings.first().addonStreamTimeoutSeconds
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlayerSettings.DEFAULT_ADDON_STREAM_TIMEOUT_SECONDS
        }
        return seconds * 1_000L
    }

    // Detached scope for passive health writes so recording a stream
    // outcome never adds latency to the fetch or delays the channel close.
    private val healthScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val boxTotalMemBytes by lazy { StreamAddonFanOut.totalMemBytes(context) }

    /**
     * Fire-and-forget a passive health sample for one addon stream fetch.
     * Maps the ADDON_MS outcome vocabulary onto HealthOutcome; cancelled
     * and any unknown outcome are dropped (an external cap-cancel is not
     * the addon's fault). Keyed by canonical base URL, matching the store.
     */
    private fun recordAddonHealth(baseUrl: String, outcome: String, latencyMs: Long, code: Int? = null) {
        val mapped = when (outcome) {
            "ok", "ok_inline" -> HealthOutcome.SUCCESS
            "empty" -> HealthOutcome.EMPTY
            "timeout", "error" -> HealthOutcome.FAILURE
            else -> return
        }
        healthScope.launch {
            healthStore.record(
                AddonHealthStore.addonKey(canonicalizeAddonUrl(baseUrl)),
                mapped,
                latencyMs,
                code
            )
        }
    }

    private val streamSearchSessions = StreamSearchSessionCache()
    private val serverLoadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lateServers = LateServerSources(serverLoadScope)
    internal var serverSourceWaitMs = SERVER_SOURCE_FETCH_TIMEOUT_MS

    private fun lateServerKey(type: String, videoId: String, season: Int?, episode: Int?): String =
        "${profileManager.activeProfileId.value}|${serverStreams.revision}|" + pluginSearchKey(type, videoId, season, episode)

    override fun lateServerStreams(
        type: String, videoId: String, season: Int?, episode: Int?
    ): Flow<List<AddonStreams>> = flow {
        val rules = hiddenFormatRules()
        emitAll(lateServers.of(lateServerKey(type, videoId, season, episode)).map { FormatCheckStreamRules.withoutHidden(it, rules) })
    }

    /**
     * [first] is the load the search stopped waiting for. A server still looking the title up is asked again, but only
     * while [sameProfile]: another profile's servers must never answer for the one that searched. Null when it changed.
     */
    private suspend fun lateServerLoad(
        source: ServerStreamSource,
        first: Deferred<List<Stream>>,
        sameProfile: () -> Boolean
    ): List<Stream>? {
        val startedMs = android.os.SystemClock.elapsedRealtime()
        var streams = emptyList<Stream>()
        var failure: Throwable? = null
        try {
            streams = try {
                first.await()
            } catch (e: ServerException) {
                if (e.serverFailure() != ServerFailure.INCOMPLETE) throw e
                loadOnceLookedUp(source, sameProfile)
            }
        } catch (e: CancellationException) {
            first.cancel()
            throw e
        } catch (e: Exception) {
            failure = e
        }
        if (!sameProfile()) return null
        Log.i(ServerStreams.TAG, serverSourceLogLine(source.name, android.os.SystemClock.elapsedRealtime() - startedMs, streams.size,
            "late_" + serverSourceOutcome(streams.size, source.matchedItems, failure, timedOut = false), failure))
        return streams
    }

    private suspend fun loadOnceLookedUp(source: ServerStreamSource, sameProfile: () -> Boolean): List<Stream> {
        while (true) {
            delay(SERVER_LATE_RETRY_MS)
            if (!sameProfile()) return emptyList()
            try {
                return source.load()
            } catch (e: ServerException) {
                if (e.serverFailure() != ServerFailure.INCOMPLETE) throw e
            }
        }
    }
    private val localPluginSearchPaused = MutableStateFlow(false)

    override fun setLocalPluginSearchPaused(paused: Boolean) {
        localPluginSearchPaused.value = paused
    }

    private val searchControlScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun dropStaleSearches(): Int = streamSearchSessions.dropExpired()

    override fun stopNextEpisodePluginSearches() {
        searchControlScope.launch { streamSearchSessions.cancelSearchMode(CONTINUE_PLUGIN_SEARCH_MODE) }
    }

    /** By title, the search whose add-ons and servers have all answered; a stopped search clears only its own mark. */
    private val sourcesAnsweredExceptPlugins = java.util.concurrent.ConcurrentHashMap<String, Any>()

    override fun sourcesAnsweredExceptPlugins(type: String, videoId: String, season: Int?, episode: Int?): Boolean =
        sourcesAnsweredExceptPlugins.containsKey(pluginSearchKey(type, videoId, season, episode))

    /** Add-ons (and built-in Usenet) still searching for a title, by name; one that answered, empty or failed is gone. */
    private val sourcesInFlight = java.util.concurrent.ConcurrentHashMap<String, MutableSet<String>>()

    private val searchCounter = com.nuvio.tv.core.stream.SourceSearchCounter()
    override val searchProgress = searchCounter.progress

    override fun sourcesStillSearching(type: String, videoId: String, season: Int?, episode: Int?): Set<String>? {
        val key = pluginSearchKey(type, videoId, season, episode)
        val names = sourcesInFlight[key]?.toMutableSet() ?: return null
        if (usenetSearches.running(key)) names += BuiltInUsenetService.GROUP_NAME
        return names
    }

    private val usenetSearches = UsenetSearchTracker(android.os.SystemClock::elapsedRealtime)

    override fun builtInUsenetAnswered(type: String, videoId: String, season: Int?, episode: Int?, sinceElapsedMs: Long): Boolean =
        usenetSearches.answeredSince(pluginSearchKey(type, videoId, season, episode), sinceElapsedMs)

    private enum class StreamFailureKind {
        MISSING,
        REQUEST_FAILED
    }

    private data class StreamAttemptFailure(
        val addonName: String,
        val kind: StreamFailureKind,
        val detail: String
    )

    private sealed interface StreamSourceUpdate {
        data class Addon(val group: AddonStreams) : StreamSourceUpdate
        data class Usenet(val groups: List<AddonStreams>) : StreamSourceUpdate
        /** Queued once the add-on and server jobs are all done; never shown. */
        data object OthersDone : StreamSourceUpdate
        /** Queued once the built-in Usenet search is done, with or without results; never shown. */
        data object UsenetDone : StreamSourceUpdate
    }

    private data class StreamSourceConfigurationSnapshot(
        val profileId: Int,
        val addons: List<Addon>,
        val pluginsEnabled: Boolean,
        val enabledScrapers: List<ScraperInfo>,
        val groupPluginsByRepository: Boolean,
        val pluginRepositories: List<PluginRepository>,
        val debridSettings: DebridSettings,
        val usenetSources: UsenetSourceConfiguration
    )

    override fun getStreamsFromAllAddons(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        forceRefresh: Boolean,
        priorityBingeGroup: String?,
        preferredPluginOnly: Boolean,
        continuePluginOnly: Boolean,
        contentId: String?
    ): Flow<NetworkResult<List<AddonStreams>>> = flow {
        val sourceConfiguration = captureSourceConfiguration()
        val isNativeServerRequest = serverStreams.isNativeRequest(videoId)
        val requestKey = buildStreamSearchRequestKey(
            sourceConfiguration,
            type,
            videoId,
            season,
            episode,
            preferredPluginOnly,
            continuePluginOnly,
            priorityBingeGroup
        )

        emitAll(
            streamSearchSessions.observe(
                key = requestKey,
                forceRefresh = forceRefresh
            ) {
                fetchStreamsFromAllSources(
                    type = type,
                    videoId = videoId,
                    season = season,
                    episode = episode,
                    addons = sourceConfiguration.addons,
                    debridSettings = sourceConfiguration.debridSettings,
                    usenetSources = if (isNativeServerRequest) UsenetSourceConfiguration() else sourceConfiguration.usenetSources,
                    hasCompatiblePlugins = !isNativeServerRequest &&
                        sourceConfiguration.pluginsEnabled &&
                        sourceConfiguration.enabledScrapers.any { scraper -> scraper.supportsType(type) },
                    serverSources = if (continuePluginOnly) {
                        emptyList()
                    } else {
                        serverStreams.sources(type, videoId, season, episode, forceRefresh,
                            sourceConfiguration.debridSettings)
                    },
                    priorityBingeGroup = priorityBingeGroup,
                    preferredPluginOnly = preferredPluginOnly,
                    continuePluginOnly = continuePluginOnly,
                    contentId = contentId,
                    resolveAddonVideoId = serverAddonIdLookup(isNativeServerRequest, type, videoId, season, episode)
                )
            }.withUsenetOutcomes(sourceConfiguration.usenetSources)
        )
    }.withoutHiddenFormats()

    // Cached results predate releases tried since: label and arrange them on every delivery.
    private fun Flow<NetworkResult<List<AddonStreams>>>.withUsenetOutcomes(
        usenetSources: UsenetSourceConfiguration
    ): Flow<NetworkResult<List<AddonStreams>>> {
        if (!usenetSources.ready) return this
        return map { result ->
            if (result !is NetworkResult.Success) result
            else NetworkResult.Success(BuiltInUsenetService.arrangeOutcomes(result.data, unplayable::contains, unplayable::played,
                usenetSources.availableFirst, unplayable::sibling))
        // Each release is looked up by several digests: kept off the thread that draws the list.
        }.flowOn(Dispatchers.Default)
    }

    private suspend fun hiddenFormatRules(): Map<FormatFamily, StreamAction> = try {
        FormatCheckStore.rules(context).first()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyMap()
    }

    private fun Flow<NetworkResult<List<AddonStreams>>>.withoutHiddenFormats(): Flow<NetworkResult<List<AddonStreams>>> {
        val upstream = this
        return flow {
            val rules = hiddenFormatRules()
            if (StreamAction.HIDE !in rules.values) {
                emitAll(upstream)
            } else {
                emitAll(upstream.map { result ->
                    if (result is NetworkResult.Success) NetworkResult.Success(FormatCheckStreamRules.withoutHidden(result.data, rules)) else result
                })
            }
        }
    }

    override fun getStreamsForPrefetch(
        type: String, videoId: String, season: Int?, episode: Int?
    ): Flow<NetworkResult<List<AddonStreams>>> = getStreamsForPrefetch(type, videoId, season, episode) {}

    override fun getStreamsForPrefetch(
        type: String, videoId: String, season: Int?, episode: Int?,
        onSkipped: (List<SkippedAddon>) -> Unit
    ): Flow<NetworkResult<List<AddonStreams>>> = flow {
        val config = captureSourceConfiguration()
        val isNativeServerRequest = serverStreams.isNativeRequest(videoId)
        val health = try {
            healthStore.snapshot()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyMap()
        }
        val split = splitPrefetchAddons(
            config.addons, type, videoId, anyVideoId = isNativeServerRequest, health, System.currentTimeMillis()
        )
        split.skipped.forEach { (addon, decision) ->
            Log.i(
                TAG,
                "ADDON_SKIP name=${addon.displayName} failures=${decision.failures} lastCode=${decision.lastCode} " +
                    "lastMs=${decision.lastMs} backoffLeftS=${decision.backoffLeftMs / 1_000L} source=prefetch"
            )
        }
        if (split.skipped.isNotEmpty()) {
            onSkipped(split.skipped.map { (addon, _) -> SkippedAddon(addon.displayName, addon.baseUrl) })
        }
        emitAll(fetchStreamsFromAllSources(
            type, videoId, season, episode,
            split.ask,
            config.debridSettings,
            UsenetSourceConfiguration(),
            !isNativeServerRequest && config.pluginsEnabled && config.enabledScrapers.any { it.supportsType(type) },
            serverStreams.sources(type, videoId, season, episode, debridSettings = config.debridSettings),
            priorityBingeGroup = null,
            preferredPluginOnly = false,
            continuePluginOnly = false,
            resolveAddonVideoId = serverAddonIdLookup(isNativeServerRequest, type, videoId, season, episode)
        ))
    }.withoutHiddenFormats()

    override fun getStreamsFromAddons(
        type: String, videoId: String, season: Int?, episode: Int?, baseUrls: List<String>
    ): Flow<NetworkResult<List<AddonStreams>>> = flow {
        if (baseUrls.isEmpty()) return@flow
        val config = captureSourceConfiguration()
        val wanted = baseUrls.mapTo(HashSet()) { canonicalizeAddonUrl(it) }
        val addons = config.addons.filter { canonicalizeAddonUrl(it.baseUrl) in wanted }
        if (addons.isEmpty()) return@flow
        val isNativeServerRequest = serverStreams.isNativeRequest(videoId)
        emitAll(fetchStreamsFromAllSources(
            type, videoId, season, episode,
            addons,
            config.debridSettings,
            UsenetSourceConfiguration(),
            hasCompatiblePlugins = false,
            serverSources = emptyList(),
            priorityBingeGroup = null,
            preferredPluginOnly = false,
            continuePluginOnly = false,
            resolveAddonVideoId = serverAddonIdLookup(isNativeServerRequest, type, videoId, season, episode),
            sideSearch = true
        ))
    }.withoutHiddenFormats()

    private val unplayable by lazy { UnplayableReleases.get(context) }

    init {
        // A prefetch never searches the indexers; a list reused from one gets their results when it is opened.
        if (usenetSourceSettings.available) {
            com.nuvio.tv.core.stream.StreamPrefetchCache.playOnlySources = ::builtInUsenetStreams
        }
    }

    private fun builtInUsenetStreams(
        type: String, videoId: String, season: Int?, episode: Int?, contentId: String?
    ): Flow<AddonStreams> = flow {
        val sources = captureSourceConfiguration().usenetSources
        if (!sources.ready || serverStreams.isNativeRequest(videoId)) return@flow
        val key = pluginSearchKey(type, videoId, season, episode)
        usenetSearches.started(key)
        try {
            builtInUsenetService.get().search(sources, type, videoId, season, episode, contentId).collect { result ->
                result.groups?.forEach { emit(keptPerSource(it)) }
            }
        } finally {
            usenetSearches.ended(key)
        }
    }.flowOn(Dispatchers.IO)
    override suspend fun getCachedStreamsFromAllAddons(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?
    ): List<AddonStreams>? = withContext(Dispatchers.Default) {
        streamSearchSessions.peek(
            buildStreamSearchRequestKey(captureSourceConfiguration(), type, videoId, season, episode)
        )?.let { FormatCheckStreamRules.withoutHidden(it, hiddenFormatRules()) }
    }

    private fun buildStreamSearchRequestKey(
        sourceConfiguration: StreamSourceConfigurationSnapshot,
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        preferredPluginOnly: Boolean = false,
        continuePluginOnly: Boolean = false,
        priorityBingeGroup: String? = null
    ): StreamSearchRequestKey = StreamSearchRequestKey(
        profileId = sourceConfiguration.profileId,
        type = type.lowercase(),
        videoId = videoId,
        season = season,
        episode = episode,
        sourceConfiguration = buildSourceConfigurationKey(
            addons = sourceConfiguration.addons,
            pluginsEnabled = sourceConfiguration.pluginsEnabled,
            enabledScrapers = sourceConfiguration.enabledScrapers,
            groupPluginsByRepository = sourceConfiguration.groupPluginsByRepository,
            pluginRepositories = sourceConfiguration.pluginRepositories,
            debridPresentationConfiguration = sourceConfiguration.debridSettings
                .withoutRawCredentials()
                .toString(),
            usenetConfiguration = Json.encodeToString(sourceConfiguration.usenetSources).sha256(),
            serverRevision = serverStreams.revision
        ),
        searchMode = when {
            continuePluginOnly -> CONTINUE_PLUGIN_SEARCH_MODE
            preferredPluginOnly -> "preferredPluginOnly"
            else -> ""
        },
        // A full search returns every source; the priority only changes which scraper
        // starts first. Keying on it would make the player's source list search again
        // instead of reusing the stream screen's results.
        priorityBingeGroup = if (continuePluginOnly || preferredPluginOnly) {
            priorityBingeGroup?.trim().orEmpty()
        } else {
            ""
        }
    )

    /** For a title opened from a server, the lookup of the id add-ons know it by; they wait for it, the server does not. */
    private fun serverAddonIdLookup(
        isNativeServerRequest: Boolean,
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?
    ): (suspend () -> String?)? =
        if (isNativeServerRequest) ({ serverStreams.addonVideoId(type, videoId, season, episode) }) else null

    private suspend fun captureSourceConfiguration(): StreamSourceConfigurationSnapshot {
        while (true) {
            val profileId = profileManager.activeProfileId.value
            val addons = addonRepository.getInstalledAddons().first().enabledAddons()
            val pluginsEnabled = pluginManager.pluginsEnabled.first()
            val enabledScrapers = if (pluginsEnabled) pluginManager.enabledScrapers.first() else emptyList()
            val groupPluginsByRepository = pluginsEnabled && pluginManager.groupStreamsByRepository.first()
            val pluginRepositories = if (groupPluginsByRepository) pluginManager.repositories.first() else emptyList()
            val debridSettings = debridSettingsDataStore.settings.first()
            // Reading the sources decrypts them with the keystore: keep it off the collector's thread.
            val usenetSources = if (usenetSourceSettings.available) {
                withContext(Dispatchers.IO) { runCatching { usenetSourceSettings.read(profileId) } }
                    .getOrDefault(UsenetSourceConfiguration())
            } else {
                UsenetSourceConfiguration()
            }

            if (profileManager.activeProfileId.value != profileId) continue

            return StreamSourceConfigurationSnapshot(
                profileId = profileId,
                addons = addons,
                pluginsEnabled = pluginsEnabled,
                enabledScrapers = enabledScrapers,
                groupPluginsByRepository = groupPluginsByRepository,
                pluginRepositories = pluginRepositories,
                debridSettings = debridSettings,
                usenetSources = usenetSources
            )
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun fetchStreamsFromAllSources(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        addons: List<Addon>,
        debridSettings: DebridSettings,
        usenetSources: UsenetSourceConfiguration,
        hasCompatiblePlugins: Boolean,
        serverSources: List<ServerStreamSource>,
        priorityBingeGroup: String?,
        preferredPluginOnly: Boolean,
        continuePluginOnly: Boolean,
        contentId: String? = null,
        resolveAddonVideoId: (suspend () -> String?)? = null,
        sideSearch: Boolean = false
    ): Flow<NetworkResult<List<AddonStreams>>> = flow {
        emit(NetworkResult.Loading)
        // Timing: whole-scrape wall time. Grep anchor: SCRAPE_TOTAL.
        val scrapeT0 = android.os.SystemClock.elapsedRealtime()
        serverStreams.logSkippedSources(type, videoId, season, episode)

        val addonTimeoutMs = addonStreamTimeoutMs()
        val searchKey = pluginSearchKey(type, videoId, season, episode)
        // A side search fills in a few add-ons for a list already shown; what the title's own search knows stays.
        val search = Any()
        if (!sideSearch) sourcesAnsweredExceptPlugins.remove(searchKey)
        val lateKey = lateServerKey(type, videoId, season, episode)
        if (serverSources.isNotEmpty()) lateServers.begin(lateKey)

        try {
            // A series started from a plugin keeps the next episode on that plugin.
            // Addon and server results are what the prefetch was selecting instead.
            val streamAddons = when {
                continuePluginOnly -> emptyList()
                resolveAddonVideoId != null -> addons
                else -> addons.filter { addon ->
                    addon.supportsStreamResource(type, videoId)
                }
            }
            val skippedAddonNames = java.util.Collections.synchronizedSet(mutableSetOf<String>())
            val usenetAddonName = usenetSources.customAddonName.ifBlank { BuiltInUsenetService.GROUP_NAME }
            val attemptedFailures = java.util.Collections.synchronizedList(
                mutableListOf<StreamAttemptFailure>()
            )

            // Accumulate results as they arrive
            val accumulatedResults = mutableListOf<AddonStreams>()
            var usenetResults = emptyList<AddonStreams>()

            coroutineScope {
                // Channel to receive results as they complete
                val resultChannel = Channel<StreamSourceUpdate>(Channel.UNLIMITED)
                
                // Track number of pending jobs
                val totalJobs = streamAddons.size + 2 + serverSources.size
                val completedJobs = java.util.concurrent.atomic.AtomicInteger(0)
                val searchesUsenet = usenetSources.ready
                val otherJobs = streamAddons.size + serverSources.size + if (searchesUsenet) 1 else 0
                val otherJobsDone = java.util.concurrent.atomic.AtomicInteger(0)
                val marksOthersDone = hasCompatiblePlugins && !continuePluginOnly
                // The marker goes in before the count, so the channel is still open and it queues behind the last result.
                fun finishJob(otherSource: Boolean) {
                    if (otherSource && otherJobsDone.incrementAndGet() == otherJobs && marksOthersDone) {
                        resultChannel.trySend(StreamSourceUpdate.OthersDone)
                    }
                    if (completedJobs.incrementAndGet() >= totalJobs) {
                        resultChannel.close()
                    }
                }
                if (otherJobs == 0 && marksOthersDone) resultChannel.trySend(StreamSourceUpdate.OthersDone)
                val inFlight: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
                inFlight += streamAddons.map { it.displayName }
                if (searchesUsenet) inFlight += BuiltInUsenetService.GROUP_NAME
                if (!sideSearch) sourcesInFlight[searchKey] = inFlight
                val sourceAnswered = if (sideSearch) ({}) else searchCounter.begin(
                    com.nuvio.tv.core.stream.SourceSearchProgress(
                        type, videoId, season, episode,
                        asked = otherJobs + if (hasCompatiblePlugins) 1 else 0
                    )
                )
                fun Job.countAnswer() = invokeOnCompletion { if (it == null) sourceAnswered() }

                launch {
                    var counted = false
                    try {
                        if (!searchesUsenet) return@launch
                        usenetSearches.started(searchKey)
                        counted = true
                        builtInUsenetService.get().search(usenetSources, type, videoId, season, episode, contentId,
                            debridSettings).collect { result ->
                            result.groups?.let { resultChannel.send(StreamSourceUpdate.Usenet(it)) }
                            result.failure?.let {
                                attemptedFailures += StreamAttemptFailure(usenetAddonName,
                                    StreamFailureKind.REQUEST_FAILED, it)
                            }
                        }
                    } catch (e: Exception) {
                        // Like addon jobs: a failure here must not cancel the sibling searches.
                        if (e is CancellationException) throw e
                        Log.e(TAG, "Built-in Usenet search failed: ${e.javaClass.simpleName}")
                        attemptedFailures += StreamAttemptFailure(usenetAddonName,
                            StreamFailureKind.REQUEST_FAILED,
                            context.getString(com.nuvio.tv.R.string.stream_error_detail_addon_request_failed))
                    } finally {
                        if (counted) usenetSearches.ended(searchKey)
                        if (searchesUsenet) {
                            resultChannel.trySend(StreamSourceUpdate.UsenetDone)
                        }
                        inFlight -= BuiltInUsenetService.GROUP_NAME
                        finishJob(otherSource = searchesUsenet)
                    }
                }.also { if (searchesUsenet) it.countAnswer() }

                val serverAddonId = resolveAddonVideoId?.takeIf { streamAddons.isNotEmpty() }?.let { lookup -> async { lookup() } }
                val addonLanes = StreamAddonFanOut.limit(boxTotalMemBytes, streamAddons.size)?.let { lanes ->
                    Log.i(TAG, "ADDON_FANOUT lanes=$lanes addons=${streamAddons.size}")
                    AddonLanes(lanes)
                }

                // Launch addon jobs
                streamAddons.forEach { addon ->
                    launch {
                        val addonVideoId = try {
                            if (serverAddonId == null) {
                                videoId
                            } else {
                                serverAddonId.await()?.takeIf { addon.supportsStreamResource(type, it) }
                            }
                        } catch (e: Throwable) {
                            finishJob(otherSource = true)
                            throw e
                        }
                        if (addonVideoId == null) {
                            skippedAddonNames += addon.displayName
                            finishJob(otherSource = true)
                            return@launch
                        }
                        val laneT0 = android.os.SystemClock.elapsedRealtime()
                        val lane = try {
                            addonLanes?.acquire(this)
                        } catch (e: Throwable) {
                            finishJob(otherSource = true)
                            throw e
                        }
                        val laneWaitMs = android.os.SystemClock.elapsedRealtime() - laneT0
                        // Timing: per-addon wall time, from the request (after any lane wait) to
                        // completion, timeout, error or cancellation. Grep anchor:
                        // ADDON_MS. Logged in the finally so every exit path,
                        // including the rethrown cancellation, produces a line.
                        val addonT0 = android.os.SystemClock.elapsedRealtime()
                        var addonOutcome = "cancelled"
                        var addonStreamCount = 0
                        var addonCode: Int? = null
                        try {
                          withTimeout(addonTimeoutMs) {
                            val streamsResult = fetchStreamsFromAddon(addon, type, addonVideoId, addonTimeoutMs)
                            when (streamsResult) {
                                is NetworkResult.Success -> {
                                    if (streamsResult.data.isNotEmpty()) {
                                        val namedStreams = streamsResult.data.map {
                                            it.copy(addonName = addon.displayName, addonLogo = addon.logo)
                                        }
                                        addonOutcome = "ok"
                                        addonStreamCount = namedStreams.size
                                        resultChannel.send(
                                            StreamSourceUpdate.Addon(AddonStreams(
                                                addonName = addon.displayName,
                                                addonLogo = addon.logo,
                                                streams = namedStreams
                                            ))
                                        )
                                    } else {
                                        // Stream endpoint returned empty - try inline
                                        // streams from meta response as fallback.
                                        val inlineStreams = fetchInlineStreamsFromMeta(
                                            addon, type, addonVideoId
                                        )
                                        if (inlineStreams.isNotEmpty()) {
                                            addonOutcome = "ok_inline"
                                            addonStreamCount = inlineStreams.size
                                            resultChannel.send(
                                                StreamSourceUpdate.Addon(AddonStreams(
                                                    addonName = addon.displayName,
                                                    addonLogo = addon.logo,
                                                    streams = inlineStreams
                                                ))
                                            )
                                        } else {
                                            addonOutcome = "empty"
                                            attemptedFailures += buildMissingStreamFailure(addon)
                                        }
                                    }
                                }
                                is NetworkResult.Error -> {
                                    addonOutcome = "error"
                                    addonCode = streamsResult.code
                                    attemptedFailures += buildAddonFailure(addon, streamsResult)
                                }
                                NetworkResult.Loading -> Unit
                            }
                          }
                        } catch (e: TimeoutCancellationException) {
                            // MUST precede the broad catch below: TimeoutCancellationException
                            // is a CancellationException, and rethrowing it would cancel the
                            // enclosing coroutineScope and every sibling addon job with it.
                            //
                            // Distinguish this addon's OWN deadline from an EXTERNAL
                            // cancellation. The prefetch cap wraps the collect in
                            // withTimeoutOrNull, whose TimeoutCancellationException propagates
                            // in here when the cap fires (e.g. at 3s). Without this check a 3s
                            // cap-cancel reads as a timeout of this addon and a genuinely
                            // dead addon looks the same as one that was
                            // simply cut short. On a real own-timeout only the inner withTimeout
                            // scope expired, so this coroutine is still active; on an external
                            // cancel the coroutine itself is cancelled.
                            if (!isActive) {
                                addonOutcome = "cancelled"
                                throw e
                            }
                            addonOutcome = "timeout"
                            Log.w(TAG, "Addon ${addon.name} exceeded ${addonTimeoutMs}ms - abandoning")
                            attemptedFailures += StreamAttemptFailure(
                                addonName = addon.displayName,
                                kind = StreamFailureKind.REQUEST_FAILED,
                                detail = context.getString(com.nuvio.tv.R.string.stream_error_detail_addon_timeout)
                            )
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            addonOutcome = "error"
                            Log.e(TAG, "Addon ${addon.name} failed: ${e.message?.redactLinksForLog()}")
                            attemptedFailures += StreamAttemptFailure(
                                addonName = addon.displayName,
                                kind = StreamFailureKind.REQUEST_FAILED,
                                detail = e.message ?: context.getString(com.nuvio.tv.R.string.stream_error_detail_addon_request_failed)
                            )
                        } finally {
                            lane?.release()
                            val addonMs = android.os.SystemClock.elapsedRealtime() - addonT0
                            Log.i(
                                TAG,
                                "ADDON_MS name=${addon.displayName} " +
                                    "ms=$addonMs " +
                                    "streams=$addonStreamCount outcome=$addonOutcome" +
                                    if (lane != null) " laneWaitMs=$laneWaitMs" else ""
                            )
                            recordAddonHealth(addon.baseUrl, addonOutcome, addonMs, addonCode)
                            finishJob(otherSource = true)
                        }
                    }.also { it.countAnswer() }.invokeOnCompletion { inFlight -= addon.displayName }
                }

                serverSources.forEach { source ->
                    launch {
                        val serverT0 = android.os.SystemClock.elapsedRealtime()
                        var finished = false
                        var timedOut = false
                        var streamCount = 0
                        var failure: Throwable? = null
                        // Runs on its own, so a server slower than the wait can still finish.
                        val load = serverLoadScope.async { source.load() }
                        try {
                            val streams = withTimeoutOrNull(serverSourceWaitMs) { load.await() }
                                ?: run {
                                    timedOut = true
                                    throw ServerException(ServerFailure.UNREACHABLE)
                                }
                            streamCount = streams.size
                            finished = true
                            if (streams.isNotEmpty()) {
                                resultChannel.send(StreamSourceUpdate.Addon(AddonStreams(source.name, null, streams)))
                            } else {
                                attemptedFailures += StreamAttemptFailure(
                                    addonName = source.name,
                                    kind = StreamFailureKind.MISSING,
                                    detail = context.getString(R.string.stream_error_detail_no_streams_for_id)
                                )
                            }
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            finished = true
                            if (!timedOut) failure = e
                            if (timedOut || e.serverFailure() == ServerFailure.INCOMPLETE) {
                                lateServers.expect(lateKey, SERVER_LATE_LIMIT_MS) {
                                    val sameProfile = { lateServerKey(type, videoId, season, episode) == lateKey }
                                    val late = lateServerLoad(source, load, sameProfile)?.withoutExactDuplicates().orEmpty()
                                    val group = AddonStreams(source.name, null, late)
                                    val shown = keptPerSource(presentStreams(group, debridSettings))
                                    if (late.isEmpty() || !sameProfile()) return@expect null
                                    // A search still open for its plugins takes the links itself.
                                    resultChannel.trySend(StreamSourceUpdate.Addon(group))
                                    shown
                                }
                            }
                            attemptedFailures += StreamAttemptFailure(
                                addonName = source.name,
                                kind = StreamFailureKind.REQUEST_FAILED,
                                detail = context.getString(e.serverFailure().messageRes())
                            )
                        } finally {
                            if (!finished) load.cancel()
                            val outcome = if (finished) {
                                serverSourceOutcome(streamCount, source.matchedItems, failure, timedOut)
                            } else {
                                "cancelled"
                            }
                            Log.i(
                                ServerStreams.TAG,
                                serverSourceLogLine(
                                    source.name,
                                    android.os.SystemClock.elapsedRealtime() - serverT0,
                                    streamCount,
                                    outcome,
                                    failure
                                )
                            )
                            finishJob(otherSource = true)
                        }
                    }.countAnswer()
                }

                launch {
                    // Timing: the plugin job shares the ADDON_MS anchor so
                    // one grep captures every fan-out participant. streams is not
                    // tracked at this layer (scrapers send individually); -1 marks
                    // it as unmeasured rather than zero.
                    val pluginT0 = android.os.SystemClock.elapsedRealtime()
                    var pluginOutcome = "done"
                    try {
                        if (!hasCompatiblePlugins) return@launch

                        val tmdbId = tmdbService.ensureTmdbId(videoId, type)
                        Log.d(TAG, "Video ID: $videoId -> TMDB ID: $tmdbId (type: $type)")
                        val pluginRequest = buildPluginRequest(tmdbId, type, videoId)
                            ?: return@launch
                        val (pluginSeason, pluginEpisode) = resolvePluginSeasonEpisode(
                            videoId = videoId,
                            season = season,
                            episode = episode
                        )
                        pluginManager.aliasSearch(
                            contentKey = pluginSearchKey(type, videoId, season, episode),
                            tmdbId = pluginRequest.id,
                            mediaType = pluginRequest.mediaType,
                            season = pluginSeason,
                            episode = pluginEpisode
                        )
                        val runPlugins: suspend () -> Unit = {
                            streamLocalPlugins(
                                pluginId = pluginRequest.id,
                                mediaType = pluginRequest.mediaType,
                                pluginSource = pluginRequest.source,
                                season = pluginSeason,
                                episode = pluginEpisode,
                                priorityBingeGroup = priorityBingeGroup,
                                preferredPluginOnly = preferredPluginOnly,
                                resultChannel = resultChannel
                            )
                        }
                        if (continuePluginOnly) {
                            // Playback pause and closing the episode list suspend ordinary
                            // plugin work. The next-episode scraper has to keep running.
                            runPlugins()
                        } else {
                            localPluginSearchPaused
                                .transformLatest { paused ->
                                    if (!paused) {
                                        runPlugins()
                                        emit(Unit)
                                    }
                                }
                                .first()
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        pluginOutcome = "error"
                        Log.e(TAG, "Plugin execution failed: ${e.message}")
                    } finally {
                        Log.i(
                            TAG,
                            "ADDON_MS name=plugins " +
                                "ms=${android.os.SystemClock.elapsedRealtime() - pluginT0} " +
                                "streams=-1 outcome=$pluginOutcome"
                        )
                        finishJob(otherSource = false)
                    }
                }.also { if (hasCompatiblePlugins) it.countAnswer() }

                // Emit results as they arrive. Greedily drain
                // whatever has already queued before annotating, so all groups
                // that arrived while the previous batch's cache check was in
                // flight share ONE checkCached call rather than one API call
                // per addon group. tryReceive never blocks, so a lone
                // arrival is annotated immediately, with no added latency.
                for (result in resultChannel) {
                    val batch = mutableListOf(result)
                    while (true) {
                        val more = resultChannel.tryReceive().getOrNull() ?: break
                        batch += more
                    }
                    val othersDone = batch.removeAll { it === StreamSourceUpdate.OthersDone }
                    if (othersDone) sourcesAnsweredExceptPlugins[searchKey] = search
                    val usenetDone = batch.removeAll { it === StreamSourceUpdate.UsenetDone }
                    // Each Usenet update replaces the whole snapshot: sorting, deduplication or the result limit
                    // can remove releases from a group emitted before.
                    val usenetUpdate = batch.filterIsInstance<StreamSourceUpdate.Usenet>().lastOrNull()
                    if (usenetUpdate != null) {
                        usenetResults = usenetUpdate.groups.map { keptPerSource(presentStreams(it, debridSettings)) }
                    }
                    val addonBatch = batch.mapNotNull { (it as? StreamSourceUpdate.Addon)?.group }
                    if (addonBatch.isEmpty()) {
                        if ((othersDone || usenetDone || usenetUpdate != null) &&
                            (accumulatedResults.isNotEmpty() || usenetResults.isNotEmpty())
                        ) {
                            emit(NetworkResult.Success(withUsenetResults(accumulatedResults, usenetResults)))
                        }
                        continue
                    }
                    // Timing: the debrid cache check sits between an
                    // addon's arrival and its visibility to every consumer, so
                    // its cost is inside every scrape figure. Grep anchor:
                    // CACHECHECK_MS. Memoised hashes make repeat batches cheap;
                    // this line shows the real cost per batch either way.
                    val checkT0 = android.os.SystemClock.elapsedRealtime()
                    val checkingBatch = localDebridAvailabilityService.markChecking(addonBatch)
                    val checkedBatch = localDebridAvailabilityService.annotateCachedAvailability(checkingBatch)
                    Log.i(
                        TAG,
                        "CACHECHECK_MS ms=${android.os.SystemClock.elapsedRealtime() - checkT0} " +
                            "batch_groups=${addonBatch.size} " +
                            "batch_streams=${addonBatch.sumOf { it.streams.size }}"
                    )
                    val finalBatch = if (checkedBatch.size == addonBatch.size) checkedBatch else addonBatch
                    finalBatch.forEach { checkedResult ->
                        mergePresentedResult(accumulatedResults, checkedResult, debridSettings)
                    }
                    emit(NetworkResult.Success(withUsenetResults(accumulatedResults, usenetResults)))
                    Log.d(TAG, "Emitted ${accumulatedResults.size} addon(s), latest batch of ${finalBatch.size}: ${finalBatch.joinToString { "${it.addonName}(${it.streams.size})" }}")
                }
            }

            Log.i(
                TAG,
                "SCRAPE_TOTAL ms=${android.os.SystemClock.elapsedRealtime() - scrapeT0} " +
                    "groups=${accumulatedResults.size} " +
                    "streams=${accumulatedResults.sumOf { it.streams.size }}"
            )

            // Emit final result (even if empty)
            if (accumulatedResults.isEmpty() && usenetResults.isEmpty()) {
                val errorMessage = buildAggregateFailureMessage(
                    type = type,
                    id = videoId,
                    attemptedAddonNames = streamAddons.map { it.displayName }.filterNot { it in skippedAddonNames } +
                        serverSources.map { it.name } +
                        if (usenetSources.ready) listOf(usenetAddonName) else emptyList(),
                    failures = attemptedFailures.toList()
                )
                if (errorMessage != null) {
                    emit(NetworkResult.Error(errorMessage))
                } else {
                    emit(NetworkResult.Success(emptyList()))
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.e(TAG, "Failed to fetch streams: ${e.message}", e)
            emit(NetworkResult.Error(e.message ?: context.getString(com.nuvio.tv.R.string.stream_error_fetch_failed)))
        } finally {
            if (!sideSearch) sourcesAnsweredExceptPlugins.remove(searchKey, search)
        }
    }

    private fun buildSourceConfigurationKey(
        addons: List<Addon>,
        pluginsEnabled: Boolean,
        enabledScrapers: List<ScraperInfo>,
        groupPluginsByRepository: Boolean,
        pluginRepositories: List<PluginRepository>,
        debridPresentationConfiguration: String,
        usenetConfiguration: String,
        serverRevision: Int
    ): String = buildString {
        append("addons:").append(addonsKeyPart(addons))
        append("plugins:").append(pluginsEnabled)
        append("|grouped:").append(groupPluginsByRepository)
        enabledScrapers.forEach { scraper ->
            append("|scraper:").append(scraper)
        }
        if (groupPluginsByRepository) {
            pluginRepositories.forEach { repository ->
                append("|repo:").append(repository)
            }
        }
        append("|debrid:").append(debridPresentationConfiguration)
        append("|usenet:").append(usenetConfiguration)
        append("|servers:").append(serverRevision)
    }.sha256()

    private fun DebridSettings.withoutRawCredentials(): DebridSettings = copy(
        torboxApiKey = torboxApiKey.sha256(),
        premiumizeApiKey = premiumizeApiKey.sha256(),
        realDebridApiKey = realDebridApiKey.sha256()
    )

    @Volatile private var addonsKeyMemo: Pair<List<Addon>, String>? = null

    private fun addonsKeyPart(addons: List<Addon>): String {
        addonsKeyMemo?.let { (list, key) ->
            if (list.size == addons.size && list.indices.all { list[it] === addons[it] }) return key
        }
        return addons.joinToString("") { "|addon:" + streamSourceKeyPart(it) }.also { addonsKeyMemo = addons to it }
    }

    private fun String.sha256(): String =
        MessageDigest.getInstance("SHA-256")
            .digest(toByteArray(Charsets.UTF_8))
            .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private data class PluginRequest(
        val id: String,
        val mediaType: String,
        val source: String
    )

    private fun buildPluginRequest(tmdbId: String?, type: String, videoId: String): PluginRequest? {
        if (tmdbId != null) {
            return PluginRequest(
                id = tmdbId,
                mediaType = normalizeTmdbPluginType(type),
                source = "TMDB"
            )
        }

        if (!videoId.canRunLocalPlugins()) return null

        return PluginRequest(
            id = if (videoId.startsWith("kitsu:", ignoreCase = true)) {
                cleanKitsuPluginId(videoId)
            } else {
                videoId
            },
            mediaType = type.lowercase(),
            source = videoId.substringBefore(":").uppercase()
        )
    }

    private fun normalizeTmdbPluginType(type: String): String {
        return when (type.lowercase()) {
            "series", "tv", "show" -> "tv"
            else -> type.lowercase()
        }
    }

    private fun cleanKitsuPluginId(videoId: String): String {
        val parts = videoId.split(":")
        return if (parts.size > 2 && parts.last().toIntOrNull() != null) {
            parts.dropLast(1).joinToString(":")
        } else {
            videoId
        }
    }

    private fun mergePresentedResult(
        accumulatedResults: MutableList<AddonStreams>,
        result: AddonStreams,
        debridSettings: DebridSettings
    ) {
        val existingIndex = accumulatedResults.indexOfFirst { it.addonName == result.addonName }
        if (existingIndex >= 0) {
            val existing = accumulatedResults[existingIndex]
            val merged = existing.copy(
                streams = mergeStreams(existing.streams + existing.thumbnailCopyStreams, result.streams)
            )
            accumulatedResults[existingIndex] = keptPerSource(presentStreams(merged, debridSettings))
        } else {
            val group = result.copy(streams = result.streams.withoutExactDuplicates())
            accumulatedResults.add(keptPerSource(presentStreams(group, debridSettings)))
        }
    }

    private fun withUsenetResults(addonGroups: List<AddonStreams>, usenetGroups: List<AddonStreams>): List<AddonStreams> {
        if (usenetGroups.isEmpty()) return addonGroups.toList()
        val groups = addonGroups.associateByTo(linkedMapOf()) { it.addonName }
        usenetGroups.forEach { group ->
            val existing = groups[group.addonName]
            groups[group.addonName] = existing?.copy(streams = existing.streams + group.streams) ?: group
        }
        return groups.values.toList()
    }

    private fun keptPerSource(group: AddonStreams): AddonStreams {
        if (group.streams.size <= MAX_STREAMS_PER_SOURCE) return group
        Log.i(TAG, "STREAM_CAP source=${group.addonName} streams=${group.streams.size} kept=$MAX_STREAMS_PER_SOURCE")
        return group.copy(streams = capStreamsPerSource(group.streams))
    }

    private fun presentStreams(result: AddonStreams, debridSettings: DebridSettings): AddonStreams {
        val group = if (result.streams.none { it.builtInUsenetRank != null }) result
            else result.copy(streams = UsenetPreferenceFilter.kept(result.streams, debridSettings.streamPreferences))
        return debridStreamPresentation.apply(
            groups = listOf(group),
            settings = debridSettings,
            includeBadgeMatches = false
        ).firstOrNull() ?: group
    }

    private fun mergeStreams(existing: List<Stream>, incoming: List<Stream>): List<Stream> {
        val streamsByKey = LinkedHashMap<String, Stream>()
        existing.forEach { stream -> streamsByKey[stream.dedupKey()] = stream }
        incoming.forEach { stream ->
            val key = stream.dedupKey()
            val prior = streamsByKey[key]
            streamsByKey[key] = if (prior == null) stream else mergeDuplicateStreams(prior, stream)
        }
        return streamsByKey.values.toList()
    }

    /**
     * Last-write-wins would drop the richer duplicate: the same
     * torrent arriving twice (e.g. via the meta-inline fallback) could lose an
     * earlier copy's behaviorHints (filename, videoSize, bingeGroup) and its
     * already-resolved debrid cache badge. Incoming stays authoritative;
     * fields it lacks are backfilled from the prior copy.
     */
    private fun mergeDuplicateStreams(prior: Stream, incoming: Stream): Stream {
        val mergedHints = when {
            incoming.behaviorHints == null -> prior.behaviorHints
            prior.behaviorHints == null -> incoming.behaviorHints
            else -> incoming.behaviorHints.copy(
                notWebReady = incoming.behaviorHints.notWebReady ?: prior.behaviorHints.notWebReady,
                bingeGroup = incoming.behaviorHints.bingeGroup ?: prior.behaviorHints.bingeGroup,
                countryWhitelist = incoming.behaviorHints.countryWhitelist ?: prior.behaviorHints.countryWhitelist,
                proxyHeaders = incoming.behaviorHints.proxyHeaders ?: prior.behaviorHints.proxyHeaders,
                videoHash = incoming.behaviorHints.videoHash ?: prior.behaviorHints.videoHash,
                videoSize = incoming.behaviorHints.videoSize ?: prior.behaviorHints.videoSize,
                filename = incoming.behaviorHints.filename ?: prior.behaviorHints.filename
            )
        }
        // A resolved cache state beats an unresolved one regardless of arrival order.
        val priorCacheResolved = prior.debridCacheStatus?.state in FINAL_DEBRID_STATES
        val incomingCacheResolved = incoming.debridCacheStatus?.state in FINAL_DEBRID_STATES
        val mergedCacheStatus = when {
            incomingCacheResolved -> incoming.debridCacheStatus
            priorCacheResolved -> prior.debridCacheStatus
            else -> incoming.debridCacheStatus ?: prior.debridCacheStatus
        }
        return incoming.copy(
            title = incoming.title ?: prior.title,
            description = incoming.description ?: prior.description,
            fileIdx = incoming.fileIdx ?: prior.fileIdx,
            behaviorHints = mergedHints,
            sources = incoming.sources ?: prior.sources,
            quality = incoming.quality ?: prior.quality,
            qualityValue = if (incoming.qualityValue >= 0) incoming.qualityValue else prior.qualityValue,
            clientResolve = incoming.clientResolve ?: prior.clientResolve,
            debridCacheStatus = mergedCacheStatus,
            badges = incoming.badges.ifEmpty { prior.badges }
        )
    }

    /**
     * Stream local plugin results - each scraper sends results individually
     */
    private fun String.canRunLocalPlugins(): Boolean {
        return startsWith("kitsu:", ignoreCase = true) ||
            startsWith("anilist:", ignoreCase = true) ||
            startsWith("mal:", ignoreCase = true)
    }

    private suspend fun streamLocalPlugins(
        pluginId: String,
        mediaType: String,
        pluginSource: String,
        season: Int?,
        episode: Int?,
        priorityBingeGroup: String?,
        preferredPluginOnly: Boolean,
        resultChannel: Channel<StreamSourceUpdate>
    ) {
        // Check if plugins are enabled
        if (!pluginManager.pluginsEnabled.first()) {
            Log.d(TAG, "Plugins are disabled")
            return
        }

        Log.d(TAG, "Streaming plugins for $pluginSource: $pluginId, type: $mediaType")

        try {
            val groupByRepository = pluginManager.groupStreamsByRepository.first()
            val repositoriesById = if (groupByRepository) {
                pluginManager.repositories.first().associateBy { it.id }
            } else {
                emptyMap()
            }

            val deadlineMs = pluginSearchTimeoutMs()
            val finished = withTimeoutOrNull(deadlineMs) {
                pluginManager.executeScrapersStreaming(
                    tmdbId = pluginId,
                    mediaType = mediaType,
                    season = season,
                    episode = episode,
                    priorityBingeGroup = priorityBingeGroup,
                    preferredPluginOnly = preferredPluginOnly,
                    linkTimeLimitMs = (deadlineMs - PLUGIN_LINK_DELIVERY_MARGIN_MS).coerceAtLeast(0L)
                ).collect { (scraper, results) ->
                    if (results.isNotEmpty()) {
                        val addonName = scraper.pluginAddonName(groupByRepository, repositoriesById)
                        val addonStreams = AddonStreams(
                            addonName = addonName,
                            addonLogo = if (groupByRepository) null else scraper.rowLogo(),
                            streams = results.map { result -> result.toPluginStream(scraper, addonName) }
                        )
                        resultChannel.send(StreamSourceUpdate.Addon(addonStreams))
                        Log.d(TAG, "Streamed ${results.size} results from ${scraper.name}")
                    }
                }
            }
            if (finished == null) {
                Log.w(TAG, "Plugin search stopped at its ${deadlineMs}ms time limit; results so far are kept")
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.e(TAG, "Failed to stream plugins: ${e.message}", e)
        }
    }

    private fun ScraperInfo.rowLogo(): String? = logo?.takeIf { it.isNotBlank() }
        ?.replace("%exact_size%", PLUGIN_ICON_SIZE)
        ?.replace("%size%", PLUGIN_ICON_SIZE)

    private fun ScraperInfo.pluginAddonName(
        groupByRepository: Boolean,
        repositoriesById: Map<String, PluginRepository>
    ): String {
        if (!groupByRepository) return name
        return repositoriesById[repositoryId]?.name?.takeIf { it.isNotBlank() } ?: name
    }

    private fun LocalScraperResult.toPluginStream(scraper: ScraperInfo, addonName: String): Stream {
        val baseTitle = title.takeIf { it.isNotBlank() }
        val baseName = name?.takeIf { it.isNotBlank() }
        val quality = quality?.takeIf { it.isNotBlank() }
        val qualityLabel = quality ?: context.getString(com.nuvio.tv.R.string.stream_quality_unknown)
        val displayName = buildString {
            append(baseName ?: baseTitle ?: scraper.name)
            if (!toString().contains(qualityLabel)) {
                append(" - ").append(qualityLabel)
            }
        }.takeIf { it.isNotBlank() }
        val displayTitle = (baseTitle ?: baseName ?: scraper.name).takeIf { it.isNotBlank() }

        return Stream(
            name = displayName,
            title = displayTitle,
            url = url,
            addonName = addonName,
            pluginSourceName = scraper.name,
            addonLogo = scraper.rowLogo(),
            description = buildDescription(this),
            behaviorHints = StreamBehaviorHints(
                notWebReady = null,
                bingeGroup = pluginBingeGroup(scraperId = scraper.id, url = url, name = name, title = title, language = language, quality = quality),
                countryWhitelist = null,
                proxyHeaders = headers?.let { ProxyHeaders(request = it, response = null) },
                audioDelayMs = audioDelayMs,
                audioDelayLanguage = audioDelayLanguage,
                clearKeys = clearKeys
            ),
            infoHash = infoHash,
            fileIdx = null,
            ytId = null,
            externalUrl = null,
            quality = quality,
            qualityValue = parseQualityValue(quality),
            subtitles = subtitles,
            declaredType = type
        )
    }

    private fun Stream.dedupKey(): String {
        val base = infoHash?.lowercase()?.let { hash -> "$hash:${fileIdx ?: ""}" }
            ?: clientResolve?.infoHash?.lowercase()?.let { hash -> "$hash:${clientResolve.fileIdx}" }
            ?: url
            ?: externalUrl
            ?: ytId
            ?: serverTarget?.key()
            ?: "${addonName}:${name}:${title}"
        val nameSuffix = if (base == url) {
            val discriminator = name?.takeIf { it.isNotBlank() }
            if (discriminator != null) "|$discriminator" else ""
        } else ""
        return "$base$nameSuffix"
    }

    /**
     * Build a description string from scraper result
     */
    private fun buildDescription(result: com.nuvio.tv.domain.model.LocalScraperResult): String? {
        // Quality is shown in the stream name — only show size/language in description
        val parts = mutableListOf<String>()
        result.size?.let { parts.add(it) }
        result.language?.let { parts.add(it) }
        return if (parts.isNotEmpty()) parts.joinToString(" • ") else null
    }

    private fun parseQualityValue(quality: String?): Int {
        if (quality == null) return -1
        val lower = quality.lowercase()
        return when {
            lower.contains("4k") || lower.contains("2160") -> 2160
            lower.contains("1080") -> 1080
            lower.contains("800") -> 800
            lower.contains("720") -> 720
            lower.contains("480") -> 480
            lower.contains("360") -> 360
            else -> -1
        }
    }

    override suspend fun getStreamsFromAddon(
        addon: Addon,
        type: String,
        videoId: String
    ): NetworkResult<List<Stream>> = fetchStreamsFromAddon(addon, type, videoId, addonStreamTimeoutMs())

    private suspend fun fetchStreamsFromAddon(
        addon: Addon,
        type: String,
        videoId: String,
        timeoutMs: Long
    ): NetworkResult<List<Stream>> {
        val cleanBaseUrl = addon.baseUrl.trimEnd('/')
        val queryStart = cleanBaseUrl.indexOf('?')
        val basePath = if (queryStart >= 0) cleanBaseUrl.substring(0, queryStart).trimEnd('/') else cleanBaseUrl
        val baseQuery = if (queryStart >= 0) cleanBaseUrl.substring(queryStart) else ""
        val encodedType = encodePathSegment(type)
        val encodedVideoId = encodePathSegment(videoId)
        val streamUrl = "$basePath/stream/$encodedType/$encodedVideoId.json$baseQuery"
        Log.d(TAG, "Fetching streams type=$type videoId=$videoId url=${streamUrl.redactLinksForLog()}")

        // Display info comes from the installed addon the caller already holds. Calling
        // addonRepository.fetchAddon() here caused an unconditional manifest GET ahead of every
        // queried addon's stream request: fetchAddon is the low-level fetch that does not consult
        // the cache, so this sidestepped the manifest-cache policy in AddonRepositoryImpl.
        val resolvedAddonName = addon.displayName
        val addonLogo = addon.logo

        return when (val result = safeAddonApiCall(context, timeoutMs) { api.getStreams(streamUrl) }) {
            is NetworkResult.Success -> {
                val streams = result.data.streams?.map { 
                    it.toDomain(resolvedAddonName, addonLogo).withoutEngineOnlyFields(usenetSourceSettings.available) 
                } ?: emptyList()
                Log.d(TAG, "Streams success addon=$resolvedAddonName count=${streams.size} url=${streamUrl.redactLinksForLog()}")
                NetworkResult.Success(streams)
            }
            is NetworkResult.Error -> {
                Log.w(
                    TAG,
                    "Streams failed addon=$resolvedAddonName code=${result.code} message=${result.message} url=$streamUrl"
                        .redactLinksForLog()
                )
                result
            }
            NetworkResult.Loading -> NetworkResult.Loading
        }
    }

    /**
     * Fetch meta for the given content and extract inline streams from the
     * matching video entry.  Returns an empty list when the addon doesn't
     * support meta or the video has no inline streams.
     */
    private suspend fun fetchInlineStreamsFromMeta(
        addon: Addon,
        type: String,
        videoId: String
    ): List<Stream> {
        // For inline streams the meta is fetched using the content-level ID
        // (everything before the video-specific suffix).  For "other" type
        // the videoId IS the content ID; for series it is contentId:S:E.
        // Video ID formats:
        //   tt1234567:1:5      → metaId = tt1234567
        //   mal:63375:1:5      → metaId = mal:63375
        //   kitsu:12345:2      → metaId = kitsu:12345
        // Strategy: drop up to 2 trailing numeric segments (season, episode)
        // but never reduce below 2 segments for prefixed IDs (mal:X, kitsu:X).
        val metaId = run {
            val parts = videoId.split(":")
            if (parts.size <= 1) return@run videoId
            // Count trailing numeric segments
            val trailingNumericCount = parts.reversed().takeWhile { it.toIntOrNull() != null }.size
            // Keep at least 2 segments for prefixed IDs (e.g. "mal:63375"),
            // or 1 segment for IMDB-style IDs (e.g. "tt1234567")
            val firstSegment = parts.first()
            val minSegments = if (firstSegment.startsWith("tt") || firstSegment.toIntOrNull() != null) 1 else 2
            val segmentsToDrop = trailingNumericCount.coerceAtMost((parts.size - minSegments).coerceAtLeast(0))
            if (segmentsToDrop > 0) {
                parts.dropLast(segmentsToDrop).joinToString(":")
            } else {
                videoId
            }
        }
        val cleanBaseUrl = addon.baseUrl.trimEnd('/')
        val queryStart = cleanBaseUrl.indexOf('?')
        val basePath = if (queryStart >= 0) cleanBaseUrl.substring(0, queryStart).trimEnd('/') else cleanBaseUrl
        val baseQuery = if (queryStart >= 0) cleanBaseUrl.substring(queryStart) else ""
        val encodedType = encodePathSegment(type)
        val encodedMetaId = encodePathSegment(metaId)
        val metaUrl = "$basePath/meta/$encodedType/$encodedMetaId.json$baseQuery"
        Log.d(TAG, "Fetching inline streams via meta type=$type metaId=$metaId videoId=$videoId url=${metaUrl.redactLinksForLog()}")
        return try {
            when (val result = safeAddonApiCall(context) { api.getMeta(metaUrl) }) {
                is NetworkResult.Success -> {
                    val metaDto = result.data.meta ?: return emptyList()
                    val matchingVideo = metaDto.videos?.firstOrNull { it.id == videoId }
                    val streams = matchingVideo?.streams
                        ?.mapNotNull { it.toDomain(addon.displayName, addon.logo).withoutEngineOnlyFields(usenetSourceSettings.available) }
                        ?: emptyList()
                    Log.d(TAG, "Inline streams from meta: addon=${addon.displayName} videoId=$videoId found=${streams.size}")
                    streams
                }
                else -> emptyList()
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(TAG, "Failed to fetch inline streams from meta for ${addon.displayName}: ${e.message?.redactLinksForLog()}")
            emptyList()
        }
    }

    private fun buildMissingStreamFailure(addon: Addon): StreamAttemptFailure {
        return StreamAttemptFailure(
            addonName = addon.displayName,
            kind = StreamFailureKind.MISSING,
            detail = context.getString(com.nuvio.tv.R.string.stream_error_detail_no_streams_for_id)
        )
    }

    private fun buildAddonFailure(addon: Addon, error: NetworkResult.Error): StreamAttemptFailure {
        if (error.code == 404 || error.message.equals("Not Found", ignoreCase = true)) {
            return buildMissingStreamFailure(addon)
        }
        val normalizedReason = when {
            error.message.contains("Unable to resolve host", ignoreCase = true) ->
                context.getString(com.nuvio.tv.R.string.stream_error_detail_addon_unreachable)
            error.message.contains("Failed to connect", ignoreCase = true) ->
                context.getString(com.nuvio.tv.R.string.stream_error_detail_addon_connection_failed)
            error.message.contains("timeout", ignoreCase = true) ->
                context.getString(com.nuvio.tv.R.string.stream_error_detail_addon_timeout)
            error.message.contains("CLEARTEXT communication", ignoreCase = true) ->
                context.getString(com.nuvio.tv.R.string.stream_error_detail_addon_cleartext_blocked)
            error.message.isBlank() ->
                context.getString(com.nuvio.tv.R.string.stream_error_detail_addon_request_failed)
            else -> error.message.replaceFirstChar { char ->
                if (char.isLowerCase()) char.titlecase() else char.toString()
            }
        }
        val httpSuffix = error.code?.let { " (HTTP $it)" } ?: ""
        return StreamAttemptFailure(
            addonName = addon.displayName,
            kind = StreamFailureKind.REQUEST_FAILED,
            detail = "$normalizedReason$httpSuffix"
        )
    }

    private fun buildAggregateFailureMessage(
        type: String,
        id: String,
        attemptedAddonNames: List<String>,
        failures: List<StreamAttemptFailure>
    ): String? {
        if (attemptedAddonNames.isEmpty()) {
            return context.getString(R.string.error_stream_no_supported_addon, type)
        }

        val triedAddons = attemptedAddonNames.joinToString(", ")
        val missingOnly = failures.isNotEmpty() && failures.all { it.kind == StreamFailureKind.MISSING }
        if (failures.isEmpty() || missingOnly) {
            return context.getString(R.string.error_stream_tried_none, triedAddons, id, type)
        }

        val issueSummary = failures
            .filter { it.kind == StreamFailureKind.REQUEST_FAILED }
            .distinctBy { it.addonName to it.detail }
            .take(3)
            .joinToString("; ") { "${it.addonName}: ${it.detail}" }

        return if (issueSummary.isBlank()) {
            context.getString(R.string.error_stream_tried_generic, triedAddons, id, type)
        } else {
            context.getString(R.string.error_stream_tried_issues, triedAddons, id, type, issueSummary)
        }
    }

    private fun encodePathSegment(value: String): String {
        return URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}

private val FINAL_DEBRID_STATES = setOf(
    com.nuvio.tv.domain.model.StreamDebridCacheState.CACHED,
    com.nuvio.tv.domain.model.StreamDebridCacheState.NOT_CACHED
)

/**
 * One source answering with thousands of streams for a title costs every later step (matching, sorting, drawing) and
 * the memory to hold them twice, for entries nobody scrolls to. Sources list their best first, so the head is kept.
 */
internal const val MAX_STREAMS_PER_SOURCE = 300

internal fun <T> capStreamsPerSource(streams: List<T>, limit: Int = MAX_STREAMS_PER_SOURCE): List<T> =
    if (streams.size > limit) streams.subList(0, limit).toList() else streams

private const val CONTINUE_PLUGIN_SEARCH_MODE = "continuePluginOnly"

/** Only what changes an add-on's stream answers; catalogues and their filter options are left out. */
internal fun streamSourceKeyPart(addon: Addon): String = buildString {
    append(addon.id).append('|').append(addon.baseUrl).append('|').append(addon.version)
    append('|').append(addon.configVersion).append('|').append(addon.name).append('|').append(addon.displayName)
    append('|').append(addon.logo)
    append('|').append(addon.rawTypes.joinToString(","))
    append('|').append(addon.idPrefixes.joinToString(","))
    addon.resources.forEach { resource ->
        append("|r:").append(resource.name).append(':').append(resource.types.joinToString(","))
            .append(':').append(resource.idPrefixes?.joinToString(",").orEmpty())
    }
}

internal data class PrefetchAddonSplit(
    val ask: List<Addon>,
    val skipped: List<Pair<Addon, AddonHealthModel.SkipDecision>>
)

/**
 * Which add-ons a search before Play asks: one in its failure backoff ([AddonHealthModel.speculativeSkip]) is left
 * out, unless that would leave no add-on that serves streams for this title. [anyVideoId] marks a media server title,
 * whose add-ons are all asked once its add-on id is known.
 */
internal fun splitPrefetchAddons(
    addons: List<Addon>,
    type: String,
    videoId: String,
    anyVideoId: Boolean,
    health: Map<String, HealthRecord>,
    nowMs: Long
): PrefetchAddonSplit {
    if (health.isEmpty()) return PrefetchAddonSplit(addons, emptyList())
    val streamAddons = if (anyVideoId) addons else addons.filter { it.supportsStreamResource(type, videoId) }
    val skipped = streamAddons.mapNotNull { addon ->
        val record = health[AddonHealthStore.addonKey(canonicalizeAddonUrl(addon.baseUrl))] ?: return@mapNotNull null
        AddonHealthModel.speculativeSkip(record, nowMs)?.let { addon to it }
    }
    if (skipped.isEmpty() || skipped.size == streamAddons.size) return PrefetchAddonSplit(addons, emptyList())
    val left = skipped.mapTo(HashSet()) { it.first }
    return PrefetchAddonSplit(addons.filterNot { it in left }, skipped)
}

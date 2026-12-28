package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.NuvioEngineConfig
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ConcatenatingMediaSource2
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.TsExtractor
import com.nuvio.tv.NuvioApplication
import com.nuvio.tv.R
import com.nuvio.tv.core.util.findCause
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import com.nuvio.tv.core.network.IPv4FirstDns
import com.nuvio.tv.core.network.NoDelaySocketFactory
import com.nuvio.tv.core.player.RenderTimeSubtitles
import com.nuvio.tv.core.player.VodCacheSizing
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.VodCacheSizeMode
import com.nuvio.tv.ui.screens.player.RedirectHeaders.keepHeadersOnRedirect
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlinx.coroutines.withContext
import java.io.File
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal class PlayerMediaSourceFactory(
    private val context: Context,
    /** A media server's stream (Silo, Jellyfin, Emby): read with one request at a time. */
    private val isMediaServerUrl: (String) -> Boolean = { false }
) {
    private var customExtractorsFactory: ExtractorsFactory? = null
    private var customSubtitleParserFactory: SubtitleParser.Factory? = null
    // Blu-ray clips use their own extractors instead of customExtractorsFactory; this lets the
    // player wrap them too, given the stream url.
    @Volatile private var bdavExtractorsWrapper: ((ExtractorsFactory, String) -> ExtractorsFactory)? = null
    private val plainTransportStreamUrls: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val lpcmOnlyClipUrls: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val loadErrorHandlingPolicy = PlayerLoadErrorHandlingPolicy()
    private val playbackStart = NewPlaybackGate()

    @Volatile private var currentVodCacheUrl: String? = null
    @Volatile private var currentVodCacheResolvedUrl: String? = null
    @Volatile private var currentVodCacheActive: Boolean = false
    @Volatile private var preparedVodCacheUrl: String? = null
    private val vodCacheBypassUrls: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    val isVodCacheActive: Boolean get() = currentVodCacheActive

    /** Plays the current stream straight from the network until another stream starts, and drops what the cache holds for it. */
    fun bypassVodCacheForCurrentStream(cacheKey: String?) {
        val url = currentVodCacheUrl ?: return
        vodCacheBypassUrls.add(url)
        val cache = sharedSimpleCache ?: return
        val keys = listOfNotNull(cacheKey?.takeIf { it.isNotBlank() }, url).distinct()
        vodCacheMaintenanceScope.launch { keys.forEach { removeResourceQuietly(cache, it) } }
    }

    // Called on a loader thread with the url a progressive stream opened at after a redirect.
    @Volatile var onStreamRedirected: ((requestedUrl: String, resolvedUrl: String) -> Unit)? = null

    // Takes the caller's context because this factory only holds the application one, which ignores the in-app language.
    fun vodCacheStateLabel(context: Context): String = when {
        currentVodCacheActive ->
            context.getString(R.string.diag_value_disk_cache_on, formatCacheBytes(configuredVodCacheMaxBytes))
        isVodCacheDisabled -> context.getString(R.string.diag_value_disk_cache_unavailable)
        vodCacheEnabled -> context.getString(R.string.diag_value_disk_cache_not_used)
        else -> context.getString(R.string.diag_value_off)
    }

    // Distinguishes an empty cache from one holding data the seek did not read.
    suspend fun vodCacheBytesForKey(cacheKey: String?, url: String?): Long {
        val key = cacheKey?.takeIf { it.isNotBlank() }
            ?: url?.takeIf { it.isNotBlank() }
            ?: return -1L
        val cache = sharedSimpleCache ?: return -1L
        return withContext(Dispatchers.IO) {
            try {
                cache.getCachedSpans(key).sumOf { it.length }
            } catch (e: Exception) {
                -1L
            }
        }
    }

    /** Opening the cache scans its folder and holds the cache lock meanwhile, so it never runs on the caller's thread. */
    fun warmVodCache() {
        if (!ENABLE_VOD_CACHE || !vodCacheEnabled || isVodCacheDisabled || sharedSimpleCache != null) return
        if (!vodCacheWarmStarted.compareAndSet(false, true)) return
        vodCacheMaintenanceScope.launch {
            val maxBytes = resolveVodCacheMaxBytes()
            val opened = maxBytes > 0L && obtainVodCache(context, maxBytes) != null
            if (!opened) vodCacheWarmStarted.set(false)
        }
    }

    /**
     * Opens the cache and checks this title's stored length on a background thread. createMediaSource only uses a
     * cache prepared here for the same url, and streams direct otherwise, also when the open takes too long.
     */
    suspend fun prepareVodCache(
        url: String,
        cacheKey: String?,
        knownContentLength: Long?,
        filename: String? = null,
        responseHeaders: Map<String, String> = emptyMap(),
        mimeTypeOverride: String? = null
    ) {
        preparedVodCacheUrl = null
        val mimeType = mimeTypeOverride ?: inferMimeType(url, filename, responseHeaders)
        val wanted = shouldPrepareVodCache(
            enabled = ENABLE_VOD_CACHE && vodCacheEnabled,
            disabled = isVodCacheDisabled,
            adaptive = mimeType == MimeTypes.APPLICATION_M3U8 || mimeType == MimeTypes.APPLICATION_MPD,
            bypassed = url in vodCacheBypassUrls,
            url = url
        )
        if (!wanted) return
        val opening = vodCacheMaintenanceScope.async {
            // Size the cache only when used; 0 means not enough free space (stream direct).
            val maxBytes = resolveVodCacheMaxBytes()
            if (maxBytes <= 0L) return@async false
            val cache = obtainVodCache(context, maxBytes) ?: return@async false
            dropShortStoredLength(cache, cacheKey?.takeIf { it.isNotBlank() } ?: url, knownContentLength)
            true
        }
        when (awaitOrNull(VOD_CACHE_PREPARE_TIMEOUT_MS, opening)) {
            true -> preparedVodCacheUrl = url
            null -> Log.w(LOG_TAG, "VOD_CACHE: not open after ${VOD_CACHE_PREPARE_TIMEOUT_MS}ms, streaming direct")
            false -> Unit
        }
    }

    fun vodCacheStatsLabel(context: Context): String = if (configuredVodCacheMaxBytes <= 0L) {
        "-"
    } else {
        context.getString(
            R.string.diag_value_disk_cache_usage,
            formatCacheBytes(vodCacheBytesReadFromCache.get()),
            formatCacheBytes(vodCacheBytesRemoved.get())
        )
    }
    private val parallelStartupPrefetchUnlocked = AtomicBoolean(true)

    internal var earlyFetchUrl: String? = null

    /** At the first picture, not when loading starts: until then the player and the frame rate check read them. */
    fun releaseEarlyFetch() {
        earlyFetchUrl?.let(PrefetchWindowStore::release)
        earlyFetchUrl = null
    }

    fun unlockStartupPrefetch() {
        parallelStartupPrefetchUnlocked.set(true)
    }

    var useParallelConnections: Boolean = PlayerSettings.DEFAULT_USE_PARALLEL_CONNECTIONS
    var customNetworkEnabled: Boolean = false
    var autoSpeedupEnabled: Boolean = true
    var parallelConnectionCount: Int = PlayerSettings.DEFAULT_PARALLEL_CONNECTION_COUNT
    var parallelChunkSizeKb: Int = PlayerSettings.DEFAULT_PARALLEL_CHUNK_SIZE_KB
    // Gated by the parallel network toggle because its only use is the native memory argument to
    // the chunk data source, which nothing else builds.
    var nuvioPerformanceModeEnabled: Boolean = PlayerSettings.DEFAULT_NUVIO_PERFORMANCE_MODE_ENABLED

    // The engine runs off the setting whether or not the parallel gate above passed, so the log
    // reports this rather than the gated flag.
    var nativeEngineEnabled: Boolean = PlayerSettings.DEFAULT_NUVIO_PERFORMANCE_MODE_ENABLED

    // Reported only: both decide which target the helper hands the load control, so a log without
    // them cannot say why a run used the size it did.
    var bufferEngineEnabled: Boolean = false
    var bufferBudgetManaged: Boolean = PlayerSettings.DEFAULT_BUFFER_BUDGET_MANAGED

    /**
     * How many chunks ParallelRangeDataSource may keep in flight ahead of the read
     * cursor. A window of connections+1 leaves only 1-2 effective downloads on a
     * remux; a deeper window keeps the connections saturated, and ExoPlayer's load
     * control throttles by gating reads once its SampleQueue is full.
     *
     * The chunk pool is native memory, so the budget is getSafeNativeMemoryLimitMb,
     * not MemoryBudget.budgetMb. The window is that budget minus the SampleQueue's
     * target-buffer bytes, divided by chunk size, clamped to
     * [2*connections, connections*4].
     */
    private fun computePrefetchDepthChunks(
        connections: Int,
        chunkBytes: Long,
        mp4SessionMode: Boolean
    ): Int {
        // MP4 session mode is deliberately single-connection; leave its 1+1 behaviour.
        if (mp4SessionMode || !nuvioPerformanceModeEnabled) return connections + 1
        val chunkMb = (chunkBytes / (1024L * 1024L)).toInt().coerceAtLeast(1)
        // The same rule sizes the settings estimate and the network speed test.
        return NuvioExoPlayerPerformanceHelper.currentDownloadWindow(nuvioPerformanceModeEnabled, context)
            .prefetchDepth(connections, chunkMb)
    }
    var vodCacheEnabled: Boolean = PlayerSettings.DEFAULT_VOD_CACHE_ENABLED
    var vodCacheSizeMode: VodCacheSizeMode = PlayerSettings.DEFAULT_VOD_CACHE_SIZE_MODE
    var vodCacheSizeMb: Int = PlayerSettings.DEFAULT_VOD_CACHE_SIZE_MB

    // OkHttp client used only by the opt-in parallel-connections path.
    // Not named playbackHttpClient so it does not shadow
    // PlayerPlaybackNetworking.playbackHttpClient inside this file.
    // Many piece sockets at once: each keeps the kernel's own window, so they cannot pile up big receive buffers.
    private val chunkSessionHttpClient by lazy {
        val http1Client = PlayerPlaybackNetworking.playbackHttpClient.newBuilder()
            .socketFactory(NoDelaySocketFactory)
            .cookieJar(NuvioApplication.extensionCookieJar)
            .let { NuvioExoPlayerPerformanceHelper.applyNetworkOptimizations(it) }
            .let(::withChunkSessionTimeouts)
            .build()
        PlayerPlaybackNetworking.withHttp2On426Fallback(http1Client)
    }

    private val chunkSessionSlowStartHttpClient by lazy {
        chunkSessionHttpClient.newBuilder()
            .readTimeout(SlowStartServer.FIRST_DATA_WAIT_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    private fun chunkSessionClient(url: String): okhttp3.OkHttpClient =
        if (SlowStartServer.matches(url)) chunkSessionSlowStartHttpClient else chunkSessionHttpClient

    /** Connections playback opens to [url]. */
    fun playbackConnections(url: String?): Int {
        val mediaServer = url != null && isMediaServerUrl(url)
        val deviceFile = url != null && isDeviceFile(url)
        return if (usesParallelConnections(useParallelConnections, mediaServer, deviceFile)) parallelConnectionCount else 1
    }

    fun configureSubtitleParsing(
        extractorsFactory: ExtractorsFactory?,
        subtitleParserFactory: SubtitleParser.Factory?
    ) {
        customExtractorsFactory = extractorsFactory
        customSubtitleParserFactory = subtitleParserFactory
    }

    fun configureBdavExtractorsWrapper(wrapper: ((ExtractorsFactory, String) -> ExtractorsFactory)?) {
        bdavExtractorsWrapper = wrapper
    }

    private fun wrapBdavExtractors(factory: ExtractorsFactory, url: String): ExtractorsFactory =
        bdavExtractorsWrapper?.invoke(factory, url) ?: factory

    /** A Blu-ray stream whose lossless sound is LPCM only, found once its clip's track list is read. */
    fun isLpcmOnlyClip(url: String): Boolean = url in lpcmOnlyClipUrls

    /** True the first time a link named like a Blu-ray clip is found to hold plain 188-byte packets. */
    fun markPlainTransportStream(url: String, filename: String?): Boolean =
        BlurayPlaylistResolver.isLikelyBdavM2tsName(url, filename) && plainTransportStreamUrls.add(url)

    /**
     * The chunk-session shape for one stream -- resolved mime, whether the
     * chunk-session source engages at all, and the connection/chunk geometry.
     *
     * Shared so the chunk-0 pre-start path derives it through exactly the same
     * code createMediaSource does. The companion session store keys on the request
     * URI *and* the chunk size, so a second derivation that drifted by even one
     * branch would create a session the player then declines to adopt -- silently
     * paying for a chunk nobody reads. One function, two callers, no drift.
     */
    private data class ChunkSessionShape(
        val resolvedMimeType: String?,
        val isHls: Boolean,
        val isDash: Boolean,
        val mp4SessionMode: Boolean,
        val useChunkSessionSource: Boolean,
        val effectiveConnections: Int,
        val effectiveChunkBytes: Long
    )

    private fun resolveChunkSessionShape(
        url: String,
        filename: String?,
        responseHeaders: Map<String, String>,
        mimeTypeOverride: String?
    ): ChunkSessionShape {
        val resolvedMimeType = mimeTypeOverride ?: inferMimeType(
            url = url,
            filename = filename,
            responseHeaders = responseHeaders
        )
        val isHls = resolvedMimeType == MimeTypes.APPLICATION_M3U8
        val isDash = resolvedMimeType == MimeTypes.APPLICATION_MPD
        val mediaServer = isMediaServerUrl(url)
        // The Usenet engine owns its own connections and read-ahead; a second layer here would make it
        // fetch articles at other positions.
        val nativeUsenet = com.nuvio.tv.core.usenet.UsenetSidecar.isSessionUrl(url)
        val parallel = !nativeUsenet && usesParallelConnections(useParallelConnections, mediaServer, isDeviceFile(url))
        val mp4SessionMode = !nativeUsenet &&
            usesMp4Session(parallel, mediaServer, isHls || isDash, resolvedMimeType, url)
        val useChunkSessionSource = (parallel || mp4SessionMode) && !isHls && !isDash
        return ChunkSessionShape(
            resolvedMimeType = resolvedMimeType,
            isHls = isHls,
            isDash = isDash,
            mp4SessionMode = mp4SessionMode,
            useChunkSessionSource = useChunkSessionSource,
            effectiveConnections = if (mp4SessionMode) 1 else parallelConnectionCount,
            effectiveChunkBytes =
                if (mp4SessionMode) MP4_SESSION_CHUNK_BYTES else parallelChunkSizeKb.toLong() * 1024L
        )
    }

    /**
     * Schedules chunk 0 for [url] before the player is built. No-op unless the
     * chunk-session source would actually engage for this stream, and no-op in MP4
     * session mode -- that shape depends on the resolved mime type, which is firmer
     * at createMediaSource time than it is here, and a geometry mismatch costs a
     * wasted chunk. Safe to call more than once for the same URL.
     */
    fun prestartChunk0(
        url: String,
        headers: Map<String, String>,
        filename: String? = null,
        responseHeaders: Map<String, String> = emptyMap(),
        mimeTypeOverride: String? = null
    ) {
        val shape = resolveChunkSessionShape(
            url = url,
            filename = filename,
            responseHeaders = responseHeaders,
            mimeTypeOverride = mimeTypeOverride
        )
        notePlaybackStart(url)
        if (!shape.useChunkSessionSource || shape.mp4SessionMode) return
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
        val sanitizedHeaders = sanitizeHeaders(headers)
        val okHttpFactory = OkHttpDataSource.Factory(PieceCallFactory(chunkSessionClient(url))).apply {
            setDefaultRequestProperties(sanitizedHeaders)
            if (sanitizedHeaders.none { it.key.equals("User-Agent", ignoreCase = true) }) {
                setUserAgent(DEFAULT_USER_AGENT)
            }
        }
        ParallelRangeDataSource.Factory(
            okHttpFactory,
            shape.effectiveConnections,
            shape.effectiveChunkBytes,
            defaultRequestHeaders = sanitizedHeaders,
            useNativeMemory = nuvioPerformanceModeEnabled,
            prefetchDepthChunks = computePrefetchDepthChunks(
                shape.effectiveConnections,
                shape.effectiveChunkBytes,
                shape.mp4SessionMode
            )
        ).prestartChunk0(uri)
    }

    fun createMediaSource(
        context: Context,
        url: String,
        headers: Map<String, String>,
        subtitleConfigurations: List<MediaItem.SubtitleConfiguration> = emptyList(),
        subtitleRoutes: Map<String, SubtitleRoute> = emptyMap(),
        filename: String? = null,
        responseHeaders: Map<String, String> = emptyMap(),
        mimeTypeOverride: String? = null,
        audioDelayUsProvider: (() -> Long)? = null,
        mediaMetadata: androidx.media3.common.MediaMetadata? = null,
        cacheKey: String? = null,
        bluray: BlurayPlaylistResolver.RemoteLayout? = null,
        clearKeys: String? = null
    ): MediaSource {
        notePlaybackStart(url)
        val sanitizedHeaders = sanitizeHeaders(headers)
        // A Blu-ray folder plays its feature playlist, clip by clip.
        val playlist = (bluray as? BlurayPlaylistResolver.RemoteLayout.Playlist)?.let { it.segmentUrls to it.durationsMs }
            ?: BlurayPlaylistResolver.takeIf { BlurayPlaylistResolver.READ_IN_EXOPLAYER }?.resolve(url)
                ?.let { local -> local.segments.map { Uri.fromFile(it).toString() } to local.durationsMs }
        if (playlist != null) {
            return wrapAudioDelay(
                mediaSource = createBlurayPlaylistSource(
                    segmentUrls = playlist.first,
                    durationsMs = playlist.second,
                    // A local engine can wait on its own sources before a clip's first byte: the
                    // loopback read timeout, as for a single clip.
                    dataSourceFactory = DefaultDataSource.Factory(
                        context,
                        PlayerPlaybackNetworking.createHttpDataSourceFactory(
                            sanitizedHeaders,
                            useLongReadTimeout = isLoopbackUrl(url)
                        )
                    ),
                    subtitleConfigurations = subtitleConfigurations,
                    subtitleRoutes = subtitleRoutes,
                    url = url,
                    headers = headers
                ),
                audioDelayUsProvider = audioDelayUsProvider
            )
        }

        val chunkSessionShape = resolveChunkSessionShape(
            url = url,
            filename = filename,
            responseHeaders = responseHeaders,
            mimeTypeOverride = mimeTypeOverride
        )
        val resolvedMimeType = chunkSessionShape.resolvedMimeType
        val isHls = chunkSessionShape.isHls
        val isDash = chunkSessionShape.isDash
        val slowStart = SlowStartServer.matches(url)
        // DefaultDataSource stays in front so data: manifests resolve; loopback engines serve
        // adaptive manifests slowly, so they get the long read timeout as well.
        val httpDataSourceFactory = if (isHls || isDash) {
            val adaptiveFactory = DefaultDataSource.Factory(
                context,
                PlayerPlaybackNetworking.createHttpDataSourceFactory(
                    sanitizedHeaders,
                    useLongReadTimeout = isLoopbackUrl(url),
                    slowStart = slowStart
                )
            )
            if (isHls) HlsParameterSetInitDataSource.Factory(adaptiveFactory) else adaptiveFactory
        } else {
            RangeContinuationDataSource.Factory(
                PlayerPlaybackNetworking.createDataSourceFactory(context, sanitizedHeaders, slowStart = slowStart)
            )
        }

        val mediaItemBuilder = MediaItem.Builder().setUri(url)
        resolvedMimeType?.let(mediaItemBuilder::setMimeType)
        filename?.takeIf { it.isNotBlank() }?.let(mediaItemBuilder::setMediaId)
        // Adaptive sources index their own segments, so a custom key only applies to progressive.
        if (!isHls && !isDash) {
            cacheKey?.takeIf { it.isNotBlank() }?.let(mediaItemBuilder::setCustomCacheKey)
        }
        mediaMetadata?.let(mediaItemBuilder::setMediaMetadata)

        if (subtitleConfigurations.isNotEmpty()) {
            mediaItemBuilder.setSubtitleConfigurations(subtitleConfigurations)
        }

        val mediaItem = mediaItemBuilder.build()
        val drmSessionManager = clearKeys?.let { keys ->
            Log.i(LOG_TAG, "DRM: ClearKey with ${keys.count { it == ',' } + 1} key(s)")
            ClearKeyDrmSessionManager(keys)
        }

        val parallelCount =
            if (usesParallelConnections(useParallelConnections, isMediaServerUrl(url), isDeviceFile(url))) parallelConnectionCount else 0
        PlayerMemoryReporter.logWithSnapshot(
            "PlayerMediaSource",
            "PLAYBACK_CONFIG: native=$nativeEngineEnabled " +
                "customBuffers=$bufferEngineEnabled budgetManaged=$bufferBudgetManaged " +
                "minBufferMs=${NuvioExoPlayerPerformanceHelper.minBufferMs} " +
                "maxBufferMs=${NuvioExoPlayerPerformanceHelper.maxBufferMs} " +
                "backBufferMs=${NuvioExoPlayerPerformanceHelper.backBufferMs} " +
                "targetMb=${NuvioExoPlayerPerformanceHelper.targetBufferSizeMb} " +
                "safeNativeMb=${NuvioExoPlayerPerformanceHelper.getSafeNativeMemoryLimitMb(context)} " +
                "parallel=$parallelCount chunkKb=$parallelChunkSizeKb auto=$autoSpeedupEnabled ",
            context
        )
        PlayerMemoryReporter.startSampling(context)
        // 1. Chunk-session source: parallel connections (opt-in), or MP4 session
        // mode. Non-faststart / poorly interleaved MP4s force scatter reads, and
        // ExoPlayer recreates the data source on every seek; the session-owned
        // chunks in ParallelRangeDataSource are what survive that boundary.
        // Progressive MP4 engages the session source even with parallel off,
        // pinned to a single connection and an 8 MB chunk, which holds
        // request concurrency and retained memory at plain-path levels (earned
        // prefetch caps lookahead at two chunks; side cursors fetch only the
        // chunk they touch).
        val mp4SessionMode = chunkSessionShape.mp4SessionMode
        val useChunkSessionSource = chunkSessionShape.useChunkSessionSource
        parallelStartupPrefetchUnlocked.set(!useChunkSessionSource)
        val earlyFetch = EarlyFetchDataSource.applies(
            on = EarlyFetchDataSource.isOn(),
            loopback = isLoopbackUrl(url) || isDeviceFile(url),
            mediaServer = isMediaServerUrl(url),
            slowStart = slowStart,
            adaptive = isHls || isDash
        )
        earlyFetchUrl = url.takeIf { earlyFetch && !useChunkSessionSource }
        val networkProgressiveFactory: DataSource.Factory = if (useChunkSessionSource) {
            if (mp4SessionMode) {
                Log.i(
                    "PlayerMediaSourceFactory",
                    "MP4_SESSION engaged: single-connection chunk session " +
                        "(${MP4_SESSION_CHUNK_BYTES / (1024L * 1024L)} MB chunks) " +
                        "for progressive MP4 with parallel connections off"
                )
            }
            val okHttpFactory = OkHttpDataSource.Factory(PieceCallFactory(chunkSessionClient(url))).apply {
                setDefaultRequestProperties(sanitizedHeaders)
                if (sanitizedHeaders.none { it.key.equals("User-Agent", ignoreCase = true) }) {
                    setUserAgent(DEFAULT_USER_AGENT)
                }
            }
            run {
                val effectiveConnections = chunkSessionShape.effectiveConnections
                val effectiveChunkBytes = chunkSessionShape.effectiveChunkBytes
                ParallelRangeDataSource.Factory(
                    okHttpFactory,
                    effectiveConnections,
                    effectiveChunkBytes,
                    defaultRequestHeaders = sanitizedHeaders,
                    useNativeMemory = nuvioPerformanceModeEnabled,
                    prefetchDepthChunks = computePrefetchDepthChunks(
                        effectiveConnections,
                        effectiveChunkBytes,
                        mp4SessionMode
                    ),
                    shouldAllowBackgroundPrefetch = { true },
                    // MP4 session mode keeps whole-chunk retention: its
                    // scatter-read cursors revisit regions, and a retained chunk
                    // makes every repeat visit free.
                    allowContinuationReopen = !mp4SessionMode,
                    onResolvedUri = { resolved -> currentVodCacheResolvedUrl = resolved?.toString() }
                )
            }
        } else if (isLoopbackUrl(url)) {
            PlayerPlaybackNetworking.createHttpDataSourceFactory(sanitizedHeaders, useLongReadTimeout = true)
        } else if (usesAutoSpeedup(
                enabled = autoSpeedupEnabled,
                customNetwork = customNetworkEnabled,
                mediaServer = isMediaServerUrl(url),
                adaptive = isHls || isDash,
                slowStart = SlowStartServer.matches(url),
                deviceFile = isDeviceFile(url)
            )
        ) {
            val single = if (earlyFetch) {
                earlyFetchFactory(url, httpDataSourceFactory, sanitizedHeaders, AutoSpeedup::onFirstByte)
            } else {
                LedgerDataSourceFactory(httpDataSourceFactory)
            }
            autoSpeedupFactory(context, url, single, sanitizedHeaders)
        } else if (earlyFetch) {
            earlyFetchFactory(url, httpDataSourceFactory, sanitizedHeaders)
        } else if (!isHls && !isDash && RedirectPinningDataSource.isHttpUrl(url)) {
            LedgerDataSourceFactory(
                RedirectPinningDataSource.Factory(
                    upstream = httpDataSourceFactory,
                    requestedUrl = url,
                    requestHeaders = sanitizedHeaders
                )
            )
        } else {
            LedgerDataSourceFactory(httpDataSourceFactory)
        }
        if (networkProgressiveFactory !is AutoSpeedupDataSource.Factory) AutoSpeedup.end()
        when {
            useChunkSessionSource -> PlaybackLanes.useManual(
                chunkSessionShape.effectiveConnections,
                chunkSessionShape.effectiveChunkBytes
            )
            networkProgressiveFactory is AutoSpeedupDataSource.Factory -> PlaybackLanes.useAuto()
            else -> PlaybackLanes.clear()
        }
        val progressiveUpstreamFactory: DataSource.Factory =
            RedirectReportingDataSource.Factory(networkProgressiveFactory, url) { resolvedUrl ->
                onStreamRedirected?.invoke(url, resolvedUrl)
            }

        // 2. VOD disk cache (opt-in).
        val useVodCache = ENABLE_VOD_CACHE && vodCacheEnabled && !isHls && !isDash && shouldUseVodCache(url) &&
            url !in vodCacheBypassUrls
        // A playback started inside the delay window would have its own data swept out from under it.
        pendingEvictionJob?.cancel()
        pendingEvictionJob = null
        currentVodCacheUrl = url
        currentVodCacheResolvedUrl = null
        vodCacheEvictor?.resetTrimAnchor()
        val readyCache = sharedSimpleCache?.takeIf {
            usesPreparedVodCache(useVodCache, isVodCacheDisabled, preparedVodCacheUrl, url)
        }
        val cachedProgressiveFactory: DataSource.Factory = if (readyCache != null) {
            currentVodCacheActive = true
            buildVodCacheDataSourceFactory(progressiveUpstreamFactory, readyCache)
        } else {
            currentVodCacheActive = false
            if (useVodCache) warmVodCache()
            progressiveUpstreamFactory
        }
        // The buffer only pays off against the cache's per-call cost, so a direct stream keeps its original chain.
        val progressiveFactory: DataSource.Factory = if (currentVodCacheActive) {
            DataSource.Factory { BufferedReadDataSource(cachedProgressiveFactory.createDataSource()) }
        } else {
            cachedProgressiveFactory
        }
        // BUFFER_NETWORK reports the setting before this runs, so report what the stream actually got.
        val cacheEnabled = vodCacheEnabled
        val cacheActive = currentVodCacheActive
        val cacheWanted = useVodCache
        vodCacheMaintenanceScope.launch {
            Log.i(
                LOG_TAG,
                "VOD_CACHE: enabled=$cacheEnabled active=$cacheActive " +
                    (if (cacheWanted && !cacheActive) "notPrepared=true " else "") +
                    "requestedCap=${if (cacheActive) configuredVodCacheMaxBytes / (1024L * 1024L) else 0L}MB " +
                    "stats=${vodCacheStatsSnapshot()}"
            )
        }

        // Blu-ray clips (BDAV) put a 4-byte header before every 188-byte TS packet, which
        // TsExtractor cannot read. Strip it above the cache, which keeps the source's offsets.
        val bdav = BlurayPlaylistResolver.READ_IN_EXOPLAYER && !isHls && !isDash && url !in plainTransportStreamUrls &&
            (bluray == BlurayPlaylistResolver.RemoteLayout.BdavClip ||
                BlurayPlaylistResolver.isLikelyBdavM2tsName(url, filename))
        val extractorsFactory = if (bdav) {
            // The clip's CLPI is a second file: read it on its own connection, not through the film's chunk session.
            val clipInfoSource = DefaultDataSource.Factory(
                context,
                PlayerPlaybackNetworking.createHttpDataSourceFactory(
                    sanitizedHeaders,
                    useLongReadTimeout = isLoopbackUrl(url)
                )
            )
            wrapBdavExtractors(createBdavExtractorsFactory(clipInfoSource, url), url)
        } else {
            customExtractorsFactory ?: DefaultExtractorsFactory()
        }
        // MediaItem subtitle tracks load through this factory too; route addon subtitles through the
        // subtitle download path so they don't inherit the stream's headers and client.
        val transferSession = PlaybackByteCounter.beginSource(url, when {
            isHls || isDash -> PlaybackTransferCoverage.UNAVAILABLE
            useChunkSessionSource -> PlaybackTransferCoverage.CHUNKED_PARTIAL
            else -> PlaybackTransferCoverage.PROGRESSIVE
        })
        val countedMediaFactory = CountingDataSourceFactory(progressiveFactory, transferSession)
        val mediaDataFactory: DataSource.Factory =
            if (bdav) {
                BdavM2tsDataSourceFactory(countedMediaFactory, subtitleUris(subtitleConfigurations))
            } else {
                countedMediaFactory
            }
        val defaultSourceFactory = if (subtitleConfigurations.isNotEmpty()) {
            SubtitleRoutingDataSourceFactory(mediaDataFactory, url, headers, subtitleRoutes)
        } else {
            mediaDataFactory
        }
        // Media-only listeners belong to this source. Adaptive instrumentation remains unavailable;
        // chunk prestart/retained-session coverage is explicitly partial until reconciled.
        val indexJumpSourceFactory = IndexJumpDeadlineDataSource.deadlineMsFor(url)
            ?.let { IndexJumpDeadlineDataSource.Factory(defaultSourceFactory, it) }
            ?: defaultSourceFactory
        val defaultFactory = DefaultMediaSourceFactory(
            LoggingDataSourceFactory(indexJumpSourceFactory, "PMSF"),
            extractorsFactory
        ).apply {
            setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
            customSubtitleParserFactory?.let { parserFactory ->
                setSubtitleParserFactory(parserFactory)
            }
            drmSessionManager?.let { manager -> setDrmSessionManagerProvider { manager } }
        }
        val forceDefaultFactory = customExtractorsFactory != null || customSubtitleParserFactory != null

        // Sidecar subtitles are more reliable through DefaultMediaSourceFactory.
        if (subtitleConfigurations.isNotEmpty()) {
            return wrapAudioDelay(
                mediaSource = defaultFactory.createMediaSource(mediaItem),
                audioDelayUsProvider = audioDelayUsProvider
            )
        }

        val mediaSource = when {
            isHls && !forceDefaultFactory -> HlsMediaSource.Factory(httpDataSourceFactory)
                .setExtractorFactory(EmbeddedTextTap.hls(androidx.media3.exoplayer.hls.HlsExtractorFactory.DEFAULT))
                .setAllowChunklessPreparation(true)
                .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
                .apply { drmSessionManager?.let { manager -> setDrmSessionManagerProvider { manager } } }
                .createMediaSource(mediaItem)
            isDash && !forceDefaultFactory -> DashMediaSource.Factory(httpDataSourceFactory)
                .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
                .apply { drmSessionManager?.let { manager -> setDrmSessionManagerProvider { manager } } }
                .createMediaSource(mediaItem)
            else -> defaultFactory.createMediaSource(mediaItem)
        }
        return wrapAudioDelay(mediaSource = mediaSource, audioDelayUsProvider = audioDelayUsProvider)
    }

    /** Rebuilds of the same stream (a subtitle added, a retry) keep the clamp: it still describes this server. */
    private fun notePlaybackStart(url: String) {
        if (playbackStart.isNew(url)) {
            ParallelRangeDataSource.resetRateLimitMirrors()
            vodCacheBypassUrls.clear()
        }
    }

    // A lone extractor is used without a look at the data. With a second one the stripped stream is checked for
    // transport stream packets first, so a file that is not a Blu-ray clip is refused instead of read as noise.
    private fun createBdavExtractorsFactory(clipInfoSource: DataSource.Factory, streamUrl: String): ExtractorsFactory = object : ExtractorsFactory {
        override fun createExtractors(): Array<Extractor> = arrayOf(createBdavTsExtractor(streamUrl), NoMatchExtractor())

        // Called on the loading thread, once per clip, so the CLPI read stays off the main thread.
        override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> {
            val info = BlurayClipInfo.info(uri, clipInfoSource)
            val extractor = createBdavTsExtractor(streamUrl)
            return arrayOf(
                if (info.isEmpty) extractor else BlurayClipInfo.ClipInfoExtractor(extractor, info),
                NoMatchExtractor()
            )
        }
    }

    private class NoMatchExtractor : Extractor {
        override fun sniff(input: ExtractorInput): Boolean = false
        override fun init(output: ExtractorOutput) = Unit
        override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int = Extractor.RESULT_END_OF_INPUT
        override fun seek(position: Long, timeUs: Long) = Unit
        override fun release() = Unit
    }

    private fun subtitleUris(configurations: List<MediaItem.SubtitleConfiguration>): Set<String> =
        configurations.mapTo(HashSet()) { it.uri.toString() }

    private fun createBdavTsExtractor(streamUrl: String): Extractor {
        // Blu-ray carries DTS and TrueHD on HDMV stream types; splice info sections crash SpliceInfoDecoder.
        // Blu-ray H.264 clips also commonly use Open-GOP non-IDR I-slices (with recovery_point SEI)
        // after frame 0; without FLAG_ALLOW_NON_IDR_KEYFRAMES, H264Reader emits no keyframes after t=0,
        // breaking in-buffer seeks, audio track switches, and post-seek video recovery.
        val payloadReaders = BdavTsPayloadReaderFactory.withDefaults(BDAV_TS_PAYLOAD_READER_FLAGS)
        // Subtitle samples are parsed into cues here, except the disc's PGS: it reaches the text
        // renderer raw, so only the selected track is decoded.
        val extractor = TsExtractor(
            TsExtractor.MODE_SINGLE_PMT,
            /* extractorFlags= */ 0,
            RenderTimeSubtitles.extractionParsers(DefaultSubtitleParserFactory(), autoSyncObservesText = true),
            TimestampAdjuster(0),
            payloadReaders,
            BDAV_TIMESTAMP_SEARCH_BYTES
        )
        return BdavTrackListExtractor(extractor) {
            if (payloadReaders.lpcmIsOnlyLossless) lpcmOnlyClipUrls.add(streamUrl)
        }
    }

    /** Tells [onTracksEnded] when the clip's PMT has been read, so every stream type is known. */
    private class BdavTrackListExtractor(
        private val delegate: Extractor,
        private val onTracksEnded: () -> Unit
    ) : Extractor by delegate {
        override fun init(output: ExtractorOutput) = delegate.init(object : ExtractorOutput by output {
            override fun endTracks() {
                onTracksEnded()
                output.endTracks()
            }
        })

        override fun getUnderlyingImplementation(): Extractor = delegate.underlyingImplementation
    }

    /** One timeline over the playlist's clips, so the seek bar covers the whole feature. */
    private fun createBlurayPlaylistSource(
        segmentUrls: List<String>,
        durationsMs: List<Long>,
        dataSourceFactory: DataSource.Factory,
        subtitleConfigurations: List<MediaItem.SubtitleConfiguration>,
        subtitleRoutes: Map<String, SubtitleRoute>,
        url: String,
        headers: Map<String, String>
    ): MediaSource {
        // Each clip's timestamps start again at zero, so only a one-clip playlist matches the
        // stream's timeline.
        val clipExtractors = createBdavExtractorsFactory(dataSourceFactory, url).let { factory ->
            if (segmentUrls.size == 1) wrapBdavExtractors(factory, url) else factory
        }
        val withSubtitles = segmentUrls.size == 1 && subtitleConfigurations.isNotEmpty()
        // Sidecar subtitles load through the clip's factory: they keep their own route and headers and their bytes.
        val clipDataFactory: DataSource.Factory = if (withSubtitles) {
            SubtitleRoutingDataSourceFactory(
                BdavM2tsDataSourceFactory(dataSourceFactory, subtitleUris(subtitleConfigurations)),
                url,
                headers,
                subtitleRoutes
            )
        } else {
            BdavM2tsDataSourceFactory(dataSourceFactory)
        }
        val clipFactory = DefaultMediaSourceFactory(clipDataFactory, clipExtractors)
            .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        val builder = ConcatenatingMediaSource2.Builder()
        segmentUrls.forEachIndexed { index, segmentUrl ->
            val clip = MediaItem.Builder().setUri(segmentUrl).setMimeType(MimeTypes.VIDEO_MP2T)
            // Sidecar subtitles have one timeline; with several clips they would restart at each one.
            if (segmentUrls.size == 1) clip.setSubtitleConfigurations(subtitleConfigurations)
            // A progressive clip needs a placeholder duration until it is prepared: the playlist's.
            val placeholderMs = durationsMs.getOrNull(index)?.takeIf { it > 0 } ?: PLAYLIST_CLIP_PLACEHOLDER_MS
            builder.add(clipFactory.createMediaSource(clip.build()), placeholderMs)
        }
        return builder.build()
    }

    fun shutdown() {
        // Free any chunk buffers retained across seek reopens so native
        // allocations never outlive the player.
        AutoSpeedup.end()
        ParallelRangeDataSource.handOffRetainedSession()
    }

    private fun earlyFetchFactory(
        url: String,
        http: DataSource.Factory,
        headers: Map<String, String>,
        onServerOpened: (Long) -> Unit = {}
    ): DataSource.Factory {
        val pinning = RedirectPinningDataSource.Factory(http, url, headers, askOnceWhenLimited = true)
        return EarlyFetchDataSource.Factory(
            upstream = LedgerDataSourceFactory(pinning),
            requestHeaders = headers,
            onHeld = { held ->
                held.servedFrom?.let(pinning::startAt)
                EarlyFetchDataSource.noteEarlyAnswer(held, PlaybackConnectionEvents.refusals)
            },
            onServerOpened = onServerOpened,
            join = if (EarlyFetchDataSource.joins()) PlayerPlaybackNetworking::joinPrewarm else null
        )
    }

    private fun autoSpeedupFactory(
        context: Context,
        url: String,
        single: DataSource.Factory,
        headers: Map<String, String>
    ): DataSource.Factory {
        HostSpeeds.attach(context.applicationContext.getSharedPreferences("auto_speedup_hosts", Context.MODE_PRIVATE))
        AutoSpeedup.begin(url, NuvioExoPlayerPerformanceHelper.getDevicePhysicalRamBytes(context))
        val limits = AutoSpeedup.limits
        AutoSpeedup.lazyMemory = AutoSpeedup.lazyMemoryFor(limits)
        val heldLimit: (() -> Long)? = if (AutoSpeedup.lazyMemory) AutoSpeedup::heldLimitBytes else null
        // The few long downloads keep the playback receive window, unlike the many piece sockets of Custom network.
        val client = PlayerPlaybackNetworking.createHttpClient(headers).newBuilder()
            .cookieJar(NuvioApplication.extensionCookieJar)
            .let(::withChunkSessionTimeouts)
            .build()
        val okHttpFactory = OkHttpDataSource.Factory(PieceCallFactory(client)).apply {
            setDefaultRequestProperties(headers)
            if (headers.none { it.key.equals("User-Agent", ignoreCase = true) }) setUserAgent(DEFAULT_USER_AGENT)
        }
        // One chunk session factory per piece size; the size is open until the first requests were timed.
        val bySize = java.util.concurrent.ConcurrentHashMap<Long, ParallelRangeDataSource.Factory>()
        fun multiFor(piece: Long): ParallelRangeDataSource.Factory = bySize.getOrPut(piece) {
            ParallelRangeDataSource.Factory(
                okHttpFactory,
                limits.maxDownloads,
                piece,
                useNativeMemory = nuvioPerformanceModeEnabled,
                prefetchDepthChunks = AutoSpeedup.maxDepth(piece),
                allowContinuationReopen = true,
                onResolvedUri = { resolved -> currentVodCacheResolvedUrl = resolved?.toString() },
                defaultRequestHeaders = headers,
                depthLimit = { AutoSpeedup.depth() },
                receivedBytes = AutoSpeedup.received,
                onPiece = AutoSpeedup::onPiece,
                requestMeter = AutoSpeedup.requests,
                dropStaleConnections = { client.connectionPool.evictAll() },
                onRateLimited = { uri, inFlight, code -> AutoSpeedup.onRateLimited(uri?.toString(), inFlight, code) },
                onExtraRefused = { uri, running -> AutoSpeedup.onExtraDownloadRefused(uri?.toString(), running) },
                onAllFailed = { uri, f -> AutoSpeedup.onAllDownloadsFailed(uri?.toString(), f) },
                heldLimit = heldLimit
            )
        }
        val pieces = object : AutoSpeedupDataSource.PieceSwitch {
            override fun source(pieceBytes: Long): DataSource = multiFor(pieceBytes).createDataSource()
            override fun prestart(pieceBytes: Long, uri: Uri, position: Long): Boolean =
                multiFor(pieceBytes).prestartAt(uri, position)
            override fun dropPrestart(uri: Uri) = ParallelRangeDataSource.dropPendingSession(uri)
            override fun inUse(pieceBytes: Long) = AutoSpeedup.onPieceInUse(pieceBytes)
        }
        return AutoSpeedupDataSource.Factory(
            single = single,
            multi = { multiFor(AutoSpeedup.fixPiece()).createDataSource() },
            pieceBytes = { AutoSpeedup.fixPiece() },
            downloads = { AutoSpeedup.downloads },
            received = AutoSpeedup.received,
            onMultiClosed = ParallelRangeDataSource::releaseRetainedSessionIfIdle,
            multiOpen = AutoSpeedup.multiOpen,
            onFirstByte = AutoSpeedup::onFirstByte,
            onOpened = AutoSpeedup::onResolved,
            pieces = pieces
        )
    }

    // The counters are all zero at playback start, so the start line never shows what the cache
    // actually served.
    fun logVodCacheStats() {
        val enabled = vodCacheEnabled
        val active = currentVodCacheActive
        vodCacheMaintenanceScope.launch {
            Log.i(LOG_TAG, "VOD_CACHE_END: enabled=$enabled active=$active stats=${vodCacheStatsSnapshot()}")
        }
    }

    // Data from a finished title is only reachable by resuming it, so drop it rather than let it
    // evict the next title's window. Runs off the caller thread because the user is navigating.
    fun evictCachedSession() {
        pendingEvictionJob?.cancel()
        pendingEvictionJob = vodCacheMaintenanceScope.launch {
            // Deleting gigabytes the instant playback ends lands on the exit animation and the
            // first scroll of the screen behind it.
            delay(EVICTION_DELAY_MS)
            val cache = synchronized(vodCacheLock) { sharedSimpleCache } ?: return@launch
            clearAllCachedResources(cache)
        }
    }

    // A length stored short refuses every read past it, so the index near the end of a large file never loads.
    // Forgetting it lets the next network open store the real one.
    private fun dropShortStoredLength(cache: SimpleCache, key: String, knownLength: Long?) {
        val known = knownLength ?: return
        try {
            val stored = ContentMetadata.getContentLength(cache.getContentMetadata(key))
            if (!VodCacheShortLength.storedLengthIsShort(stored, known)) return
            cache.applyContentMetadataMutations(key, ContentMetadataMutations().remove(ContentMetadata.KEY_CONTENT_LENGTH))
            Log.w(LOG_TAG, "VOD_CACHE: stored length $stored shorter than the file ($known), dropped")
        } catch (e: Exception) {
            Log.w(LOG_TAG, "VOD_CACHE: stored length check failed: ${e.javaClass.simpleName}")
        }
    }

    private fun buildVodCacheDataSourceFactory(upstreamFactory: DataSource.Factory, cache: SimpleCache): DataSource.Factory {
        val dataSinkFactory = DataSink.Factory {
            VodCacheWriteSink(
                CacheDataSink.Factory().setCache(cache)
                    .setFragmentSize(VOD_CACHE_FRAGMENT_BYTES)
                    .createDataSink(),
                vodCacheWriteCounters
            )
        }
        return CacheDataSource.Factory()
            .setCache(cache)
            .setCacheWriteDataSinkFactory(dataSinkFactory)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setEventListener(object : CacheDataSource.EventListener {
                override fun onCachedBytesRead(cacheSizeBytes: Long, cachedBytesRead: Long) {
                    vodCacheBytesReadFromCache.addAndGet(cachedBytesRead)
                }

                override fun onCacheIgnored(reason: Int) {
                    Log.w(LOG_TAG, "VOD_CACHE: read bypassed the cache, reason=$reason")
                }
            })
    }

    // Sizing maths shared with the Device Assessment through VodCacheSizing; free space is read once.
    // What the cache already holds is reclaimable, so leaving it out would shrink the cap on every stream.
    private fun resolveVodCacheMaxBytes(): Long = VodCacheSizing.resolveMaxBytes(
        freeSpaceBytes = reclaimableVodCacheSpaceBytes(context),
        mode = vodCacheSizeMode,
        manualSizeMb = vodCacheSizeMb
    )

    companion object {
        private const val MIME_VIDEO_QUICK_TIME = "video/quicktime"
        // MP4 session mode: fixed 8 MB chunk, independent of the user's parallel
        // chunk-size setting: small enough that scatter-read side cursors waste
        // little per touch, and the retained set (session cap 3 chunks on the
        // low-RAM tier, 5 otherwise) stays a few tens of MB.
        internal const val MP4_SESSION_CHUNK_BYTES = 8L * 1024L * 1024L
        // Only the connection itself. A reachable server answers a connect within a second or
        // two even after lost packets; a Usenet engine that is slow to send its first bytes is
        // covered by the read time-out, which stays at 15 s.
        internal const val CHUNK_CONNECT_TIMEOUT_MS = 6_000L

        internal fun withChunkSessionTimeouts(builder: OkHttpClient.Builder): OkHttpClient.Builder =
            builder.connectTimeout(CHUNK_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        private const val ENABLE_VOD_CACHE = true
        private const val VOD_CACHE_DIR_NAME = "nuvio_vod_cache"
        private const val VOD_CACHE_STALE_PREFIX = "nuvio_vod_cache_stale_"
        // Larger fragments mean fewer files to create, index and delete, which is the part of cache
        // upkeep that competes with playback reads on slow storage.
        private const val VOD_CACHE_FRAGMENT_BYTES = 8L * 1024L * 1024L

        // Bytes kept behind the playhead, roughly 120s at 66 Mbps; anything older is only reachable
        // by a seek longer than the back buffer already covers, so keeping it just evicts other titles.
        private const val VOD_CACHE_RETAIN_BEHIND_BYTES = 1024L * 1024L * 1024L
        private const val VOD_CACHE_TRIM_STEP_BYTES = 64L * 1024L * 1024L
        private const val LOG_TAG = "PlayerMediaSource"
        private const val HEX_DIGITS = "0123456789ABCDEF"
        // Blu-ray sends a PCR up to every 100 ms, on its own PID: over 1 MB apart at UHD rates.
        // A seek probe that sees none gives up and reads on from 5% before the target.
        private const val BDAV_TIMESTAMP_SEARCH_BYTES = 10_000 * TsExtractor.TS_PACKET_SIZE
        internal const val BDAV_TS_PAYLOAD_READER_FLAGS =
            DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS or
                DefaultTsPayloadReaderFactory.FLAG_IGNORE_SPLICE_INFO_STREAM or
                DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES
        private const val PLAYLIST_CLIP_PLACEHOLDER_MS = 60_000L
        internal const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

        private const val MIME_PROBE_CACHE_SIZE = 64

        data class StreamProbeInfo(
            val contentLength: Long,
            val acceptsRanges: Boolean
        )

        private val probeInfoCache = object : LinkedHashMap<String, StreamProbeInfo>(MIME_PROBE_CACHE_SIZE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, StreamProbeInfo>?): Boolean {
                return size > MIME_PROBE_CACHE_SIZE
            }
        }

        @JvmStatic
        fun getProbeInfo(url: String, headers: Map<String, String>): StreamProbeInfo? {
            val sanitizedHeaders = sanitizeHeaders(headers)
            val cacheKey = buildMimeProbeCacheKey(url, sanitizedHeaders)
            return synchronized(probeInfoCache) {
                probeInfoCache[cacheKey]
            }
        }

        private fun cacheProbeInfo(url: String, headers: Map<String, String>, contentLength: Long, acceptsRanges: Boolean) {
            val sanitizedHeaders = sanitizeHeaders(headers)
            val cacheKey = buildMimeProbeCacheKey(url, sanitizedHeaders)
            synchronized(probeInfoCache) {
                probeInfoCache[cacheKey] = StreamProbeInfo(contentLength, acceptsRanges)
            }
        }

        private fun buildMimeProbeCacheKey(url: String, headers: Map<String, String>): String {
            if (headers.isEmpty()) return url
            return buildString {
                append(url)
                headers.toSortedMap(String.CASE_INSENSITIVE_ORDER).forEach { (key, value) ->
                    append('|')
                    append(key)
                    append('=')
                    append(value)
                }
            }
        }

        data class NormalizedPlaybackRequest(
            val url: String,
            val headers: Map<String, String>
        )

        @Volatile private var sharedSimpleCache: SimpleCache? = null
        private var sharedVodDatabaseProvider: StandaloneDatabaseProvider? = null
        @Volatile private var configuredVodCacheMaxBytes: Long = -1L
        @Volatile private var isVodCacheDisabled: Boolean = false
        private val vodCacheLock = Any()
        private val vodCacheBytesReadFromCache = AtomicLong(0L)
        private val vodCacheSpansRemoved = AtomicLong(0L)
        private val vodCacheBytesRemoved = AtomicLong(0L)
        private val vodCacheBytesTrimmed = AtomicLong(0L)
        private val vodCacheWriteCounters = VodCacheWriteSink.Counters()
        @Volatile private var vodCacheEvictor: CountingCacheEvictor? = null
        private val vodCacheWarmStarted = AtomicBoolean(false)
        private const val VOD_CACHE_PREPARE_TIMEOUT_MS = 1_200L

        // A header read at 0, the jump to a resume point and an mp4 index at the tail all look alike
        // as they arrive, so the window follows the playhead the controller reports instead.
        @Volatile var vodCachePlayheadBytesProvider: (() -> Long)? = null

        @Volatile
        private var pendingEvictionJob: Job? = null

        private const val EVICTION_DELAY_MS = 5_000L

        // Process scoped so cleanup survives the player screen being torn down.
        private val vodCacheMaintenanceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private suspend fun removeResourceQuietly(cache: SimpleCache, key: String) {
            val spans = try {
                cache.getCachedSpans(key)
            } catch (e: Exception) {
                return
            }
            for (span in spans) {
                try {
                    cache.removeSpan(span)
                } catch (e: Exception) {
                    // A locked span is dropped by the evictor later.
                }
                // A long cleanup should not monopolize an IO worker other loads may need.
                yield()
            }
        }

        // A crash leaves the previous session's titles behind, so start each app run clean.
        private fun clearStaleVodCache(cache: SimpleCache) {
            vodCacheMaintenanceScope.launch { clearAllCachedResources(cache) }
        }

        // Removing only the key the player reports orphans anything written under a resolved url,
        // which then survives until the cap forces an eviction mid playback.
        private suspend fun clearAllCachedResources(cache: SimpleCache) {
            val keys = try {
                cache.keys.toList()
            } catch (e: Exception) {
                return
            }
            for (key in keys) {
                removeResourceQuietly(cache, key)
            }
        }

        fun sanitizeHeaders(headers: Map<String, String>?): Map<String, String> {
            val raw: Map<*, *> = headers ?: return emptyMap()
            if (raw.isEmpty()) return emptyMap()

            val sanitized = LinkedHashMap<String, String>(raw.size)
            raw.forEach { (rawKey, rawValue) ->
                val key = (rawKey as? String)?.trim().orEmpty()
                val value = (rawValue as? String)?.trim().orEmpty()
                if (key.isEmpty() || value.isEmpty()) return@forEach
                if (key.equals("Range", ignoreCase = true)) return@forEach
                if (key.any { it !in '!'..'~' }) return@forEach
                sanitized[key] = encodeHeaderValue(value)
            }
            return sanitized
        }

        /** OkHttp refuses header values outside printable ASCII; such bytes are sent percent-encoded instead. */
        internal fun encodeHeaderValue(value: String): String {
            if (value.all { it == '\t' || it in ' '..'~' }) return value
            val out = StringBuilder(value.length + 16)
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == '\t' || c in ' '..'~') {
                    out.append(c)
                    i++
                    continue
                }
                val end = if (Character.isHighSurrogate(c) && i + 1 < value.length) i + 2 else i + 1
                for (b in value.substring(i, end).toByteArray(Charsets.UTF_8)) {
                    val v = b.toInt() and 0xFF
                    out.append('%').append(HEX_DIGITS[v shr 4]).append(HEX_DIGITS[v and 0x0F])
                }
                i = end
            }
            return out.toString()
        }

        fun normalizePlaybackRequest(
            url: String,
            headers: Map<String, String>?
        ): NormalizedPlaybackRequest {
            val sanitizedHeaders = sanitizeHeaders(headers)
            val (cleanUrl, mergedHeaders) = extractUserInfoAuth(url, sanitizedHeaders)
            return NormalizedPlaybackRequest(
                url = cleanUrl,
                headers = sanitizeHeaders(mergedHeaders)
            )
        }

        internal fun isLoopbackUrl(url: String): Boolean {
            val host = url.toHttpUrlOrNull()?.host ?: return false
            return host == "127.0.0.1" || host == "::1" || host.equals("localhost", ignoreCase = true)
        }

        /** A file on this box, such as a sync test clip. Only the plain source opens it: extra connections speak http. */
        internal fun isDeviceFile(url: String): Boolean =
            url.startsWith("file:", ignoreCase = true) || url.startsWith("content:", ignoreCase = true)

        /** Streams served from this box (Format check clips, local engines) are already on disk. */
        internal fun shouldUseVodCache(url: String): Boolean =
            url.toHttpUrlOrNull() != null && !isLoopbackUrl(url)

        /** Only a cache opened off the screen thread for this very stream is used; anything else streams direct. */
        internal fun shouldPrepareVodCache(
            enabled: Boolean,
            disabled: Boolean,
            adaptive: Boolean,
            bypassed: Boolean,
            url: String
        ): Boolean = enabled && !disabled && !adaptive && !bypassed && shouldUseVodCache(url)

        /** The open keeps going in the background after a timeout, so a later title still finds it ready. */
        internal suspend fun <T> awaitOrNull(timeoutMs: Long, work: Deferred<T>): T? =
            withTimeoutOrNull(timeoutMs) { work.await() }

        internal fun usesPreparedVodCache(wanted: Boolean, disabled: Boolean, preparedUrl: String?, url: String): Boolean =
            wanted && !disabled && preparedUrl == url

        /** Parallel connections, with performance mode's deeper window: never on a media server or a file on this box. */
        internal fun usesParallelConnections(setting: Boolean, mediaServer: Boolean, deviceFile: Boolean = false): Boolean =
            setting && !mediaServer && !deviceFile

        /**
         * Automatic speed-up on a progressive stream: not with Custom network on (the user's own settings win), not on a
         * media server, and not on a slow-start engine, whose pieces would each wait for the engine to fetch.
         */
        internal fun usesAutoSpeedup(
            enabled: Boolean,
            customNetwork: Boolean,
            mediaServer: Boolean,
            adaptive: Boolean,
            slowStart: Boolean,
            deviceFile: Boolean = false
        ): Boolean = enabled && !customNetwork && !mediaServer && !adaptive && !slowStart && !deviceFile

        /**
         * Progressive MP4 on the single-connection chunk session. Not on a media server, where it would keep two
         * chunks in flight, and not on a loopback engine, which can hold a read while it fetches pieces: both take the
         * plain path.
         */
        internal fun usesMp4Session(
            parallel: Boolean,
            mediaServer: Boolean,
            adaptive: Boolean,
            mimeType: String?,
            url: String
        ): Boolean = !parallel && !mediaServer && !adaptive && mimeType == MimeTypes.VIDEO_MP4 &&
            !isLoopbackUrl(url) && !isDeviceFile(url)

        fun parseHeaders(headers: String?): Map<String, String> {
            if (headers.isNullOrEmpty()) return emptyMap()

            return try {
                // Try JSON format first (new)
                if (headers.trimStart().startsWith("{")) {
                    val json = org.json.JSONObject(headers)
                    val result = LinkedHashMap<String, String>()
                    json.keys().forEach { key ->
                        val value = json.optString(key, "")
                        if (key.isNotEmpty() && value.isNotEmpty()) {
                            result[key] = value
                        }
                    }
                    return sanitizeHeaders(result)
                }

                // Legacy key=value&key=value format (backward compat)
                val parsed = headers.split("&").associate { pair ->
                    val parts = pair.split("=", limit = 2)
                    if (parts.size == 2) {
                        URLDecoder.decode(parts[0], "UTF-8") to URLDecoder.decode(parts[1], "UTF-8")
                    } else {
                        "" to ""
                    }
                }.filterKeys { it.isNotEmpty() }
                sanitizeHeaders(parsed)
            } catch (_: Exception) {
                emptyMap()
            }
        }

        private fun obtainVodCache(context: Context, maxBytes: Long): SimpleCache? {
            synchronized(vodCacheLock) {
                if (isVodCacheDisabled) return null
                val existing = sharedSimpleCache
                // A running player may still be reading this cache, and the evictor cap cannot change
                // on a live instance, so a resize waits for the next app start.
                if (existing != null) {
                    if (configuredVodCacheMaxBytes != maxBytes) {
                        Log.i(LOG_TAG, "VOD_CACHE: keeping cap ${configuredVodCacheMaxBytes / (1024L * 1024L)}MB, ${maxBytes / (1024L * 1024L)}MB applies next launch")
                    }
                    return existing
                }

                val dir = File(context.applicationContext.cacheDir, VOD_CACHE_DIR_NAME)
                // Clearing the last run in place raced the first title's writes, and a resumed title shares its key.
                val movedAside = moveStaleVodCacheAside(dir)
                var created = createVodCache(context, dir, maxBytes)
                if (created == null) {
                    // A crash mid-write can leave an index the cache cannot read, so drop it and rebuild once.
                    Log.w(LOG_TAG, "VOD_CACHE: index unusable, rebuilding at ${dir.absolutePath}")
                    dir.deleteRecursively()
                    created = createVodCache(context, dir, maxBytes)
                }

                if (created == null) {
                    isVodCacheDisabled = true
                    Log.w(LOG_TAG, "VOD_CACHE: unavailable for this session, streaming direct")
                } else {
                    configuredVodCacheMaxBytes = maxBytes
                    vodCacheBytesReadFromCache.set(0L)
                    vodCacheSpansRemoved.set(0L)
                    vodCacheBytesTrimmed.set(0L)
                    vodCacheBytesRemoved.set(0L)
                    vodCacheWriteCounters.reset()
                    if (!movedAside) clearStaleVodCache(created)
                }
                deleteStaleVodCacheFolders(context)
                sharedSimpleCache = created
                return created
            }
        }

        // A fifth of free space is too small on low-storage devices to hold the window a large remux keeps seeking back into.
        internal fun resolveAutoVodCacheBytes(freeSpaceBytes: Long, minBytes: Long, runtimeMaxBytes: Long): Long =
            VodCacheSizing.autoBytes(freeSpaceBytes, minBytes, runtimeMaxBytes)

        internal fun reclaimableVodCacheSpaceBytes(context: Context): Long =
            context.cacheDir.usableSpace + currentVodCacheSpaceBytes()

        private fun createVodCache(context: Context, dir: File, maxBytes: Long): SimpleCache? {
            var cache: SimpleCache? = null
            return try {
                dir.mkdirs()
                val provider = vodDatabaseProvider(context)
                val evictor = CountingCacheEvictor(maxBytes)
                val built = SimpleCache(dir, evictor, provider)
                vodCacheEvictor = evictor
                cache = built
                // SimpleCache stores an index failure instead of throwing, so touch it here to surface one now.
                built.cacheSpace
                built
            } catch (_: Throwable) {
                cache?.let(::releaseVodCacheQuietly)
                null
            }
        }

        // The live cache and the stale folder delete write to the same database.
        private fun vodDatabaseProvider(context: Context): StandaloneDatabaseProvider =
            synchronized(vodCacheLock) {
                sharedVodDatabaseProvider
                    ?: StandaloneDatabaseProvider(context.applicationContext).also { sharedVodDatabaseProvider = it }
            }

        private fun moveStaleVodCacheAside(dir: File): Boolean {
            if (!dir.exists()) return true
            return dir.renameTo(File(dir.parentFile, "$VOD_CACHE_STALE_PREFIX${System.currentTimeMillis()}"))
        }

        // Also picks up folders an earlier run was killed before it finished deleting.
        private fun deleteStaleVodCacheFolders(context: Context) {
            val appContext = context.applicationContext
            vodCacheMaintenanceScope.launch {
                val folders = appContext.cacheDir.listFiles { file ->
                    file.name.startsWith(VOD_CACHE_STALE_PREFIX)
                } ?: return@launch
                for (folder in folders) {
                    try {
                        // Deleting the files alone would orphan the folder's index tables in the database.
                        SimpleCache.delete(folder, vodDatabaseProvider(appContext))
                    } catch (_: Throwable) {
                        folder.deleteRecursively()
                    }
                }
            }
        }

        private fun releaseVodCacheQuietly(cache: SimpleCache) {
            try {
                cache.release()
            } catch (_: Throwable) {
            }
        }

        private fun formatCacheBytes(bytes: Long): String {
            val safe = bytes.coerceAtLeast(0L)
            val gb = 1024L * 1024L * 1024L
            return if (safe >= gb) {
                String.format(Locale.US, "%.1f GB", safe.toDouble() / gb)
            } else {
                "${safe / (1024L * 1024L)} MB"
            }
        }

        private fun currentVodCacheSpaceBytes(): Long {
            val cache = sharedSimpleCache ?: return 0L
            return try {
                cache.cacheSpace
            } catch (_: Throwable) {
                0L
            }
        }

        private fun vodCacheStatsSnapshot(): String {
            val cache = sharedSimpleCache ?: return "none"
            val space = try {
                cache.cacheSpace
            } catch (_: Throwable) {
                -1L
            }
            return "space=${space / (1024L * 1024L)}MB " +
                "cap=${configuredVodCacheMaxBytes / (1024L * 1024L)}MB " +
                "hitKb=${vodCacheBytesReadFromCache.get() / 1024L} " +
                "removedSpans=${vodCacheSpansRemoved.get()} " +
                "removedBytes=${vodCacheBytesRemoved.get() / (1024L * 1024L)}MB " +
                "trimmedBytes=${vodCacheBytesTrimmed.get() / (1024L * 1024L)}MB " +
                "writtenBytes=${vodCacheWriteCounters.bytesWritten.get() / (1024L * 1024L)}MB " +
                "writeMs=${vodCacheWriteCounters.writeTimeMs.get()} " +
                "enqueueMs=${vodCacheWriteCounters.enqueueTimeMs.get()} " +
                "writeBlockedMs=${vodCacheWriteCounters.blockedMs.get()} " +
                "bufferMs=${vodCacheWriteCounters.bufferTimeNs.get() / 1_000_000L} " +
                "copyMs=${vodCacheWriteCounters.copyTimeNs.get() / 1_000_000L} " +
                "allocs=${vodCacheWriteCounters.allocations.get()} " +
                "closeWaitMs=${vodCacheWriteCounters.closeWaitMs.get()} " +
                "spans=${vodCacheWriteCounters.spans.get()} " +
                "writeErrors=${vodCacheWriteCounters.errors.get()}"
        }

        private class CountingCacheEvictor(maxBytes: Long) : CacheEvictor {
            private val delegate = LeastRecentlyUsedCacheEvictor(maxBytes)

            override fun requiresCacheSpanTouches(): Boolean = delegate.requiresCacheSpanTouches()

            override fun onCacheInitialized() = delegate.onCacheInitialized()

            @Volatile
            private var lastTrimPosition = 0L

            // The evictor lives as long as the shared cache, so an anchor left by one title would sit
            // ahead of the next title's playhead and hold its trimming still.
            fun resetTrimAnchor() {
                lastTrimPosition = 0L
            }

            override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
                trimBehindPlayhead(cache, key)
                delegate.onStartFile(cache, key, position, length)
            }

            // Spans are ordered by position, so stop at the first one inside the window. Trimming
            // every fragment copies the span set 8x more often than the window can move, so batch it.
            private fun trimBehindPlayhead(cache: Cache, key: String) {
                val playhead = runCatching { vodCachePlayheadBytesProvider?.invoke() }
                    .getOrNull() ?: return
                if (playhead <= 0L) return
                val cutoff = playhead - VOD_CACHE_RETAIN_BEHIND_BYTES
                if (cutoff <= 0L) return
                // A back seek leaves the playhead behind the last trim, which reads as no progress
                // and holds the window still rather than dropping what the seek is about to play.
                if (playhead - lastTrimPosition < VOD_CACHE_TRIM_STEP_BYTES) return
                lastTrimPosition = playhead
                val spans = try {
                    cache.getCachedSpans(key)
                } catch (e: Exception) {
                    return
                }
                for (span in spans) {
                    if (span.position + span.length > cutoff) break
                    try {
                        val trimmed = span.length
                        cache.removeSpan(span)
                        vodCacheBytesTrimmed.addAndGet(trimmed)
                    } catch (e: Exception) {
                        // A span still locked by a reader stays until the next write.
                        break
                    }
                }
            }

            override fun onSpanAdded(cache: Cache, span: CacheSpan) = delegate.onSpanAdded(cache, span)

            // Counts stale-span cleanup as well as eviction, so treat a rising count as cache churn rather than eviction alone.
            override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
                vodCacheSpansRemoved.incrementAndGet()
                vodCacheBytesRemoved.addAndGet(span.length)
                delegate.onSpanRemoved(cache, span)
            }

            override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) =
                delegate.onSpanTouched(cache, oldSpan, newSpan)
        }

        private fun inferAdaptiveMimeTypeFromPath(path: String?): String? {
            val normalized = path?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() } ?: return null
            val pathWithoutFragment = normalized.substringBefore('#')
            val pathPart = pathWithoutFragment.substringBefore('?')
            val fileName = pathPart.substringAfterLast('/')
            val extension = fileName.substringAfterLast('.', missingDelimiterValue = "")
            return when (extension) {
                "m3u8", "m3u" -> MimeTypes.APPLICATION_M3U8
                "mpd" -> MimeTypes.APPLICATION_MPD
                "ism", "isml" -> MimeTypes.APPLICATION_SS
                else -> null
            }
        }

        internal fun mimeTypeFromDeclaredType(type: String?): String? =
            when (type?.trim()?.lowercase(Locale.US)) {
                "hls", "m3u8" -> MimeTypes.APPLICATION_M3U8
                "dash", "mpd" -> MimeTypes.APPLICATION_MPD
                else -> null
            }

        internal fun inferMimeType(
            url: String,
            filename: String?,
            responseHeaders: Map<String, String>? = null,
            declaredType: String? = null
        ): String? {
            val adaptiveMime = inferAdaptiveMimeTypeFromPath(filename)
                ?: inferAdaptiveMimeTypeFromPath(url)
            if (adaptiveMime != null) {
                return adaptiveMime
            }

            return mimeTypeFromDeclaredType(declaredType)
                ?: inferMimeTypeFromResponseHeaders(responseHeaders)
                ?: inferMimeTypeFromPath(filename)
                ?: inferMimeTypeFromPath(url)
        }

        internal fun normalizeMimeType(contentType: String?): String? {
            val normalized = contentType
                ?.substringBefore(';')
                ?.trim()
                ?.lowercase(Locale.US)
                ?: return null

            return when (normalized) {
                "application/vnd.apple.mpegurl",
                "application/mpegurl",
                "application/x-mpegurl",
                "audio/mpegurl",
                "audio/x-mpegurl",
                "application/m3u8" -> MimeTypes.APPLICATION_M3U8

                "application/dash+xml",
                "video/vnd.mpeg.dash.mpd" -> MimeTypes.APPLICATION_MPD

                "application/vnd.ms-sstr+xml" -> MimeTypes.APPLICATION_SS

                "video/mp4",
                "application/mp4",
                "video/x-m4v" -> MimeTypes.VIDEO_MP4

                "video/webm",
                "audio/webm" -> MimeTypes.VIDEO_WEBM

                "video/x-matroska",
                "audio/x-matroska",
                "video/mkv",
                "audio/mkv" -> MimeTypes.VIDEO_MATROSKA
                else -> null
            }
        }

        internal fun sniffManifestMimeType(snippet: String?): String? {
            val normalized = snippet
                ?.trimStart()
                ?.lowercase(Locale.US)
                ?: return null

            return when {
                normalized.startsWith("#extm3u") -> MimeTypes.APPLICATION_M3U8
                normalized.startsWith("<?xml") && normalized.contains("<mpd") -> MimeTypes.APPLICATION_MPD
                normalized.startsWith("<mpd") -> MimeTypes.APPLICATION_MPD
                else -> null
            }
        }

        suspend fun probeMimeType(
            url: String,
            headers: Map<String, String>,
            filename: String? = null,
            responseHeaders: Map<String, String>? = null
        ): String? {
            return inferMimeType(
                url = url,
                filename = filename,
                responseHeaders = responseHeaders
            )
        }

        /** What a network probe learned: the container, and whether the body is a Blu-ray transport stream. */
        data class NetworkProbe(
            val mimeType: String?,
            val isBlurayTransportStream: Boolean = false,
            /** The body starts with plain 188-byte packets, whatever the server calls it. */
            val isPlainTransportStream: Boolean = false
        )

        /** Sync bytes at a 188-byte stride from the first byte, five packets running. */
        internal fun isPlainTransportStreamHead(head: ByteArray): Boolean {
            if (head.size < TsExtractor.TS_PACKET_SIZE * 4 + 1) return false
            return (0 until 5).all { head[it * TsExtractor.TS_PACKET_SIZE] == TsExtractor.TS_SYNC_BYTE.toByte() }
        }

        /** The feature playlist of a Blu-ray clip served over HTTP, when it names more clips than this one. */
        suspend fun probeBlurayDisc(
            url: String,
            headers: Map<String, String> = emptyMap(),
            timeoutMs: Long
        ): BlurayPlaylistResolver.DiscProbe? {
            val client = PlayerPlaybackNetworking.playbackHttpClient.newBuilder()
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build()
            val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            // The reads block, so they run as their own job: the caller stops waiting at the limit either way.
            val probe = CoroutineScope(SupervisorJob() + Dispatchers.IO).async {
                runCatching {
                    BlurayPlaylistResolver.probeDisc(url, sanitizeHeaders(headers), client, deadlineNanos)
                }.getOrNull()
            }
            return try {
                withTimeoutOrNull(timeoutMs) { probe.await() }
            } finally {
                probe.cancel()
            }
        }

        suspend fun probeBlurayTitleLanguages(
            title: BlurayPlaylistResolver.RemoteLayout.Playlist,
            headers: Map<String, String> = emptyMap()
        ): Pair<List<String>, List<String>> = withContext(Dispatchers.IO) {
            runCatching {
                BlurayPlaylistResolver.titleLanguages(title, sanitizeHeaders(headers), PlayerPlaybackNetworking.playbackHttpClient)
            }.getOrDefault(emptyList<String>() to emptyList())
        }

        /** Looks for a Blu-ray behind an HTTP stream that failed to parse. Never runs before playback. */
        suspend fun probeBlurayLayout(
            url: String,
            headers: Map<String, String> = emptyMap()
        ): BlurayPlaylistResolver.RemoteLayout? = withContext(Dispatchers.IO) {
            val client = PlayerPlaybackNetworking.playbackHttpClient.newBuilder()
                .callTimeout(BLURAY_PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
            BlurayPlaylistResolver.probeHttp(url, sanitizeHeaders(headers), client)
        }

        suspend fun probeNetworkMimeType(
            url: String,
            headers: Map<String, String> = emptyMap()
        ): String? = probeNetworkFormat(url, headers).mimeType

        /**
         * With [checkBluray], one ranged GET answers both questions: its first bytes are checked for the Blu-ray
         * layout and its headers name the container, so the check costs no extra request. That GET has a short
         * time limit; if it fails, the usual HEAD then GET probe runs as before.
         */
        suspend fun probeNetworkFormat(
            url: String,
            headers: Map<String, String> = emptyMap(),
            checkBluray: Boolean = false,
            client: OkHttpClient = PlayerPlaybackNetworking.playbackHttpClient
        ): NetworkProbe = withContext(Dispatchers.IO) {
            if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
                return@withContext NetworkProbe(null)
            }
            HlsParameterSetInitDataSource.videoFiles[url]?.let { return@withContext NetworkProbe(it) }
            val sanitizedHeaders = sanitizeHeaders(headers)
            val probeClient = client.withHeadersKeptOnRedirect(sanitizedHeaders)
            if (checkBluray) {
                val sniffBytes = UnsupportedFormatMpvFallbackPolicy.BDAV_SNIFF_BYTES
                val quickClient = probeClient.newBuilder()
                    .callTimeout(BLURAY_PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .build()
                runCatching {
                    val request = probeRequest(url, sanitizedHeaders, range = "bytes=0-${sniffBytes - 1}")
                    quickClient.newCall(request).execute().use { response ->
                        if (response.code !in 200..308) return@use NetworkProbe(null)
                        val head = if (response.isSuccessful) {
                            response.body?.byteStream()?.use { readUpTo(it, sniffBytes) } ?: ByteArray(0)
                        } else {
                            ByteArray(0)
                        }
                        if (UnsupportedFormatMpvFallbackPolicy.isBlurayTransportStream(head)) {
                            return@use NetworkProbe(MimeTypes.VIDEO_MP2T, isBlurayTransportStream = true)
                        }
                        val snippet = head.takeIf { it.isNotEmpty() }
                            ?.let { String(it, 0, minOf(it.size, MANIFEST_SNIFF_BYTES), Charsets.UTF_8) }
                        NetworkProbe(
                            mimeTypeFromProbeResponse(response, snippet),
                            isPlainTransportStream = isPlainTransportStreamHead(head)
                        )
                    }
                }.onFailure { failure ->
                    if (failure is java.io.InterruptedIOException) return@withContext NetworkProbe(null)
                }.getOrNull()?.let { return@withContext it }
            }
            val methods = listOf("HEAD", "GET")
            for (method in methods) {
                runCatching {
                    val request = probeRequest(url, sanitizedHeaders, range = if (method == "GET") "bytes=0-2048" else null)
                    probeClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful && response.code !in 200..308) {
                            return@use null
                        }
                        val snippet = if (method == "GET") {
                            response.body?.byteStream()?.use { stream ->
                                val bytes = ByteArray(MANIFEST_SNIFF_BYTES)
                                val read = stream.read(bytes)
                                if (read > 0) String(bytes, 0, read, Charsets.UTF_8) else null
                            }
                        } else {
                            null
                        }
                        mimeTypeFromProbeResponse(response, snippet)
                    }
                }.getOrNull()?.let { return@withContext NetworkProbe(it) }
            }
            NetworkProbe(null)
        }

        /** Whether [url] sends the file: any good answer, of [fileLength] in all when both that and the answer's are known. */
        suspend fun linkAnswers(
            url: String,
            headers: Map<String, String>,
            fileLength: Long?,
            client: OkHttpClient = PlayerPlaybackNetworking.playbackHttpClient
        ): Boolean = withContext(Dispatchers.IO) {
            val sanitizedHeaders = sanitizeHeaders(headers)
            val quickClient = client.withHeadersKeptOnRedirect(sanitizedHeaders).newBuilder()
                .callTimeout(LINK_CHECK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
            runCatching {
                quickClient.newCall(probeRequest(url, sanitizedHeaders, range = "bytes=0-1")).execute().use { response ->
                    val length = RefusalWatch.answerLengthOf(
                        response.code, response.header("Content-Range"), response.header("Content-Length")
                    )
                    response.isSuccessful && (length == null || fileLength == null || length == fileLength)
                }
            }.getOrDefault(false)
        }

        private fun probeRequest(url: String, headers: Map<String, String>, range: String?): Request {
            val requestBuilder = Request.Builder().url(url)
            range?.let { requestBuilder.header("Range", it) }
            headers.forEach { (key, value) ->
                if (!key.equals("Range", ignoreCase = true)) {
                    requestBuilder.header(key, value)
                }
            }
            if (headers.none { it.key.equals("User-Agent", ignoreCase = true) }) {
                requestBuilder.header("User-Agent", DEFAULT_USER_AGENT)
            }
            return requestBuilder.build()
        }

        private fun mimeTypeFromProbeResponse(response: okhttp3.Response, snippet: String?): String? {
            val finalUrl = response.request.url.toString()
            inferAdaptiveMimeTypeFromPath(finalUrl)?.let { return it }
            normalizeMimeType(response.header("Content-Type"))?.let { return it }
            val responseHeadersMap = response.headers.names().associateWith { response.header(it).orEmpty() }
            inferMimeTypeFromResponseHeaders(responseHeadersMap)?.let { return it }
            sniffManifestMimeType(snippet)?.let { return it }
            return inferMimeTypeFromPath(finalUrl)
        }

        private fun readUpTo(stream: java.io.InputStream, limit: Int): ByteArray {
            val buffer = ByteArray(limit)
            var filled = 0
            while (filled < limit) {
                val read = stream.read(buffer, filled, limit - filled)
                if (read <= 0) break
                filled += read
            }
            return buffer.copyOf(filled)
        }

        private fun OkHttpClient.withHeadersKeptOnRedirect(headers: Map<String, String>): OkHttpClient {
            if (headers.isEmpty()) return this
            return newBuilder().keepHeadersOnRedirect(headers).build()
        }

        private const val BLURAY_PROBE_TIMEOUT_SECONDS = 6L
        private const val LINK_CHECK_TIMEOUT_SECONDS = 6L
        private const val MANIFEST_SNIFF_BYTES = 512

        private fun inferMimeTypeFromResponseHeaders(headers: Map<String, String>?): String? {
            if (headers.isNullOrEmpty()) return null

            val contentType = headers.entries
                .firstOrNull { (key, _) -> key.equals("Content-Type", ignoreCase = true) }
                ?.value
            normalizeMimeType(contentType)?.let { return it }

            val contentDisposition = headers.entries
                .firstOrNull { (key, _) -> key.equals("Content-Disposition", ignoreCase = true) }
                ?.value
                ?: return null

            val filename = contentDisposition
                .substringAfter("filename*=", missingDelimiterValue = "")
                .substringAfterLast("''", missingDelimiterValue = "")
                .ifBlank {
                    contentDisposition.substringAfter("filename=", missingDelimiterValue = "")
                }
                .trim()
                .trim('"', '\'')
                .takeIf { it.isNotBlank() }

            return inferMimeTypeFromPath(filename)
        }

        private fun inferMimeTypeFromPath(path: String?): String? {
            val normalized = path?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() } ?: return null
            val pathWithoutFragment = normalized.substringBefore('#')
            val pathPart = pathWithoutFragment.substringBefore('?')
            val queryPart = pathWithoutFragment.substringAfter('?', missingDelimiterValue = "")
            val fileName = pathPart.substringAfterLast('/')
            val extension = fileName.substringAfterLast('.', missingDelimiterValue = "")

            return when {
                extension == "m3u8" || extension == "m3u" -> MimeTypes.APPLICATION_M3U8
                extension == "mpd" -> MimeTypes.APPLICATION_MPD
                extension == "ism" || extension == "isml" -> MimeTypes.APPLICATION_SS
                extension == "mkv" -> MimeTypes.VIDEO_MATROSKA
                extension == "webm" -> MimeTypes.VIDEO_WEBM
                extension == "mp4" || extension == "m4v" -> MimeTypes.VIDEO_MP4
                extension == "ts" || extension == "mts" || extension == "m2ts" -> MimeTypes.VIDEO_MP2T
                extension == "mov" -> MIME_VIDEO_QUICK_TIME
                extension == "avi" -> MimeTypes.VIDEO_AVI
                extension == "mpeg" || extension == "mpg" -> MimeTypes.VIDEO_MPEG
                else -> inferMimeTypeFromQuery(queryPart)
                    ?: inferMimeTypeFromDelimitedToken(pathPart)
                    ?: inferMimeTypeFromDelimitedToken(queryPart)
            }
        }

        private fun inferMimeTypeFromQuery(query: String): String? {
            if (query.isBlank()) return null

            query.split('&').forEach { parameter ->
                val key = parameter.substringBefore('=', missingDelimiterValue = "").trim()
                val rawValue = parameter.substringAfter('=', missingDelimiterValue = "").trim()
                val value = runCatching {
                    URLDecoder.decode(rawValue.replace("+", "%2B"), Charsets.UTF_8.name())
                }.getOrDefault(rawValue).lowercase(Locale.US)
                if (key.isBlank() || value.isBlank()) return@forEach

                when (key) {
                    "format",
                    "mime",
                    "mime_type",
                    "contenttype",
                    "content_type",
                    "type",
                    "ext",
                    "extension",
                    "output",
                    "protocol",
                    "mode",
                    "stream",
                    "service" -> {
                        when (value.substringAfterLast('/').substringAfterLast('.')) {
                            "m3u8", "m3u" -> return MimeTypes.APPLICATION_M3U8
                            "mpd" -> return MimeTypes.APPLICATION_MPD
                            "ism", "isml" -> return MimeTypes.APPLICATION_SS
                            "mkv" -> return MimeTypes.VIDEO_MATROSKA
                            "webm" -> return MimeTypes.VIDEO_WEBM
                            "mp4", "m4v" -> return MimeTypes.VIDEO_MP4
                            "ts", "mts", "m2ts" -> return MimeTypes.VIDEO_MP2T
                            "mov" -> return MIME_VIDEO_QUICK_TIME
                            "avi" -> return MimeTypes.VIDEO_AVI
                            "mpeg", "mpg" -> return MimeTypes.VIDEO_MPEG
                        }
                    }
                }

                when (value) {
                    "application/vnd.apple.mpegurl",
                    "application/mpegurl",
                    "application/x-mpegurl",
                    "audio/mpegurl",
                    "audio/x-mpegurl",
                    "application/m3u8",
                    "m3u8",
                    "m3u",
                    "hls" -> return MimeTypes.APPLICATION_M3U8
                    "application/dash+xml",
                    "video/vnd.mpeg.dash.mpd",
                    "dash" -> return MimeTypes.APPLICATION_MPD
                    "application/vnd.ms-sstr+xml",
                    "smoothstreaming",
                    "ss" -> return MimeTypes.APPLICATION_SS
                }
            }

            return null
        }

        private fun inferMimeTypeFromDelimitedToken(value: String): String? {
            if (value.isBlank()) return null

            return when {
                DELIMITED_M3U8_PATTERN.containsMatchIn(value) -> MimeTypes.APPLICATION_M3U8
                PLAYLIST_HLS_PATTERN.containsMatchIn(value) -> MimeTypes.APPLICATION_M3U8
                DELIMITED_MPD_PATTERN.containsMatchIn(value) -> MimeTypes.APPLICATION_MPD
                DELIMITED_SS_PATTERN.containsMatchIn(value) -> MimeTypes.APPLICATION_SS
                else -> null
            }
        }


        private fun wrapAudioDelay(
            mediaSource: MediaSource,
            audioDelayUsProvider: (() -> Long)?
        ): MediaSource {
            return if (audioDelayUsProvider == null) {
                mediaSource
            } else {
                AudioDelayMediaSource(
                    mediaSource = mediaSource,
                    audioDelayUsProvider = audioDelayUsProvider
                )
            }
        }

        private val DELIMITED_M3U8_PATTERN = Regex("(^|[=/_.?&-])(m3u8|m3u)($|[=/_.?&-])")
        private val PLAYLIST_HLS_PATTERN = Regex("/(playlist|hls|manifest|master|vs)/(?!stream$|list$|info$|details$)[a-zA-Z0-9_/-]+$")
        private val DELIMITED_MPD_PATTERN = Regex("(^|[=/_.?&-])mpd($|[=/_.?&-])")
        private val DELIMITED_SS_PATTERN = Regex("(^|[=/_.?&-])(ism|isml)($|[=/_.?&-])")

        /**
         * Extracts `user:pass` from a URL's userinfo component and converts it
         * to a Basic Auth header. Returns the cleaned URL (without userinfo) and
         * merged headers. If the URL has no userinfo, returns the original URL and headers unchanged.
         *
         * The returned URL has no userinfo, and the returned headers carry Basic auth.
         */
        fun extractUserInfoAuth(
            url: String,
            headers: Map<String, String>
        ): Pair<String, Map<String, String>> {
            if (url.isBlank()) return url to headers
            val uri = try { java.net.URI(url) } catch (_: Exception) { return url to headers }
            val rawUserInfo = uri.rawAuthority
                ?.substringBeforeLast('@', missingDelimiterValue = "")
                ?.takeIf { it.isNotBlank() }
            val userInfo = uri.userInfo ?: rawUserInfo?.let(::decodeRawUserInfo) ?: return url to headers
            if (userInfo.isBlank()) return url to headers
            val cleanUrl = stripRawUserInfo(uri) ?: return url to headers
            val mergedHeaders = LinkedHashMap(headers)
            if (headers.none { it.key.equals("Authorization", ignoreCase = true) }) {
                val encoded = Base64.getEncoder().encodeToString(userInfo.toByteArray(Charsets.UTF_8))
                mergedHeaders["Authorization"] = "Basic $encoded"
            }
            return cleanUrl to mergedHeaders
        }

        private fun stripRawUserInfo(uri: java.net.URI): String? {
            val scheme = uri.scheme?.takeIf { it.isNotBlank() } ?: return null
            val rawAuthority = uri.rawAuthority?.takeIf { it.isNotBlank() } ?: return null
            val cleanAuthority = rawAuthority.substringAfterLast('@', missingDelimiterValue = rawAuthority)
                .takeIf { it != rawAuthority && it.isNotBlank() }
                ?: return null
            return buildString {
                append(scheme)
                append("://")
                append(cleanAuthority)
                append(uri.rawPath.orEmpty())
                uri.rawQuery?.let {
                    append('?')
                    append(it)
                }
                uri.rawFragment?.let {
                    append('#')
                    append(it)
                }
            }
        }

        private fun decodeRawUserInfo(value: String): String? =
            runCatching {
                URLDecoder.decode(value.replace("+", "%2B"), Charsets.UTF_8.name())
            }.getOrNull()
    }
}

/** Tells a new playback from a rebuild of the one already playing (same URL). */
internal class NewPlaybackGate {
    private var url: String? = null

    @Synchronized
    fun isNew(url: String): Boolean {
        if (url == this.url) return false
        this.url = url
        return true
    }
}

/** A 429 whose Retry-After is long enough that waiting on it is no use: the time left in ms, else null. */
internal fun longRefusalMs(code: Int, retryAfter: String?): Long? =
    if (code != 429) null
    else ParallelRangeRetryAfter.parseHeaderMs(retryAfter)?.takeIf { it >= com.nuvio.tv.core.player.thumbnail.RequestBudget.LONG_WAIT_MS }

internal fun longRefusalMs(http: androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException): Long? =
    longRefusalMs(http.responseCode, http.headerFields.entries
        .firstOrNull { it.key?.equals("Retry-After", ignoreCase = true) == true }?.value?.firstOrNull()?.trim())

private fun isLongRefusal(http: androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException): Boolean =
    longRefusalMs(http) != null

private class PlayerLoadErrorHandlingPolicy : DefaultLoadErrorHandlingPolicy(6) {

    // Monotonic ms of the last 429/503 seen and the
    // start of the current continuous rate-limit streak. Shared across every MediaPeriod
    // that uses this single policy instance; AtomicLong because getRetryDelayMsFor runs on
    // the loader thread and getMinimumLoadableRetryCount on the playback thread. 0L = idle.
    private val rateLimitLastHitMs = java.util.concurrent.atomic.AtomicLong(0L)
    private val rateLimitStreakStartMs = java.util.concurrent.atomic.AtomicLong(0L)
    private val refusedLink = RefusedLinkRetry()

    private companion object {
        // No 429/503 for this long -> the streak is considered ended and resets.
        private const val RATE_LIMIT_STREAK_QUIET_RESET_MS = 10_000L
    }

    // Before the first frame nothing is lost by moving on: a source that refuses from the first request is over
    // its own limit, and asking again every few seconds for two minutes only keeps the viewer waiting.
    private fun rateLimitCeilingMs(): Long = rateLimitStreakCeilingMs(
        beforeFirstFrame = !com.nuvio.tv.core.player.PlayerSessionTracker.settled.value &&
            !com.nuvio.tv.core.player.PlayerSessionTracker.firstFrameShown
    )

    override fun getFallbackSelectionFor(
        fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
        loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo
    ): LoadErrorHandlingPolicy.FallbackSelection? {
        val responseCode = loadErrorInfo.exception
            .findCause<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
            ?.responseCode
        if (
            shouldPreferAlternativeHlsTrack(
                responseCode = responseCode,
                dataType = loadErrorInfo.mediaLoadData.dataType,
                alternativeTrackAvailable = fallbackOptions.isFallbackAvailable(
                    LoadErrorHandlingPolicy.FALLBACK_TYPE_TRACK
                )
            )
        ) {
            // A media-segment 404 belongs to the selected rendition. Exclude that
            // rendition first so HLS can continue with another compatible track.
            return LoadErrorHandlingPolicy.FallbackSelection(
                LoadErrorHandlingPolicy.FALLBACK_TYPE_TRACK,
                DefaultLoadErrorHandlingPolicy.DEFAULT_TRACK_EXCLUSION_MS
            )
        }
        return super.getFallbackSelectionFor(fallbackOptions, loadErrorInfo)
    }

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        IndexJumpDeadlineDataSource.retryDelayMsAfterGiveUp(loadErrorInfo.exception, loadErrorInfo.errorCount)
            ?.let { return it }
        // A retry would go on in the new file with the old one's start already read.
        if (loadErrorInfo.exception.findCause<EarlyFetchFileChanged>() != null) return androidx.media3.common.C.TIME_UNSET
        // The server shows the same certificate every time.
        if (com.nuvio.tv.core.network.isCertificateFault(loadErrorInfo.exception)) return androidx.media3.common.C.TIME_UNSET
        val httpException = loadErrorInfo.exception.findCause<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
        if (ProxyCardRule.stopsRetrying(
                beforeFirstFrame = !com.nuvio.tv.core.player.PlayerSessionTracker.firstFrameShown,
                proxyFailed = com.nuvio.tv.core.network.ArcProxy.problemSince(PlaybackConnectionEvents.sessionStartMs) != null,
                sourceAnswered = httpException != null,
                goesDirect = !com.nuvio.tv.core.network.ArcProxy.routes(loadErrorInfo.loadEventInfo.uri.toString())
            )
        ) {
            return androidx.media3.common.C.TIME_UNSET
        }
        if (httpException != null) {
            val code = httpException.responseCode
            val refusals = PlaybackConnectionEvents.refusals
            if (RefusedLinkRetry.applies(
                    code = code,
                    evidence = refusals.evidence(android.os.SystemClock.elapsedRealtime()),
                    firstPictureShown = com.nuvio.tv.core.player.PlayerSessionTracker.firstFrameShown,
                    wholeFile = loadErrorInfo.mediaLoadData.dataType == androidx.media3.common.C.DATA_TYPE_MEDIA &&
                        loadErrorInfo.mediaLoadData.trackType == androidx.media3.common.C.TRACK_TYPE_UNKNOWN,
                    ownOrGrowing = refusals.growingSource ||
                        PlayerMediaSourceFactory.isLoopbackUrl(loadErrorInfo.loadEventInfo.uri.toString())
                )
            ) {
                val waitMs = refusedLink.nextWaitMs(loadErrorInfo.errorCount, android.os.SystemClock.elapsedRealtime())
                    ?: return androidx.media3.common.C.TIME_UNSET
                Log.i("NuvioLoadErrPolicy", "Link refused with $code while the film plays; asked again in $waitMs ms")
                return waitMs
            }
            if (isPermanentHttpStatus(code) || RefusalWatch.loaderStopsOn416(
                    code,
                    loadErrorInfo.loadEventInfo.uri.toString(),
                    PlaybackConnectionEvents.refusals.evidence(android.os.SystemClock.elapsedRealtime())
                )
            ) {
                return androidx.media3.common.C.TIME_UNSET
            }
        }
        // A server naming a long wait keeps refusing until it ends: the next source is the way on.
        if (httpException != null && isLongRefusal(httpException)) {
            return androidx.media3.common.C.TIME_UNSET
        }
        // 429/503 is transient server rate-limiting, not
        // a dead stream. ParallelRangeDataSource already backs off (Retry-After / AIMD depth)
        // and only surfaces to media3 once its own budget is spent; a capped loader retry
        // count would then turn it into a fatal Source error. Track the streak and keep
        // retrying (count uncapped in getMinimumLoadableRetryCount) until the throttle has
        // made zero progress for the ceiling duration, then give up cleanly. The
        // retry delay is set explicitly (NOT via super) because the base policy may treat
        // some response codes (e.g. 503) as permanent -> TIME_UNSET -> instant fatal.
        if (httpException != null &&
            (httpException.responseCode == 429 || httpException.responseCode == 503)) {
            val now = android.os.SystemClock.elapsedRealtime()
            val last = rateLimitLastHitMs.getAndSet(now)
            if (last == 0L || now - last > RATE_LIMIT_STREAK_QUIET_RESET_MS) {
                rateLimitStreakStartMs.set(now)
            }
            val streakMs = now - rateLimitStreakStartMs.get()
            if (streakMs > rateLimitCeilingMs()) {
                Log.w(
                    "NuvioLoadErrPolicy",
                    "Rate-limit streak ${streakMs}ms > ceiling; giving up (clean fatal for failover)"
                )
                rateLimitLastHitMs.set(0L)
                return androidx.media3.common.C.TIME_UNSET
            }
            return rateLimitRetryDelayMs(
                loadErrorInfo.errorCount,
                ParallelRangeRetryAfter.parseHeaderMs(
                    httpException.headerFields.entries
                        .firstOrNull { it.key?.equals("Retry-After", ignoreCase = true) == true }
                        ?.value?.firstOrNull()?.trim()
                )
            )
        }

        // NuvioTV fork: a malformed-container error (a Usenet zero-fill hole the
        // extractor resync could not clear) will not un-malform on retry - the same
        // bytes fail identically. Surface it immediately (no backoff retries) so the
        // player's mid-play failover can switch sources, matching the permanent-HTTP
        // handling above. Recoverable holes never reach here (the extractor swallows
        // them), so only genuinely unrecoverable corruption is short-circuited.
        val malformed = loadErrorInfo.exception.findCause<androidx.media3.common.ParserException>() != null ||
            loadErrorInfo.exception.findCause<IllegalStateException>()?.message?.contains("varint") == true
        if (malformed) {
            return androidx.media3.common.C.TIME_UNSET
        }
        val timeout = loadErrorInfo.exception.findCause<SocketTimeoutException>() != null
        return if (timeout) {
            when (loadErrorInfo.errorCount) {
                1 -> 750L
                2 -> 1500L
                else -> 3000L
            }
        } else super.getRetryDelayMsFor(loadErrorInfo)
    }

    override fun getMinimumLoadableRetryCount(dataType: Int): Int {
        // Once the loaded part has run out, the refusal comes through and the source is asked for the file again.
        if (refusedLink.waiting(android.os.SystemClock.elapsedRealtime())) return 1
        val last = rateLimitLastHitMs.get()
        if (last != 0L) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - last <= RATE_LIMIT_STREAK_QUIET_RESET_MS &&
                now - rateLimitStreakStartMs.get() <= rateLimitCeilingMs()
            ) {
                // Active throttle streak within budget: never fatal on the retry count.
                // getRetryDelayMsFor owns the give-up (ceiling -> C.TIME_UNSET).
                return Int.MAX_VALUE
            }
        }
        return super.getMinimumLoadableRetryCount(dataType)
    }
}

// A continuous throttle with zero successful progress longer than this is treated as a dead stream: one clean
// fatal so mid-play source failover can act. Longer delays failover; shorter gives up on storms that recover.
internal const val RATE_LIMIT_STREAK_CEILING_MS = 120_000L
internal const val RATE_LIMIT_START_CEILING_MS = 15_000L

// Kept under the streak's quiet reset, so waiting as asked never restarts the streak and hides a source that keeps refusing.
internal const val RATE_LIMIT_RETRY_AFTER_CAP_MS = 8_000L

internal fun rateLimitRetryDelayMs(errorCount: Int, retryAfterMs: Long?): Long {
    val backoff = minOf(1000L * errorCount, 5_000L)
    val asked = retryAfterMs?.coerceIn(0L, RATE_LIMIT_RETRY_AFTER_CAP_MS) ?: 0L
    return maxOf(backoff, asked)
}

internal fun rateLimitStreakCeilingMs(beforeFirstFrame: Boolean): Long =
    if (beforeFirstFrame) RATE_LIMIT_START_CEILING_MS else RATE_LIMIT_STREAK_CEILING_MS

internal fun shouldPreferAlternativeHlsTrack(
    responseCode: Int?,
    dataType: Int,
    alternativeTrackAvailable: Boolean
): Boolean =
    responseCode == 404 &&
        dataType == C.DATA_TYPE_MEDIA &&
        alternativeTrackAvailable

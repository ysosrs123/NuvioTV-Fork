package com.nuvio.tv.core.player

import android.content.Context
import android.text.Layout
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.data.local.TrailerSettingsDataStore
import com.nuvio.tv.data.trailer.InAppYouTubeExtractor
import com.nuvio.tv.data.trailer.TrailerSubtitleTrack
import com.nuvio.tv.data.trailer.pickTrailerSubtitle
import com.nuvio.tv.ui.screens.player.SdhFilteringTextOutput
import com.nuvio.tv.ui.screens.settings.MemoryBudget
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Application-scoped singleton that holds a single ExoPlayer instance dedicated to
 * trailer/preview playback on the home screen.
 *
 * Creating and tearing down ExoPlayer for every poster focus is extremely expensive
 * (codec init, hardware decoder allocation). This pool keeps one instance alive and
 * reuses it across focus changes. The player is stopped and cleared between uses but
 * never released until the process dies or [release] is explicitly called.
 *
 * When the full-screen player needs hardware decoders, call [yield] to free
 * codec resources without destroying the instance. Call [reclaim] when returning to
 * the home screen to lazily rebuild if needed.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Singleton
class TrailerPlayerPool @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playerSettingsDataStore: PlayerSettingsDataStore,
    private val trailerMediaCache: com.nuvio.tv.data.trailer.TrailerMediaCache,
    private val trailerSettingsDataStore: TrailerSettingsDataStore,
    private val youTubeExtractor: InAppYouTubeExtractor
) {
    companion object {
        private const val TAG = "TrailerPlayerPool"

        // A trailer plays on top of the home UI and its image caches, so it gets a small byte cap
        // rather than Media3's default (~144 MB for video + audio). Low-RAM sticks get the smallest.
        private const val LOW_RAM_TRAILER_BUFFER_MB = 48
        private const val TRAILER_BUFFER_MB = 100

        /** How long a carried trailer keeps playing unseen while the details page opens. */
        const val CARRY_WINDOW_MS = 5_000L
    }

    private var _player: ExoPlayer? = null
    @Volatile private var owner: Any? = null
    private val yielded = AtomicBoolean(false)
    private val released = AtomicBoolean(false)
    private val screensaverSuppressed = AtomicBoolean(false)
    private val settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _isTrailerPlaying = MutableStateFlow(false)
    val isTrailerPlaying: StateFlow<Boolean> = _isTrailerPlaying.asStateFlow()

    private val _subtitleStyle = MutableStateFlow(SubtitleStyleSettings())
    val subtitleStyle: StateFlow<SubtitleStyleSettings> = _subtitleStyle.asStateFlow()

    @Volatile
    private var cachedForceNative: Boolean = false

    @Volatile
    private var cachedPlayerSettings: PlayerSettings? = null

    @Volatile
    private var cachedSubtitlesEnabled: Boolean = false

    @Volatile
    private var cachedContinueFromHome: Boolean = false

    @Volatile
    private var cachedPlayInBackground: Boolean = false

    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private val _expiredCarries = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** Items whose carried trailer was not claimed in time; their details page starts its own trailer instead. */
    val expiredCarries: kotlinx.coroutines.flow.SharedFlow<String> = _expiredCarries

    private val carrySlot = TrailerCarrySlot(
        windowMs = CARRY_WINDOW_MS,
        schedule = { delayMs, task ->
            val run = Runnable { task() }
            mainHandler.postDelayed(run, delayMs)
            ({ mainHandler.removeCallbacks(run) })
        },
        onExpired = { itemId ->
            if (owner == null) stop()
            _expiredCarries.tryEmit(itemId)
        }
    )

    // Kept current so a player rebuilt after [yield] picks up buffer changes made since launch.
    init {
        settingsScope.launch {
            runCatching {
                playerSettingsDataStore.nuvioPerformanceModeEnabled.collect { cachedForceNative = it }
            }
        }
        settingsScope.launch {
            runCatching {
                playerSettingsDataStore.playerSettings.collect {
                    cachedPlayerSettings = it
                    _subtitleStyle.value = it.subtitleStyle
                }
            }
        }
        settingsScope.launch {
            runCatching {
                trailerSettingsDataStore.settings.collect {
                    cachedSubtitlesEnabled = it.subtitlesEnabled
                    cachedContinueFromHome = it.continueFromHome
                    cachedPlayInBackground = it.playInBackground
                }
            }
        }
    }

    /**
     * The caption track to sideload for [streamUrl], or null when trailer subtitles are off,
     * the trailer has no captions, or none match the preferred languages.
     */
    fun subtitleFor(streamUrl: String): TrailerSubtitleTrack? {
        if (!cachedSubtitlesEnabled) return null
        val style = cachedPlayerSettings?.subtitleStyle ?: return null
        return pickTrailerSubtitle(
            youTubeExtractor.captionTracks(streamUrl),
            style.preferredLanguage,
            style.secondaryPreferredLanguage
        )
    }

    /**
     * Returns the shared trailer ExoPlayer, creating it lazily if needed.
     * Returns null if [release] was called (process shutdown) or while the OLED
     * screensaver has suppressed trailer playback via [setScreensaverSuppressed].
     */
    fun acquire(owner: Any): ExoPlayer? {
        if (released.get()) return null
        if (screensaverSuppressed.get()) return null
        if (yielded.get()) {
            // Reclaim was not called yet but someone wants the player — rebuild.
            reclaim()
        }
        deferredStop.cancel()
        return (_player ?: createPlayer().also { _player = it }).also {
            it.setVideoChangeFrameRateStrategy(FrameRateHintPolicy.trailerStrategy(cachedPlayerSettings?.frameRateMatchingMode))
            this.owner = owner
            carrySlot.onAcquired()
            val pool = java.lang.ref.WeakReference(this)
            com.nuvio.tv.core.atmosphere.sound.AtmosSoundGate.hold(this, stillHolding = {
                pool.get()?.let { it.owner != null || it.carrySlot.carry != null } == true
            })
        }
    }

    fun isOwner(owner: Any): Boolean = this.owner === owner

    suspend fun preload(source: com.nuvio.tv.data.trailer.TrailerPlaybackSource) {
        if (!released.get() && !yielded.get() && !screensaverSuppressed.get()) trailerMediaCache.preload(source)
    }

    /** An outgoing screen must not stop a newer screen's preview during a transition. */
    fun stop(owner: Any) {
        if (!isOwner(owner)) return
        this.owner = null
        if (carrySlot.keepsPlaying()) return
        stop()
    }

    /** The link the owner has prepared (null after it failed), so a carry can tell the player still holds it. */
    @androidx.annotation.MainThread
    fun noteLoaded(owner: Any, url: String?) {
        if (isOwner(owner)) carrySlot.onLoaded(url)
    }

    /**
     * Main thread. The Home trailer for [itemId] keeps playing, unseen, while its details page opens, when the viewer
     * has the switch on and the player is playing that very link. False when nothing is carried.
     */
    @androidx.annotation.MainThread
    fun offerCarry(itemId: String, videoUrl: String?, audioUrl: String?): Boolean {
        val player = _player
        if (!TrailerCarryRules.offers(
                switchOn = cachedContinueFromHome,
                videoUrl = videoUrl,
                loadedUrl = carrySlot.loadedUrl,
                hasPlayer = player != null,
                playWhenReady = player?.playWhenReady == true,
                ended = player?.playbackState == Player.STATE_ENDED,
                hasMedia = player?.currentMediaItem != null,
                failed = player?.playerError != null
            )
        ) return false
        carrySlot.offer(TrailerCarry(itemId, videoUrl!!, audioUrl, cachedPlayInBackground, volume = player!!.volume))
        Log.d(TAG, "Carrying the Home trailer into details")
        return true
    }

    @androidx.annotation.MainThread
    fun carryFor(itemId: String): TrailerCarry? = carrySlot.carry?.takeIf { it.itemId == itemId }

    /** The carried trailer when [owner] takes it as it is playing, with no new load; null otherwise. */
    @androidx.annotation.MainThread
    fun claimCarry(owner: Any, videoUrl: String): TrailerCarry? =
        if (isOwner(owner)) carrySlot.claim(videoUrl) else null

    /** Home's volume for a carried trailer that is still waiting for its new screen. */
    @androidx.annotation.MainThread
    fun pendingCarryVolume(videoUrl: String): Float? = carrySlot.pendingFor(videoUrl)?.volume

    /** The details page will not use the carried trailer after all. */
    @androidx.annotation.MainThread
    fun dropCarry(itemId: String) {
        if (carrySlot.drop(itemId) && owner == null) stop()
    }

    private val deferredStop by lazy {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        DeferredStop(
            whenIdle = { run -> android.os.Looper.myQueue().addIdleHandler { run.run(); false } },
            after = { delayMs, run -> handler.postDelayed(run, delayMs) }
        )
    }

    /**
     * Pauses at once, so the trailer stops on screen in the same frame. Stopping and clearing the
     * player waits on its playback thread, so that part runs when the main thread is next idle
     * (or after a short cap), not inside the first frame of the move. A new [acquire] cancels it.
     */
    fun stopWhenIdle(owner: Any) {
        if (!isOwner(owner)) return
        this.owner = null
        if (carrySlot.keepsPlaying()) return
        _player?.let { player -> runCatching { player.playWhenReady = false } }
        _isTrailerPlaying.value = false
        deferredStop.schedule { if (this.owner == null) stop() }
    }

    /**
     * Stops playback and clears media but keeps the instance alive for reuse.
     * Call this when the trailer is no longer visible (poster lost focus, screen change).
     */
    fun stop() {
        com.nuvio.tv.core.atmosphere.sound.AtmosSoundGate.drop(this)
        carrySlot.reset()
        _player?.let { player ->
            runCatching {
                player.playWhenReady = false
                player.stop()
                player.clearMediaItems()
            }
        }
        _isTrailerPlaying.value = false
    }

    /**
     * While suppressed, [acquire] returns null so every trailer start silently no-ops.
     * Set by the OLED screensaver on engage (together with [stop]) and cleared on wake.
     * Trailers resume on their next natural trigger (focus change or hero rotation).
     */
    fun setScreensaverSuppressed(suppressed: Boolean) {
        screensaverSuppressed.set(suppressed)
    }

    /**
     * Releases codec resources so the detail-screen player can claim hardware decoders.
     * The ExoPlayer instance is released here; [reclaim] will create a fresh one.
     */
    fun yield() {
        owner = null
        carrySlot.reset()
        com.nuvio.tv.core.atmosphere.sound.AtmosSoundGate.drop(this)
        if (yielded.compareAndSet(false, true)) {
            Log.d(TAG, "Yielding trailer player for detail playback")
            _isTrailerPlaying.value = false
            _player?.let { player ->
                runCatching { player.stop() }
                runCatching { player.clearMediaItems() }
                runCatching { player.release() }
            }
            _player = null
        }
    }

    /**
     * Re-creates the player after a [yield]. Safe to call multiple times.
     */
    fun reclaim() {
        if (released.get()) return
        if (yielded.compareAndSet(true, false)) {
            Log.d(TAG, "Reclaiming trailer player")
            // Player will be lazily created on next acquire()
        }
    }

    /**
     * Permanently releases the player. Called on process death / Application.onTerminate.
     */
    fun release() {
        owner = null
        carrySlot.reset()
        com.nuvio.tv.core.atmosphere.sound.AtmosSoundGate.drop(this)
        if (released.compareAndSet(false, true)) {
            _isTrailerPlaying.value = false
            _player?.let { player ->
                runCatching { player.stop() }
                runCatching { player.clearMediaItems() }
                runCatching { player.release() }
            }
            _player = null
        }
    }

    private fun createPlayer(): ExoPlayer {
        val forceNative = cachedForceNative
        val targetBufferMb = trailerTargetBufferMb(cachedPlayerSettings)
        Log.d(
            TAG,
            "Creating shared trailer ExoPlayer instance with forceNativeAllocation = $forceNative, " +
                "targetBufferMb = $targetBufferMb"
        )
        val loadControlBuilder = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 30_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 3_000
            )
            .setTargetBufferBytes(targetBufferMb * 1024 * 1024)
            // The byte cap must hold even before minBufferMs is reached, or a high-bitrate
            // trailer keeps allocating until the process is killed for low memory.
            .setPrioritizeTimeOverSizeThresholds(false)
        if (forceNative) {
            val allocator = DefaultAllocator(
                /* trimOnReset = */ true,
                /* individualAllocationSize = */ 65536,
                /* initialAllocationCount = */ 0,
                /* forceNativeAllocation = */ true
            )
            loadControlBuilder.setAllocator(allocator)
        }
        val loadControl = loadControlBuilder.build()
        val trackSelector = TrailerTrackSelector(context).apply {
            setParameters(
                buildUponParameters()
                    .setMaxVideoSizeSd()
                    .clearVideoSizeConstraints()
                    .setForceHighestSupportedBitrate(true)
                    .setMaxVideoSize(Integer.MAX_VALUE, Integer.MAX_VALUE)
            )
        }
        val renderersFactory = object : DefaultRenderersFactory(context) {
            private var waitingFactory: androidx.media3.exoplayer.mediacodec.MediaCodecAdapter.Factory? = null

            // A trailer opened just after a film closed waits for the film's decoder to be released.
            override fun getCodecAdapterFactory(): androidx.media3.exoplayer.mediacodec.MediaCodecAdapter.Factory =
                waitingFactory ?: LeavingScreenCodecAdapterFactory(
                    super.getCodecAdapterFactory(),
                    VideoCodecClose(),
                    who = "trailer"
                ).also { waitingFactory = it }

            override fun buildTextRenderers(
                context: Context,
                output: TextOutput,
                outputLooper: android.os.Looper,
                extensionRendererMode: Int,
                out: ArrayList<Renderer>
            ) {
                super.buildTextRenderers(
                    context,
                    SdhFilteringTextOutput(CenteredTextOutput(output)) { cachedPlayerSettings?.subtitleStyle?.effectiveStripSdh == true },
                    outputLooper,
                    extensionRendererMode,
                    out
                )
            }
        }
        return ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(trailerMediaCache.playbackFactory()))
            .setLoadControl(loadControl)
            .setTrackSelector(trackSelector)
            .setBandwidthMeter(
                DefaultBandwidthMeter.Builder(context)
                    .setInitialBitrateEstimate(50_000_000L) // 50 Mbps – force highest HLS variant from start
                    .build()
            )
            .setVideoChangeFrameRateStrategy(FrameRateHintPolicy.trailerStrategy(cachedPlayerSettings?.frameRateMatchingMode))
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF
                addAnalyticsListener(com.nuvio.tv.core.report.ArcVideoDecoders.watch(this, "trailer"))
                addListener(object : Player.Listener {
                    override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                        TrailerFormatNote.record(currentMediaItem?.localConfiguration?.uri?.host, tracks)
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        _isTrailerPlaying.value = isPlaying
                    }
                })
            }
    }

    /** Trailer cap for this device tier, lowered further when the user set a smaller Target Buffer Size. */
    private fun trailerTargetBufferMb(settings: PlayerSettings?): Int {
        val tierCapMb = if (MemoryBudget.isLowRamTier) LOW_RAM_TRAILER_BUFFER_MB else TRAILER_BUFFER_MB
        val userTargetMb = settings
            ?.takeIf { it.bufferEngineEnabled && !it.bufferBudgetManaged }
            ?.let { MemoryBudget.effectiveBufferMb(it.bufferSettings.targetBufferSizeMb) }
            ?: return tierCapMb
        return userTargetMb.coerceAtMost(tierCapMb)
    }
}

/**
 * YouTube caption tracks carry their own placement (commonly `align:start
 * position:0%`), which drops trailer subtitles into a corner. Clearing the cue
 * geometry lets SubtitleView fall back to its standard centred bottom position.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class CenteredTextOutput(private val delegate: TextOutput) : TextOutput {
    override fun onCues(cueGroup: CueGroup) {
        delegate.onCues(CueGroup(cueGroup.cues.map(::center), cueGroup.presentationTimeUs))
    }

    @Suppress("DEPRECATION")
    @Deprecated("Uses the deprecated Media3 callback for text outputs.")
    override fun onCues(cues: List<Cue>) {
        delegate.onCues(cues.map(::center))
    }

    private fun center(cue: Cue): Cue = cue.buildUpon()
        .setPosition(Cue.DIMEN_UNSET)
        .setPositionAnchor(Cue.TYPE_UNSET)
        .setLine(Cue.DIMEN_UNSET, Cue.LINE_TYPE_FRACTION)
        .setLineAnchor(Cue.TYPE_UNSET)
        .setSize(Cue.DIMEN_UNSET)
        .setTextAlignment(Layout.Alignment.ALIGN_CENTER)
        .build()
}

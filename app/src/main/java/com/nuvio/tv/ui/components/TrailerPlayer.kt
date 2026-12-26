package com.nuvio.tv.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import com.nuvio.tv.core.player.LetterboxDetector
import com.nuvio.tv.core.player.LetterboxSampler
import com.nuvio.tv.core.player.LetterboxTracker
import com.nuvio.tv.core.player.LocalTrailerPlayerPool
import com.nuvio.tv.core.player.TrailerPlayerPool
import com.nuvio.tv.core.player.applyTrailerVolume
import com.nuvio.tv.core.player.TrailerColourFix
import com.nuvio.tv.core.player.TrailerVideoPlane
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.data.trailer.TrailerPlaybackFailures
import com.nuvio.tv.data.trailer.TrailerSubtitleTrack
import com.nuvio.tv.data.trailer.YouTubeRefusalPolicy
import com.nuvio.tv.data.trailer.isYouTubeVideoRefusal
import com.nuvio.tv.ui.screens.player.EXO_SUBTITLE_BASE_SP
import com.nuvio.tv.ui.screens.player.exoSubtitleEdges
import com.nuvio.tv.ui.screens.player.resolvedSubtitleTypeface
import com.nuvio.tv.data.trailer.YoutubeChunkedDataSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import android.graphics.Typeface
import android.net.Uri
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.SurfaceView
import android.view.TextureView
import com.nuvio.tv.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.min

private fun buildTrailerMediaItem(videoUrl: String, subtitle: TrailerSubtitleTrack?): MediaItem =
    MediaItem.Builder()
        .setUri(videoUrl)
        .apply {
            if (subtitle != null) {
                setSubtitleConfigurations(
                    listOf(
                        MediaItem.SubtitleConfiguration.Builder(Uri.parse(subtitle.url))
                            .setMimeType(MimeTypes.TEXT_VTT)
                            .setLanguage(subtitle.languageCode)
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build()
                    )
                )
            }
        }
        .build()

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
/**
 * Fork: uniform zoom applied to every trailer surface (hero, detail, shared
 * overlay, poster card). 1.0 = no crop. A value like 1.10 trims most of the
 * letterbox on 2.39:1 trailers but loses ~5% off every edge, including the
 * network logos in the safe area. Tune
 * here; callers may still override per surface.
 */
const val TRAILER_OVERSCAN_ZOOM = 1.0f

@Composable
fun TrailerPlayer(
    trailerUrl: String?,
    trailerAudioUrl: String? = null,
    isPlaying: Boolean,
    isPaused: Boolean = false,
    onEnded: () -> Unit,
    onError: () -> Unit = {},
    onFirstFrameRendered: () -> Unit = {},
    muted: Boolean = false,
    volume: Float = 1f,
    seekRequestToken: Int = 0,
    seekDeltaMs: Long = 0L,
    onProgressChanged: (positionMs: Long, durationMs: Long) -> Unit = { _, _ -> },
    onRemoteKey: (keyCode: Int, action: Int, repeatCount: Int) -> Boolean = { _, _, _ -> false },
    cropToFill: Boolean = false,
    transparentVideoBackground: Boolean = false,
    onVideoAspectRatioChanged: (Float) -> Unit = {},
    overscanZoom: Float = TRAILER_OVERSCAN_ZOOM,
    autoCropLetterbox: Boolean = false,
    modifier: Modifier = Modifier,
    enter: EnterTransition = fadeIn(animationSpec = tween(800)),
    exit: ExitTransition = fadeOut(animationSpec = tween(500)),
    trailerPlayerPool: TrailerPlayerPool? = null,
    videoPlane: TrailerVideoPlane = TrailerVideoPlane.TEXTURE
) {
    val onVideoPlane = videoPlane == TrailerVideoPlane.SURFACE
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateAsState()
    val playbackActive = isPlaying && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val playerOwner = remember { Any() }
    val currentIsPaused by rememberUpdatedState(isPaused)
    val currentOnEnded by rememberUpdatedState(onEnded)
    val currentIsPlaying by rememberUpdatedState(isPlaying)
    val currentOnError by rememberUpdatedState(onError)
    val currentOnFirstFrameRendered by rememberUpdatedState(onFirstFrameRendered)
    val currentOnProgressChanged by rememberUpdatedState(onProgressChanged)
    val currentOnRemoteKey by rememberUpdatedState(onRemoteKey)
    val currentOnVideoAspectRatioChanged by rememberUpdatedState(onVideoAspectRatioChanged)
    val hasRenderedFirstFrameState = remember(trailerUrl) { mutableStateOf(false) }
    var hasRenderedFirstFrame by hasRenderedFirstFrameState
    val currentHasRenderedFirstFrameState by rememberUpdatedState(hasRenderedFirstFrameState)
    val popupBackdrop = com.nuvio.tv.ui.v2.components.LocalPopupGlassBackdrop.current
    val rendersLiveFrames = playbackActive && !isPaused && hasRenderedFirstFrame
    DisposableEffect(popupBackdrop, rendersLiveFrames) {
        if (rendersLiveFrames) popupBackdrop?.attachTrailer()
        onDispose { if (rendersLiveFrames) popupBackdrop?.detachTrailer() }
    }
    val playerAlphaState = animateFloatAsState(
        targetValue = if (isPlaying && hasRenderedFirstFrame) 1f else 0f,
        animationSpec = if (onVideoPlane) snap() else tween(durationMillis = 300),
        label = "trailerFirstFrameAlpha"
    )
    val playerViewRef = remember { mutableStateOf<PlayerView?>(null) }
    var letterboxZoom by remember(trailerUrl) { mutableFloatStateOf(1f) }
    val letterboxZoomState = animateFloatAsState(
        targetValue = if (autoCropLetterbox) letterboxZoom else 1f,
        animationSpec = tween(durationMillis = 400),
        label = "trailerLetterboxZoom"
    )

    // Resolve pool: explicit parameter > CompositionLocal
    val resolvedPool = trailerPlayerPool ?: LocalTrailerPlayerPool.current
    var subtitleTrack by remember { mutableStateOf<TrailerSubtitleTrack?>(null) }
    var subtitleFailedUrl by remember { mutableStateOf<String?>(null) }
    val subtitleStyle by remember(resolvedPool) {
        resolvedPool?.subtitleStyle ?: MutableStateFlow(SubtitleStyleSettings())
    }.collectAsState()
    val context = LocalContext.current
    val subtitleTypeface = remember(subtitleStyle) { resolvedSubtitleTypeface(context, subtitleStyle) }

    LaunchedEffect(resolvedPool, trailerUrl, trailerAudioUrl, isPlaying, lifecycleState) {
        if (!isPlaying && lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && !trailerUrl.isNullOrBlank()) {
            resolvedPool?.preload(com.nuvio.tv.data.trailer.TrailerPlaybackSource(trailerUrl, trailerAudioUrl))
        }
    }

    // Acquire only for a visible, resumed preview. A resolved URL alone must not
    // allocate a player during Details metadata loading or an outgoing transition.
    var trailerPlayer by remember(resolvedPool) { mutableStateOf<ExoPlayer?>(null) }
    var playbackGeneration by remember { mutableIntStateOf(0) }
    var prepareStartedAtMs by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    var loadedTrailerUrl by remember { mutableStateOf<String?>(null) }
    val hasTrailer = !trailerUrl.isNullOrBlank()
    DisposableEffect(resolvedPool, lifecycleOwner, isPlaying, hasTrailer) {
        val binding = com.nuvio.tv.core.player.TrailerLifecycleBinding(
            lifecycleOwner.lifecycle,
            resume = {
                if (isPlaying && hasTrailer) {
                    trailerPlayer = resolvedPool?.acquire(playerOwner)
                    playbackGeneration++
                }
            },
            pause = { resolvedPool?.stop(playerOwner) },
            dispose = { resolvedPool?.stopWhenIdle(playerOwner) }
        )
        onDispose { binding.close() }
    }

    // Home's volume applies only to the playback it was carried into, and only until the mute setting here changes.
    var carriedVolume by remember(trailerUrl) { mutableStateOf<Float?>(null) }
    var carriedForMuted by remember(trailerUrl) { mutableStateOf<Boolean?>(null) }

    // Configure player settings when acquired
    LaunchedEffect(trailerPlayer, playbackGeneration, muted, volume, cropToFill, carriedVolume) {
        val player = trailerPlayer ?: return@LaunchedEffect
        if (resolvedPool?.isOwner(playerOwner) != true) return@LaunchedEffect
        player.applyTrailerVolume(
            carriedVolume?.takeIf { carriedForMuted == muted }
                ?: trailerUrl?.let { resolvedPool?.pendingCarryVolume(it) }
                ?: if (muted) 0f else volume
        )
        player.videoScalingMode = if (cropToFill) {
            C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
        } else {
            C.VIDEO_SCALING_MODE_SCALE_TO_FIT
        }
    }

    // Keep the player consistent with the effect key when acquisition triggers recomposition.
    val acquiredPlayer = trailerPlayer
    LaunchedEffect(playbackActive, playbackGeneration, trailerUrl, trailerAudioUrl, acquiredPlayer) {
        hasRenderedFirstFrame = false
        val player = acquiredPlayer ?: return@LaunchedEffect
        if (resolvedPool?.isOwner(playerOwner) != true) return@LaunchedEffect
        if (playbackActive && trailerUrl != null) {
            // A carry that failed during the hand-over is claimed and dropped, so it can't restart the trailer later.
            val carried = resolvedPool?.claimCarry(playerOwner, trailerUrl)?.takeIf { player.playerError == null }
            if (carried != null) {
                carriedVolume = carried.volume
                carriedForMuted = muted
                player.applyTrailerVolume(carried.volume)
                // The Home trailer carried into this screen: it is already playing, so only the picture moves here.
                // Its first frame on this screen's surface is reported by the listener below.
                loadedTrailerUrl = trailerUrl
                player.playWhenReady = !currentIsPaused
                return@LaunchedEffect
            }
            carriedVolume = null
            val subtitle = if (subtitleFailedUrl == trailerUrl) null else resolvedPool?.subtitleFor(trailerUrl)
            subtitleTrack = subtitle
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setPreferredTextLanguage(subtitle?.languageCode)
                .build()
            if (!trailerAudioUrl.isNullOrBlank()) {
                val mediaSourceFactory = DefaultMediaSourceFactory(YoutubeChunkedDataSourceFactory())
                    .setLoadErrorHandlingPolicy(YouTubeRefusalPolicy())
                val videoSource = mediaSourceFactory.createMediaSource(buildTrailerMediaItem(trailerUrl, subtitle))
                val audioSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(trailerAudioUrl))
                player.setMediaSource(MergingMediaSource(videoSource, audioSource))
            } else {
                player.setMediaItem(buildTrailerMediaItem(trailerUrl, subtitle))
            }
            loadedTrailerUrl = trailerUrl
            prepareStartedAtMs = android.os.SystemClock.elapsedRealtime()
            android.util.Log.d("TrailerPlayback", "prepare plane=${videoPlane.logName} provider=${if (trailerUrl.contains(".media-imdb.com")) "imdb" else "other"} separateAudio=${!trailerAudioUrl.isNullOrBlank()}")
            player.prepare()
            player.playWhenReady = !currentIsPaused
            resolvedPool?.noteLoaded(playerOwner, trailerUrl)
        }
    }

    LaunchedEffect(isPaused, playbackActive, playbackGeneration, trailerPlayer) {
        val player = trailerPlayer ?: return@LaunchedEffect
        if (!playbackActive || resolvedPool?.isOwner(playerOwner) != true) return@LaunchedEffect
        player.playWhenReady = !isPaused
    }

    LaunchedEffect(autoCropLetterbox, hasRenderedFirstFrame, trailerPlayer) {
        letterboxZoom = 1f
        if (!autoCropLetterbox || !hasRenderedFirstFrame) return@LaunchedEffect
        val player = trailerPlayer ?: return@LaunchedEffect
        val tracker = LetterboxTracker()
        val sampler = LetterboxSampler()
        try {
            while (true) {
                delay(LetterboxDetector.SAMPLE_INTERVAL_MS)
                if (LetterboxDetector.isSampleWindowOver(player.currentPosition, player.duration)) break
                if (!player.isPlaying) continue
                val bar = when (val view = playerViewRef.value?.videoSurfaceView) {
                    is TextureView -> sampler.sample(view)
                    is SurfaceView -> sampler.sample(view)
                    else -> null
                } ?: continue
                letterboxZoom = tracker.onSample(bar) ?: continue
                break
            }
        } finally {
            sampler.release()
        }
    }

    LaunchedEffect(seekRequestToken, seekDeltaMs, trailerPlayer) {
        val player = trailerPlayer ?: return@LaunchedEffect
        if (seekRequestToken <= 0 || resolvedPool?.isOwner(playerOwner) != true) return@LaunchedEffect
        val duration = player.duration.takeIf { it > 0 } ?: 0L
        val current = player.currentPosition
        val target = (current + seekDeltaMs).coerceIn(0L, duration.coerceAtLeast(0L))
        player.seekTo(target)
    }

    LaunchedEffect(trailerPlayer, playbackActive, playbackGeneration) {
        val player = trailerPlayer ?: return@LaunchedEffect
        while (playbackActive && resolvedPool?.isOwner(playerOwner) == true) {
            val position = player.currentPosition.coerceAtLeast(0L)
            val duration = player.duration.takeIf { it > 0 } ?: 0L
            currentOnProgressChanged(position, duration)
            delay(250)
        }
        currentOnProgressChanged(0L, 0L)
    }

    DisposableEffect(trailerPlayer) {
        val player = trailerPlayer ?: return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                if (resolvedPool?.isOwner(playerOwner) == true && videoSize.width > 0 && videoSize.height > 0) {
                    currentOnVideoAspectRatioChanged(videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (trailerStoppedForGood(
                        owner = resolvedPool?.isOwner(playerOwner) == true,
                        showing = currentIsPlaying,
                        playbackState = playbackState,
                        playWhenReady = player.playWhenReady,
                        failed = player.playerError != null
                    )
                ) {
                    currentOnEnded()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (resolvedPool?.isOwner(playerOwner) != true) return
                val failedUrl = loadedTrailerUrl
                val caption = subtitleTrack
                if (caption != null && failedUrl != null && subtitleFailedUrl != failedUrl &&
                    !failedOutsideCaption(error, caption.url)
                ) {
                    // A caption that fails to load must not cost the trailer: play it again without one.
                    subtitleFailedUrl = failedUrl
                    subtitleTrack = null
                    playbackGeneration++
                    return
                }
                loadedTrailerUrl = null
                resolvedPool?.noteLoaded(playerOwner, null)
                failedUrl?.let { TrailerPlaybackFailures.report(it, refused = isYouTubeVideoRefusal(error)) }
                if (currentIsPlaying) currentOnError()
            }

            override fun onRenderedFirstFrame() {
                if (resolvedPool?.isOwner(playerOwner) != true) return
                onVideoSizeChanged(player.videoSize)
                currentHasRenderedFirstFrameState.value = true
                loadedTrailerUrl?.let(TrailerPlaybackFailures::reportPlayed)
                // A seek renders a first frame again: only the one after prepare is the start time.
                if (prepareStartedAtMs != 0L) {
                    android.util.Log.d("TrailerPlayback", "plane=${videoPlane.logName} firstFrameAfterPrepareMs=${android.os.SystemClock.elapsedRealtime() - prepareStartedAtMs} resolution=${player.videoSize.width}x${player.videoSize.height}")
                    prepareStartedAtMs = 0L
                }
                currentOnFirstFrameRendered()
            }
        }
        player.addListener(listener)
        onDispose {
            runCatching { player.removeListener(listener) }
            // The acquisition effect relinquishes only this screen's ownership.
        }
    }

    val noirGrey = LocalNoirPosters.current
    if (trailerPlayer != null) {
        // A fading layer hides a video plane instead of fading it, so the screen around it does the fades.
        AnimatedVisibility(
            visible = playbackActive && hasTrailer,
            enter = if (onVideoPlane) EnterTransition.None else enter,
            exit = if (onVideoPlane) ExitTransition.None else exit
        ) {
          key(videoPlane) {
            AndroidView(
                factory = { ctx ->
                    val layout = if (onVideoPlane) R.layout.trailer_player_view_surface else R.layout.trailer_player_view
                    android.util.Log.d("TrailerPlayback", "view plane=${videoPlane.logName}")
                    (LayoutInflater.from(ctx).inflate(layout, null) as PlayerView).apply {
                        playerViewRef.value = this
                        if (transparentVideoBackground) {
                            setBackgroundColor(android.graphics.Color.TRANSPARENT)
                            setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                            (videoSurfaceView as? android.view.TextureView)?.isOpaque = false
                        }
                        player = trailerPlayer
                        isFocusable = false
                        isFocusableInTouchMode = false
                        setOnKeyListener { _, keyCode, event ->
                            currentOnRemoteKey(keyCode, event.action, event.repeatCount)
                        }
                        keepScreenOn = true
                        subtitleView?.apply {
                            setApplyEmbeddedStyles(false)
                            setApplyEmbeddedFontSizes(false)
                            setBottomPaddingFraction(SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION)
                        }
                        resizeMode = if (cropToFill) {
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        } else {
                            AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                    }
                },
                update = { view ->
                    // A layout preference can change without replacing this AndroidView.
                    (view.videoSurfaceView as? android.view.TextureView)?.let { texture ->
                        if (texture.isOpaque == transparentVideoBackground) {
                            texture.isOpaque = !transparentVideoBackground
                        }
                        texture.setLayerPaint(if (noirGrey) noirTrailerPaint else TrailerColourFix.paint)
                    }
                    // Re-attach player in case it was reclaimed after yield
                    if (view.player !== trailerPlayer) {
                        view.player = trailerPlayer
                    }
                    view.subtitleView?.applyTrailerSubtitleStyle(subtitleStyle, subtitleTypeface)
                    view.resizeMode = if (cropToFill) {
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    } else {
                        AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                },
                onRelease = { view ->
                    playerViewRef.value = null
                    view.player = null
                    view.keepScreenOn = false
                },
                modifier = modifier
                    .clipToBounds()
                    .graphicsLayer {
                        alpha = playerAlphaState.value
                        scaleX = overscanZoom * letterboxZoomState.value
                        scaleY = overscanZoom * letterboxZoomState.value
                    }
            )
          }
        }
    }
}

/** True when the request that failed was not the caption's, so playing again without captions cannot help. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
/**
 * The trailer this screen still shows has stopped and will not go on: it played to the end, or the shared player
 * was stopped from outside (the idle dimmer stops it without taking it away from this screen). A screen that
 * gives the player up stops being its owner first, and a failed load goes through the error path instead.
 */
internal fun trailerStoppedForGood(
    owner: Boolean,
    showing: Boolean,
    playbackState: Int,
    playWhenReady: Boolean,
    failed: Boolean
): Boolean = owner && showing && when (playbackState) {
    Player.STATE_ENDED -> playWhenReady
    Player.STATE_IDLE -> !failed
    else -> false
}

internal fun failedOutsideCaption(error: Throwable, captionUrl: String): Boolean {
    var cause: Throwable? = error
    repeat(8) {
        val current = cause ?: return false
        if (current is HttpDataSource.HttpDataSourceException) {
            return current.dataSpec.uri.toString() != captionUrl
        }
        cause = current.cause
    }
    return false
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun SubtitleView.applyTrailerSubtitleStyle(style: SubtitleStyleSettings, typeface: Typeface) {
    val metrics = resources.displayMetrics
    val textSizePx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        EXO_SUBTITLE_BASE_SP * style.size / 100f,
        metrics
    )
    // A fraction of the view height, so captions shrink with small hero and card windows.
    setFractionalTextSize(textSizePx / min(metrics.widthPixels, metrics.heightPixels).coerceAtLeast(1))
    val edges = exoSubtitleEdges(style)
    setStyle(
        CaptionStyleCompat(
            style.textColor,
            edges.background,
            android.graphics.Color.TRANSPARENT,
            edges.edgeType,
            edges.edgeColor,
            typeface
        )
    )
}

/** Noir's trailer on Home: the video in black and white, like the rest of the page. */
private val noirTrailerPaint by lazy {
    android.graphics.Paint().apply {
        colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })
    }
}

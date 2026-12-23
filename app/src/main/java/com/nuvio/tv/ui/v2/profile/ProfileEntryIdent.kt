package com.nuvio.tv.ui.v2.profile

import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import android.os.SystemClock
import android.provider.Settings
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.nuvio.tv.R
import com.nuvio.tv.core.util.IntroRun
import com.nuvio.tv.core.util.StartupLatencyTrace
import com.nuvio.tv.domain.model.IntroStyle
import com.nuvio.tv.ui.brand.ArcIgnitionView
import com.nuvio.tv.ui.brand.ArcIntroPlan
import com.nuvio.tv.ui.brand.ArcIntroSound
import com.nuvio.tv.ui.brand.ArcIntroStage
import com.nuvio.tv.ui.brand.ArcPalette
import com.nuvio.tv.ui.brand.ArcStartHandoff
import com.nuvio.tv.ui.brand.IntroPace
import com.nuvio.tv.ui.brand.IntroSurfaceGuard
import com.nuvio.tv.ui.components.BrandWordmark
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

object EntryIdentPolicy {
    /** debug.arc.introgate=1: Home is not drawn behind the intro until it reports ready, for measuring on a box. */
    private val gateHome: Boolean by lazy {
        runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "debug.arc.introgate") as? String
        }.getOrNull() == "1"
    }

    fun holdsHomeDrawing(pending: Boolean, homeReady: Boolean, revealing: Boolean, gate: Boolean = gateHome): Boolean =
        gate && pending && !homeReady && !revealing

    /** The spark has reached the bottom of the cut by now, so the exit can begin. */
    const val MinimumCycleMs = 4_600L
    const val RecoveryTimeoutMs = 10_000L
    /** The mark fades out first, then the dark stage dissolves into Home; the sound ends as Home is fully there. */
    const val ExitMs = 1_400L
    /** The entrance gets as long as it would have taken to play before the still mark stands in for it. */
    const val FirstFrameLimitMs = MinimumCycleMs
    /** A still mark that stands in late is held this long at least, so it never only flashes up. */
    const val FallbackHoldMs = 1_500L
    /** Art that is ready at the limit is one vsync from its first frame, so it gets a little longer. */
    const val ReadyGraceMs = 250L
    const val FirstFrameRecheckMs = 50L
    fun shouldFinish(elapsedMs: Long, homeReady: Boolean): Boolean =
        elapsedMs >= RecoveryTimeoutMs || (homeReady && elapsedMs >= MinimumCycleMs)

    enum class FirstFrame { Wait, Started, Fallback }

    /** A frame already drawn counts even when its message has not reached the main thread yet. */
    fun firstFrame(elapsedMs: Long, stage: ArcIntroStage?): FirstFrame = when (stage) {
        ArcIntroStage.Drawn -> FirstFrame.Started
        ArcIntroStage.Failed -> FirstFrame.Fallback
        ArcIntroStage.Ready -> if (elapsedMs >= FirstFrameLimitMs + ReadyGraceMs) FirstFrame.Fallback else FirstFrame.Wait
        else -> if (elapsedMs >= FirstFrameLimitMs) FirstFrame.Fallback else FirstFrame.Wait
    }

    /** How long the ident holds once it shows something, counted from then; [begunAtMs] is from the ident appearing. */
    fun holdMs(begunAtMs: Long, fallback: Boolean): Long =
        if (fallback) max(FallbackHoldMs, MinimumCycleMs - begunAtMs) else MinimumCycleMs

    /** How much longer to hold for a picture [behindMs] behind because it waited for its sound; never past that wait. */
    fun soundWaitMs(behindMs: Long): Long = behindMs.coerceIn(0L, SoundWaitCapMs)
    private val SoundWaitCapMs = (IntroPace.WaitLimitSeconds * 1000).toLong()

    fun exitOpacity(elapsedMs: Long, durationMs: Long = ExitMs): Float =
        if (elapsedMs >= durationMs) 0f else 1f - FastOutSlowInEasing.transform(elapsedMs.coerceAtLeast(0L).toFloat() / durationMs)

    /** Home is about to show the ident: it is pending, or it starts on entry as soon as Home is composed. */
    fun introComing(
        pending: Boolean,
        nuvioV2: Boolean,
        introEnabled: Boolean,
        startsOnEntry: Boolean,
        playbackUiActive: Boolean
    ): Boolean = !playbackUiActive && (pending || (nuvioV2 && introEnabled && startsOnEntry))

    /** The start window's colour stays under the entrance until it has drawn; the still fallback replaces it. */
    fun showsStartPicture(handoff: Boolean, failed: Boolean): Boolean = handoff && !failed

    /** What is left of the entrance's fade-in [sinceStartMs] after it started, with a frame to spare. */
    fun fadeInLeftMs(sinceStartMs: Long): Long =
        ((ArcStartHandoff.CrossfadeSeconds * 1000f).toLong() + FadeInSpareMs - sinceStartMs).coerceAtLeast(0L)
    private const val FadeInSpareMs = 50L

    /** A profile's own opening is waited for this long after a pick, while the entrance is still being prepared. */
    const val OpeningWaitMs = 500L
}

/**
 * Holds the entrance's first frame until its sound is known, so the sound starts with that frame and its strike
 * lands with the picture's. Opened on the main thread, asked and told on the intro's own thread.
 */
class EntryStartGate {
    private val sound = AtomicReference<(() -> Unit)?>(null)
    private val clock = AtomicReference<((Long) -> Float?)?>(null)
    @Volatile var isOpen = false
        private set

    /** [play] starts the sound, or is null for a silent entrance. */
    fun open(play: (() -> Unit)?) = open(play, null)

    /** As [open], and [heard] tells how far the sound has played. */
    fun open(play: (() -> Unit)?, heard: ((Long) -> Float?)?) {
        clock.set(heard)
        sound.set(play)
        isOpen = true
    }
    fun firstFrame() { sound.get()?.invoke() }
    /** Stops the sound from starting; one already playing keeps its clock, so the picture does not jump as it fades. */
    fun silence() { sound.set(null) }
    /** Null without a sound or when it failed, NaN until it is heard, else seconds played at [nowNanos]. */
    fun heard(nowNanos: Long): Float? = clock.get()?.invoke(nowNanos)
}

/**
 * The picked profile's themed opening once its settings have arrived, read after they did. Null, the usual
 * entrance, when they have not arrived within [capMs].
 */
internal suspend fun <T : Any> openingOnceSettled(
    settled: Flow<Boolean>,
    capMs: Long = EntryIdentPolicy.OpeningWaitMs,
    themed: suspend () -> T?
): T? = if (withTimeoutOrNull(capMs) { settled.first { it } } == true) themed() else null

/** Fades the still mark out on the frame clock; the animator duration scale can shorten the fade but never stretch it. */
internal suspend fun fadeOutOnFrameClock(onOpacity: (Float) -> Unit) {
    val scale = (coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f).coerceIn(0f, 1f)
    val durationMs = (EntryIdentPolicy.ExitMs * scale).toLong()
    val startedAtMs = withFrameMillis { it }
    while (true) {
        val opacity = EntryIdentPolicy.exitOpacity(withFrameMillis { it } - startedAtMs, durationMs)
        onOpacity(opacity)
        if (opacity <= 0f) return
    }
}

/**
 * The start window's picture on Android 8 to 11 (the launcher mark where the entrance puts its logo). It stays on
 * screen through the loading boxes until the first real screen or the entrance's first frame takes its place.
 */
@Stable
class StartPicture(private val drawable: Drawable?, private val onEnd: () -> Unit = {}) {
    var showing by mutableStateOf(drawable != null)
        private set

    fun end() {
        if (!showing) return
        showing = false
        onEnd()
    }

    internal fun Modifier.drawPicture(): Modifier = drawBehind {
        val picture = drawable ?: return@drawBehind
        picture.setBounds(0, 0, size.width.roundToInt(), size.height.roundToInt())
        drawIntoCanvas { picture.draw(it.nativeCanvas) }
    }
}

/**
 * Paints the start window. Android decides once, from the window's first format, whether to clear it before each frame,
 * so it has to be see-through from the start: a film with true black bars leaves the bars unpainted, and in a window
 * that is never cleared the last picture stays in them.
 */
fun Window.openStartWindow(colour: Int) {
    setFormat(PixelFormat.TRANSLUCENT)
    setBackgroundDrawable(ColorDrawable(colour))
}

/** Draws the start window's picture while it is showing, otherwise [color]. */
fun Modifier.startPictureOr(picture: StartPicture?, color: Color): Modifier =
    if (picture != null && picture.showing) with(picture) { drawPicture() } else background(color)

/** Draws the start window's picture while it is showing, otherwise nothing. */
fun Modifier.startPicture(picture: StartPicture?): Modifier =
    if (picture != null && picture.showing) with(picture) { drawPicture() } else this

/** Presentation-only handoff, scoped to this Activity. No profile/session or navigation ownership. */
@Stable
class ProfileEntryState {
    var pending by mutableStateOf(false)
        private set
    var homeReady by mutableStateOf(false)
    var revealRequested by mutableStateOf(false)
        private set
    var revealing by mutableStateOf(false)
        private set
    /** Set once the intro has been on screen (or is switched off), not when it was only asked for. */
    var hasRunThisSession = false
        private set
    fun start(enabled: Boolean = true) {
        if (!enabled) hasRunThisSession = true
        homeReady = false; revealRequested = false; revealing = false; pending = enabled
    }
    fun markShown() { if (pending) hasRunThisSession = true }
    /** An intro that was asked for but ended before its first frame (Home rebuilt under it) is started again. */
    fun shouldStartOnEntry(): Boolean = !hasRunThisSession && !pending
    fun requestReveal() { if (homeReady) revealRequested = true }
    /** OK ends the intro at once, also while Home is still loading behind it. */
    fun skip() { if (pending) revealRequested = true }
    fun beginReveal() { revealing = true }
    fun finish() { pending = false }
}

val LocalProfileEntryState = staticCompositionLocalOf<ProfileEntryState?> { null }

/** The Arc entrance plays on its own surface and thread; Compose only owns timing, Back and the exit. */
@Composable
fun ProfileEntryIdent(
    state: ProfileEntryState,
    soundEnabled: Boolean = false,
    startPicture: StartPicture? = null,
    /** False while the picked profile's own settings are still on their way; [themedSound] is read once true. */
    openingSettled: Boolean = true,
    themedSound: suspend () -> android.net.Uri? = { null },
    /** The picked profile's Less flashing, read when the entrance starts. */
    lessFlashing: Boolean = false,
    style: IntroStyle = IntroStyle.IGNITION,
    /** Arc of light: the coloured glow behind the name. */
    glow: Boolean = true,
    onReturnToProfiles: () -> Unit
) {
    val context = LocalContext.current
    // Any entrance on its own surface is chosen here, so a box that cannot carry one gets the still mark.
    val stillReason = remember {
        if (ArcIntroPlan.stillOnDevice(context)) ArcIntroPlan.SmallDevice else IntroSurfaceGuard.decision(context).reason
    }
    val smallDevice = stillReason != null
    val handoff = remember { startPicture?.showing == true }
    var opacity by remember { mutableFloatStateOf(1f) }
    var sound by remember { mutableStateOf<ArcIntroSound?>(null) }
    // The intro thread starts the sound with the first frame it draws, and draws none before the sound is known.
    val startGate = remember { EntryStartGate() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val settledNow by rememberUpdatedState(openingSettled)
    val themedNow by rememberUpdatedState(themedSound)
    val calmNow by rememberUpdatedState(lessFlashing)
    var surface by remember { mutableStateOf<ArcIgnitionView?>(null) }
    var started by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val surfacePlaying = remember { AtomicBoolean(false) }
    fun surfaceEnded() {
        if (surfacePlaying.compareAndSet(true, false)) IntroSurfaceGuard.markFinished(context)
    }
    // Only an entrance cut short by a crash stays unfinished; leaving the app or the screen cleanly is not.
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (!surfacePlaying.get()) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_START -> IntroSurfaceGuard.markStarted(context)
                Lifecycle.Event.ON_STOP -> IntroSurfaceGuard.markFinished(context, leavingApp = true)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            surfaceEnded()
        }
    }
    LaunchedEffect(Unit) {
        val opening = openingOnceSettled(snapshotFlow { settledNow }) { themedNow() }
        val stillIntro = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
        if (!soundEnabled || stillIntro || smallDevice) { startGate.open(null); return@LaunchedEffect }
        // Owned by this coroutine, so leaving at any moment, even the frame it is made in, always lets it go.
        // Themed openings are cut to the Ignition entrance's strike, so Arc of light keeps its own sound.
        val created = if (style == IntroStyle.ARC_OF_LIGHT) ArcIntroSound(context, lifecycle, null, R.raw.arc_of_light_sound)
            else ArcIntroSound(context, lifecycle, opening)
        sound = created
        startGate.open(created::play, created::heardSeconds)
        try {
            awaitCancellation()
        } finally {
            startGate.silence()
            created.fadeOutAndRelease(ArcIntroSound.FadeMs)
        }
    }
    val shownAt = remember { SystemClock.uptimeMillis().also { StartupLatencyTrace.cold("intro_ident") } }
    fun sinceShown() = SystemClock.uptimeMillis() - shownAt
    var minimumComplete by remember { mutableStateOf(false) }
    var startedAt by remember { mutableStateOf(0L) }
    var failed by remember {
        mutableStateOf(smallDevice.also {
            if (it) {
                IntroRun.still(stillReason)
                StartupLatencyTrace.cold("intro_fallback", "$stillReason ident=+0 ms")
            }
        })
    }
    var backdrop by remember { mutableStateOf(true) }
    // The theme can still settle (for example membership themes) before the first frame; never after, also while the
    // first frame's message is still on its way to the main thread.
    var startedPalette by remember { mutableStateOf<ArcPalette?>(null) }
    val palette = startedPalette ?: surface?.takeIf { it.stage == ArcIntroStage.Drawn }?.palette ?: NuvioTheme.arcPalette
    val begun = started || failed
    val pictureBackdrop = remember(startPicture) { startPicture?.let { with(it) { Modifier.drawPicture() } } ?: Modifier }
    fun startFrom(view: ArcIgnitionView) {
        if (surface !== view || started || failed) return
        if (!leaving) sound?.play()
        startedPalette = view.palette
        started = true
        startedAt = SystemClock.uptimeMillis()
        IntroRun.playing()
        StartupLatencyTrace.cold("intro_started", "ident=+${sinceShown()} ms")
    }
    fun fallBack(reason: String) {
        if (failed) return
        failed = true
        IntroRun.stopped(reason, started)
        StartupLatencyTrace.cold("intro_fallback", "$reason${if (started) " after start" else ""} ident=+${sinceShown()} ms")
    }
    DisposableEffect(startPicture) { onDispose { startPicture?.end() } }
    LaunchedEffect(begun) {
        if (!begun) return@LaunchedEffect
        startPicture?.end()
        state.markShown()
        delay(EntryIdentPolicy.holdMs(sinceShown(), fallback = failed))
        // A picture that waited for its sound is that much behind the clock here; the exit waits for it too.
        if (!failed) surface?.let { delay(EntryIdentPolicy.soundWaitMs(it.behindMs)) }
        minimumComplete = true
    }
    LaunchedEffect(minimumComplete, state.homeReady, state.revealRequested) {
        if (state.revealRequested || EntryIdentPolicy.shouldFinish(if (minimumComplete) EntryIdentPolicy.MinimumCycleMs else 0L, state.homeReady)) {
            leaving = true
        }
    }
    LaunchedEffect(Unit) {
        delay(EntryIdentPolicy.FirstFrameLimitMs)
        while (!started && !failed && !leaving) {
            val view = surface
            when (EntryIdentPolicy.firstFrame(sinceShown(), view?.stage)) {
                EntryIdentPolicy.FirstFrame.Started -> { view?.let(::startFrom); break }
                EntryIdentPolicy.FirstFrame.Fallback -> { fallBack("limit stage=${view?.stage?.name ?: "no surface"}"); break }
                EntryIdentPolicy.FirstFrame.Wait -> delay(EntryIdentPolicy.FirstFrameRecheckMs)
            }
        }
    }
    LaunchedEffect(Unit) {
        delay(EntryIdentPolicy.RecoveryTimeoutMs)
        leaving = true // Expose Home's existing loading/error/retry and navigation surfaces.
    }
    LaunchedEffect(leaving) {
        if (!leaving) return@LaunchedEffect
        startPicture?.end()
        state.beginReveal()
        val view = surface
        sound?.fadeOutAndRelease(EntryIdentPolicy.ExitMs)
        if (view != null && !failed && started) {
            // Once its fade-in is over the surface is opaque until it fades out, so Home can sit behind it from here on.
            delay(EntryIdentPolicy.fadeInLeftMs(SystemClock.uptimeMillis() - startedAt))
            backdrop = false
            repeat(2) { withFrameNanos { } }
            withTimeoutOrNull(EntryIdentPolicy.ExitMs + 1_500L) {
                suspendCancellableCoroutine<Unit> { cont -> view.exit(EntryIdentPolicy.ExitMs) { if (cont.isActive) cont.resume(Unit) } }
            }
        } else {
            view?.exit(0L) {}
            withFrameNanos { }
            fadeOutOnFrameClock { opacity = it }
        }
        IntroRun.ended()
        StartupLatencyTrace.cold("intro_finished", "${if (started && !failed) "animated" else "still"} ident=+${sinceShown()} ms")
        surfaceEnded()
        state.finish()
    }
    BackHandler { IntroRun.ended(); surfaceEnded(); state.finish(); onReturnToProfiles() }
    val description = stringResource(R.string.cd_nuvio_logo)
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = opacity }
            .then(
                when {
                    !backdrop -> Modifier
                    startPicture != null && EntryIdentPolicy.showsStartPicture(handoff, failed) -> pictureBackdrop
                    else -> Modifier.background(IdentBackdrop)
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        if (failed) {
            BrandWordmark(Modifier.height(72.dp), contentDescription = description)
        } else {
            val stone = com.nuvio.tv.ui.brand.ObsidianMark.stoneFor(
                com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current?.visualStyle, palette)
            key(palette, stone, style, glow) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        surface?.let { StartupLatencyTrace.cold("intro_restart", "${it.palette.key}>${palette.key} ident=+${sinceShown()} ms") }
                        if (surfacePlaying.compareAndSet(false, true)) {
                            IntroSurfaceGuard.markStarted(context)
                            if (surface == null) {
                                IntroRun.surface()
                                StartupLatencyTrace.cold("intro_surface")
                            }
                        }
                        lateinit var view: ArcIgnitionView
                        view = ArcIgnitionView(
                            context = context,
                            palette = palette,
                            onStarted = { startFrom(view) },
                            onFailed = { reason -> if (surface === view) fallBack(reason) },
                            onFirstFrame = { if (surface === view) startGate.firstFrame() },
                            handoff = handoff,
                            mayStart = { startGate.isOpen },
                            lessFlashing = { calmNow },
                            stone = stone,
                            heard = startGate::heard,
                            style = style,
                            glow = glow
                        )
                        view.also { it.contentDescription = description; surface = it }
                    },
                    onRelease = { if (surface === it) surface = null }
                )
            }
        }
    }
}

private val IdentBackdrop = Color(0xFF03050A)

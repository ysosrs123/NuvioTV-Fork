package com.nuvio.tv.ui.v2.atmosphere

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.nuvio.tv.core.atmosphere.AtmosphereBudget
import com.nuvio.tv.core.atmosphere.AtmosphereReadout
import com.nuvio.tv.core.atmosphere.motion.AtmosManifest
import com.nuvio.tv.core.atmosphere.motion.AtmosMotion
import com.nuvio.tv.core.atmosphere.motion.AtmosMotions
import com.nuvio.tv.core.atmosphere.motion.AtmosSink
import com.nuvio.tv.core.atmosphere.motion.AtmosSprite
import com.nuvio.tv.core.atmosphere.motion.AtmosSprites
import com.nuvio.tv.core.atmosphere.motion.AtmosTier
import com.nuvio.tv.core.atmosphere.motion.STAGE_H
import com.nuvio.tv.core.atmosphere.motion.STAGE_W
import com.nuvio.tv.core.performance.ThermalHeadroom
import com.nuvio.tv.domain.model.AtmosphereTheme
import com.nuvio.tv.ui.v2.profile.LocalProfileEntryState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** What the effects need to know about the rest of the app to get out of the way. */
class AtmosphereHost(
    val lastInteractionAt: StateFlow<Long>,
    val screensaverVisible: StateFlow<Boolean>,
    val ambientVisible: StateFlow<Boolean>
)

val LocalAtmosphereHost = compositionLocalOf<AtmosphereHost?> { null }

/** Draws a motion's quads from one atlas onto a plain Canvas, so Home and the intro can share it. */
class AtmosCanvasSink(private val atlas: Bitmap) : AtmosSink {
    var canvas: Canvas? = null
    var pixelsPerDp = 2f
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val add = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val src = Rect()
    private val dst = RectF()
    private val matrix = Matrix()
    private val values = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

    override fun additive(on: Boolean) {
        paint.xfermode = if (on) add else null
    }

    override fun quad(sprite: AtmosSprite, x: Float, y: Float, w: Float, h: Float, rot: Float, sx: Float, alpha: Float) {
        val c = cos(rot)
        val n = sin(rot)
        quad(sprite, c * sx, n * sx, -n, c, x, y, w, h, alpha)
    }

    override fun quad(sprite: AtmosSprite, a: Float, b: Float, c: Float, d: Float, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
        val target = canvas ?: return
        val px = pixelsPerDp
        values[0] = a * px
        values[1] = c * px
        values[2] = x * px
        values[3] = b * px
        values[4] = d * px
        values[5] = y * px
        matrix.setValues(values)
        src.set(sprite.x, sprite.y, sprite.x + sprite.w, sprite.y + sprite.h)
        val left = -w * sprite.ax
        val top = -h * sprite.ay
        dst.set(left, top, left + w, top + h)
        paint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        target.save()
        target.concat(matrix)
        target.drawBitmap(atlas, src, dst, paint)
        target.restore()
    }
}

internal class AtmosArt(val atlas: Bitmap, val sprites: AtmosSprites, val folder: String)

internal fun loadAtmosArt(context: Context, theme: AtmosphereTheme, southern: Boolean = true): AtmosArt? = runCatching {
    val folder = AtmosMotions.assetFolder(theme, southern)
    val sprites = AtmosManifest.parse(context.assets.open("$folder/manifest.json").bufferedReader().use { it.readText() })
    val options = BitmapFactory.Options().apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) inPreferredConfig = Bitmap.Config.HARDWARE
    }
    val atlas = context.assets.open("$folder/atlas.webp").use { BitmapFactory.decodeStream(it, null, options) }
    atlas?.let { AtmosArt(it, sprites, folder) }
}.getOrNull()

/** Moods to move between: never the same twice running, and the strong one only on its day. */
internal object AtmosMoodPicker {
    private val lastOnHome = HashMap<AtmosphereTheme, String>()
    private val lastElsewhere = HashMap<AtmosphereTheme, String>()

    /** Home remembers its own last mood; a sample of the theme shown elsewhere does not change what Home picks next. */
    fun pick(
        theme: AtmosphereTheme, names: List<String>, strong: Boolean, random: Random = Random.Default, onHome: Boolean = true
    ): String {
        if (strong && "strong" in names) return "strong"
        val last = if (onHome) lastOnHome else lastElsewhere
        val everyday = names.filter { it != "strong" }
        val fresh = everyday.filter { it != last[theme] }.ifEmpty { everyday }
        return fresh[random.nextInt(fresh.size)].also { last[theme] = it }
    }
}

/**
 * Steps the effect down when the frames it runs in keep coming late, before anything else has to. It waits for the
 * page to settle, wants two late windows running, halves first, then rests and tries again a few times before it
 * gives the theme up for the session.
 */
internal class AtmosStepDown(
    private val frameSeconds: Float = 1f / 60f,
    private val windowSeconds: Float = 3f,
    private val lateShare: Float = 0.15f,
    private val settleSeconds: Float = 2f,
    private val restSeconds: Float = 60f,
    private val tries: Int = 3
) {
    private var seconds = 0f
    private var frames = 0
    private var late = 0
    private var lateWindows = 0
    private var settling = settleSeconds
    private var resting = 0f
    private var failed = 0
    var scale = 1f
        private set
    val off: Boolean get() = failed >= tries

    /** The page was covered, faded or moving: what follows is judged afresh. */
    fun settle() {
        settling = settleSeconds
        seconds = 0f
        frames = 0
        late = 0
        lateWindows = 0
    }

    /** [frameSeconds] is what this one frame was allowed to take, so a frame drawn at half rate is judged as such. */
    fun frame(dt: Float, frameSeconds: Float = this.frameSeconds): Boolean {
        if (off) return false
        if (resting > 0f) {
            resting -= dt
            if (resting > 0f) return false
            scale = 0.5f
            settle()
            return true
        }
        if (settling > 0f) {
            settling -= dt
            return false
        }
        seconds += dt
        frames++
        if (dt > frameSeconds * 1.5f) late++
        if (seconds < windowSeconds) return false
        val tooMany = frames >= 30 && late >= frames * lateShare
        seconds = 0f
        frames = 0
        late = 0
        lateWindows = if (tooMany) lateWindows + 1 else 0
        if (lateWindows < 2) return false
        lateWindows = 0
        if (scale > 0.5f) {
            scale = 0.5f
        } else {
            scale = 0f
            failed++
            if (!off) resting = restSeconds
        }
        return true
    }
}

private const val FADE_OUT_SECONDS = 0.15f
private const val FADE_IN_SECONDS = 0.35f
private const val RESUME_AFTER_SECONDS = 0.35f
private const val PAUSE_AFTER_SECONDS = 0.5f
private const val MOVE_GAP_SECONDS = 0.7f

/**
 * Tells one move of the page from a run of them. Movement adds up across short gaps, so pressing through the rows
 * rests the effects after [pauseAfter] of moving in all, while a single move never reaches it; a [gap] of stillness
 * starts the count again.
 */
internal class AtmosMoveWatch(private val pauseAfter: Float = PAUSE_AFTER_SECONDS, private val gap: Float = MOVE_GAP_SECONDS) {
    private var movingFor = 0f
    private var quietFor = gap
    val resting: Boolean get() = movingFor >= pauseAfter
    val movedRecently: Boolean get() = quietFor < gap

    fun frame(moving: Boolean, dt: Float): Boolean {
        if (moving) {
            movingFor += dt
            quietFor = 0f
        } else {
            quietFor += dt
            if (quietFor >= gap) movingFor = 0f
        }
        return resting
    }

    fun reset() {
        movingFor = 0f
        quietFor = gap
    }
}
private const val IDLE_STOP_MS = 10 * 60_000L
private const val MOOD_BLEND_SECONDS = 20f
private const val TAG = "Atmosphere"
private val offForSession = HashSet<AtmosphereTheme>()

/** Art loaded for one theme is never drawn as another: a layer waits until its own folder has arrived. */
internal fun atmosArtFits(folder: String, theme: AtmosphereTheme, southern: Boolean): Boolean =
    folder == AtmosMotions.assetFolder(theme, southern)

/** Only a layer that counts for the session is switched off by what an earlier layer went through. */
internal fun atmosOffForSession(theme: AtmosphereTheme, countsForSession: Boolean): Boolean =
    countsForSession && theme in offForSession

/** True when the theme is now off everywhere until the app restarts; a layer that does not count only hides itself. */
internal fun atmosSwitchOff(theme: AtmosphereTheme, countsForSession: Boolean): Boolean =
    countsForSession && offForSession.add(theme)

internal fun atmosForgetSession() {
    offForSession.clear()
    AtmosphereReadout.offForSession = false
}

/** True when Home gave the theme up after slow frames, for the settings page and reports. */
internal fun atmosOffForSessionNow(theme: AtmosphereTheme): Boolean = theme in offForSession

internal val atmosHotValue = com.nuvio.tv.ui.v2.AppWideValue(false)

/** True while the last layer to read the heat found the device too hot to move the effects. */
@Composable
internal fun atmosHot(): Boolean = com.nuvio.tv.ui.v2.LocalAppWideLook.current.atmosHot

/**
 * Too hot to move the effects: the forecast is near the limit and the system itself says the heat is at least
 * moderate. Some TV thermal services report a forecast near the limit all the time while the status stays at none.
 */
internal fun atmosTooHot(headroom: Float, thermalStatus: Int): Boolean =
    headroom.isFinite() && headroom >= 0.95f && thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE

/**
 * The time one drawn frame may take before it counts towards a step down. A 120 or 144 Hz panel is held to 60 Hz,
 * which is what the effects are made for; a slower panel keeps its own rate.
 */
internal fun atmosFrameSeconds(refreshRate: Float, everyOther: Boolean): Float =
    maxOf(1f / refreshRate, 1f / 60f) * if (everyOther) 2f else 1f

/** The effects move on every other frame while the page moves, unless "60" in the switch keeps every frame. */
internal fun atmosHalfRate(everyOther: Boolean, movedRecently: Boolean, switch: String): Boolean =
    everyOther || (movedRecently && "60" !in switch)

private const val FULL_DETAIL_WIDTH = 1920

/** Half-size drawing costs a 4K box as much as full size, so it is only there to be asked for. */
internal fun atmosHalfSize(switch: String): Boolean = "half" in switch && "full" !in switch

/**
 * On panels wider than 1080p, and at the Performance level where the box has no graphics to spare, the effects move on
 * every other frame; "60" and "30" in the switch say otherwise.
 */
internal fun atmosEveryOtherFrame(switch: String, widthPx: Int, refreshRate: Float, performance: Boolean = false): Boolean = when {
    "60" in switch -> false
    "30" in switch -> true
    else -> refreshRate >= 50f && (performance || widthPx > FULL_DETAIL_WIDTH)
}

/**
 * Runs [block] in the next display frame. It asks the display for the frame itself rather than going through Compose,
 * whose frame clock would wake the whole page's recomposer on every frame even though nothing in it has changed.
 */
private suspend fun atmosFrame(block: (Long) -> Unit) {
    val choreographer = Choreographer.getInstance()
    suspendCancellableCoroutine { done ->
        val callback = Choreographer.FrameCallback { now ->
            if (done.isActive) done.resumeWith(runCatching { block(now) })
        }
        choreographer.postFrameCallback(callback)
        done.invokeOnCancellation { choreographer.removeFrameCallback(callback) }
    }
}

/** debug.arc.atmos, for measuring on a box: "half" draws at half size, "30" or "60" sets the rate whatever the panel. */
private val drawSwitch: String by lazy {
    runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "debug.arc.atmos") as? String
    }.getOrNull().orEmpty()
}

/** Draws into a half-size picture that is stretched back, when the switch asks for it. */
private fun Modifier.atmosDrawSize(): Modifier = layout { measurable, constraints ->
    if (!atmosHalfSize(drawSwitch)) {
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    } else {
        val placeable = measurable.measure(
            constraints.copy(
                minWidth = constraints.minWidth / 2, maxWidth = constraints.maxWidth / 2,
                minHeight = constraints.minHeight / 2, maxHeight = constraints.maxHeight / 2
            )
        )
        layout(placeable.width * 2, placeable.height * 2) {
            placeable.placeWithLayer(0, 0) {
                scaleX = 2f
                scaleY = 2f
                transformOrigin = TransformOrigin(0f, 0f)
                compositingStrategy = CompositingStrategy.Offscreen
            }
        }
    }
}

/**
 * The moving effects of the active theme. [paused] fades them out and freezes them while the remote keeps moving
 * the page (one move leaves them be); [stopped] takes them away altogether (a trailer on screen). A layer outside
 * Home passes [countsForSession] false, so its late frames hide only itself, and [sound] false to stay silent.
 * A small sample on a page that is slow by itself passes [stepsDown] false: its frames say nothing about the effects.
 */
@Composable
fun AtmosphereEffectLayer(
    home: Boolean,
    paused: () -> Boolean,
    stopped: () -> Boolean,
    modifier: Modifier = Modifier,
    countsForSession: Boolean = true,
    sound: Boolean = true,
    stepsDown: Boolean = true
) {
    val active = LocalAtmosphere.current?.active ?: return
    if (!active.moving || !AtmosMotions.has(active.theme) || atmosOffForSession(active.theme, countsForSession)) return
    val context = LocalContext.current
    val theme = active.theme
    val art by produceState<AtmosArt?>(null, theme, active.southern) {
        value = withContext(Dispatchers.IO) { loadAtmosArt(context.applicationContext, theme, active.southern) }
    }
    val loaded = art?.takeIf { atmosArtFits(it.folder, theme, active.southern) } ?: return
    DisposableEffect(loaded) { onDispose { loaded.atlas.recycle() } }

    val tier = if (active.budget == AtmosphereBudget.PERFORMANCE) AtmosTier.PERFORMANCE else AtmosTier.ENHANCED
    val motion = remember(loaded, tier, active.lessFlashing, active.phase, active.strong) {
        AtmosMotions.create(theme, tier, loaded.sprites, Random.nextInt(), active.lessFlashing, active.phase, active.strong, active.southern)?.also {
            it.setMood(AtmosMoodPicker.pick(theme, it.moodNames, active.strong, onHome = home && countsForSession), 0f)
        }
    } ?: return
    val sink = remember(loaded) { AtmosCanvasSink(loaded.atlas) }
    val focusStage = if (home && countsForSession && motion.hasFocusDetail) LocalAtmosphereFocusStage.current else null
    val window = LocalView.current
    val refreshRate = LocalView.current.display?.refreshRate?.takeIf { it >= 20f } ?: 60f
    val everyOther = atmosEveryOtherFrame(drawSwitch, window.width, refreshRate, tier == AtmosTier.PERFORMANCE)
    val stepDown = remember(motion, refreshRate) {
        if (countsForSession) AtmosphereReadout.layer(refreshRate, everyOther)
        AtmosStepDown(atmosFrameSeconds(refreshRate, everyOther))
    }
    val mirrored = home && LocalLayoutDirection.current == LayoutDirection.Rtl
    var gone by remember(motion) { mutableStateOf(false) }
    if (gone) return

    DisposableEffect(motion) {
        onDispose {
            atmosHotValue.value = false
            if (countsForSession) AtmosphereReadout.layerGone()
        }
    }

    DisposableEffect(motion, sink, focusStage) {
        focusStage?.motion = motion
        focusStage?.sink = sink
        onDispose { if (focusStage?.motion === motion) focusStage.clear() }
    }

    val host = LocalAtmosphereHost.current
    val entry = LocalProfileEntryState.current
    val windowInfo = LocalWindowInfo.current
    val screensaver = host?.screensaverVisible?.collectAsStateWithLifecycle()
    val ambient = host?.ambientVisible?.collectAsStateWithLifecycle()
    var resting by remember { mutableStateOf(false) }
    LaunchedEffect(host) {
        val clock = host?.lastInteractionAt ?: return@LaunchedEffect
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        clock.collectLatest { at ->
            resting = false
            while (true) {
                // Both are binder calls into system_server, which can take seconds on a box short of memory.
                val (headroom, status) = withContext(Dispatchers.IO) {
                    val level = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        runCatching { power?.currentThermalStatus }.getOrNull() ?: -1
                    } else {
                        -1
                    }
                    ThermalHeadroom.read(power, 10) to level
                }
                val hot = atmosTooHot(headroom, status)
                resting = hot || SystemClock.elapsedRealtime() - at >= IDLE_STOP_MS
                atmosHotValue.value = hot
                if (countsForSession) {
                    AtmosphereReadout.hot = hot
                    AtmosphereReadout.heat(headroom, status)
                }
                delay(15_000L)
            }
        }
    }

    val latestPaused by rememberUpdatedState(paused)
    val latestStopped by rememberUpdatedState(stopped)
    val density by rememberUpdatedState(active.density)
    val pace by rememberUpdatedState(active.pace)
    val strong by rememberUpdatedState(active.strong)
    val layer = rememberGraphicsLayer()
    val layerPlace = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val surface = remember(motion, layer, sink) {
        AtmosSurface(layer, motion, sink) { w, h ->
            Log.i(TAG, "${theme.code}: drawing ${w}x$h on a ${window.width}x${window.height} screen, " +
                (if (everyOther) "every other frame" else "every frame"))
        }
    }
    surface.mirrored = mirrored
    val poke = remember(window) { AtmosFramePoke(window.context) }
    DisposableEffect(poke) {
        window.rootView.findViewById<ViewGroup>(android.R.id.content)?.addView(poke, ViewGroup.LayoutParams(1, 1))
        onDispose { (poke.parent as? ViewGroup)?.removeView(poke) }
    }
    val showFrame = {
        surface.record()
        if (poke.isAttachedToWindow && poke.isLaidOut) poke.invalidate() else window.invalidate()
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val themeSound = rememberAtmosphereSound(active, home, sound)

    LaunchedEffect(motion, lifecycle) {
        motion.env.home = home
        motion.env.master = 0f
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { latestStopped() || resting || entry?.pending == true || !windowInfo.isWindowFocused || screensaver?.value == true || ambient?.value == true }.collectLatest { away ->
                if (away) {
                    themeSound.silence()
                    motion.env.master = 0f
                    showFrame()
                    focusStage?.drawDetail()
                    return@collectLatest
                }
                var last = 0L
                var stillFor = RESUME_AFTER_SECONDS
                var nextMoodIn = 600f + Random.nextFloat() * 300f
                var tick = 0
                var skipped = false
                val moves = AtmosMoveWatch()
                var shown = false
                while (true) {
                    if (motion.env.master <= 0f && latestPaused()) {
                        snapshotFlow { latestPaused() }.first { !it }
                        last = 0L
                        stillFor = 0f
                        moves.frame(true, 0f)
                    }
                    atmosFrame { now ->
                        val half = atmosHalfRate(everyOther, moves.movedRecently, drawSwitch)
                        if (half && last != 0L && tick++ % 2 == 1) {
                            skipped = true
                            return@atmosFrame
                        }
                        val afterSkip = skipped
                        skipped = false
                        val elapsed = if (last == 0L) 0f else (now - last) / 1_000_000_000f
                        val dt = elapsed.coerceAtMost(0.05f)
                        last = now
                        val env = motion.env
                        if (moves.frame(latestPaused(), dt)) {
                            stillFor = 0f
                            env.master = (env.master - dt / FADE_OUT_SECONDS).coerceAtLeast(0f)
                        } else {
                            stillFor += dt
                            if (stillFor >= RESUME_AFTER_SECONDS) env.master = (env.master + dt / FADE_IN_SECONDS).coerceAtMost(1f)
                        }
                        if (env.master < 1f) {
                            stepDown.settle()
                        } else if (stepsDown && elapsed > 0f && stepDown.frame(elapsed, atmosFrameSeconds(refreshRate, afterSkip))) {
                            Log.i(TAG, "${theme.code}: effects at ${stepDown.scale}" + if (stepDown.off) ", off until restart" else "")
                            if (countsForSession) AtmosphereReadout.stepScale = stepDown.scale
                            if (stepDown.off) {
                                if (atmosSwitchOff(theme, countsForSession)) AtmosphereReadout.offForSession = true
                                gone = true
                            }
                        }
                        env.amount = density * stepDown.scale
                        env.pace = pace
                        nextMoodIn -= dt
                        if (nextMoodIn <= 0f) {
                            nextMoodIn = 600f + Random.nextFloat() * 300f
                            motion.setMood(AtmosMoodPicker.pick(theme, motion.moodNames, strong, onHome = home && countsForSession), MOOD_BLEND_SECONDS)
                        }
                        if (focusStage != null && motion.followsCard) {
                            val placed = layerPlace[0]
                            focusStage.measure(placed, (placed?.size?.width ?: 0) / STAGE_W, mirrored)
                        }
                        if (env.master > 0f) motion.step(dt)
                        themeSound.frame(motion)
                        val showing = env.master > 0f
                        if (!showing && !shown) return@atmosFrame
                        shown = showing
                        showFrame()
                        if (focusStage != null) {
                            focusStage.pixelsPerDp = window.width / STAGE_W
                            focusStage.drawDetail()
                        }
                    }
                }
            }
        }
    }

    // Clipped to its own strip, so each frame changes only that strip of the screen and not the whole page under it.
    val area = if (home) Modifier.fillMaxHeight((motion.homeReach / STAGE_H).coerceAtMost(1f)).then(modifier) else modifier
    Spacer(
        area.atmosDrawSize().graphicsLayer(clip = true).onPlaced { layerPlace[0] = it }.drawBehind {
            surface.place(IntSize(size.width.toInt(), size.height.toInt()), Density(this.density, fontScale))
            drawLayer(layer)
        }
    )
}

/**
 * The effect's own layer, drawn again straight from the frame loop. The page only places it, so a new frame of the
 * effect leaves the page's own drawing as it was and the box redraws just the effect's strip.
 */
private class AtmosSurface(
    private val layer: GraphicsLayer,
    private val motion: AtmosMotion,
    private val sink: AtmosCanvasSink,
    private val onFirstDraw: (Int, Int) -> Unit
) {
    var mirrored = false
    private var size = IntSize.Zero
    private var density = Density(1f)
    private var logged = false

    fun place(newSize: IntSize, newDensity: Density) {
        density = newDensity
        if (newSize == size) return
        size = newSize
        record()
    }

    fun record() {
        val width = size.width
        val height = size.height
        if (width <= 0 || height <= 0) return
        layer.clip = true
        layer.record(density, LayoutDirection.Ltr, size) {
            if (motion.env.master <= 0f) return@record
            if (!logged) {
                logged = true
                onFirstDraw(width, height)
            }
            drawIntoCanvas {
                val canvas = it.nativeCanvas
                sink.canvas = canvas
                sink.pixelsPerDp = width / STAGE_W
                if (mirrored) {
                    canvas.save()
                    canvas.scale(-1f, 1f, width / 2f, 0f)
                }
                motion.draw(sink)
                if (mirrored) canvas.restore()
                sink.canvas = null
            }
        }
    }
}

/**
 * A one-pixel view beside the page that draws nothing. Asking it to draw again brings the next frame to the screen
 * without the page being drawn again, which any change read inside the page's drawing would cause.
 */
private class AtmosFramePoke(context: Context) : View(context) {
    init {
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}

package com.nuvio.tv.ui.v2.profile

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.nuvio.tv.core.atmosphere.ActiveAtmosphere
import com.nuvio.tv.core.atmosphere.motion.AtmosMotions
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.appearance.v2StaticBackdrop
import com.nuvio.tv.ui.v2.atmosphere.AtmosphereEffectLayer
import com.nuvio.tv.ui.v2.atmosphere.LocalAtmosphere
import com.nuvio.tv.ui.v2.atmosphere.LocalAtmosphereHost
import com.nuvio.tv.ui.v2.atmosphere.rememberAtmosphereGrade
import com.nuvio.tv.ui.v2.components.V2Motion
import com.nuvio.tv.ui.v2.components.v2GlassSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop

@Composable
fun V2ProfileBackdrop(focusedColor: Color, profileId: Int?, snapshotVersion: Int = 0,
    wallSwapping: MutableState<Boolean>? = null, warmProfileIds: List<Int> = emptyList()) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val showPosters = LocalV2Appearance.current?.profilePickerPosters != false
    val wallProfileId = pickerWallProfileId(showPosters, profileId)
    val snapshots = remember(context, snapshotVersion) { mutableMapOf<Int, List<String>>() }
    val wallSettled = remember { mutableStateOf<WallSettled?>(null) }
    val snapshot by androidx.compose.runtime.produceState<Triple<Int?, Int, List<String>>>(Triple(null, -1, emptyList()), wallProfileId, snapshotVersion) {
        val previousProfile = value.first
        value = Triple(wallProfileId, snapshotVersion, emptyList())
        wallSettled.value = null
        wallSwapping?.value = wallProfileId != null && wallProfileId !in snapshots
        if (wallProfileId != null) {
            // First open and cached returns need no focus debounce.
            if (previousProfile != null && previousProfile != wallProfileId && wallProfileId !in snapshots) {
                delay(V2Motion.BackdropDebounceMs)
            }
            val posters = snapshots[wallProfileId] ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                readProfilePosters(context, wallProfileId)
            }.also { snapshots[wallProfileId] = it }
            value = Triple(wallProfileId, snapshotVersion, posters)
            if (posters.isEmpty()) wallSettled.value = WallSettled(wallProfileId, android.os.SystemClock.elapsedRealtime())
            if (wallSwapping != null && wallSwapping.value) {
                // Coil decodes the new tiles after this; hold the effects back while it does.
                delay(WALL_DECODE_MS)
                wallSwapping.value = false
            }
        }
    }
    val wallDecodeWidth = remember { mutableIntStateOf(0) }
    val reportDecodeWidth = remember { { width: Int -> wallDecodeWidth.intValue = width } }
    val posters = snapshot.third.takeIf { snapshot.first == wallProfileId && snapshot.second == snapshotVersion }.orEmpty()
    val drawnWall by rememberUpdatedState(wallProfileId to posters)
    val reportTilesSettled = remember { { drawn: List<String> ->
        val (id, shown) = drawnWall
        if (id != null && shown.isNotEmpty() && drawn === shown) {
            wallSettled.value = WallSettled(id, android.os.SystemClock.elapsedRealtime())
        }
    } }
    ProfileWallWarmer(warmProfileIds, wallProfileId, wallDecodeWidth, snapshots, wallSettled, wallSwapping)
    var settledColor by remember { mutableStateOf(focusedColor) }
    LaunchedEffect(focusedColor) {
        delay(V2Motion.BackdropDebounceMs)
        settledColor = focusedColor
    }
    val color = animateColorAsState(settledColor, tween(V2Motion.BackdropCrossfadeMs), label = "profileAmbience")
    val pureDark = LocalV2Appearance.current?.visualStyle?.isSolidDark == true
    val pictureFilter = if (pickerAtmosphere() != null) {
        val grade = rememberUpdatedState(rememberAtmosphereGrade())
        remember(grade) { { grade.value } }
    } else null
    Box(Modifier.fillMaxSize().v2GlassSource().v2StaticBackdrop()) {
        ProfilePosterWallBackground(profilePosters = posters, showTiles = showPosters, pictureFilter = pictureFilter,
            onDecodeWidth = reportDecodeWidth, onTilesSettled = reportTilesSettled)
    }
    if (!pureDark) Box(Modifier.fillMaxSize().drawWithCache {
        val glow = profileAmbienceBrush(color.value, size)
        onDrawBehind { drawRect(glow) }
    })
}

private const val WALL_DECODE_MS = 600L

/** What Atmosphere shows on Who's watching, or null: nothing of it is composed then. */
@Composable
fun pickerAtmosphere(): ActiveAtmosphere? =
    LocalAtmosphere.current?.active?.takeIf { AtmosMotions.decorationsReady() }

/**
 * The picker's effects, kept composed while the page under them changes (a member background, the poster wall), so
 * the atlas is not loaded again on every focus move. They rest while the remote keeps moving, the row scrolls or the
 * wall is swapping its posters.
 */
@Composable
fun V2ProfileAtmosphere(stopped: () -> Boolean, rowScrolling: () -> Boolean, wallSwapping: () -> Boolean) {
    if (pickerAtmosphere()?.moving != true) return
    val host = LocalAtmosphereHost.current
    val pressing = remember { mutableStateOf(false) }
    LaunchedEffect(host) {
        host?.lastInteractionAt?.drop(1)?.collectLatest {
            pressing.value = true
            delay(REMOTE_REST_MS)
            pressing.value = false
        }
    }
    val scrolling by rememberUpdatedState(rowScrolling)
    val swapping by rememberUpdatedState(wallSwapping)
    val paused = remember { { pressing.value || scrolling() || swapping() } }
    AtmosphereEffectLayer(home = false, paused = paused, stopped = stopped, modifier = Modifier.fillMaxSize(),
        countsForSession = false)
}

/** Under the layer's own 0.5 s, so one press leaves the effects be and a run of presses rests them. */
private const val REMOTE_REST_MS = 400L

/** The picker reads a profile's poster files only while its poster wall is switched on. */
internal fun pickerWallProfileId(showPosters: Boolean, profileId: Int?): Int? = profileId.takeIf { showPosters }

/** Read in the cache step so the gradient is rebuilt only when the colour or size changes, not on every redraw. */
internal fun profileAmbienceBrush(color: Color, size: Size): Brush = Brush.radialGradient(
    listOf(color.copy(alpha = 0.13f), Color.Transparent),
    center = Offset(size.width / 2, size.height * 0.48f), radius = size.width * 0.55f)

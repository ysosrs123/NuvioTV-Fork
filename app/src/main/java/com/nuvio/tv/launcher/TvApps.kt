// Portions of this file are ported from abbaskip/Nuvio-ReSeq (GPL-3.0).
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.nuvio.tv.launcher

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.util.LruCache
import android.widget.Toast
import com.nuvio.tv.ui.components.ArcNotice
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Profile whose prefs drive the current home screen content. Provided by HomeScreen. */
internal val LocalActiveProfileId = staticCompositionLocalOf { 1 }

internal data class TvTile(
    val id: String,
    val label: String,
    val pkg: String,
    val target: Intent,
    val art: String? = null,
    val imdb: String? = null,
    val kind: String? = null,
    val aliases: Set<String> = emptySet()
) {
    fun matches(key: String) = key == id || key in aliases
    fun keys() = aliases + id
}

internal data class TvFeed(
    val key: String,
    val title: String,
    val tiles: List<TvTile>,
    val preferNuvio: Boolean = false,
    val placementKey: String = key
)

/**
 * One app can expose a leanback TV activity and a standard phone activity with the same
 * label. Merge those pairs, preferring the TV entry, and keep both ids so a saved order
 * or hidden flag written under either one still resolves after an app update renames a label.
 */
internal fun mergeLaunchTargets(tv: List<TvTile>, standard: List<TvTile>): List<TvTile> {
    fun pairKey(tile: TvTile) = tile.pkg to tile.label.trim().lowercase()
    val tvByPair = tv.associateBy { pairKey(it) }
    val result = LinkedHashMap<Pair<String, String>, TvTile>()
    standard.forEach { tile ->
        val twin = tvByPair[pairKey(tile)]
        if (twin == null) {
            result.putIfAbsent(pairKey(tile), tile)
        } else {
            result[pairKey(tile)] = twin.copy(
                aliases = twin.aliases + tile.id + standard.filter { pairKey(it) == pairKey(twin) }.map { it.id }
            )
        }
    }
    tv.forEach { tile -> result.putIfAbsent(pairKey(tile), tile) }
    return result.values.sortedBy { it.label.lowercase() }
}

/** Installed launchable apps, excluding Nuvio itself. Queries both launcher categories. */
internal fun Context.installed(): List<TvTile> {
    val pm = packageManager
    fun query(category: String): List<TvTile> {
        // One category per query: an activity matches only if it declares every category in
        // the intent, so adding LAUNCHER here would drop apps that are Leanback-only.
        val base = Intent(Intent.ACTION_MAIN).addCategory(category)
        return pm.queryIntentActivities(base, 0).asSequence()
            .map { it.activityInfo }
            .filterNotNull()
            .filter { it.exported && it.packageName != packageName }
            .map { a ->
                TvTile(
                    id = "${a.packageName}/${a.name}",
                    label = pm.getApplicationLabel(a.applicationInfo).toString(),
                    pkg = a.packageName,
                    target = Intent(base).setComponent(android.content.ComponentName(a.packageName, a.name))
                        .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                )
            }
            .toList()
    }
    return mergeLaunchTargets(
        query("android.intent.category.LEANBACK_LAUNCHER"),
        query("android.intent.category.LAUNCHER")
    )
}

/** Shared scan results; visibility and order belong to the active profile. */
internal class InstalledApps {
    private val mutex = Mutex()
    private val _tiles = MutableStateFlow<List<TvTile>>(emptyList())
    val tiles = _tiles.asStateFlow()
    @Volatile private var scannedAt = 0L

    /**
     * Rescans unless the last scan is under [FRESH_MS] old. Home resumes after every app and
     * the row recomposes whenever it scrolls back into view; an install or removal forces it.
     */
    suspend fun refresh(force: Boolean = false, block: suspend () -> List<TvTile>) {
        mutex.withLock {
            if (!force && _tiles.value.isNotEmpty() &&
                SystemClock.elapsedRealtime() - scannedAt < FRESH_MS) return
            // The PackageManager can answer empty right after boot or an update; retry a
            // couple of times, and accept an empty result only on a forced scan (a package
            // broadcast), so removing the last app still clears the row without letting a
            // transient empty answer blank it.
            val delays = longArrayOf(0, 500, 1500)
            for (attempt in delays.indices) {
                if (attempt > 0) delay(delays[attempt])
                val found = try {
                    block()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: RuntimeException) {
                    android.util.Log.w("InstalledApps", "Could not query launcher activities", e)
                    continue
                }
                if (found.isNotEmpty() || (force && attempt == delays.lastIndex)) {
                    _tiles.value = found
                    scannedAt = SystemClock.elapsedRealtime()
                    return
                }
            }
        }
    }

    fun publish(tiles: List<TvTile>) {
        if (tiles.isNotEmpty()) _tiles.value = tiles
    }

    private companion object {
        const val FRESH_MS = 30_000L
    }
}

internal val installedApps = InstalledApps()

/**
 * Tiles for the row: one scan when Home resumes (skipped while the list is fresh) and a forced
 * scan on package install/remove/change broadcasts. Kept in memory only.
 */
@Composable
internal fun rememberInstalledTiles(enabled: Boolean): List<TvTile> {
    if (!enabled) return emptyList()
    val c = LocalContext.current
    val tiles by installedApps.tiles.collectAsState()
    val scope = rememberCoroutineScope()
    // Runs on the first composition too, when Home is already resumed.
    LifecycleResumeEffect(c) {
        val job = scope.launch(Dispatchers.IO) { runCatching { installedApps.refresh { c.installed() } } }
        onPauseOrDispose { job.cancel() }
    }
    val changes = remember(c) { Channel<Unit>(Channel.CONFLATED) }
    DisposableEffect(c) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // An update can ship a new banner.
                intent.data?.schemeSpecificPart?.let(::forgetArtwork)
                changes.trySend(Unit)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(c, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { c.unregisterReceiver(receiver) } }
    }
    LaunchedEffect(c, changes) {
        while (true) {
            changes.receive()
            delay(450)
            withContext(Dispatchers.IO) { runCatching { installedApps.refresh(force = true) { c.installed() } } }
        }
    }
    return tiles
}

/** Bumps whenever a launcher preference changes, so composables that read [tvPrefs] update. */
@Composable
internal fun rememberTvPrefsVersion(): Int {
    val c = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    DisposableEffect(c) {
        val observer = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> version++ }
        c.tvPrefs.registerOnSharedPreferenceChangeListener(observer)
        onDispose { c.tvPrefs.unregisterOnSharedPreferenceChangeListener(observer) }
    }
    return version
}

/** Whether the active profile shows the Apps row. On by default in launcher mode. */
@Composable
internal fun rememberAppsRowEnabled(): Boolean {
    val c = LocalContext.current
    val profile = LocalActiveProfileId.current
    val version = rememberTvPrefsVersion()
    return remember(version, profile) { c.flag("apps.$profile", c.flag("home")) }
}

/** The Apps row on Home: installed apps as 16:9 tiles, ending in an All apps tile. */
@Composable
internal fun AppsRow() {
    val c = LocalContext.current
    val profile = LocalActiveProfileId.current
    val version = rememberTvPrefsVersion()
    val enabled = remember(version, profile) { c.flag("apps.$profile", c.flag("home")) }
    val installed = rememberInstalledTiles(enabled)
    if (!enabled || installed.isEmpty()) return

    val visible = remember(installed, version, profile) { c.rowApps(profile, installed) }

    var allOpen by remember { mutableStateOf(false) }
    var menuTile by remember { mutableStateOf<TvTile?>(null) }

    fun launch(tile: TvTile) {
        if (!c.openTv(Intent(tile.target))) {
            ArcNotice.makeText(c, "Could not open ${tile.label}", Toast.LENGTH_SHORT).show()
        }
    }

    LazyRow(
        contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.xxxl, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        items(visible, key = { it.id }) { tile ->
            InstalledAppTile(tile, onClick = { launch(tile) }, onLongClick = { menuTile = tile })
        }
        item(key = "all_apps_tile") {
            AllAppsTile(onClick = { allOpen = true })
        }
    }

    if (allOpen) {
        AllAppsDialog(profile, installed, onLaunch = ::launch) { allOpen = false }
    }
    menuTile?.let { tile ->
        key(profile, tile.id) {
            ShortcutMenu(tile, visible, profile) { menuTile = null }
        }
    }
}

@Composable
private fun InstalledAppTile(tile: TvTile, onClick: () -> Unit, onLongClick: () -> Unit) {
    val image = rememberTileArtwork(tile)
    var focused by remember(tile.id) { mutableStateOf(false) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(220.dp)
            .onFocusChanged { focused = it.isFocused }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        TileShell(focused) { TileArtwork(image, Modifier) }
        Text(
            tile.label,
            modifier = Modifier.padding(top = 6.dp).fillMaxWidth(),
            color = if (focused) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AllAppsTile(onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(220.dp)
            .onFocusChanged { focused = it.isFocused }
            .combinedClickable(onClick = onClick)
    ) {
        TileShell(focused) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(3) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        repeat(3) {
                            Box(
                                Modifier
                                    .size(14.dp)
                                    .background(
                                        if (focused) NuvioTheme.colors.FocusRing else NuvioTheme.colors.TextSecondary,
                                        RoundedCornerShape(3.dp)
                                    )
                            )
                        }
                    }
                }
            }
        }
        Text(
            "All apps",
            modifier = Modifier.padding(top = 6.dp),
            color = if (focused) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
            maxLines = 1
        )
    }
}

@Composable
private fun TileShell(focused: Boolean, content: @Composable BoxScope.() -> Unit) {
    val scale by animateFloatAsState(if (focused) 1.035f else 1f, label = "app tile focus")
    val shape = RoundedCornerShape(10.dp)
    val outline = if (focused) Modifier.border(3.dp, NuvioTheme.colors.FocusRing, shape) else Modifier
    Box(
        modifier = Modifier
            .size(width = 220.dp, height = 124.dp)
            .scale(scale)
            .clip(shape)
            .background(NuvioTheme.colors.BackgroundCard)
            .then(outline),
        contentAlignment = Alignment.Center,
        content = content
    )
}

/** Decoded banner or icon for a tile; [wide] marks a 16:9 TV banner. */
private class Artwork(val image: ImageBitmap, val wide: Boolean, val bytes: Int)

/** Artwork shared by the row, All apps and the move dialog, keyed by component, capped by size. */
private val artworkCache = object : LruCache<String, Artwork>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Artwork) = value.bytes
}

/** Drops a package's cached artwork after an install or update. */
internal fun forgetArtwork(pkg: String) {
    artworkCache.snapshot().keys.filter { it.startsWith("$pkg/") }.forEach { artworkCache.remove(it) }
}

/** Banner, else activity icon, else app icon. Reads other APKs, so call it off the main thread. */
private fun Context.loadArtwork(component: ComponentName, pkg: String): Artwork? {
    val pm = packageManager
    val banner = runCatching { pm.getActivityBanner(component) ?: pm.getApplicationBanner(pkg) }.getOrNull()
    val drawable = banner
        ?: runCatching { pm.getActivityIcon(component) }.getOrNull()
        ?: runCatching { pm.getApplicationIcon(pkg) }.getOrNull()
        ?: return null
    // Tiles are 220 dp wide and icons 102 dp, so cap the decoded size instead of using
    // full-resolution artwork.
    val maxWidth = if (banner != null) 448 else 208
    val iw = drawable.intrinsicWidth
    val ih = drawable.intrinsicHeight
    val (w, h) = if (iw > 0 && ih > 0) {
        val scale = minOf(1f, maxWidth.toFloat() / iw)
        (iw * scale).toInt().coerceAtLeast(1) to (ih * scale).toInt().coerceAtLeast(1)
    } else if (banner != null) 448 to 252 else 208 to 208
    return runCatching {
        val bitmap = drawable.toBitmap(w, h)
        Artwork(bitmap.asImageBitmap(), banner != null, bitmap.byteCount)
    }.getOrNull()
}

@Composable
private fun rememberTileArtwork(tile: TvTile): State<Artwork?>? {
    val c = LocalContext.current
    val component = tile.target.component ?: return null
    val key = component.flattenToString()
    return produceState<Artwork?>(artworkCache.get(key), key) {
        if (value == null) {
            value = withContext(Dispatchers.IO) { c.loadArtwork(component, tile.pkg) }
                ?.also { artworkCache.put(key, it) }
        }
    }
}

@Composable
private fun TileArtwork(image: State<Artwork?>?, modifier: Modifier = Modifier) {
    val art = image?.value ?: return
    Image(
        bitmap = art.image,
        contentDescription = null,
        modifier = if (art.wide) modifier.fillMaxSize() else modifier.size(102.dp),
        contentScale = if (art.wide) ContentScale.Crop else ContentScale.Fit
    )
}

/** Every installed app: launch it, or hide or show it in the Home row. */
@Composable
private fun AllAppsDialog(
    profile: Int,
    installed: List<TvTile>,
    onLaunch: (TvTile) -> Unit,
    close: () -> Unit
) {
    val c = LocalContext.current
    var hiddenIds by remember(profile, installed) {
        mutableStateOf(installed.filter { c.isHidden(profile, it) }.map { it.id }.toSet())
    }
    NuvioDialog(
        onDismiss = close,
        title = "All apps",
        subtitle = "Launch an app or choose which ones appear in the Home row.",
        width = 660.dp,
        usePlatformDefaultWidth = false
    ) {
        if (installed.isEmpty()) {
            Text("No launchable apps found.", color = NuvioTheme.colors.TextSecondary)
        }
        // NuvioDialog caps its height but does not scroll, so the list scrolls itself.
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            items(installed, key = { it.id }) { tile ->
                val hidden = tile.id in hiddenIds
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
                ) {
                    SettingsDialogActionButton(
                        text = if (hidden) "${tile.label} (hidden)" else tile.label,
                        onClick = { onLaunch(tile) },
                        modifier = Modifier.weight(1f)
                    )
                    SettingsDialogActionButton(
                        text = if (hidden) "Show on Home" else "Hide from Home",
                        onClick = {
                            c.hideApp(profile, tile, !hidden)
                            hiddenIds = if (hidden) hiddenIds - tile.id else hiddenIds + tile.id
                        },
                        modifier = Modifier.width(190.dp)
                    )
                }
            }
        }
        SettingsDialogActionButton("Close", onClick = close, modifier = Modifier.fillMaxWidth())
    }
}

/** Long-press menu: move, hide, app info. */
@Composable
private fun ShortcutMenu(tile: TvTile, tiles: List<TvTile>, profile: Int, close: () -> Unit) {
    val c = LocalContext.current
    var moving by remember(tile.id) { mutableStateOf(false) }
    when {
        moving -> MoveShortcutDialog(tile, tiles, profile) { moving = false; close() }
        else -> NuvioDialog(
            onDismiss = close,
            title = tile.label,
            subtitle = tile.pkg,
            contentSpacing = NuvioTheme.spacing.sm
        ) {
            val actions: List<Pair<String, () -> Unit>> = buildList {
                if (tiles.size > 1) add("Move shortcut" to { moving = true })
                val hideLabel = if (c.isHidden(profile, tile)) "Unhide from Home" else "Hide from Home"
                add(hideLabel to {
                    c.hideApp(profile, tile, !c.isHidden(profile, tile))
                    close()
                })
                add("App info" to {
                    close()
                    if (!c.openTv(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${tile.pkg}")))) {
                        ArcNotice.makeText(c, "Could not open app info", Toast.LENGTH_SHORT).show()
                    }
                })
            }
            actions.forEachIndexed { index, (label, action) ->
                SettingsDialogActionButton(label, onClick = { action() }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** Live preview of the row order while moving a tile with left/right. */
@Composable
private fun MoveShortcutDialog(tile: TvTile, tiles: List<TvTile>, profile: Int, close: () -> Unit) {
    val c = LocalContext.current
    var position by remember(tiles) { mutableIntStateOf(tiles.indexOf(tile).coerceAtLeast(0)) }
    val preview = remember(tiles, position) { moveShortcut(tiles, tile.id, position) }
    NuvioDialog(
        onDismiss = close,
        title = "Move ${tile.label}",
        subtitle = "Left and right to move · OK to save · Back to cancel",
        usePlatformDefaultWidth = false
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val start = (position - 1).coerceAtLeast(0)
            val end = (position + 1).coerceAtMost(preview.lastIndex)
            for (index in start..end) {
                key(preview[index].id) {
                    val image = rememberTileArtwork(preview[index])
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.width(150.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 150.dp, height = 84.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(NuvioTheme.colors.BackgroundCard)
                                .border(
                                    if (index == position) 3.dp else 0.dp,
                                    NuvioTheme.colors.FocusRing,
                                    RoundedCornerShape(8.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) { TileArtwork(image) }
                        Text(
                            preview[index].label,
                            modifier = Modifier.padding(top = 4.dp).fillMaxWidth(),
                            color = if (index == position) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        SettingsDialogActionButton(
            text = "Save position ${position + 1} of ${tiles.size}",
            onClick = {
                c.saveOrder(profile, preview)
                close()
            },
            modifier = Modifier
                .fillMaxWidth()
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown &&
                        (event.key == Key.DirectionLeft || event.key == Key.DirectionRight)
                    ) {
                        position = (position + if (event.key == Key.DirectionRight) 1 else -1)
                            .coerceIn(0, tiles.lastIndex)
                        true
                    } else false
                }
        )
    }
}

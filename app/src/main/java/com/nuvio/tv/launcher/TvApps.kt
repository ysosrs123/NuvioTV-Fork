// Portions of this file are ported from abbaskip/Nuvio-ReSeq (GPL-3.0).
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.nuvio.tv.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import com.nuvio.tv.ui.components.ArcNotice
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil3.compose.AsyncImage
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val aliases: Set<String> = emptySet()
) {
    fun matches(key: String) = key == id || key in aliases
    fun keys() = aliases + id
}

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
        val base = Intent(Intent.ACTION_MAIN).addCategory(category).addCategory(Intent.CATEGORY_LAUNCHER)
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

    suspend fun refresh(block: suspend () -> List<TvTile>) {
        mutex.withLock {
            // The PackageManager can answer empty right after boot or an update; retry a
            // couple of times and only accept an empty result once every attempt has
            // failed, so removing the last app still clears the row.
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
                if (found.isNotEmpty() || attempt == delays.lastIndex) {
                    _tiles.value = found
                    return
                }
            }
        }
    }

    fun publish(tiles: List<TvTile>) {
        if (tiles.isNotEmpty()) _tiles.value = tiles
    }
}

internal val installedApps = InstalledApps()

/**
 * Tiles for the row: refreshed on every resume, on package install/remove/change broadcasts
 * and after first composition. Kept in memory only — no disk cache needed.
 */
@Composable
internal fun rememberInstalledTiles(enabled: Boolean): List<TvTile> {
    if (!enabled) return emptyList()
    val c = LocalContext.current
    val tiles by installedApps.tiles.collectAsState()
    val changes = remember(c) { Channel<Unit>(Channel.CONFLATED) }
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(c) {
        resumes++
        onPauseOrDispose { }
    }
    LaunchedEffect(c, resumes) { withContext(Dispatchers.IO) { runCatching { installedApps.refresh { c.installed() } } } }
    DisposableEffect(c) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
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
            if (installedApps.tiles.value.isNotEmpty()) delay(450)
            withContext(Dispatchers.IO) { runCatching { installedApps.refresh { c.installed() } } }
        }
    }
    LaunchedEffect(c, enabled) { withContext(Dispatchers.IO) { runCatching { installedApps.refresh { c.installed() } } } }
    return tiles
}

/** The Apps row on Home: installed apps as 16:9 tiles, ending in an All apps tile. */
@Composable
internal fun AppsRow() {
    val c = LocalContext.current
    val profile = LocalActiveProfileId.current
    var changes by remember { mutableIntStateOf(0) }
    DisposableEffect(c) {
        val observer = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> changes++ }
        c.tvPrefs.registerOnSharedPreferenceChangeListener(observer)
        onDispose { c.tvPrefs.unregisterOnSharedPreferenceChangeListener(observer) }
    }
    val enabled = remember(changes, profile) { c.flag("apps.$profile", c.flag("home")) }
    val installed = rememberInstalledTiles(enabled)
    if (!enabled || installed.isEmpty()) return

    val all = remember(installed, changes, profile) {
        installed.filterNot { tile -> c.isHidden(profile, tile) }
    }
    val selection = remember(all, changes, profile) { c.homeSelection(profile, all) }
    val saved = remember(changes, profile) {
        c.tvPrefs.getString("shortcuts.$profile", null)?.split('|').orEmpty()
    }
    val visible = remember(all, selection, saved) {
        orderedShortcuts(visibleApps(all, selection), saved)
    }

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

/** Loads banner → activity icon → app icon off the main thread. Returns image + "is landscape". */
@Composable
private fun rememberTileArtwork(tile: TvTile): State<Pair<Any?, Boolean>?>? {
    val c = LocalContext.current
    val component = tile.target.component ?: return null
    return produceState<Pair<Any?, Boolean>?>(null, component, tile.pkg) {
        val pm = c.packageManager
        val banner = runCatching {
            pm.getActivityBanner(component) ?: pm.getApplicationBanner(tile.pkg)
        }.getOrNull()
        if (banner != null) {
            value = banner to true
        } else {
            val activityIcon = runCatching { pm.getActivityIcon(component) }.getOrNull()
            value = (activityIcon ?: runCatching { pm.getApplicationIcon(tile.pkg) }.getOrNull()) to false
        }
    }
}

@Composable
private fun TileArtwork(image: State<Pair<Any?, Boolean>?>?, modifier: Modifier = Modifier) {
    val current = image?.value
    val wide = current?.second == true
    AsyncImage(
        model = current?.first,
        contentDescription = null,
        modifier = if (wide) modifier.fillMaxSize() else modifier.size(102.dp),
        contentScale = if (wide) ContentScale.Crop else ContentScale.Fit
    )
}

/** Grid of every installed app with launch and hide/show buttons. */
@Composable
private fun AllAppsDialog(
    profile: Int,
    installed: List<TvTile>,
    onLaunch: (TvTile) -> Unit,
    close: () -> Unit
) {
    val c = LocalContext.current
    NuvioDialog(
        onDismiss = close,
        title = "All apps",
        subtitle = "Launch an app or control which ones appear in the Home row.",
        width = 660.dp,
        usePlatformDefaultWidth = false
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            if (installed.isEmpty()) {
                Text("No launchable apps found.", color = NuvioTheme.colors.TextSecondary)
            }
            installed.forEach { tile ->
                val hidden = c.isHidden(profile, tile)
                val shows = !hidden && c.homeSelection(profile, installed)?.let { sel -> sel.any(tile::matches) } != false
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
                        text = when {
                            hidden -> "Unhide"
                            shows -> "Hide from Home"
                            else -> "Show on Home"
                        },
                        onClick = {
                            if (hidden) {
                                c.hideApp(profile, tile, false)
                            } else {
                                val eligible = installed.filterNot { other -> c.isHidden(profile, other) }
                                c.setAppVisibility(profile, eligible, tile, !shows)
                            }
                        },
                        modifier = Modifier.width(190.dp)
                    )
                }
            }
            SettingsDialogActionButton("Close", onClick = close, modifier = Modifier.fillMaxWidth())
        }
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
                c.tvPrefs.edit().putString("shortcuts.$profile", preview.map { it.id }.joinToString("|")).apply()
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
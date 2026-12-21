// Portions of this file are ported from abbaskip/Nuvio-ReSeq (GPL-3.0).
package com.nuvio.tv.launcher

import android.content.Context

/**
 * Per-profile visibility for the Apps row on Home, slimmed down from ReSeq's
 * AppVisibility.kt (GPL-3.0): no favourites, no settings-package rows, no icon packs.
 *
 * Saved selection: `"visibleApps.$profile"` = pipe-separated tile ids, or absent when the
 * user has never customised it (null means "everything that is not hidden").
 */

internal fun selectedApps(saved: String?): List<String>? =
    saved?.split('|')?.filter { it.isNotBlank() }?.distinct()

internal fun Context.homeSelection(profile: Int, all: List<TvTile>): List<String>? =
    selectedApps(tvPrefs.getString("visibleApps.$profile", null))
        ?.filter { key -> all.any { it.matches(key) } }

/** Map keys that still exist so a rename or reinstall does not orphan the selection. */
internal fun visibleApps(eligible: List<TvTile>, selection: List<String>?): List<TvTile> {
    if (selection == null) return eligible
    val byKey = eligible.associateBy { it.id }
    return selection.mapNotNull { key ->
        byKey[key] ?: eligible.firstOrNull { tile -> key in tile.aliases }
    }.distinctBy { it.id }
}

/** Keep the saved order and add any app that appeared since the last save. */
internal fun orderedShortcuts(tiles: List<TvTile>, saved: List<String>): List<TvTile> =
    tiles.sortedBy { tile ->
        saved.indexOfFirst { key -> tile.matches(key) }.takeIf { it >= 0 } ?: Int.MAX_VALUE
    }

/** Move a tile to [position] in the visible row, used by the live move dialog. */
internal fun moveShortcut(tiles: List<TvTile>, id: String, position: Int): List<TvTile> {
    val index = tiles.indexOfFirst { it.id == id }
    if (index < 0) return tiles
    return tiles.toMutableList().apply { add(position.coerceIn(indices), removeAt(index)) }
}

internal fun Context.setVisibleApps(profile: Int, selected: List<String>?) {
    val editor = tvPrefs.edit()
    if (selected == null || selected.isEmpty()) editor.remove("visibleApps.$profile")
    else editor.putString("visibleApps.$profile", selected.joinToString("|"))
    editor.apply()
}

internal fun Context.isHidden(profile: Int, tile: TvTile): Boolean =
    tile.keys().any { flag("hidden.$profile.$it") }

/** Set or clear every hidden flag for a tile so any alias lookup agrees. */
internal fun Context.hideApp(profile: Int, tile: TvTile, hidden: Boolean) {
    tile.keys().forEach { flagSet("hidden.$profile.$it", hidden) }
}

/** Show or hide one app in the row; null selection means "all installed". */
internal fun Context.setAppVisibility(profile: Int, eligible: List<TvTile>, tile: TvTile, show: Boolean) {
    if (tile.target.component == null) return
    setVisibleApps(profile, updateSelection(homeSelection(profile, eligible), eligible, tile, show))
}

internal fun updateSelection(current: List<String>?, eligible: List<TvTile>, tile: TvTile, show: Boolean): List<String> {
    val keys = eligible.flatMap { it.keys() }.toSet()
    val selected = (current ?: eligible.map { it.id }).toMutableList()
    // Remove every alias of this tile, then optionally add its canonical id back.
    selected.removeAll { key -> eligible.any { it.matches(key) } }
    if (show) selected.add(tile.id)
    return selected.filter { it in keys }
}
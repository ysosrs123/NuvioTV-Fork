// Portions of this file are ported from abbaskip/Nuvio-ReSeq (GPL-3.0).
package com.nuvio.tv.launcher

import android.content.Context

/**
 * Per-profile state for the Apps row on Home, slimmed down from ReSeq's AppVisibility.kt
 * (abbaskip/Nuvio-ReSeq, GPL-3.0).
 *
 * One mechanism hides an app: `hidden.$profile.$key` flags, written for every alias of a
 * tile so a renamed or reinstalled activity stays hidden. Order lives in
 * `shortcuts.$profile` as pipe-separated tile ids; apps that appeared since the last save go
 * to the end.
 */

internal fun Context.isHidden(profile: Int, tile: TvTile): Boolean =
    tile.keys().any { flag("hidden.$profile.$it") }

/** Set or clear every hidden flag for a tile so any alias lookup agrees. */
internal fun Context.hideApp(profile: Int, tile: TvTile, hidden: Boolean) {
    val editor = tvPrefs.edit()
    tile.keys().forEach { key ->
        if (hidden) editor.putBoolean("hidden.$profile.$key", true) else editor.remove("hidden.$profile.$key")
    }
    editor.apply()
}

internal fun Context.savedOrder(profile: Int): List<String> =
    tvPrefs.getString("shortcuts.$profile", null)?.split('|')?.filter { it.isNotBlank() }.orEmpty()

internal fun Context.saveOrder(profile: Int, tiles: List<TvTile>) {
    tvPrefs.edit().putString("shortcuts.$profile", tiles.joinToString("|") { it.id }).apply()
}

/** The row's tiles: installed apps that are not hidden, in the saved order. */
internal fun Context.rowApps(profile: Int, installed: List<TvTile>): List<TvTile> =
    orderedShortcuts(installed.filterNot { isHidden(profile, it) }, savedOrder(profile))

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

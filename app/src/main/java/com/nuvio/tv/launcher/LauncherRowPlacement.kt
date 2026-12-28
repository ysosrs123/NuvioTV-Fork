package com.nuvio.tv.launcher

import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.Serializable
import okio.ByteString.Companion.encodeUtf8

@Serializable
internal data class LauncherRowPlacement(val key: String, val slot: Int)

internal fun recommendationPlacementKey(packageName: String, channelName: String): String =
    "channel." + "$packageName\n$channelName".encodeUtf8().sha256().hex()

internal fun String.isPortableLauncherRow(): Boolean =
    this == "apps" || startsWith("next.") || startsWith("channel.")

internal fun SharedPreferences.launcherRowPlacements(profileId: Int): List<LauncherRowPlacement> {
    val prefs = all
    val slotPrefix = "slot.$profileId."
    val order = (prefs["rowOrder.$profileId"] as? String)?.split('|').orEmpty()
    // A hidden row can retain a position after a later edit to the visible rows.
    val keys = order + prefs.keys.filter { it.startsWith(slotPrefix) }.sorted().map { it.removePrefix(slotPrefix) }
    return keys.distinct().filter(String::isNotBlank).map { key ->
        LauncherRowPlacement(key, prefs["$slotPrefix$key"] as? Int ?: 0)
    }
}

internal fun SharedPreferences.portableLauncherRows(profileId: Int) =
    launcherRowPlacements(profileId).filter { it.key.isPortableLauncherRow() }

internal fun SharedPreferences.launcherRowChanges(profileId: Int) = callbackFlow {
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == "rowOrder.$profileId" || key.startsWith("slot.$profileId.")) {
            trySend(portableLauncherRows(profileId))
        }
    }
    registerOnSharedPreferenceChangeListener(listener)
    trySend(portableLauncherRows(profileId))
    awaitClose { unregisterOnSharedPreferenceChangeListener(listener) }
}.distinctUntilChanged()

internal fun SharedPreferences.restoreLauncherRows(
    profileId: Int,
    expected: List<LauncherRowPlacement>,
    saved: List<LauncherRowPlacement>
) = synchronized(this) {
    val current = launcherRowPlacements(profileId)
    val portable = current.filter { it.key.isPortableLauncherRow() }
    check(portable == expected)
    val editor = edit()
    portable.forEach { editor.remove("slot.$profileId.${it.key}") }
    saved.forEach { editor.putInt("slot.$profileId.${it.key}", it.slot) }
    val order = saved + current.filterNot { it.key.isPortableLauncherRow() }
    editor.putString("rowOrder.$profileId", order.joinToString("|") { it.key })
    check(editor.commit())
}

/** Existing devices used the local Android channel number. Keep its slot when a unique channel name is available. */
internal fun SharedPreferences.migrateLauncherRows(profileId: Int, aliases: Map<String, String>) = synchronized(this) {
    val current = launcherRowPlacements(profileId)
    val keys = current.map { it.key }.toSet()
    val legacy = current.filter { it.key in aliases }
    if (legacy.isEmpty()) return@synchronized
    val editor = edit()
    val migratedKeys = legacy.associate { placement ->
        val stable = aliases.getValue(placement.key)
        editor.remove("slot.$profileId.${placement.key}")
        if (stable !in keys) editor.putInt("slot.$profileId.$stable", placement.slot)
        placement.key to stable
    }
    val order = current.mapNotNull { placement ->
        val stable = migratedKeys[placement.key]
        if (stable == null) placement.key else stable.takeUnless { it in keys }
    }
    editor.putString("rowOrder.$profileId", order.joinToString("|")).apply()
}

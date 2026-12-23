package com.nuvio.tv.core.player

import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource

/**
 * Best quality auto play holds its pick for built-in Usenet, whose list comes once every indexer
 * answered or after [com.nuvio.tv.core.usenet.BuiltInUsenetService.COMPLETE_RESULTS_WAIT_MS], so a
 * better release there is not passed over for the first add-on to answer.
 */
object UsenetBestQualityWait {
    /** The built-in list's own 5 s wait plus a second for the cache check and delivery. */
    const val CAP_MS = 6_000L

    /**
     * How long after the source search starts auto play may hold for Usenet; 0 for not at all.
     * A selection timeout at or past the cap already covers it, and Instant means no wait.
     */
    fun holdUntilMs(
        mode: StreamAutoPlayMode,
        timeoutSeconds: Int,
        usenetSearched: Boolean,
        usenetSelectable: Boolean
    ): Long {
        if (mode != StreamAutoPlayMode.QUALITY_RANK || !usenetSearched || !usenetSelectable) return 0L
        if (timeoutSeconds <= 0) return 0L
        if (timeoutSeconds != PlayerSettings.STREAM_AUTOPLAY_TIMEOUT_UNLIMITED && timeoutSeconds * 1_000L >= CAP_MS) return 0L
        return CAP_MS
    }

    /** Usenet can be the pick: the auto play source and add-on choice leave it in. */
    fun usenetSelectable(source: StreamAutoPlaySource, pluginsEnabled: Boolean,
        selectedAddons: Set<String>, usenetName: String): Boolean {
        val pluginsOnly = source == StreamAutoPlaySource.ENABLED_PLUGINS_ONLY && pluginsEnabled
        return !pluginsOnly && (selectedAddons.isEmpty() || usenetName in selectedAddons)
    }

    /** Usenet can still be the pick and has said nothing yet; a search ahead of Play never asks it. */
    fun owed(pickable: Boolean, listed: Boolean, answered: () -> Boolean): Boolean = pickable && !listed && !answered()

    /** With plugins left out of auto play there is nothing to wait for once only they are still searching. */
    fun onlyPluginsLeft(source: StreamAutoPlaySource, hasStreams: Boolean, allButPlugins: Boolean, usenetOwed: Boolean): Boolean =
        source == StreamAutoPlaySource.INSTALLED_ADDONS_ONLY && hasStreams && allButPlugins && !usenetOwed

    fun holding(holdUntilMs: Long, usenetAnswered: Boolean, elapsedMs: Long): Boolean =
        holdUntilMs > 0 && !usenetAnswered && elapsedMs < holdUntilMs

    fun remainingMs(holdUntilMs: Long, usenetAnswered: Boolean, elapsedMs: Long): Long =
        if (holding(holdUntilMs, usenetAnswered, elapsedMs)) holdUntilMs - elapsedMs else 0L
}

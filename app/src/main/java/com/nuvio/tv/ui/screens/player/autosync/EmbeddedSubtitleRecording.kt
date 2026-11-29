package com.nuvio.tv.ui.screens.player.autosync

/**
 * Streams whose embedded lines are no longer collected: the container's index already gave
 * AutoSync its references, or the player showing them has closed.
 */
internal object EmbeddedSubtitleRecording {
    private const val MAX_STOPPED = 4

    @Volatile
    private var stopped: Set<String> = emptySet()

    fun isStopped(sourceKey: String): Boolean = sourceKey in stopped

    /** Drops what was collected for [sourceKey] and collects no more until it is opened again. */
    @Synchronized
    fun stop(sourceKey: String) {
        if (sourceKey.isBlank() || sourceKey in stopped) return
        stopped = (stopped + sourceKey).toList().takeLast(MAX_STOPPED).toSet()
        EmbeddedSubtitleCueStore.reset(sourceKey)
    }

    @Synchronized
    fun resume(sourceKey: String) {
        if (sourceKey in stopped) stopped = stopped - sourceKey
    }
}

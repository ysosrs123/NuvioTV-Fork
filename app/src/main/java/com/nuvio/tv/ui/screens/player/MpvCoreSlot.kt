package com.nuvio.tv.ui.screens.player

/**
 * Holds the view's mpv core. A new core is made on first use after a release, and [onCreated] runs once for each
 * new core, so per-core setup such as observers reaches every core, not only the first.
 */
internal class MpvCoreSlot<T : Any>(
    private val create: () -> T,
    private val onCreated: (T) -> Unit,
) {
    @Volatile
    private var core: T? = null

    fun get(): T {
        core?.let { return it }
        val made = create()
        core = made
        onCreated(made)
        return made
    }

    fun ifStarted(): T? = core

    fun detach(): T? {
        val held = core
        core = null
        return held
    }
}

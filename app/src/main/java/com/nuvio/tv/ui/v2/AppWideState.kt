package com.nuvio.tv.ui.v2

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * A value kept for the whole app (in an object or a file), held outside Compose's snapshot state. A snapshot state
 * made in such a place the first time it is touched can be unreadable to a composition that started a moment
 * earlier, and reading it there throws. Screens read these values once, at the theme, through [LocalAppWideLook].
 */
internal class AppWideValue<T>(initial: T) {
    internal val flow = MutableStateFlow(initial)

    var value: T
        get() = flow.value
        set(next) {
            flow.value = next
        }

    fun update(change: (T) -> T) = flow.update(change)
}

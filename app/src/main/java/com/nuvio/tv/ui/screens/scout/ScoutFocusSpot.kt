package com.nuvio.tv.ui.screens.scout

/** Where focus stands on the Scout page, held still from leaving the page until coming back to it. */
internal class ScoutFocusSpot(first: String) {
    var key: String = first

    /** Where focus has to land after the tabs change, whatever it brushes past on the way. */
    var pending: String? = null
    private var left: String? = null

    fun focused(on: String) {
        if (pending == null && left == null) key = on
    }

    fun leave() {
        left = key
    }

    /** The page is still there after a pause: focus is free to move again. */
    fun stayed() {
        left = null
    }

    /** The page is built anew. [land] when the page itself puts focus back, not a part shown over it. */
    fun comeBack(land: Boolean) {
        val spot = left ?: return
        left = null
        key = spot
        if (land) pending = spot
    }
}

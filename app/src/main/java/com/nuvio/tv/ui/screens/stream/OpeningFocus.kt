package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.navigation.sourceSelectionRestoreTarget

/** Stands for the Play best row where links go by their list key. */
internal const val PLAY_BEST_ROW = "play_best"

/**
 * The row to ask focus for, null to leave it alone. While the page opens ([mayMove]: no key pressed yet, not back from
 * the player) that is Play best, else the first link, also when either shows up late. After that only the row that
 * lost the focus to a change in the list gets it back: [held], as [RowFocus.onListChange] gave it.
 */
internal fun rowToFocus(mayMove: Boolean, held: String?, links: List<String>, hasPlayBest: Boolean, focused: String?): String? {
    if (links.isEmpty()) return null
    val top = if (hasPlayBest) PLAY_BEST_ROW else links.first()
    val target = when {
        mayMove -> top
        held == null -> null
        held in links -> held
        else -> top
    }
    return target?.takeIf { it != focused }
}

internal class ListChange(val held: String?, val at: Long)

/** The list row that has the focus. Play best sits inside the first link's item, so a new first link rebuilds it. */
internal class RowFocus {
    var row: String? = null
    private var firstLink: String? = null
    private var view: String? = null
    private var last = ListChange(null, 0L)

    fun onFocus(key: String, focused: Boolean) {
        if (focused) {
            row = key
            last = ListChange(null, 0L)
        } else if (row == key) row = null
    }

    /**
     * Called before the rows follow the new list. Holds the focused row if it is Play best or was the first link, or
     * the one from the change before if it hasn't got the focus back yet and no key was pressed since.
     */
    fun onListChange(newFirstLink: String?, newView: String?, pressedAt: Long, now: Long): ListChange {
        val held = when {
            newView != view -> null
            row != null -> row.takeIf { it == PLAY_BEST_ROW || it == firstLink }
            else -> last.held.takeIf { pressedAt <= last.at }
        }
        if (newFirstLink != firstLink && row == PLAY_BEST_ROW) row = null
        firstLink = newFirstLink
        view = newView
        return ListChange(held, now).also { last = it }
    }
}

/** Where the first link a "Show more" row opened stands now, -1 while it isn't in the list. Badges may have come in since. */
internal fun openedLinkIndex(streams: List<Stream>, opened: Stream): Int {
    val same = streams.indexOf(opened)
    return if (same >= 0) same else streams.indexOfFirst { it.stableKey(0) == opened.stableKey(0) }
}

/** The row that gets the highlight back after the player. */
internal data class ReturnRow(val index: Int, val playBest: Boolean)

/** Play best if that was pressed and is still there, else the source left; null with nothing to go to. */
internal fun returnRow(leftOnPlayBest: Boolean, hasPlayBest: Boolean, leftIndex: Int, links: Int): ReturnRow? {
    val index = sourceSelectionRestoreTarget(leftIndex, links) ?: return null
    return if (leftOnPlayBest && hasPlayBest) ReturnRow(0, playBest = true) else ReturnRow(index, playBest = false)
}

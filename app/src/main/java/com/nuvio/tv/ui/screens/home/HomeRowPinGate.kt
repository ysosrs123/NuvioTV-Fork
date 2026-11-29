package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.PinnableContainer
import com.nuvio.tv.data.repository.ArcBreadcrumbs

/**
 * Stands between a Home row and the focused card that keeps the row composed.
 *
 * The rows list resolves every kept row to an index on each pass. A kept row whose key has left the list falls back to
 * the index it had, and a kept row that is disposed stays in the list's kept set for good (foundation 1.11). Two kept
 * rows on one index are measured and placed twice, which closes the app. The gate only keeps its row while the row's
 * key is in the list and its content is composed, so no two kept rows can share an index.
 */
internal class RowPinGate : PinnableContainer, RememberObserver {
    private var parent: PinnableContainer? = null
    private var parentHandle: PinnableContainer.PinnedHandle? = null
    private var pins = 0
    private var inList = true
    private var forgotten = false
    var rowIndex = -1

    val holdsRow: Boolean get() = parentHandle != null

    private fun update() {
        val want = pins > 0 && inList && !forgotten
        if (want && parentHandle == null) parentHandle = parent?.pin()
        if (!want && parentHandle != null) {
            parentHandle?.release()
            parentHandle = null
        }
    }

    fun setParent(value: PinnableContainer?) {
        if (value === parent) return
        parentHandle?.release()
        parentHandle = null
        parent = value
        update()
    }

    fun setInList(value: Boolean) {
        if (inList == value) return
        inList = value
        update()
    }

    override fun pin(): PinnableContainer.PinnedHandle {
        pins++
        update()
        return Handle()
    }

    override fun onRemembered() = Unit

    override fun onForgotten() {
        forgotten = true
        update()
    }

    override fun onAbandoned() = onForgotten()

    private inner class Handle : PinnableContainer.PinnedHandle {
        private var released = false

        override fun release() {
            if (released) return
            released = true
            pins--
            update()
        }
    }
}

/**
 * Tells each gate whether its row is still in [rowKeys]. Runs after the rows change and before the list measures them.
 * Returns how many rows that had just left the list were still kept.
 */
internal fun syncRowPinGates(gates: Map<String, RowPinGate>, rowKeys: Collection<String>): Int {
    if (gates.isEmpty()) return 0
    val keys = rowKeys as? Set<String> ?: rowKeys.toHashSet()
    var keptLeaving = 0
    for ((key, gate) in gates) {
        val present = key in keys
        if (!present && gate.holdsRow) {
            keptLeaving++
            ArcBreadcrumbs.note(
                "home kept row left row=${gate.rowIndex} key=${rowKeyTag(key)} rows=${rowKeys.size} " +
                    "kept=${gates.values.count { it.holdsRow }}"
            )
        }
        gate.setInList(present)
    }
    return keptLeaving
}

/** A row key for a report: a hash, never the key itself, which names the add-on. */
internal fun rowKeyTag(key: String): String = Integer.toHexString(key.hashCode())

/** Gives the cards of one Home row a [RowPinGate] in place of the row's own keep. */
@Composable
internal fun HomeRowPinScope(
    rowKey: String,
    rowIndex: Int,
    gates: MutableMap<String, RowPinGate>,
    content: @Composable () -> Unit
) {
    val parent = LocalPinnableContainer.current
    val gate = remember { RowPinGate() }
    SideEffect {
        gate.setParent(parent)
        gate.rowIndex = rowIndex
    }
    DisposableEffect(rowKey, gate) {
        gates[rowKey] = gate
        onDispose { if (gates[rowKey] === gate) gates.remove(rowKey) }
    }
    CompositionLocalProvider(LocalPinnableContainer provides gate, content = content)
}

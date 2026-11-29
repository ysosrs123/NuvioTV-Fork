package com.nuvio.tv.ui.screens.home

import androidx.compose.ui.layout.PinnableContainer
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rows list's own keep bookkeeping (foundation's LazyLayoutPinnedItemList, LazyLayoutPinnableItem and
 * calculateLazyLayoutPinnedIndices) is internal, so it is reached by reflection: these tests run the library code
 * that the Home rows list runs on the box.
 */
class HomeRowPinGateTest {

    private val listClass = Class.forName("androidx.compose.foundation.lazy.layout.LazyLayoutPinnedItemList")
    private val itemClass = Class.forName("androidx.compose.foundation.lazy.layout.LazyLayoutPinnableItem")
    private val infoClass = Class.forName("androidx.compose.foundation.lazy.layout.LazyLayoutBeyondBoundsInfo")
    private val providerClass = Class.forName("androidx.compose.foundation.lazy.layout.LazyLayoutItemProvider")

    private fun newKeptList(): List<*> =
        listClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance() as List<*>

    private fun newRow(key: String, index: Int, kept: List<*>): PinnableContainer {
        val item = itemClass.getDeclaredConstructor(Any::class.java, listClass)
            .apply { isAccessible = true }.newInstance(key, kept)
        itemClass.getDeclaredMethod("setIndex", Int::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(item, index)
        return item as PinnableContainer
    }

    private fun dispose(row: PinnableContainer) {
        itemClass.getDeclaredMethod("onDisposed").apply { isAccessible = true }.invoke(row)
    }

    private fun provider(keys: List<String>): Any =
        Proxy.newProxyInstance(providerClass.classLoader, arrayOf(providerClass)) { proxy, method, args ->
            when (method.name) {
                "getItemCount" -> keys.size
                "getKey" -> keys[args!![0] as Int]
                "getIndex" -> keys.indexOf(args!![0])
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args!![0]
                "toString" -> "rows$keys"
                else -> null
            }
        }

    /** The indices the rows list measures on top of the visible rows, as on the box. */
    @Suppress("UNCHECKED_CAST")
    private fun keptIndices(keys: List<String>, kept: List<*>): List<Int> {
        val method = Class.forName("androidx.compose.foundation.lazy.layout.LazyLayoutBeyondBoundsStateKt")
            .getDeclaredMethod("calculateLazyLayoutPinnedIndices", providerClass, listClass, infoClass)
        val info = infoClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        return method.invoke(null, provider(keys), kept, info) as List<Int>
    }

    @Test
    fun `two kept rows share an index once one of them leaves the list`() {
        val kept = newKeptList()
        val rowA = newRow("a", 0, kept)
        val rowB = newRow("b", 1, kept)
        rowA.pin()
        rowB.pin()

        assertEquals(listOf(0, 0), keptIndices(listOf("b", "c"), kept))
    }

    @Test
    fun `a kept row that is disposed stays kept for good`() {
        val kept = newKeptList()
        val row = newRow("a", 3, kept)
        val handle = row.pin()
        dispose(row)
        handle.release()

        assertEquals(1, kept.size)
        assertEquals(listOf(3), keptIndices(listOf("x", "y", "z", "w"), kept))
    }

    @Test
    fun `a row that left the list is let go before the list measures`() {
        val kept = newKeptList()
        val gates = HashMap<String, RowPinGate>()
        val gateA = RowPinGate().apply { setParent(newRow("a", 0, kept)) }.also { gates["a"] = it }
        val gateB = RowPinGate().apply { setParent(newRow("b", 1, kept)) }.also { gates["b"] = it }
        gateA.pin()
        gateB.pin()

        assertEquals(1, syncRowPinGates(gates, listOf("b", "c")))

        assertEquals(listOf(0), keptIndices(listOf("b", "c"), kept))
        assertFalse(gateA.holdsRow)
        assertTrue(gateB.holdsRow)
    }

    @Test
    fun `a row whose content is dropped is let go before the row is disposed`() {
        val kept = newKeptList()
        val row = newRow("a", 3, kept)
        val gate = RowPinGate().apply { setParent(row) }
        gate.pin()

        gate.onForgotten()
        dispose(row)

        assertEquals(0, kept.size)
    }

    @Test
    fun `a row back in the list is kept again while its card still has focus`() {
        val kept = newKeptList()
        val gates = HashMap<String, RowPinGate>()
        val gate = RowPinGate().apply { setParent(newRow("a", 0, kept)) }.also { gates["a"] = it }
        gate.pin()

        syncRowPinGates(gates, listOf("b"))
        assertEquals(0, kept.size)
        syncRowPinGates(gates, listOf("a", "b"))

        assertEquals(listOf(0), keptIndices(listOf("a", "b"), kept))
    }

    @Test
    fun `the row is kept until the last card lets go and a handle counts once`() {
        val parent = CountingContainer()
        val gate = RowPinGate().apply { setParent(parent) }
        val first = gate.pin()
        val second = gate.pin()
        assertEquals(1, parent.pins)

        first.release()
        first.release()
        assertEquals(1, parent.pins)

        second.release()
        assertEquals(0, parent.pins)
        assertFalse(gate.holdsRow)
    }

    @Test
    fun `a gate let go of its row does not keep it from a new card`() {
        val parent = CountingContainer()
        val gates = hashMapOf("a" to RowPinGate().apply { setParent(parent) })
        syncRowPinGates(gates, emptyList())

        val handle = gates.getValue("a").pin()
        assertEquals(0, parent.pins)
        handle.release()
        assertEquals(0, parent.pins)
    }

    @Test
    fun `a new parent takes over the keep`() {
        val old = CountingContainer()
        val new = CountingContainer()
        val gate = RowPinGate().apply { setParent(old) }
        gate.pin()

        gate.setParent(new)

        assertEquals(0, old.pins)
        assertEquals(1, new.pins)
    }

    @Test
    fun `rows that stay in the list are left alone`() {
        val parent = CountingContainer()
        val gates = hashMapOf("a" to RowPinGate().apply { setParent(parent) })
        gates.getValue("a").pin()

        assertEquals(0, syncRowPinGates(gates, setOf("a", "b")))
        assertEquals(1, parent.pins)
    }

    @Test
    fun `a report gets a hash of the row key, never the key`() {
        val key = "com.example.addon_123_movie_top"
        assertFalse(rowKeyTag(key).contains("example"))
        assertEquals(rowKeyTag(key), rowKeyTag(key))
    }

    private class CountingContainer : PinnableContainer {
        var pins = 0

        override fun pin(): PinnableContainer.PinnedHandle {
            pins++
            return object : PinnableContainer.PinnedHandle {
                override fun release() {
                    pins--
                }
            }
        }
    }
}

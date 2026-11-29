package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Needs a device or emulator. The error this guards against is thrown on the main thread during layout and may end the
 * test process instead of reaching the test, so the gated cases never catch it: a crash there is a failed run.
 */
@RunWith(AndroidJUnit4::class)
class HomeRowsPlaceOnceTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aKeptRowLeavingTheListIsPlacedOnce() {
        val rows = PlaceOnceRows(composeRule, gated = true, sync = true)
        rows.start(keepRow1 = true)
        rows.dropRow0()
        rows.scrollAround()
        assertEquals(29, rows.keys.size)
    }

    @Test
    fun aRowDisposedWhileKeptIsLetGo() {
        val rows = PlaceOnceRows(composeRule, gated = true, sync = false, leakRow0 = true)
        rows.start(keepRow1 = false)
        rows.dropRow0()
        rows.keepRow1AboveTheScreen()
        rows.scrollAround()
        assertEquals(29, rows.keys.size)
    }
}

/**
 * Shows the library fault without the gate. Run by hand only: the expected error may end the test process, which a
 * test run would report as a crash rather than a pass.
 */
@Ignore("By hand only: the expected error may end the test process")
@RunWith(AndroidJUnit4::class)
class HomeRowsPlaceTwiceWithoutGateTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aKeptRowLeavingTheListIsPlacedTwice() {
        val rows = PlaceOnceRows(composeRule, gated = false, sync = false)
        rows.start(keepRow1 = true)
        rows.dropRow0()
    }

    @Test
    fun aRowDisposedWhileKeptStaysKept() {
        val rows = PlaceOnceRows(composeRule, gated = false, sync = false, leakRow0 = true)
        rows.start(keepRow1 = false)
        rows.dropRow0()
        rows.keepRow1AboveTheScreen()
    }
}

/**
 * 30 rows of 100 dp in a 200 dp list. Row 0 and, when asked, row 1 keep themselves composed the way a focused card
 * does. With [leakRow0] row 0's keep is never let go, as when a card is dropped while it still holds its row.
 */
internal class PlaceOnceRows(
    private val rule: ComposeContentTestRule,
    private val gated: Boolean,
    private val sync: Boolean,
    private val leakRow0: Boolean = false
) {
    var keys by mutableStateOf((0 until 30).map { "row$it" })
    private var keepRow1 by mutableStateOf(false)
    private lateinit var state: LazyListState

    fun start(keepRow1: Boolean) {
        this.keepRow1 = keepRow1
        rule.setContent { Rows() }
        rule.waitForIdle()
        scrollTo(10)
    }

    fun dropRow0() {
        rule.runOnIdle { keys = keys.drop(1) }
        rule.waitForIdle()
    }

    fun keepRow1AboveTheScreen() {
        scrollTo(0)
        rule.runOnIdle { keepRow1 = true }
        rule.waitForIdle()
        scrollTo(10)
    }

    fun scrollAround() {
        scrollTo(0)
        scrollTo(20)
        scrollTo(5)
    }

    private fun scrollTo(index: Int) {
        rule.runOnIdle { state.requestScrollToItem(index) }
        rule.waitForIdle()
    }

    @Composable
    private fun Rows() {
        val listState = rememberLazyListState().also { state = it }
        val gates = remember { HashMap<String, RowPinGate>() }
        val current = keys
        if (sync) SideEffect { syncRowPinGates(gates, current.toHashSet()) }
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().height(200.dp)) {
            itemsIndexed(current, key = { _, key -> key }) { index, key ->
                if (gated) HomeRowPinScope(key, index, gates) { Row(key) } else Row(key)
            }
        }
    }

    @Composable
    private fun Row(key: String) {
        val container = LocalPinnableContainer.current
        when {
            key == "row0" && leakRow0 -> remember(container) { container?.pin() }
            key == "row0" || (key == "row1" && keepRow1) -> DisposableEffect(container) {
                val handle = container?.pin()
                onDispose { handle?.release() }
            }
        }
        Box(Modifier.fillMaxWidth().height(100.dp))
    }
}

package com.nuvio.tv.ui.navigation

import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LockOnLeavingTest {
    private var locks = 0
    private val next = MutableStateFlow(Lifecycle.State.STARTED)

    private fun TestScope.leaving() = LockOnLeaving(backgroundScope) { locks++ }

    private fun TestScope.locksNow(): Int {
        runCurrent()
        return locks
    }

    @Test
    fun `the lock waits until the next page is all there`() = runTest {
        leaving().left(next)
        assertEquals("while it fades", 0, locksNow())
        next.value = Lifecycle.State.RESUMED
        assertEquals("once it is there", 1, locksNow())
    }

    @Test
    fun `going back in while it fades keeps the page open`() = runTest {
        val leaving = leaving()
        leaving.left(next)
        runCurrent()
        leaving.back()
        next.value = Lifecycle.State.RESUMED
        assertEquals(0, locksNow())
    }

    @Test
    fun `leaving Arc while it fades locks at once`() = runTest {
        val leaving = leaving()
        leaving.left(next)
        runCurrent()
        leaving.now()
        assertEquals("at once", 1, locks)
        next.value = Lifecycle.State.RESUMED
        assertEquals("not twice", 1, locksNow())
    }

    @Test
    fun `a page that never gets there locks too`() = runTest {
        leaving().left(next)
        runCurrent()
        next.value = Lifecycle.State.DESTROYED
        assertEquals(1, locksNow())
    }

    @Test
    fun `with no next page it locks at once`() = runTest {
        leaving().left(null)
        assertEquals(1, locks)
    }
}

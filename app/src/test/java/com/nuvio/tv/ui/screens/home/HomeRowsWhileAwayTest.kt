package com.nuvio.tv.ui.screens.home

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeRowsWhileAwayTest {
    @Test fun `changes while a film plays are read once when Home is back`() = runTest(UnconfinedTestDispatcher()) {
        val changes = MutableSharedFlow<Int>()
        val inFront = MutableStateFlow(false)
        val read = ArrayList<Int>()
        val job = launch { changes.heldWhileHomeAway(inFront).collect { read += it } }
        runCurrent()
        repeat(5) { changes.emit(it) }
        runCurrent()
        assertEquals(emptyList<Int>(), read)
        inFront.value = true
        runCurrent()
        assertEquals(listOf(4), read)
        job.cancel()
    }

    @Test fun `with Home in front every change is read at once`() = runTest(UnconfinedTestDispatcher()) {
        val changes = MutableSharedFlow<Int>()
        val inFront = MutableStateFlow(true)
        val read = ArrayList<Int>()
        val job = launch { changes.heldWhileHomeAway(inFront).collect { read += it } }
        runCurrent()
        changes.emit(1)
        runCurrent()
        changes.emit(2)
        runCurrent()
        assertEquals(listOf(1, 2), read)
        job.cancel()
    }

    @Test fun `leaving Home again holds the next change`() = runTest(UnconfinedTestDispatcher()) {
        val changes = MutableSharedFlow<Int>()
        val inFront = MutableStateFlow(true)
        val read = ArrayList<Int>()
        val job = launch { changes.heldWhileHomeAway(inFront).collect { read += it } }
        runCurrent()
        changes.emit(1)
        runCurrent()
        inFront.value = false
        changes.emit(2)
        changes.emit(3)
        runCurrent()
        assertEquals(listOf(1), read)
        inFront.value = true
        runCurrent()
        assertEquals(listOf(1, 3), read)
        job.cancel()
    }
}

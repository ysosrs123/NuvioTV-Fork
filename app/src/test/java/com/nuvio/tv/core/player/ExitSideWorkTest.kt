package com.nuvio.tv.core.player

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ExitSideWorkTest {
    private val defaultRunner = ExitSideWork.runner

    @After
    fun restore() {
        ExitSideWork.runner = defaultRunner
    }

    @Test
    fun work_runsOnTheExitThread_notTheCaller() {
        val done = CountDownLatch(1)
        var ranOn: String? = null
        ExitSideWork.post("test") {
            ranOn = Thread.currentThread().name
            done.countDown()
        }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals("PlayerExitWork", ranOn)
    }

    @Test
    fun work_runsInTheOrderItWasPosted() {
        val queued = ArrayList<Runnable>()
        ExitSideWork.runner = { queued.add(it) }
        val order = ArrayList<String>()
        ExitSideWork.post("a") { order.add("a") }
        ExitSideWork.post("b") { order.add("b") }
        assertTrue(order.isEmpty())
        queued.forEach { it.run() }
        assertEquals(listOf("a", "b"), order)
    }

    @Test
    fun aFailingCall_doesNotStopTheNextOne() {
        val queued = ArrayList<Runnable>()
        ExitSideWork.runner = { queued.add(it) }
        var ran = false
        ExitSideWork.post("fails") { throw IllegalStateException("dead binder") }
        ExitSideWork.post("next") { ran = true }
        queued.forEach { it.run() }
        assertTrue(ran)
    }

    @Test
    fun noThread_runsOnTheCaller() {
        ExitSideWork.runner = { throw OutOfMemoryError("no thread") }
        var ran = false
        ExitSideWork.post("inline") { ran = true }
        assertTrue(ran)
    }
}

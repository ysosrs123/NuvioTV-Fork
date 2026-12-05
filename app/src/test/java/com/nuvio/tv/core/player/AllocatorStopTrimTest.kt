package com.nuvio.tv.core.player

import androidx.media3.exoplayer.upstream.DefaultAllocator
import org.junit.Assert.assertEquals
import org.junit.Test

class AllocatorStopTrimTest {

    private val pieceBytes = 64 * 1024

    private fun allocatorWithIdlePieces(pieces: Int): DefaultAllocator {
        val allocator = DefaultAllocator(/* trimOnReset= */ false, pieceBytes)
        allocator.setTargetBufferSize(pieces * pieceBytes)
        val held = List(pieces) { allocator.allocate() }
        held.forEach(allocator::release)
        return allocator
    }

    @Test
    fun `a stopped player gives the idle memory back straight away`() {
        val allocator = allocatorWithIdlePieces(8)
        assertEquals(8 * pieceBytes, allocator.availableBytes)

        AllocatorStopTrim(allocator).onPlayerGone()

        assertEquals(0, allocator.availableBytes)
    }

    @Test
    fun `a deferred trim leaves the memory to the background pass`() {
        val allocator = allocatorWithIdlePieces(8)
        val queued = mutableListOf<Runnable>()
        val trim = AllocatorStopTrim(allocator, background = { queued += it }, settleMs = 0L)
        trim.deferred = true

        trim.onPlayerGone()
        assertEquals(8 * pieceBytes, allocator.availableBytes)

        trim.trimInBackground()
        assertEquals(1, queued.size)
        queued.single().run()
        assertEquals(0, allocator.availableBytes)
    }

    @Test
    fun `a player leaving the screen keeps the loader's trim from freeing the pool`() {
        // Eight pieces back in the pool over a target of two, as when the queues let go of a full buffer.
        val allocator = DefaultAllocator(/* trimOnReset= */ false, pieceBytes)
        allocator.setTargetBufferSize(8 * pieceBytes)
        val held = List(8) { allocator.allocate() }
        allocator.setTargetBufferSize(2 * pieceBytes)
        held.forEach(allocator::release)
        val queued = mutableListOf<Runnable>()
        val trim = AllocatorStopTrim(allocator, background = { queued += it }, settleMs = 0L)

        trim.holdForRelease()
        // What the loader does when it lets go of its sample queues, and what stop() and release() then ask.
        allocator.trim()
        trim.onPlayerGone()
        allocator.reset()
        assertEquals(8 * pieceBytes, allocator.availableBytes)

        trim.trimInBackground()
        queued.single().run()
        assertEquals(0, allocator.availableBytes)
    }

    @Test
    fun `the background trim frees the pool a step at a time`() {
        val allocator = allocatorWithIdlePieces(8)
        val trim = AllocatorStopTrim(allocator, settleMs = 0L, stepBytes = 2 * pieceBytes)
        trim.holdForRelease()

        assertEquals(4, trim.freeInSteps())
        assertEquals(0, allocator.availableBytes)
        assertEquals(0L, allocator.memoryFootprint.toLong())
    }

    @Test
    fun `another thread gets the allocator lock between steps`() {
        val allocator = allocatorWithIdlePieces(6)
        var tookLock = 0
        val trim = AllocatorStopTrim(allocator, settleMs = 0L, stepBytes = 2 * pieceBytes, betweenSteps = {
            val loader = Thread { synchronized(allocator) { tookLock++ } }
            loader.start()
            loader.join(5_000L)
        })

        trim.freeInSteps()
        assertEquals(3, tookLock)
        assertEquals(0, allocator.availableBytes)
    }

    @Test
    fun `pieces handed back during the steps are freed too`() {
        val allocator = DefaultAllocator(/* trimOnReset= */ false, pieceBytes)
        allocator.setTargetBufferSize(8 * pieceBytes)
        val held = List(8) { allocator.allocate() }
        held.take(4).forEach(allocator::release)
        var handedBack = false
        val trim = AllocatorStopTrim(allocator, settleMs = 0L, stepBytes = 2 * pieceBytes, betweenSteps = {
            if (!handedBack) {
                handedBack = true
                held.drop(4).forEach(allocator::release)
            }
        })
        trim.holdForRelease()

        trim.freeInSteps()
        assertEquals(0, allocator.availableBytes)
        assertEquals(0, allocator.totalBytesAllocated)
    }

    @Test
    fun `memory a released player is still freeing counts until its trim has run`() {
        val allocator = allocatorWithIdlePieces(8)
        val queued = mutableListOf<Runnable>()
        val trim = AllocatorStopTrim(allocator, background = { queued += it }, settleMs = 0L)

        trim.trimInBackground()
        assertEquals(8L * pieceBytes, AllocatorStopTrim.stillFreeingBytes())
        assertEquals(0L, AllocatorStopTrim.stillFreeingBytes(except = allocator))

        queued.single().run()
        assertEquals(0L, AllocatorStopTrim.stillFreeingBytes())
    }

    @Test
    fun `leaving the app counts the same way`() {
        val allocator = allocatorWithIdlePieces(4)
        val queued = mutableListOf<Runnable>()
        val trim = AllocatorStopTrim(allocator, background = { queued += it }, settleMs = 0L)

        trim.trimUntilEmpty(pause = {})
        assertEquals(4L * pieceBytes, AllocatorStopTrim.stillFreeingBytes())
        queued.single().run()
        assertEquals(0L, AllocatorStopTrim.stillFreeingBytes())
    }

    @Test
    fun `a trim thread that cannot start is not counted as still freeing`() {
        val allocator = allocatorWithIdlePieces(4)
        val trim = AllocatorStopTrim(allocator, background = { throw OutOfMemoryError("pthread_create") }, settleMs = 0L)
        runCatching { trim.trimInBackground() }
        assertEquals(0L, AllocatorStopTrim.stillFreeingBytes())
        runCatching { trim.trimUntilEmpty(pause = {}) }
        assertEquals(0L, AllocatorStopTrim.stillFreeingBytes())
    }

    @Test
    fun `a trim from Back stops at the release's own hold and leaves the pool to the trim after it`() {
        val allocator = allocatorWithIdlePieces(8)
        lateinit var trim: AllocatorStopTrim
        var released = false
        trim = AllocatorStopTrim(allocator, settleMs = 0L, stepBytes = 2 * pieceBytes, betweenSteps = {
            if (!released) {
                released = true
                trim.holdForRelease()
            }
        })
        trim.holdForRelease()

        trim.freeInSteps()
        assertEquals(6 * pieceBytes, allocator.availableBytes)
        // What the playback thread asks while the release waits for it: the hold keeps it from freeing the rest.
        allocator.trim()
        assertEquals(6 * pieceBytes, allocator.availableBytes)

        trim.freeInSteps()
        assertEquals(0, allocator.availableBytes)
    }

    @Test
    fun `two trims on one allocator count as freeing until both have run`() {
        val allocator = allocatorWithIdlePieces(4)
        val queued = mutableListOf<Runnable>()
        val trim = AllocatorStopTrim(allocator, background = { queued += it }, settleMs = 0L)

        trim.trimInBackground()
        trim.trimInBackground()
        queued[1].run()
        // Pieces the stopped player hands back after the first trim finished: the other one still counts them.
        allocator.setTargetBufferSize(4 * pieceBytes)
        List(4) { allocator.allocate() }.forEach(allocator::release)
        assertEquals(4L * pieceBytes, AllocatorStopTrim.stillFreeingBytes())

        queued[0].run()
        assertEquals(0L, AllocatorStopTrim.stillFreeingBytes())
    }
}

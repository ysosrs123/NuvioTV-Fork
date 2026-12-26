package com.nuvio.tv.core.profile

import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.core.sync.ProfileSyncService
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilePinMarksTest {
    private val closeHandOff = PlayerSessionTracker.closeHandOff
    private var saved = mapOf<Int, Boolean>()
    private var onAccount: suspend () -> Map<Int, Boolean> = { mapOf(2 to true) }
    private val picks = MutableStateFlow(7L)
    private val sync = mockk<ProfileSyncService> {
        coEvery { pullProfileLockStates() } coAnswers { runCatching { onAccount() } }
    }
    private val lockStates = mockk<ProfileLockStateDataStore> {
        coEvery { replaceAll(any()) } answers {
            val states = firstArg<Map<Int, Boolean>>()
            val newlyLocked = states.filter { (id, on) -> on && saved[id] != true }.keys
            saved = states
            newlyLocked
        }
    }
    private val profiles = mockk<ProfileManager>(relaxed = true) { every { profileSelectionRevision } returns picks }
    private val marks = ProfilePinMarks(sync, lockStates, profiles)

    @After
    fun tearDown() {
        PlayerSessionTracker.closeHandOff = closeHandOff
    }

    @Test
    fun `a PIN set on another device asks for the profile again, once`() = runBlocking {
        assertTrue(marks.refresh())
        assertTrue(marks.refresh())
        coVerify(exactly = 1) { profiles.askToPickAgain(setOf(2), null) }
    }

    @Test
    fun `during a film it waits for the end`() = runBlocking {
        PlayerSessionTracker.closeHandOff = { it.run() }
        val film = PlayerSessionTracker.open()
        try {
            assertTrue(marks.refresh())
            coVerify(exactly = 0) { profiles.askToPickAgain(any(), any()) }
        } finally {
            film.close()
        }
        coVerify(timeout = 10_000, exactly = 1) { profiles.askToPickAgain(setOf(2), 7L) }
    }

    @Test
    fun `a PIN set here is not asked for, and an answer from before it changes nothing`() = runBlocking {
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Map<Int, Boolean>>()
        onAccount = { asked.complete(Unit); answer.await() }
        val late = async { marks.refresh() }
        asked.await()
        marks.changing { saved = mapOf(2 to true) }
        answer.complete(emptyMap())
        assertFalse(late.await())
        assertEquals(mapOf(2 to true), saved)

        onAccount = { mapOf(2 to true) }
        assertTrue(marks.refresh())
        coVerify(exactly = 0) { profiles.askToPickAgain(any(), any()) }
    }

    @Test
    fun `offline everything stays as it is`() = runBlocking {
        saved = mapOf(3 to true)
        onAccount = { error("offline") }
        assertFalse(marks.refresh())
        assertEquals(mapOf(3 to true), saved)
        coVerify(exactly = 0) { profiles.askToPickAgain(any(), any()) }
    }
}

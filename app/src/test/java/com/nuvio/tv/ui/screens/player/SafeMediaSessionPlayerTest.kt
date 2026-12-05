package com.nuvio.tv.ui.screens.player

import androidx.media3.common.Player
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Test

class SafeMediaSessionPlayerTest {

    private val player = mockk<Player>(relaxed = true)
    private val heard = ArrayList<Boolean>()
    private var leaving = false
    private val session = SafeMediaSessionPlayer(player, { heard += it }) { leaving }

    @Test
    fun `a play key from outside starts the player normally`() {
        session.prepare()
        session.play()

        verify { player.prepare() }
        verify { player.play() }
        assertEquals(listOf(true), heard)
    }

    @Test
    fun `while the release is held after Back a play key does not prepare the film again`() {
        leaving = true

        session.prepare()
        session.play()
        session.setPlayWhenReady(true)

        verify(exactly = 0) { player.prepare() }
        verify(exactly = 0) { player.play() }
        verify(exactly = 0) { player.playWhenReady = true }
        assertEquals(emptyList<Boolean>(), heard)
    }

    @Test
    fun `pause still reaches the player while leaving`() {
        leaving = true

        session.pause()
        session.setPlayWhenReady(false)

        verify { player.pause() }
        verify { player.playWhenReady = false }
    }
}

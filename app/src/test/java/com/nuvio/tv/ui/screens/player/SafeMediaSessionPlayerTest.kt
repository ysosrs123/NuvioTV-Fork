package com.nuvio.tv.ui.screens.player

import androidx.media3.common.Player
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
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

    @Test
    fun `a pause from outside is noted before the player reports it`() {
        val order = ArrayList<String>()
        every { player.pause() } answers { order += "paused" }
        every { player.playWhenReady = false } answers { order += "paused" }
        val session = SafeMediaSessionPlayer(player, { order += "heard $it" }) { false }

        session.pause()
        session.setPlayWhenReady(false)

        assertEquals(listOf("heard false", "paused", "heard false", "paused"), order)
    }

    private class Heard : Player.Listener {
        val events = ArrayList<String>()
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { events += "playWhenReady=$playWhenReady" }
        override fun onIsPlayingChanged(isPlaying: Boolean) { events += "isPlaying=$isPlaying" }
        override fun onPlaybackStateChanged(playbackState: Int) { events += "state=$playbackState" }
        override fun onEvents(player: Player, events: Player.Events) { this.events += "events" }
        override fun onVolumeChanged(volume: Float) { events += "volume=$volume" }
    }

    private fun attach(listener: Player.Listener): Player.Listener {
        val added = slot<Player.Listener>()
        every { player.addListener(capture(added)) } returns Unit
        session.addListener(listener)
        return added.captured
    }

    @Test
    fun `the session hears the player while playing`() {
        val heard = Heard()
        val engine = attach(heard)

        engine.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        engine.onIsPlayingChanged(false)
        engine.onPlaybackStateChanged(Player.STATE_IDLE)

        assertEquals(listOf("playWhenReady=false", "isPlaying=false", "state=1"), heard.events)
    }

    @Test
    fun `while leaving the pause and stop at Back reach the session no more`() {
        val heard = Heard()
        val engine = attach(heard)
        leaving = true

        engine.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        engine.onIsPlayingChanged(false)
        engine.onPlaybackStateChanged(Player.STATE_IDLE)
        engine.onEvents(player, mockk(relaxed = true))

        assertEquals(emptyList<String>(), heard.events)
    }

    @Test
    fun `events a pause does not raise still pass while leaving`() {
        val heard = Heard()
        val engine = attach(heard)
        leaving = true

        engine.onVolumeChanged(0.5f)

        assertEquals(listOf("volume=0.5"), heard.events)
    }

    @Test
    fun `the session removes the same listener it added`() {
        val heard = Heard()
        val engine = attach(heard)

        session.removeListener(heard)

        verify { player.removeListener(engine) }
    }

    @Test
    fun `the quiet listener passes on every listener method`() {
        val written = QuietWhileLeaving::class.java.declaredMethods.map { it.name to it.parameterTypes.toList() }.toSet()
        val missing = Player.Listener::class.java.methods
            .filter { it.declaringClass == Player.Listener::class.java }
            .map { it.name to it.parameterTypes.toList() }
            .filterNot { it in written }

        assertEquals(emptyList<Pair<String, List<Class<*>>>>(), missing)
    }
}

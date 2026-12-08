package com.nuvio.tv.ui.screens.player

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiskCacheWithoutCustomBuffersTest {
    private fun read(path: String) = File("src/main/java/com/nuvio/tv/ui/screens/$path").readText()

    private fun block(source: String, start: String): String {
        val open = source.indexOf('{', source.indexOf(start).also { assertTrue(start, it >= 0) })
        var depth = 0
        for (i in open until source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return source.substring(open, i + 1)
            }
        }
        error("unclosed block after $start")
    }

    @Test fun `the player takes the disk cache setting whatever the buffer setting`() {
        val apply = block(read("player/PlayerRuntimeControllerInitialization.kt"),
            "fun PlayerRuntimeController.applyMediaSourceFactorySettings")
        assertTrue(apply.contains("mediaSourceFactory.vodCacheEnabled = playerSettings.vodCacheEnabled"))
        assertFalse(apply.contains("mediaSourceFactory.vodCacheEnabled = false"))
        assertEquals(-1, apply.indexOf("if (playerSettings.bufferEngineEnabled)"))
    }

    @Test fun `live size changes reach the cache whatever the buffer setting`() {
        val observers = read("player/PlayerRuntimeControllerObservers.kt")
        val at = observers.indexOf("mediaSourceFactory.vodCacheSizeMode = settings.vodCacheSizeMode")
        assertTrue(at >= 0)
        assertFalse(observers.substring(maxOf(0, at - 200), at).contains("if (settings.bufferEngineEnabled)"))
    }

    @Test fun `the disk cache rows show without custom buffers`() {
        val source = read("settings/PlaybackBufferNetworkSettings.kt")
        val gated = block(source, "if (settings.bufferEngineEnabled) {")
        assertFalse(gated.contains("DiskCacheControls("))
        assertTrue(source.contains("DiskCacheControls(settings = settings, onUpdate = onUpdate)"))
    }
}

package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.ui.screens.player.AudioDelayFormatClass
import com.nuvio.tv.ui.screens.player.audioDelayClassKey
import com.nuvio.tv.ui.screens.player.resolveStoredAudioDelayMs
import com.nuvio.tv.ui.screens.player.sharedBitstreamKey
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioDelayRouteDataStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val route = "type:hdmi|name:am9_pro"
    private val store by lazy {
        val prefs = PreferenceDataStoreFactory.create { File(folder.root, "delay.preferences_pb") }
        AudioDelayRouteDataStore(
            mockk<ProfileDataStoreFactory> { every { get(any(), any()) } returns prefs },
            mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) }
        )
    }

    private suspend fun save(formatClass: AudioDelayFormatClass, ms: Int) = store.saveDelayMs(
        route, ms, audioDelayClassKey(route, formatClass),
        formatClass.others.associate { audioDelayClassKey(route, it) to sharedBitstreamKey(route, it) }
    )

    private suspend fun load(formatClass: AudioDelayFormatClass): Int = resolveStoredAudioDelayMs(
        store.loadDelayMs(audioDelayClassKey(route, formatClass)),
        sharedBitstreamKey(route, formatClass)?.let { store.loadDelayMs(it) },
        store.loadDelayMs(route)
    )

    @Test
    fun `the old bitstream value reaches both groups, then each keeps its own`() = runBlocking {
        store.saveDelayMs(route, 75, "$route|bitstream", mapOf("$route|pcm" to null))
        assertEquals(listOf(0, 75, 75), AudioDelayFormatClass.entries.map { load(it) })
        save(AudioDelayFormatClass.DOLBY_DIGITAL, 0)
        assertEquals(listOf(0, 0, 75), AudioDelayFormatClass.entries.map { load(it) })
        save(AudioDelayFormatClass.HD, 25)
        save(AudioDelayFormatClass.PCM, -50)
        assertEquals(listOf(-50, 0, 25), AudioDelayFormatClass.entries.map { load(it) })
    }

    @Test
    fun `a value saved for the whole route is where every group starts`() = runBlocking {
        store.saveDelayMs(route, 100)
        assertEquals(listOf(100, 100, 100), AudioDelayFormatClass.entries.map { load(it) })
        save(AudioDelayFormatClass.DOLBY_DIGITAL, 150)
        assertEquals(listOf(100, 150, 100), AudioDelayFormatClass.entries.map { load(it) })
    }
}

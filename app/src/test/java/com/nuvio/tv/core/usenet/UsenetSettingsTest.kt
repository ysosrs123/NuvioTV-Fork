package com.nuvio.tv.core.usenet

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.Job
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UsenetSettingsTest {
    @Test fun `built-in Usenet is offered from 1,200 MiB of total memory in a build with the engine`() {
        val mib = 1024L * 1024
        assertFalse(BuiltInUsenet.offered(inBuild = true, totalBytes = 913 * mib))
        assertFalse(BuiltInUsenet.offered(inBuild = true, totalBytes = 1_199 * mib))
        assertTrue(BuiltInUsenet.offered(inBuild = true, totalBytes = 1_200 * mib))
        assertTrue(BuiltInUsenet.offered(inBuild = true, totalBytes = 1_400 * mib))
        assertTrue(BuiltInUsenet.offered(inBuild = true, totalBytes = 1_900 * mib))
        assertTrue(BuiltInUsenet.offered(inBuild = true, totalBytes = 0))
        assertFalse(BuiltInUsenet.offered(inBuild = false, totalBytes = 4_000 * mib))
    }

    @Test fun `total memory is read from the MemTotal line`() {
        val meminfo = sequenceOf("MemTotal:         934912 kB", "MemFree:           41200 kB", "MemAvailable:     310044 kB")
        assertEquals(934912L * 1024, BuiltInUsenet.totalMemoryBytes(meminfo))
        assertEquals(0L, BuiltInUsenet.totalMemoryBytes(sequenceOf("MemFree: 1 kB")))
        assertEquals(0L, BuiltInUsenet.totalMemoryBytes(emptySequence()))
    }

    @Test fun `a box with 2 GB or less starts on the low memory profile`() {
        val gb = 1024L * 1024 * 1024
        assertEquals("low-memory", UsenetSettings.profileFor(totalBytes = 1 * gb, lowRam = false))
        assertEquals("low-memory", UsenetSettings.profileFor(totalBytes = (1.9 * gb).toLong(), lowRam = false))
        assertEquals("balanced", UsenetSettings.profileFor(totalBytes = (2.8 * gb).toLong(), lowRam = false))
        assertEquals("balanced", UsenetSettings.profileFor(totalBytes = 4 * gb, lowRam = false))
        assertEquals("low-memory", UsenetSettings.profileFor(totalBytes = 4 * gb, lowRam = true))
        assertEquals("balanced", UsenetSettings.profileFor(totalBytes = 0, lowRam = false))
    }

    @Test fun `fallback defaults off and toggle persists across settings instances`() {
        val values = mutableMapOf<String, Any>()
        val context = mockk<Context>()
        val preferences = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>()
        every { context.getSharedPreferences("usenet_performance", Context.MODE_PRIVATE) } returns preferences
        every { preferences.getString(any(), any()) } answers { values[firstArg()] as? String ?: secondArg() }
        every { preferences.getInt(any(), any()) } answers { values[firstArg()] as? Int ?: secondArg() }
        every { preferences.getBoolean(any(), any()) } answers { values[firstArg()] as? Boolean ?: secondArg() }
        every { preferences.edit() } returns editor
        every { editor.putString(any(), any()) } answers { values[firstArg()] = secondArg<String>(); editor }
        every { editor.putInt(any(), any()) } answers { values[firstArg()] = secondArg<Int>(); editor }
        every { editor.putBoolean(any(), any()) } answers { values[firstArg()] = secondArg<Boolean>(); editor }
        every { editor.remove(any()) } answers { values.remove(firstArg<String>()); editor }
        every { editor.apply() } returns Unit

        mockkObject(UsenetSidecar.Companion)
        try {
            val sidecar = mockk<UsenetSidecar>()
            every { UsenetSidecar.get(context) } returns sidecar
            every { sidecar.settingsChanged() } returns Job()
            val settings = UsenetSettings(context)
            assertFalse(UsenetConfiguration().holeFilling)
            assertFalse(settings.settings.value.holeFilling)
            assertEquals(5, settings.settings.value.maxMissingArticles)
            assertEquals(2, settings.settings.value.maxConsecutiveMissing)
            settings.update(settings.settings.value.copy(holeFilling = true, maxMissingArticles = 50, maxConsecutiveMissing = 10))
            val restoredHoles = UsenetSettings(context).settings.value
            assertTrue(restoredHoles.holeFilling)
            assertEquals(50, restoredHoles.maxMissingArticles)
            assertEquals(10, restoredHoles.maxConsecutiveMissing)
            for (invalid in listOf(
                restoredHoles.copy(maxMissingArticles = 0),
                restoredHoles.copy(maxMissingArticles = 51),
                restoredHoles.copy(maxConsecutiveMissing = 0),
                restoredHoles.copy(maxConsecutiveMissing = 11),
                restoredHoles.copy(maxMissingArticles = 1, maxConsecutiveMissing = 2)
            )) {
                assertThrows(IllegalArgumentException::class.java) { settings.update(invalid) }
            }
            settings.update(restoredHoles.copy(holeFilling = false))
            assertFalse(UsenetSettings(context).settings.value.holeFilling)
            values["maxMissingArticles"] = -1
            values["maxConsecutiveMissing"] = 100
            assertEquals(1, UsenetSettings.read(context).maxMissingArticles)
            assertEquals(1, UsenetSettings.read(context).maxConsecutiveMissing)
            assertEquals(5, UsenetConfiguration().fallbackMaxAttempts)
            assertEquals(5, settings.settings.value.fallbackMaxAttempts)
            settings.update(settings.settings.value.copy(fallbackMaxAttempts = 50))
            assertEquals(50, settings.settings.value.fallbackMaxAttempts)
            assertEquals(50, UsenetSettings(context).settings.value.fallbackMaxAttempts)
            settings.update(settings.settings.value.copy(fallbackMaxAttempts = 1))
            assertEquals(1, UsenetSettings(context).settings.value.fallbackMaxAttempts)
            for (invalid in listOf(0, 51)) {
                assertThrows(IllegalArgumentException::class.java) {
                    settings.update(settings.settings.value.copy(fallbackMaxAttempts = invalid))
                }
            }
            values["fallbackMaxAttempts"] = 100
            assertEquals(50, UsenetSettings.read(context).fallbackMaxAttempts)
            values["fallbackMaxAttempts"] = -1
            assertEquals(1, UsenetSettings.read(context).fallbackMaxAttempts)
            assertFalse(UsenetConfiguration().fallbackEnabled)
            assertFalse(settings.settings.value.fallbackEnabled)
            assertFalse(UsenetConfiguration().prewarmOnLaunch)
            assertFalse(UsenetConfiguration().prefetchResults)
            assertFalse(UsenetConfiguration().allowPrivateNetwork)
            assertFalse(settings.settings.value.allowPrivateNetwork)
            settings.update(settings.settings.value.copy(allowPrivateNetwork = true))
            assertTrue(UsenetSettings(context).settings.value.allowPrivateNetwork)
            settings.update(settings.settings.value.copy(allowPrivateNetwork = false))
            assertFalse(UsenetSettings(context).settings.value.allowPrivateNetwork)
            assertFalse(settings.settings.value.prewarmOnLaunch)
            assertFalse(settings.settings.value.prefetchResults)
            settings.update(settings.settings.value.copy(prewarmOnLaunch = true, prefetchResults = true))
            assertTrue(UsenetSettings(context).settings.value.prewarmOnLaunch)
            assertTrue(UsenetSettings(context).settings.value.prefetchResults)
            settings.update(settings.settings.value.copy(fallbackEnabled = true))
            assertTrue(settings.settings.value.fallbackEnabled)
            assertTrue(UsenetSettings(context).settings.value.fallbackEnabled)
            settings.update(settings.settings.value.copy(fallbackEnabled = false))
            assertFalse(settings.settings.value.fallbackEnabled)
            assertFalse(UsenetSettings(context).settings.value.fallbackEnabled)

            // Only a User-Agent the user chose is stored: Nuvio's own stays automatic and follows app updates.
            assertEquals(USENET_USER_AGENT, settings.settings.value.searchAgent)
            assertEquals(USENET_DOWNLOAD_AGENT, settings.settings.value.downloadAgent)
            settings.update(settings.settings.value.copy(searchUserAgent = "MyClient/1.0", downloadUserAgent = "Downloader/2.0"))
            assertEquals("MyClient/1.0", UsenetSettings(context).settings.value.searchAgent)
            assertEquals("Downloader/2.0", UsenetSettings(context).settings.value.downloadAgent)
            settings.update(settings.settings.value.copy(searchUserAgent = " $USENET_USER_AGENT "))
            assertEquals("", UsenetSettings(context).settings.value.searchUserAgent)
            assertEquals("Downloader/2.0", UsenetSettings(context).settings.value.downloadAgent)
            assertThrows(IllegalArgumentException::class.java) {
                settings.update(settings.settings.value.copy(searchUserAgent = "a\r\nb: c"))
            }
            assertThrows(IllegalArgumentException::class.java) {
                settings.update(settings.settings.value.copy(downloadUserAgent = "a\r\nb: c"))
            }
            values["downloadUserAgent"] = "Nüvio"
            assertEquals(USENET_DOWNLOAD_AGENT, UsenetSettings.read(context).downloadAgent)
        } finally {
            unmockkObject(UsenetSidecar.Companion)
        }
    }
}

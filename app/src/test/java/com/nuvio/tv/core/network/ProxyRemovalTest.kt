package com.nuvio.tv.core.network

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.core.backup.BackupCatalog
import com.nuvio.tv.core.backup.BackupPart
import com.nuvio.tv.core.backup.BackupValue
import io.mockk.every
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.Proxy
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Every name is made up. */
class ProxyRemovalTest {
    private val saved = HashMap<String, Any?>()
    private val editor = mockk<SharedPreferences.Editor> {
        every { putBoolean(any(), any()) } answers { saved[firstArg()] = secondArg<Boolean>(); this@mockk }
        every { putInt(any(), any()) } answers { saved[firstArg()] = secondArg<Int>(); this@mockk }
        every { putString(any(), any()) } answers { saved[firstArg()] = secondArg<String?>(); this@mockk }
        every { apply() } returns Unit
    }
    private val prefs = mockk<SharedPreferences> {
        every { getBoolean(any(), any()) } answers { saved[firstArg()] as Boolean? ?: secondArg() }
        every { getInt(any(), any()) } answers { saved[firstArg()] as Int? ?: secondArg() }
        every { getString(any(), any()) } answers { saved[firstArg()] as String? ?: secondArg() }
        every { edit() } returns editor
    }
    private val context = mockk<Context> { every { applicationContext } returns this@mockk; every { getSharedPreferences(any(), any()) } returns prefs }
    private val film = "http://films.example.test/film.mkv"
    private val used = ProxySettings(true, ProxyKind.HTTP, "proxy.example.test", 8080, "viewer")

    @Before
    fun start() {
        ArcProxy.init(context)
        ArcProxy.set(used, newPassword = "hidden-word")
    }

    @After
    fun stop() = ArcProxy.remove()

    private fun way(): Proxy.Type = ArcProxy.selector.select(URI(film)).first().type()

    @Test
    fun anEmptiedAddressTakesTheProxyAwayWhateverStandsInTheOtherFields() {
        for (host in listOf("", "   ")) for (port in listOf("8080", "")) {
            assertTrue(removesProxy(host, used))
            assertTrue("Save can be pressed", canSaveProxy(host, port, used))
            assertTrue("also while it is switched off", removesProxy(host, used.copy(enabled = false)))
        }
    }

    @Test
    fun beforeTheFirstSetUpAnEmptyAddressIsOnlyNotFilledInYet() {
        assertFalse(removesProxy("", ProxySettings()))
        assertFalse(canSaveProxy("", "8080", ProxySettings()))
        assertEquals(ProxyInputProblem.HOST, proxyInputProblem("", "8080"))
    }

    @Test
    fun aHalfTypedAddressTakesNothingAwayAndIsNotSaved() {
        for (host in listOf("proxy..example", "socks5://", "[", "proxy example", "-")) {
            assertFalse(host, removesProxy(host, used))
            assertEquals(host, ProxyInputProblem.HOST, proxyInputProblem(host, "8080"))
        }
        assertFalse("a port is still missing", canSaveProxy("other.example.test", "", used))
        assertEquals(used, ArcProxy.settings.value)
    }

    @Test
    fun takenAwayWhileItIsInUseNothingGoesThroughItAnyMore() {
        assertEquals(Proxy.Type.HTTP, way())
        assertTrue(ArcProxy.mpvProxyFor(film).isNotEmpty())
        ArcProxy.note(ProxyProblem.UNREACHABLE)
        val dropped = CountDownLatch(1)
        ArcProxy.onChange(dropped::countDown)

        ArcProxy.remove()

        assertEquals("as before the first set-up", ProxySettings(), ArcProxy.settings.value)
        assertFalse(ArcProxy.settings.value.complete)
        assertEquals(Proxy.Type.DIRECT, way())
        assertFalse(ArcProxy.routes(film))
        assertEquals("", ArcProxy.mpvProxyFor(film))
        assertNull(ArcProxy.problemSince(0))
        assertTrue("open connections hear of it", dropped.await(10, TimeUnit.SECONDS))
    }

    @Test
    fun thePasswordGoesTooAndDoesNotComeBackWithTheSameName() {
        assertTrue("hidden-word" in ArcProxy.mpvProxyFor(film))
        ArcProxy.remove()
        ArcProxy.set(used, newPassword = null)
        assertFalse("hidden-word" in ArcProxy.mpvProxyFor(film))
    }

    @Test
    fun itStaysAwayAfterARestartAndABackupMadeThenKnowsIt() {
        ArcProxy.remove()
        ArcProxy.init(context)
        assertEquals(ProxySettings(), ArcProxy.settings.value)

        val spec = BackupCatalog.stores.single { it.name == "network_proxy" }
        val kept = BackupCatalog.split(spec, saved.mapNotNull { (key, raw) -> BackupValue.of(raw)?.let { key to it } }.toMap())
        val settings = kept.entries.single { it.key == BackupPart.SETTINGS }.value
        assertEquals("restored elsewhere it takes the address away there too", BackupValue.Text(""), settings["host"])
        assertEquals(BackupValue.Flag(false), settings["enabled"])
        assertEquals(BackupValue.Whole(0), settings["port"])
        assertFalse("nothing of the old one is left", saved.values.any { "example" in it.toString() || "viewer" in it.toString() })
    }
}

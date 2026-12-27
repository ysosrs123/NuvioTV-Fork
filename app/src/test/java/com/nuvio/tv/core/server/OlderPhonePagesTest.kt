package com.nuvio.tv.core.server

import android.content.Context
import android.content.SharedPreferences
import android.text.format.DateFormat
import com.nuvio.tv.core.backup.BackupFiles
import com.nuvio.tv.core.backup.BackupManager
import com.nuvio.tv.core.backup.BackupServer
import com.nuvio.tv.core.backup.SavedBackup
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A backup holds sign-ins, so its page has to be as closed as the others. */
class OlderPhonePagesTest {
    private val saved = SavedBackup("b1", "arc-backup.json", 1L, 7L)
    private val files = mockk<BackupFiles>().also {
        every { it.list() } returns listOf(saved)
        every { it.readBytes("b1") } returns "SECRETS".toByteArray()
    }
    private val manager = mockk<BackupManager>().also {
        every { it.files } returns files
        every { it.receive(any()) } returns true
    }
    private val context = mockk<Context>(relaxed = true).also {
        every { it.getSharedPreferences(any(), any()) } returns mockk<SharedPreferences>(relaxed = true)
        every { it.getString(any()) } returns "text"
    }
    private val fonts = mutableListOf<String>()
    private val running = mutableListOf<PhonePageServer>()

    private fun freePort() = ServerSocket(0).use { it.localPort }
    private fun backup(saving: Boolean) = BackupServer.startOnAvailablePort(context, manager, saving, { null }, freePort())!!.also { running += it }
    private fun font() = SubtitleFontUploadServer.startOnAvailablePort(context, { name, _ -> fonts += name; true }, { null }, freePort())!!.also { running += it }

    @Before
    fun setUp() {
        mockkStatic(DateFormat::class)
        every { DateFormat.getMediumDateFormat(any()) } returns java.text.DateFormat.getDateInstance()
        every { DateFormat.getTimeFormat(any()) } returns java.text.DateFormat.getTimeInstance()
    }

    @After
    fun stop() {
        running.forEach { it.stop() }
        unmockkStatic(DateFormat::class)
    }

    private class Reply(val status: Int, val body: String, val cookie: String?)

    private fun PhonePageServer.call(path: String, cookie: String? = null, body: String? = null, name: String? = null): Reply {
        val connection = URL("http://127.0.0.1:$listeningPort$path").openConnection() as HttpURLConnection
        cookie?.let { connection.setRequestProperty("Cookie", it) }
        name?.let { connection.setRequestProperty("X-File-Name", it) }
        if (body != null) {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = connection.responseCode
        val stream = if (status < 400) connection.inputStream else connection.errorStream
        return Reply(status, stream?.bufferedReader()?.readText().orEmpty(), connection.getHeaderField("Set-Cookie")?.substringBefore(';'))
    }

    private fun PhonePageServer.pass(): String = call(qrLink("")).cookie!!

    @Test
    fun `a backup is only given to a phone that was let in`() {
        val server = backup(saving = true)
        for (path in listOf("/", "/backup/b1", "/backup/b1?k=00000000", "/backup/b1?code=${server.code}")) {
            val reply = server.call(path)
            assertEquals(path, 403, reply.status)
            assertFalse(path, "SECRETS" in reply.body || "b1" in reply.body)
        }
        assertEquals("SECRETS", server.call("/backup/b1", server.pass()).body)
        assertEquals("the code on the TV opens the page too", 200, server.call("/?code=${server.code}").status)
        assertEquals(404, server.call("/restore", server.pass(), body = "{}").status)
    }

    @Test
    fun `a backup is only taken from a phone that was let in`() {
        val server = backup(saving = false)
        assertEquals(403, server.call("/restore", body = "{}").status)
        verify(exactly = 0) { manager.receive(any()) }
        assertEquals(200, server.call("/restore", server.pass(), body = "{}").status)
        verify(exactly = 1) { manager.receive("{}") }
        assertEquals("nothing to download here", 404, server.call("/backup/b1", server.pass()).status)
    }

    @Test
    fun `the backup page works with the cookie alone and tells when the TV has closed it`() {
        val server = backup(saving = true)
        val page = server.call(server.qrLink("")).body
        assertTrue("href=\"/backup/b1\"" in page)
        assertFalse("the key stays out of the page", server.qrLink("").substringAfter('=') in page)
        assertTrue(PhonePageServer.PING_PATH in page)
    }

    @Test
    fun `a font is only taken from a phone that was let in`() {
        val server = font()
        assertEquals(403, server.call("/api/font", body = "font", name = "a.ttf").status)
        assertTrue(fonts.isEmpty())
        assertEquals(200, server.call("/api/font", server.pass(), body = "font", name = "a.ttf").status)
        assertEquals(listOf("a.ttf"), fonts)
    }
}

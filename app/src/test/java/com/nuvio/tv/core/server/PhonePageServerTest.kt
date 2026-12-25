package com.nuvio.tv.core.server

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL

private const val SECRET = "https://addon.example/debrid-key-123/manifest.json"

class PhonePageServerTest {
    private val saved = mutableListOf<String>()
    private val server = CustomPosterConfigServer.startOnAvailablePort(
        currentPatternProvider = { SECRET },
        onPatternChanged = { saved += it },
        startPort = ServerSocket(0).use { it.localPort }
    )!!
    private val address = "http://127.0.0.1:${server.listeningPort}"

    @After
    fun stop() = server.stop()

    private class Reply(val status: Int, val body: String, val cookie: String?)

    private fun call(url: String, cookie: String? = null, body: String? = null): Reply {
        val connection = URL(url).openConnection() as HttpURLConnection
        cookie?.let { connection.setRequestProperty("Cookie", it) }
        if (body != null) {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = connection.responseCode
        val stream = if (status < 400) connection.inputStream else connection.errorStream
        return Reply(status, stream.bufferedReader().readText(), connection.getHeaderField("Set-Cookie")?.substringBefore(';'))
    }

    @Test
    fun `without the key nothing is read or changed`() {
        assertEquals(403, call("$address/api/pattern").status)
        assertFalse(call("$address/api/pattern").body.contains("debrid-key"))
        assertEquals(403, call("$address/api/pattern", body = """{"pattern":"x"}""").status)
        assertEquals(403, call("$address/api/clear", body = "").status)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `the plain address asks for the code`() {
        val reply = call(address)
        assertEquals(403, reply.status)
        assertTrue(reply.body.contains("name=\"code\""))
        assertFalse(reply.body.contains(server.code))
        assertFalse(reply.body.contains("That code isn't right"))
        assertNull(reply.cookie)
    }

    @Test
    fun `the QR link opens the page and the page can load and save`() {
        val page = call(server.qrLink(address))
        assertEquals(200, page.status)
        assertTrue(call("$address/api/pattern", page.cookie).body.contains(SECRET))
        assertEquals(200, call("$address/api/pattern", page.cookie, """{"pattern":"new"}""").status)
        assertEquals(listOf("new"), saved)
    }

    @Test
    fun `the code from the TV opens the page`() {
        val page = call("$address/?code=${server.code}")
        assertEquals(200, page.status)
        assertEquals(200, call("$address/api/pattern", page.cookie).status)
    }

    @Test
    fun `the key and the code do not open anything but the page`() {
        assertEquals(403, call("$address/api/pattern?code=${server.code}").status)
        assertEquals(403, call(server.qrLink("$address/api/pattern").replace("/?", "?")).status)
    }

    @Test
    fun `guessing stops the code but not the QR link or an open page`() {
        val open = call(server.qrLink(address)).cookie
        val wrong = if (server.code == "000000") "111111" else "000000"
        repeat(9) {
            val again = call("$address/?code=$wrong").body
            assertTrue(again.contains("name=\"code\""))
            assertTrue(again.contains("That code isn't right"))
        }
        val last = call("$address/?code=$wrong")
        assertEquals(403, last.status)
        assertTrue(last.body.contains("Too many wrong codes"))
        assertFalse(last.body.contains("name=\"code\""))
        assertEquals(403, call("$address/?code=${server.code}").status)
        assertEquals(200, call(server.qrLink(address)).status)
        assertEquals(200, call("$address/api/pattern", open).status)
    }

    @Test
    fun `only a phone that was let in keeps the page open`() {
        val cookie = call(server.qrLink(address)).cookie
        val before = PhonePageServer.activity.value
        assertEquals(403, call(address).status)
        assertEquals(403, call("$address/api/ping").status)
        assertEquals(before, PhonePageServer.activity.value)
        assertEquals(200, call("$address/api/ping", cookie).status)
        assertTrue(PhonePageServer.activity.value > before)
    }

    @Test
    fun `the page runs out ten minutes after the last use`() {
        call(server.qrLink(address))
        val used = PhonePageServer.activity.value
        assertEquals(600_000L, PhonePageServer.idleLeftMs(used))
        assertTrue(PhonePageServer.idleLeftMs(used + 601_000L * 1_000_000) < 0)
    }

    @Test
    fun `the page brings the notice for when the TV closes it`() {
        val page = call(server.qrLink(address)).body
        assertTrue(page.contains("The TV has closed this page"))
        assertTrue(page.contains("This browser blocks cookies"))
    }

    @Test
    fun `a cookie from another run is refused`() {
        val cookie = call(server.qrLink(address)).cookie!!
        assertEquals(403, call("$address/api/pattern", cookie.substringBefore('=') + "=00").status)
    }
}

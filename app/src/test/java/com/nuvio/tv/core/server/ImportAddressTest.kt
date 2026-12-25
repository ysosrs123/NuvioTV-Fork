package com.nuvio.tv.core.server

import fi.iki.elonen.NanoHTTPD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL

class ImportAddressTest {
    private val elsewhere = arrayOf(InetAddress.getByName("203.0.113.7"))

    @Test
    fun `web addresses elsewhere are allowed, also on the home network`() {
        assertTrue(ImportAddress.allowed(URL("https://example.com/a.json")) { elsewhere })
        assertTrue(ImportAddress.allowed(URL("http://nas.local/a.json")) { arrayOf(InetAddress.getByName("192.0.2.44")) })
    }

    @Test
    fun `other kinds of address are refused`() {
        assertFalse(ImportAddress.allowed(URL("file:///data/a.json")) { elsewhere })
        assertFalse(ImportAddress.allowed(URL("ftp://example.com/a.json")) { elsewhere })
    }

    @Test
    fun `the box itself is refused under any name`() {
        for (host in listOf("127.0.0.1", "0.0.0.0", "[::1]", "[::ffff:127.0.0.1]")) {
            assertFalse(host, ImportAddress.allowed(URL("http://$host/a.json")))
        }
        val own = arrayOf(InetAddress.getLoopbackAddress())
        assertFalse(ImportAddress.allowed(URL("http://looks-harmless.example/a.json")) { own })
    }

    @Test
    fun `a redirect to the box itself is not followed`() {
        var reached = false
        val http = object : NanoHTTPD("127.0.0.1", ServerSocket(0).use { it.localPort }) {
            override fun serve(session: IHTTPSession): Response {
                if (session.uri == "/inside") reached = true
                return newFixedLengthResponse(if (reached) Response.Status.OK else Response.Status.REDIRECT, MIME_PLAINTEXT, "")
                    .apply { addHeader("Location", "/inside") }
            }
        }
        http.start()
        try {
            var asked = 0
            val opened = ImportAddress.open("http://127.0.0.1:${http.listeningPort}/start") {
                if (asked++ == 0) elsewhere else arrayOf(InetAddress.getLoopbackAddress())
            }
            assertNull(opened)
            assertEquals(2, asked)
            assertFalse(reached)
        } finally {
            http.stop()
        }
    }
}

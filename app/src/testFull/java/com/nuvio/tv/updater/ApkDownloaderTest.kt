package com.nuvio.tv.updater

import kotlinx.coroutines.test.runTest
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ApkDownloaderTest {
    @get:Rule val temp = TemporaryFolder()
    private fun downloader(code: Int = 200, body: ResponseBody = "apk".toResponseBody()): ApkDownloader {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("fixture").body(body).build()
        }.build()
        return ApkDownloader(client)
    }

    @Test fun `successful download reports bytes and replaces cached file`() = runTest {
        val target = temp.newFile().apply { writeText("old") }
        var downloaded = 0L
        val result = downloader().download("https://example.invalid/fixture.apk", target) { done, total ->
            downloaded = done; assertEquals(3L, total)
        }
        assertTrue(result.isSuccess)
        assertEquals("apk", target.readText())
        assertEquals(3L, downloaded)
    }

    @Test fun `HTTP failure removes stale file`() = runTest {
        val target = temp.newFile().apply { writeText("old") }
        assertTrue(downloader(403).download("https://example.invalid/fixture.apk", target) { _, _ -> }.isFailure)
        assertFalse(target.exists())
    }

    @Test fun `truncated response never leaves installable cache entry`() = runTest {
        val body = object : ResponseBody() {
            override fun contentType(): MediaType? = null
            override fun contentLength() = 10L
            override fun source() = Buffer().writeUtf8("short")
        }
        val target = temp.newFile()
        assertTrue(downloader(body = body).download("https://example.invalid/fixture.apk", target) { _, _ -> }.isFailure)
        assertFalse(target.exists())
    }

    @Test fun `a dropped download carries on from where it stopped`() = runTest {
        val full = "0123456789"
        val ranges = mutableListOf<String?>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val range = chain.request().header("Range")
            ranges += range
            val builder = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("fixture")
            if (range == null) {
                val cut = object : ResponseBody() {
                    override fun contentType(): MediaType? = null
                    override fun contentLength() = 10L
                    override fun source() = Buffer().writeUtf8(full.take(4))
                }
                builder.code(200).body(cut).build()
            } else {
                val from = range.removePrefix("bytes=").removeSuffix("-").toInt()
                builder.code(206).header("Content-Range", "bytes $from-9/10")
                    .body(full.drop(from).toResponseBody()).build()
            }
        }.build()
        val target = temp.newFile()
        var last = 0L
        val result = ApkDownloader(client).download("https://example.invalid/fixture.apk", target) { done, _ -> last = done }
        assertTrue(result.isSuccess)
        assertEquals(full, target.readText())
        assertEquals(listOf(null, "bytes=4-"), ranges)
        assertEquals(10L, last)
    }

    @Test fun `a server that ignores the range starts the file again`() = runTest {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            val body = if (calls == 1) object : ResponseBody() {
                override fun contentType(): MediaType? = null
                override fun contentLength() = 3L
                override fun source() = Buffer().writeUtf8("a")
            } else "apk".toResponseBody()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture").body(body).build()
        }.build()
        val target = temp.newFile()
        assertTrue(ApkDownloader(client).download("https://example.invalid/fixture.apk", target) { _, _ -> }.isSuccess)
        assertEquals("apk", target.readText())
    }

    private fun bytes(n: Int) = ByteArray(n) { (it % 251).toByte() }

    private fun dropsAfter(data: ByteArray, cut: Int, length: Long) = object : ResponseBody() {
        override fun contentType(): MediaType? = null
        override fun contentLength() = length
        override fun source(): okio.BufferedSource {
            val upstream = Buffer().write(data, 0, cut)
            return object : okio.ForwardingSource(upstream) {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    val n = super.read(sink, byteCount)
                    if (n == -1L) throw java.net.SocketException("connection reset")
                    return n
                }
            }.buffer()
        }
    }

    private fun rangeServer(
        full: ByteArray,
        first: (Request) -> Response.Builder.() -> Response
    ): Pair<OkHttpClient, MutableList<String?>> {
        val ranges = mutableListOf<String?>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val range = request.header("Range")
            ranges += range
            val builder = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("fixture")
            if (ranges.size == 1) first(request)(builder)
            else {
                val from = range!!.removePrefix("bytes=").removeSuffix("-").toInt()
                builder.code(206).header("Content-Range", "bytes $from-${full.size - 1}/${full.size}")
                    .body(full.copyOfRange(from, full.size).toResponseBody()).build()
            }
        }.build()
        return client to ranges
    }

    @Test fun `a connection that drops mid read resumes from the file, not the last progress report`() = runTest {
        val full = bytes(700 * 1024)
        val cut = 300 * 1024 + 123
        val (client, ranges) = rangeServer(full) { _ ->
            { code(200).body(dropsAfter(full, cut, full.size.toLong())).build() }
        }
        val target = temp.newFile()
        val result = ApkDownloader(client).download("https://example.invalid/fixture.apk", target) { _, _ -> }
        assertTrue(result.isSuccess)
        assertArrayEquals(full, target.readBytes())
        assertEquals(listOf(null, "bytes=$cut-"), ranges)
    }

    @Test fun `a server error is retried`() = runTest {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            val builder = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("fixture")
            if (calls == 1) builder.code(503).body("".toResponseBody()).build()
            else builder.code(200).body("apk".toResponseBody()).build()
        }.build()
        val target = temp.newFile()
        assertTrue(ApkDownloader(client).download("https://example.invalid/fixture.apk", target) { _, _ -> }.isSuccess)
        assertEquals("apk", target.readText())
        assertEquals(2, calls)
    }

    @Test fun `a resume that starts somewhere else begins the file again`() = runTest {
        val full = "0123456789".toByteArray()
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            val builder = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("fixture")
            when (calls) {
                1 -> builder.code(200).body(dropsAfter(full, 4, 10)).build()
                2 -> builder.code(206).header("Content-Range", "bytes 2-9/10")
                    .body(full.copyOfRange(2, 10).toResponseBody()).build()
                else -> builder.code(200).body(full.toResponseBody()).build()
            }
        }.build()
        val target = temp.newFile()
        assertTrue(ApkDownloader(client).download("https://example.invalid/fixture.apk", target) { _, _ -> }.isSuccess)
        assertArrayEquals(full, target.readBytes())
        assertEquals(3, calls)
    }

    @Test fun `a resume asks for the same file with If-Range`() = runTest {
        val full = "0123456789".toByteArray()
        val ifRange = mutableListOf<String?>()
        val (client, _) = rangeServer(full) { _ ->
            { code(200).header("ETag", "\"abc\"").body(dropsAfter(full, 4, 10)).build() }
        }
        val wrapped = OkHttpClient.Builder().addInterceptor { chain ->
            ifRange += chain.request().header("If-Range"); client.interceptors.first().intercept(chain)
        }.build()
        val target = temp.newFile()
        assertTrue(ApkDownloader(wrapped).download("https://example.invalid/fixture.apk", target) { _, _ -> }.isSuccess)
        assertEquals(listOf(null, "\"abc\""), ifRange)
        assertArrayEquals(full, target.readBytes())
    }

    @Test fun `range start`() {
        assertEquals(500L, ApkDownloader.contentRangeStart("bytes 500-999/1000"))
        assertNull(ApkDownloader.contentRangeStart(null))
    }

    @Test fun `content range total`() {
        assertEquals(112_000_000L, ApkDownloader.contentRangeTotal("bytes 500-111999999/112000000"))
        assertNull(ApkDownloader.contentRangeTotal("bytes 500-999/*"))
        assertNull(ApkDownloader.contentRangeTotal(null))
    }
}

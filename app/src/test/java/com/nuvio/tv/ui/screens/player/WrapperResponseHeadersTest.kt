package com.nuvio.tv.ui.screens.player

import androidx.media3.datasource.DataSource
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class WrapperResponseHeadersTest {

    private val headers = mapOf("Content-Range" to listOf("bytes 0-99/5000"))

    private fun upstream(): DataSource = mockk(relaxed = true) {
        every { responseHeaders } returns headers
    }

    @Test
    fun `the logging wrapper passes response headers on`() {
        assertEquals(headers, LoggingDataSource(upstream(), "HTTP").responseHeaders)
    }
}

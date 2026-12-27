package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlainPlayerErrorTest {
    private val blocked = "\n\nThe stream source is blocked or restricted. Try a different source."
    private val invalid = "Source error: The stream source returned invalid or unplayable content.\n\nTry a different source. []"
    private val timeout = "Playback did not start - the video decoder may not be responding."
    private val exhausted = "No more working streams. Choose another source or retry."
    private val generic = "Arc couldn't play this source. Try another source."

    private fun plain(raw: String) = plainPlayerError(raw, listOf(blocked, invalid, timeout), exhausted, generic)

    @Test
    fun `a refused link keeps only the sentence`() {
        assertEquals(blocked.trim(), plain("HTTP 469 status code 469 [ERROR_CODE_IO_BAD_HTTP_STATUS]$blocked"))
        assertEquals(blocked.trim(), plain("HTTP 469$blocked"))
        assertEquals(blocked.trim(), plain("${blocked.trim()}\n\nHTTP 469 [loading failed]\nstream: Failed to open"))
    }

    @Test
    fun `a sentence with the code at its end loses the code`() {
        assertEquals(
            "Source error: The stream source returned invalid or unplayable content.\n\nTry a different source.",
            plain(invalid.replace("[]", "[ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED]"))
        )
    }

    @Test
    fun `code words alone become the general sentence`() {
        listOf(
            "HTTP 302 Found [ERROR_CODE_IO_BAD_HTTP_STATUS]",
            "ERROR_CODE_DECODING_FAILED",
            "Decoder init failed: OMX.amlogic.hevc.decoder.awesome [ERROR_CODE_DECODER_INIT_FAILED]",
            "Playback stuck buffering and not loading [custom error code]",
            "java.lang.IllegalStateException: null",
            "Native FEL recovery budget exhausted",
            "",
        ).forEach { assertEquals(it, generic, plain(it)) }
    }

    @Test
    fun `plain sentences stay as they are`() {
        listOf(timeout, "Audio output changed during recovery. Start playback again.", "Torrent error: no peers", exhausted)
            .forEach { assertEquals(it, plain(it)) }
    }

    @Test
    fun `the end of the search keeps its sentence and explains the last failure`() {
        assertEquals("$exhausted\n\n$generic", plain("$exhausted\nHTTP 302 [ERROR_CODE_IO_BAD_HTTP_STATUS]"))
        assertEquals("$exhausted\n\n${blocked.trim()}", plain("$exhausted\nHTTP 469 [ERROR_CODE_IO_BAD_HTTP_STATUS]$blocked"))
    }
}

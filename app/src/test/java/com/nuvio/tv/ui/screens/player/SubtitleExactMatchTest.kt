package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.remote.dto.SubtitleResponseDto
import com.nuvio.tv.domain.model.Subtitle
import com.squareup.moshi.Moshi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleExactMatchTest {
    private val adapter = Moshi.Builder().build().adapter(SubtitleResponseDto::class.java)

    @Test
    fun `only a hash match counts as an exact match`() {
        val reply = adapter.fromJson(
            """{"subtitles":[
                {"id":"1","url":"https://a/1.srt","lang":"eng","m":"h"},
                {"id":"2","url":"https://a/2.srt","lang":"eng","m":"i"},
                {"id":"3","url":"https://a/3.srt","lang":"eng"}
            ]}"""
        )!!.subtitles!!

        assertEquals("h", reply[0].match)
        assertTrue(reply[0].fileMatch)
        assertFalse(reply[1].fileMatch)
        assertNull(reply[2].match)
        assertFalse(reply[2].fileMatch)
    }

    @Test
    fun `exact matches come first, then installed order, then reply order`() {
        val order = mapOf("SubDL" to 0, "OpenSubtitles" to 1)
        val subtitles = listOf(
            sub("os-1", "OpenSubtitles"),
            sub("dl-1", "SubDL"),
            sub("os-2", "OpenSubtitles", exact = true),
            sub("other", "Unknown"),
            sub("os-3", "OpenSubtitles", exact = true),
            sub("dl-2", "SubDL")
        )

        val sorted = subtitles.withIndex().sortedWith(subtitleOptionOrder(order)).map { it.value.id }

        assertEquals(listOf("os-2", "os-3", "dl-1", "dl-2", "os-1", "other"), sorted)
    }

    @Test
    fun `without an exact match the order is unchanged`() {
        val order = mapOf("SubDL" to 0, "OpenSubtitles" to 1)
        val subtitles = listOf(
            sub("os-1", "OpenSubtitles"),
            sub("dl-1", "SubDL"),
            sub("other", "Unknown"),
            sub("dl-2", "SubDL")
        )

        val sorted = subtitles.withIndex().sortedWith(subtitleOptionOrder(order)).map { it.value.id }

        assertEquals(listOf("dl-1", "dl-2", "os-1", "other"), sorted)
    }

    @Test
    fun `second line puts the marker before the details`() {
        assertEquals("Exact match \u00b7 1956241", subtitleRowSecondLine("Exact match", "1956241"))
        assertEquals("Exact match", subtitleRowSecondLine("Exact match", null))
        assertEquals("1956241", subtitleRowSecondLine(null, "1956241"))
        assertNull(subtitleRowSecondLine(null, null))
    }

    private fun sub(id: String, addon: String, exact: Boolean = false) = Subtitle(
        id = id,
        url = "https://a/$id.srt",
        lang = "eng",
        addonName = addon,
        addonLogo = null,
        fileMatch = exact
    )
}

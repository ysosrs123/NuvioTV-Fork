package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import androidx.media3.common.text.Cue
import androidx.media3.extractor.text.CuesWithTiming
import com.nuvio.tv.core.share.ShareConnection
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmallerCopiesTest {
    private val gb = 1_000_000_000L
    private val tv = 50 * gb

    private fun stream(name: String, size: Long?, url: String? = "https://example.com/$name.mkv", title: String = "⚡ [TB+] $name") = Stream(
        name = title, title = null, description = null, url = url, ytId = null, infoHash = null, fileIdx = null, externalUrl = null,
        behaviorHints = StreamBehaviorHints(null, null, null, null, videoSize = size, filename = "$name.mkv"), addonName = "Add-on", addonLogo = null
    )

    private fun names(streams: List<Stream>, tvBytes: Long? = tv, sound: String? = "en") = SmallerCopies.among(streams, tvBytes, sound).map { it.stream.behaviorHints?.filename?.removeSuffix(".mkv") }

    @Test fun `a few clearly different copies, smallest first`() {
        val found = names(listOf(
            stream("Film.2016.2160p.WEB-DL", 18 * gb), stream("Film.2016.1080p.WEB-DL", 6 * gb), stream("Film.2016.1080p.WEB-DL.other", 7 * gb),
            stream("Film.2016.1080p.BluRay", 12 * gb), stream("Film.2016.2160p.REMUX", 50 * gb), stream("Film.2016.2160p.REMUX.b", 45 * gb)
        ))
        assertEquals(listOf("Film.2016.1080p.WEB-DL", "Film.2016.1080p.BluRay"), found)
        assertEquals("never more than five", SmallerCopies.MOST, names((1..9).map { stream("Film.2016.1080p.x$it", 300_000_000L shl it) }, 500 * gb).size)
    }

    @Test fun `without the TV's size nothing is offered`() {
        val one = listOf(stream("Film.2016.1080p.WEB-DL", 6 * gb))
        assertEquals(emptyList<String>(), names(one, null))
        assertEquals(emptyList<String>(), names(one, 6 * gb))
        assertEquals(emptyList<String>(), names(listOf(stream("Film.2016.1080p.WEB-DL", null))))
    }

    @Test fun `bad, foreign, slow and local copies stay out`() {
        val fine = stream("Film.2016.1080p.WEB-DL", 6 * gb)
        val others = listOf(
            stream("Film.2016.1080p.CAM", 2 * gb), stream("Film.2016.ITA.1080p.WEB-DL", 3 * gb), stream("Film.2016.1080p.sample", 1 * gb),
            stream("Film.2016.1080p.WEB-DL.w", 2 * gb, title = "[TB download] Film 1080p"),
            stream("Film.2016.1080p.WEB-DL.l", 2 * gb, url = "http://127.0.0.1:9000/film.mkv"),
            stream("Film.2016.1080p.WEB-DL.p", 2 * gb, url = "https://example.com/film.m3u8"),
            stream("Film.2016.1080p.WEB-DL.n", 2 * gb, url = null).copy(nzbUrl = "https://example.com/a.nzb"),
            stream("Film.2016.1080p.WEB-DL.t", 2 * gb, url = null).copy(infoHash = "a".repeat(40)),
            stream("Film.2016.1080p.WEB-DL.e", 2 * gb, url = null).copy(externalUrl = "https://example.com/page"),
            stream("Film.2016.480p.WEB-DL", 1 * gb)
        )
        assertEquals(listOf("Film.2016.1080p.WEB-DL"), names(others + fine))
        assertEquals("a low picture is better than none", listOf("Film.2016.480p.WEB-DL"), names(listOf(others.last())))
        assertTrue("any language while the TV's isn't known", "Film.2016.ITA.1080p.WEB-DL" in names(others + fine, sound = null))
    }

    @Test fun `the highlight starts on the best one the Wi-Fi carries`() {
        val hour = 3_600_000L
        val copies = SmallerCopies.among(listOf(stream("Film.2016.1080p.a", 2 * gb), stream("Film.2016.1080p.b", 5 * gb), stream("Film.2016.2160p.c", 20 * gb)), tv, "en")
        assertEquals(3, copies.size)
        assertEquals(2, SmallerCopies.firstChoice(copies, tv, 2 * hour, ShareConnection.ETHERNET))
        assertEquals("nothing fits next to the TV's film", 0, SmallerCopies.firstChoice(copies, tv, 2 * hour, ShareConnection.WIFI_WEAK))
        assertEquals(1, SmallerCopies.firstChoice(copies, 20 * gb, 2 * hour, ShareConnection.WIFI_5))
    }

    private fun line(text: String, startUs: Long, durationUs: Long) = CuesWithTiming(listOf(Cue.Builder().setText(text).build()), startUs, durationUs)

    @Test fun `the TV's lines go out with its delay`() {
        val lines = listOf(line("gone", 0, 1_000_000), line("half", 1_500_000, 2_000_000), line("later", 60_000_000, C.TIME_UNSET))
        val text = requireNotNull(SharedSubtitleText.of(lines, -2_000)).text
        assertEquals("1\n00:00:00,000 --> 00:00:01,500\nhalf\n\n2\n00:00:58,000 --> 00:01:00,000\nlater\n\n", text)
        assertNull(SharedSubtitleText.of(emptyList(), 0))
    }

    @Test fun `a subtitle file keeps its styles without a delay`() {
        val srt = "1\r\n00:00:01,000 --> 00:00:02,500\r\n<i>Hello</i>\r\n"
        val ass = "[Script Info]\nTitle: x\n\n[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\nDialogue: 0,0:00:01.00,0:00:02.50,Default,,0,0,0,,Hello\n"
        SharedSubtitleText.of(srt, "https://example.com/a", 0).let { assertEquals(srt, it?.text); assertEquals("srt", it?.extension) }
        SharedSubtitleText.of(ass, "https://example.com/a.ass", 0).let { assertEquals(ass, it?.text); assertEquals("ass", it?.extension) }
        assertEquals("vtt", SharedSubtitleText.of("WEBVTT\n\n00:01.000 --> 00:02.000\nHello\n", "https://example.com/a", 0)?.extension)
        val moved = SharedSubtitleText.of(ass, "https://example.com/a.ass", 1_000)
        assertNotNull(moved)
        assertEquals("srt", moved?.extension)
        assertTrue(requireNotNull(moved).text.contains("00:00:02,000 --> 00:00:03,500\nHello"))
        assertNull("a web page is no subtitle", SharedSubtitleText.of("<html>sorry</html>", "https://example.com/a", 0))
    }
}

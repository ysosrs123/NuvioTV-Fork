package com.nuvio.tv.ui.streamchoice

import android.content.res.Resources
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.stream.HighlightedSource
import com.nuvio.tv.ui.screens.stream.PlayBestWords
import com.nuvio.tv.core.streamrules.DeviceFacts
import com.nuvio.tv.core.streamrules.HdrFormat
import com.nuvio.tv.core.streamrules.Reason
import com.nuvio.tv.core.streamrules.ReasonKind
import com.nuvio.tv.core.streamrules.Tier
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.ui.screens.stream.StreamRowInfo
import com.nuvio.tv.ui.screens.stream.streamReasonText
import com.nuvio.tv.ui.screens.stream.whyText
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class ReasonTextTest {
    private val english: Map<Int, String> by lazy {
        strings("strings_stream_choice.xml") + strings("strings_seadex.xml") + strings("strings_top_groups.xml") +
            strings("strings_another_title.xml")
    }

    private fun strings(name: String): Map<Int, String> {
        val file = listOf("src/main/res/values/$name", "app/src/main/res/values/$name").map(::File).first { it.exists() }
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
        return (0 until nodes.length).associate { i ->
            val node = nodes.item(i)
            val name = node.attributes.getNamedItem("name").nodeValue
            val text = node.textContent.removeSurrounding("\"").replace("\\'", "'")
            R.string::class.java.getField(name).getInt(null) to text
        }
    }

    private val res: Resources = mockk {
        every { getString(any()) } answers { english.getValue(firstArg()) }
        every { getString(any(), *anyVararg()) } answers {
            @Suppress("UNCHECKED_CAST")
            val args = (invocation.args[1] as Array<Any?>)
            String.format(english.getValue(firstArg()), *args)
        }
    }

    @Test
    fun `top pick line reads like the mock-up`() {
        val reasons = listOf(
            Reason(ReasonKind.RESOLUTION, "2160"), Reason(ReasonKind.REMUX), Reason(ReasonKind.DOLBY_VISION),
            Reason(ReasonKind.LOSSLESS, "7.1"), Reason(ReasonKind.READY_TO_PLAY), Reason(ReasonKind.FITS_SPEED, "100")
        )
        assertEquals("4K remux · Dolby Vision · lossless 7.1 · ready to play · fits your 100 Mbps", ReasonText.line(res, reasons))
    }

    @Test
    fun `beside the Play button a sentence begins large, a group's name stays as it is written`() {
        fun source(vararg reasons: Reason) = HighlightedSource(mockk(), StreamRowInfo(Tier.BEST, reasons.toList()), onPlayButton = true)
        fun said(vararg reasons: Reason) = whyText(res, source(*reasons))
        val group = Reason(ReasonKind.TRUSTED_GROUP, "playBD|REMUX|1")
        assertEquals(false, source(Reason(ReasonKind.FITS_SPEED, "203"), group).beginsWithName)
        assertEquals("playBD · a top remux group", said(group))
        assertEquals("iFT · known for low quality", said(Reason(ReasonKind.LOW_QUALITY_GROUP, "iFT")))
        assertNull(said())
    }

    @Test
    fun `a file of another title says so in every group, and never as the reason it was picked`() {
        val other = Reason(ReasonKind.ANOTHER_TITLE, "Key and Peele")
        val remux = Reason(ReasonKind.RESOLUTION, "2160")
        val said = "the file name says \u201CKey and Peele\u201D"
        for (tier in listOf(Tier.BEST, Tier.GOOD, Tier.OTHER)) {
            assertEquals(tier.name, said, streamReasonText(res, StreamRowInfo(tier, listOf(other, remux))))
        }
        val buffering = ReasonText.reason(res, Reason(ReasonKind.MAY_BUFFER))
        assertEquals("$said · $buffering", streamReasonText(res, StreamRowInfo(Tier.MAY_BUFFER, listOf(other, remux))))
        assertEquals("$said · 4K", streamReasonText(res, StreamRowInfo(Tier.HIDDEN_BY_STYLE, listOf(other, remux))))
        assertNull(whyText(res, HighlightedSource(mockk(), StreamRowInfo(Tier.BEST, listOf(other, remux)))))
    }

    @Test
    fun `every other row says what it said before`() {
        val reasons = listOf(Reason(ReasonKind.RESOLUTION, "2160"), Reason(ReasonKind.MAY_BUFFER))
        val buffering = ReasonText.reason(res, Reason(ReasonKind.MAY_BUFFER))
        assertEquals("${ReasonText.whyLabel(res)} · 4K · $buffering", streamReasonText(res, StreamRowInfo(Tier.BEST, reasons)))
        assertEquals("4K · $buffering", streamReasonText(res, StreamRowInfo(Tier.HIDDEN_FOR_TV, reasons)))
        assertNull(streamReasonText(res, StreamRowInfo(Tier.OTHER, reasons.take(1))))
        assertNull(streamReasonText(res, StreamRowInfo(Tier.GOOD, emptyList())))
    }

    @Test
    fun `SeaDex is named as the source`() {
        assertEquals("best anime release on SeaDex", ReasonText.reason(res, Reason(ReasonKind.SEADEX_BEST, "RELEASE")))
        assertEquals("from the group SeaDex rates best", ReasonText.reason(res, Reason(ReasonKind.SEADEX_BEST, "GROUP")))
    }

    @Test
    fun `the Play button says each fact once and leaves the rest to the block beside the list`() {
        val words = PlayBestWords.of(listOf(
            Reason(ReasonKind.SOURCE_PRIORITY, "Silo"), Reason(ReasonKind.RESOLUTION, "2160"), Reason(ReasonKind.HDR10), Reason(ReasonKind.LOSSLESS, "5.1"),
            Reason(ReasonKind.READY_TO_PLAY), Reason(ReasonKind.FITS_SPEED, "203"), Reason(ReasonKind.TRUSTED_GROUP, "FraMeSToR|REMUX|1")
        ))
        assertEquals(true, words.byOrder)
        assertEquals("4K · HDR10 · lossless 5.1 · ready to play", words.facts(res))
        assertEquals("4K · HDR10 · lossless 5.1", words.facts(res, 1))
        assertEquals("4K · HDR10", words.facts(res, PlayBestWords.SHORTEST))
        assertEquals("fits your 203 Mbps · FraMeSToR · a top remux group", ReasonText.line(res, words.beside))
        assertEquals("by points it stays the best", false, PlayBestWords.of(listOf(Reason(ReasonKind.HDR10))).byOrder)
        assertEquals("plays the track your speakers take", PlayBestWords.of(listOf(Reason(ReasonKind.CORE_TRACK))).facts(res, PlayBestWords.SHORTEST))
        assertEquals("a warning is never cut", "may buffer at your speed", PlayBestWords.of(listOf(Reason(ReasonKind.MAY_BUFFER))).facts(res, PlayBestWords.SHORTEST))
    }

    @Test
    fun `line stops at the limit and never repeats`() {
        val reasons = listOf(Reason(ReasonKind.RESOLUTION, "1080"), Reason(ReasonKind.HDR10), Reason(ReasonKind.HDR10), Reason(ReasonKind.STEREO))
        assertEquals("1080p · HDR10", ReasonText.line(res, reasons, max = 2))
    }

    @Test
    fun `trusted and low-quality groups read plainly`() {
        assertEquals("FraMeSToR · a top remux group", ReasonText.reason(res, Reason(ReasonKind.TRUSTED_GROUP, "FraMeSToR|REMUX|1")))
        assertEquals("FLUX · a trusted web group", ReasonText.reason(res, Reason(ReasonKind.TRUSTED_GROUP, "FLUX|WEB|2")))
        assertEquals("NTb · a good web group", ReasonText.reason(res, Reason(ReasonKind.TRUSTED_GROUP, "NTb|WEB|3")))
        assertEquals("QxR · a good small-file group", ReasonText.reason(res, Reason(ReasonKind.TRUSTED_GROUP, "QxR|GOOD_SMALL_FILES|1")))
        assertEquals("X · a top German remux group", ReasonText.reason(res, Reason(ReasonKind.TRUSTED_GROUP, "X|GERMAN_REMUX|1")))
        assertNull(ReasonText.reason(res, Reason(ReasonKind.TRUSTED_GROUP, "X|NO_SUCH_LIST|1")))
        assertEquals("YIFY · known for low quality", ReasonText.reason(res, Reason(ReasonKind.LOW_QUALITY_GROUP, "YIFY")))
        com.nuvio.tv.core.streamrules.TrustedList.values().forEach { ReasonText.trustedListText(res, it, 1) }
    }

    @Test
    fun `doubtful streams say why they were pushed down`() {
        assertEquals("unusually small for its quality (3.2 Mbps)", ReasonText.reason(res, Reason(ReasonKind.SMALL_FOR_LABEL, "3.2")))
        assertEquals("unusually small for its quality", ReasonText.reason(res, Reason(ReasonKind.SMALL_FOR_LABEL)))
        assertEquals("Real-Debrid may not fetch this one", ReasonText.reason(res, Reason(ReasonKind.DEBRID_MAY_REFUSE)))
        assertEquals("season pack, the season is still airing", ReasonText.reason(res, Reason(ReasonKind.INCOMPLETE_PACK)))
        assertEquals("4K encode from an unknown group", ReasonText.reason(res, Reason(ReasonKind.UNTRUSTED_4K_ENCODE)))
    }

    @Test
    fun `top release groups first names the group`() {
        assertEquals("top release group · FLUX", ReasonText.reason(res, Reason(ReasonKind.TOP_GROUP, "FLUX")))
        assertEquals("best anime release on SeaDex", ReasonText.reason(res, Reason(ReasonKind.TOP_GROUP)))
    }

    @Test
    fun `styles show a typical size and picture rating`() {
        assertEquals("40–70 GB\nPicture 10/10", ReasonText.styleSize(res, ViewingStyle.HOME_CINEMA))
        assertEquals("About 1–4 GB\\nan episode", ReasonText.styleSize(res, ViewingStyle.ANIME))
        assertEquals("1–4 GB\nPicture 5/10", ReasonText.styleSize(res, ViewingStyle.DATA_SAVER))
        assertEquals("Follows your TV", ReasonText.styleSize(res, ViewingStyle.RECOMMENDED))
        assertNull(ReasonText.styleSize(res, ViewingStyle.CUSTOM))
    }

    @Test
    fun `hidden reasons name the format plainly`() {
        assertEquals("AV1 failed the Format check on this TV", ReasonText.hiddenWhy(res, listOf(Reason(ReasonKind.FAILS_ON_THIS_TV, "AV1"))))
        assertEquals("Hi10P plays slowly on this TV", ReasonText.reason(res, Reason(ReasonKind.SLOW_ON_THIS_TV, "HI10P")))
        assertEquals("you chose never for 3D", ReasonText.reason(res, Reason(ReasonKind.NEVER_CHOICE, "THREE_D")))
        assertEquals("no 4K, which you chose as must have", ReasonText.reason(res, Reason(ReasonKind.MISSING_MUST, "2160p")))
        assertEquals("you chose never for cam", ReasonText.reason(res, Reason(ReasonKind.NEVER_CHOICE, "CAM")))
        assertEquals("you chose never for SDR", ReasonText.reason(res, Reason(ReasonKind.NEVER_CHOICE, "Sdr")))
    }

    @Test
    fun `a reason missing its argument says nothing`() {
        assertNull(ReasonText.reason(res, Reason(ReasonKind.FITS_SPEED)))
        assertEquals("lossless", ReasonText.reason(res, Reason(ReasonKind.LOSSLESS)))
    }

    @Test
    fun `headings and the best match mark`() {
        assertEquals("Best match", ReasonText.tier(res, Tier.BEST))
        assertEquals("Best match", ReasonText.bestMatch(res))
        assertEquals("Hidden for this TV (1)", ReasonText.tier(res, Tier.HIDDEN_FOR_TV, 1))
        assertEquals("Sorted for Quick start", ReasonText.sortedFor(res, ViewingStyle.QUICK_START))
    }

    @Test
    fun `details line keeps picture and sound only`() {
        val reasons = listOf(Reason(ReasonKind.RESOLUTION, "2160"), Reason(ReasonKind.REMUX), Reason(ReasonKind.READY_TO_PLAY), Reason(ReasonKind.DOLBY_VISION))
        assertEquals("Best match: 4K remux · Dolby Vision", ReasonText.detailsLine(res, reasons))
        assertNull(ReasonText.detailsLine(res, listOf(Reason(ReasonKind.READY_TO_PLAY))))
    }

    @Test
    fun `every style and sound has its own name`() {
        assertEquals(ReasonText.STYLES.size, ReasonText.STYLES.map { ReasonText.styleName(res, it) }.toSet().size)
        assertEquals(ViewingStyle.entries.toSet(), ReasonText.STYLES.toSet())
        assertEquals("Low-power device", ReasonText.styleName(res, ViewingStyle.LOW_POWER))
    }

    @Test
    fun `the TV row keeps the speed and the formats apart`() {
        assertEquals("Runs a speed test. Video formats are tested in the Format check.", TvFactsText.rowSubtitle(res, null, formatsChecked = false))
        assertEquals(
            "Speed tested: about 213 Mbps. Video formats are tested in the Format check.",
            TvFactsText.rowSubtitle(res, DeviceFacts(speedMbps = 213.2), formatsChecked = false)
        )
        assertEquals("HDR10", TvFactsText.rowSubtitle(res, DeviceFacts(hdr = setOf(HdrFormat.HDR10)), formatsChecked = true))
    }
}

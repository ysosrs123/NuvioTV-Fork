package com.nuvio.tv.core.formatcheck

import com.nuvio.tv.core.formatcheck.FormatCheckNoPicture.Kind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatCheckNoPictureTest {

    private val silentDolbyVision = NoPictureFacts(
        state = "BUFFERING",
        playWhenReady = true,
        loading = false,
        bufferedMs = 4_999,
        tunnelled = false,
        hasAudio = false,
        decoder = "OMX.amlogic.dolby-vision.dvhe.decoder",
        mime = "video/dolby-vision",
        codecs = "hev1.08.06",
        framesIn = 120,
        framesShown = 0,
        framesSkipped = 0,
        framesDropped = 0
    )

    private fun clip(id: String) = FormatCheckCatalog.byId(id)!!

    @After
    fun tearDown() {
        FormatCheckSession.setActive(false)
        FormatCheckSession.beginClip()
    }

    @Test
    fun `a decoder that takes frames and returns none is silent`() {
        assertEquals(Kind.DECODER_SILENT, FormatCheckNoPicture.kind(silentDolbyVision))
    }

    @Test
    fun `no decoder, nothing fed and frames not shown are told apart`() {
        assertEquals(Kind.NO_DECODER, FormatCheckNoPicture.kind(silentDolbyVision.copy(decoder = null)))
        assertEquals(Kind.NOT_FED, FormatCheckNoPicture.kind(silentDolbyVision.copy(framesIn = 0)))
        assertEquals(Kind.NOT_SHOWN, FormatCheckNoPicture.kind(silentDolbyVision.copy(framesSkipped = 40)))
        assertEquals(Kind.NOT_SHOWN, FormatCheckNoPicture.kind(silentDolbyVision.copy(framesDropped = 3)))
    }

    @Test
    fun `only a silent Dolby Vision clip cannot be judged`() {
        assertTrue(FormatCheckNoPicture.cannotJudge(clip("fc03"), silentDolbyVision))
        assertTrue(FormatCheckNoPicture.cannotJudge(clip("fc01"), silentDolbyVision))
        assertFalse(FormatCheckNoPicture.cannotJudge(clip("fc07"), silentDolbyVision))
        assertFalse(FormatCheckNoPicture.cannotJudge(clip("fc03"), silentDolbyVision.copy(decoder = null)))
        assertFalse(FormatCheckNoPicture.cannotJudge(clip("fc03"), silentDolbyVision.copy(framesIn = 0)))
        assertFalse(FormatCheckNoPicture.cannotJudge(clip("fc03"), silentDolbyVision.copy(framesSkipped = 12)))
    }

    @Test
    fun `the line fits one recorder event and carries the counts`() {
        val line = FormatCheckNoPicture.line("fc03", silentDolbyVision)
        assertTrue(line.length <= 240)
        assertTrue(
            line.startsWith(
                "fc_no_picture clip=fc03 kind=decoder_silent decoder=OMX.amlogic.dolby-vision.dvhe.decoder " +
                    "in=120 shown=0 skip=0 drop=0 state=BUFFERING "
            )
        )
        assertTrue(" tunnel=false audio=false " in line)
        assertTrue(line.endsWith("mime=video/dolby-vision codecs=hev1.08.06"))
    }

    @Test
    fun `the decoder and the counts survive the recorder cut with the longest values`() {
        val long = silentDolbyVision.copy(
            decoder = "c2.vendor." + "d".repeat(60),
            mime = "video/" + "m".repeat(60),
            codecs = "c".repeat(60),
            bufferedMs = 123_456_789L,
            framesIn = 99_999
        )
        val kept = FormatCheckNoPicture.line("fc03", long).take(240)
        assertTrue(" decoder=c2.vendor.${"d".repeat(38)} " in kept)
        assertTrue(" in=99999 shown=0 skip=0 drop=0 " in kept)
        assertTrue(" tunnel=false audio=false " in kept)
    }

    @Test
    fun `values are cut down to plain tokens`() {
        val line = FormatCheckNoPicture.line(
            "fc03",
            silentDolbyVision.copy(codecs = "http://host/a b?k=secret", mime = null, decoder = "x".repeat(200))
        )
        assertFalse(":" in line)
        assertFalse("?" in line)
        assertFalse("k=secret" in line)
        assertTrue(" mime=none " in line)
        assertTrue(" decoder=" + "x".repeat(48) + " " in line)
    }

    @Test
    fun `nothing is written outside a run`() {
        FormatCheckSession.setPlayerFacts { silentDolbyVision }
        assertNull(FormatCheckSession.noPictureLine("fc03"))
    }

    @Test
    fun `a clip with a picture or an error writes nothing`() {
        FormatCheckSession.setActive(true)
        FormatCheckSession.setPlayerFacts { silentDolbyVision }
        FormatCheckSession.beginClip()
        assertEquals(FormatCheckNoPicture.line("fc03", silentDolbyVision), FormatCheckSession.noPictureLine("fc03"))
        FormatCheckSession.onFirstFrame()
        assertNull(FormatCheckSession.noPictureLine("fc03"))
        FormatCheckSession.beginClip()
        FormatCheckSession.onError("decoder failed")
        assertNull(FormatCheckSession.noPictureLine("fc03"))
    }

    @Test
    fun `a closed player or the end of the run writes nothing`() {
        FormatCheckSession.setActive(true)
        FormatCheckSession.beginClip()
        FormatCheckSession.setPlayerFacts { null }
        assertNull(FormatCheckSession.noPictureLine("fc03"))
        FormatCheckSession.setPlayerFacts { silentDolbyVision }
        FormatCheckSession.setActive(false)
        FormatCheckSession.setActive(true)
        assertNull(FormatCheckSession.noPictureLine("fc03"))
    }

    @Test
    fun `a silent Dolby Vision clip is left out, not failed, and says why instead of the run reason`() {
        val result = FormatCheckVerdicts.notJudged("fc03", silentDolbyVision.decoder)
        assertEquals(FormatVerdict.NOT_TESTED, result.verdict)
        assertTrue(FormatSettingNote.DV_CLIP_NOT_JUDGED in result.settingNotes)
        assertTrue(result.settingNotes.any(FormatCheckVerdicts::replacesReason))
        assertFalse(FormatCheckVerdicts.replacesReason(FormatSettingNote.TUNNELING))
        assertTrue("fc03" in FormatCheckRetest.clipsToRetest(listOf(result)))
    }

    @Test
    fun `Dolby Vision clips left out never lead to hiding Dolby Vision streams`() {
        val dv = FormatCheckCatalog.clips.filter { FormatFamily.DOLBY_VISION in it.families }
        val failed = dv.map { ClipResult(it.id, FormatVerdict.FAILED) }
        val leftOut = dv.map { FormatCheckVerdicts.notJudged(it.id, silentDolbyVision.decoder) }
        val fromFailed = FormatCheckSuggestions.from(failed).filterIsInstance<FormatSuggestion.Streams>().map { it.family }
        val fromLeftOut = FormatCheckSuggestions.from(leftOut).filterIsInstance<FormatSuggestion.Streams>().map { it.family }
        assertTrue(FormatFamily.DOLBY_VISION in fromFailed)
        assertFalse(FormatFamily.DOLBY_VISION in fromLeftOut)
    }
}

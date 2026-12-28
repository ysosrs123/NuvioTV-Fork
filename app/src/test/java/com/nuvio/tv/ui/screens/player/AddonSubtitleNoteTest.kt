package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.report.RecorderEvent
import com.nuvio.tv.core.report.startsSettling
import com.nuvio.tv.domain.model.Subtitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AddonSubtitleNoteTest {

    private val subtitle = Subtitle(
        id = "1", url = "https://user:secret@subs.example/token123/episode.ass", lang = "ar",
        addonName = "Subs", addonLogo = null
    )

    @Test
    fun `a report names the add-on, the language and the kind`() {
        assertEquals("Add-on: Subs | ar | x-ssa", AddonSubtitleNote.label(subtitle))
    }

    @Test
    fun `a line says how the subtitle is drawn and never its address`() {
        val line = AddonSubtitleNote.line("ready", "libass", subtitle, "bytes=12")
        assertEquals("subtitle_selected addon=ready engine=exo way=libass lang=ar type=x-ssa bytes=12", line)
        assertFalse(line.contains("example") || line.contains("token123"))
    }

    @Test
    fun `a subtitle line leaves the frame counting alone`() {
        assertFalse(startsSettling(RecorderEvent.TRACK, AddonSubtitleNote.line("pick", "sidecar", subtitle)))
    }
}

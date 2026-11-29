package com.nuvio.tv.core.usenet

import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.DebridStreamResolution
import com.nuvio.tv.domain.model.Stream
import org.junit.Assert.assertEquals
import org.junit.Test

class UsenetPreferenceFilterTest {
    private fun usenet(title: String) = Stream(name = "Usenet", title = title, description = null, url = null, ytId = null,
        infoHash = null, fileIdx = null, externalUrl = null, behaviorHints = null,
        addonName = BuiltInUsenetService.GROUP_NAME, addonLogo = null, nzbUrl = "https://indexer.test/$title.nzb")

    private fun direct(title: String) = usenet(title).copy(nzbUrl = null, url = "https://host.test/$title.mkv")

    private val defaults = DebridStreamPreferences()

    @Test fun `drops what the preferences exclude`() {
        val keep = usenet("Film.2024.2160p.WEB-DL.DV.HDR.HEVC-FLUX")
        val av1 = usenet("Film.2024.2160p.WEB-DL.AV1-FLUX")
        val threeD = usenet("Film.2024.1080p.BluRay.3D.x264-FraMeSToR")
        val trash = usenet("Film.2024.1080p.WEB-DL.x264-YIFY")
        val fakeDv = usenet("Film.2024.2160p.WEB-DL.DV.HEVC-VisionXpert")
        assertEquals(listOf(keep), UsenetPreferenceFilter.kept(listOf(keep, av1, threeD, trash, fakeDv), defaults))
    }

    @Test fun `drops excluded resolutions the user picked`() {
        val uhd = usenet("Film.2024.2160p.WEB-DL.HEVC-FLUX")
        val hd = usenet("Film.2024.1080p.WEB-DL.x264-FLUX")
        val prefs = defaults.copy(excludedResolutions = listOf(DebridStreamResolution.P2160))
        assertEquals(listOf(hd), UsenetPreferenceFilter.kept(listOf(uhd, hd), prefs))
    }

    @Test fun `keeps every release when none would remain`() {
        val streams = listOf(usenet("Film.2024.1080p.WEB-DL.AV1-FLUX"), usenet("Film.2024.1080p.WEB-DL.x264-YIFY"))
        assertEquals(streams, UsenetPreferenceFilter.kept(streams, defaults))
    }

    @Test fun `leaves other streams in the group alone`() {
        val other = direct("Film.2024.1080p.WEB-DL.AV1-FLUX")
        val keep = usenet("Film.2024.1080p.WEB-DL.x264-FLUX")
        val drop = usenet("Film.2024.1080p.WEB-DL.AV1-NTb")
        assertEquals(listOf(other, keep), UsenetPreferenceFilter.kept(listOf(other, keep, drop), defaults))
    }
}

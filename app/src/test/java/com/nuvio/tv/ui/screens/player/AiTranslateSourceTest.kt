package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Subtitle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiTranslateSourceTest {
    private val a = Subtitle("a", "https://subs/a.srt", "eng", "SubPool", null)
    private val b = Subtitle("b", "https://subs/b.srt", "eng", "SubDL", null)

    private fun track(index: Int, codec: String = "SRT", forced: Boolean = false, role: TrackRole? = null, language: String? = "eng") =
        TrackInfo(index, "Track $index", language, codec = codec, isForced = forced, role = role)

    private fun first(
        tracks: List<TrackInfo>, selected: Subtitle? = null, shown: Int = -1,
        choice: TranslateSourceChoice = TranslateSourceChoice.Automatic, picked: String? = null, subs: List<Subtitle> = listOf(a, b)
    ): String? = when (val it = translateSources(subs, tracks, selected, shown, listOf("SubPool", "SubDL"), null, choice, picked).firstOrNull()) {
        is TranslateSource.InFile -> "file ${it.track.index}"
        is TranslateSource.AddOn -> it.subtitle.id
        null -> null
    }

    @Test
    fun `automatic starts with the full track inside the file`() {
        assertEquals("file 0", first(listOf(track(0))))
        assertEquals("file 0", first(listOf(track(0)), selected = b))
        assertEquals("file 1", first(listOf(track(0, forced = true), track(1))))
        assertEquals("file 1", first(listOf(track(0, role = TrackRole.COMMENTARY), track(1))))
        assertEquals("a", first(emptyList()))
        assertNull(first(emptyList(), subs = emptyList()))
    }

    @Test
    fun `forced lines, commentary and closed captions wait behind add-on files unless they are on screen`() {
        val partial = listOf(track(0, forced = true), track(0, role = TrackRole.COMMENTARY), track(0, codec = "CEA-608", language = null))
        partial.forEach {
            assertEquals("a", first(listOf(it)))
            assertEquals("file 0", first(listOf(it), shown = 0))
            assertEquals("file 0", first(listOf(it), subs = emptyList()))
        }
    }

    @Test
    fun `an add-on subtitle the viewer picked by hand is the one translated`() {
        assertEquals("b", first(listOf(track(0)), selected = b, picked = b.url))
        assertEquals("file 0", first(listOf(track(0)), selected = b, picked = a.url))
    }

    @Test
    fun `the choice comes first and falls back to the automatic order`() {
        val tracks = listOf(track(0), track(1, forced = true))
        assertEquals("b", first(tracks, choice = TranslateSourceChoice.FromAddon(b.url, "SubDL")))
        assertEquals("file 1", first(tracks, choice = TranslateSourceChoice.FromFile(1, "Track 1")))
        assertEquals("b", first(tracks, choice = TranslateSourceChoice.FromAddon("https://subs/last-episode.srt", "SubDL")))
        assertEquals("file 0", first(tracks, choice = TranslateSourceChoice.FromFile(7, "Last episode")))
        assertEquals("file 0", first(tracks, choice = TranslateSourceChoice.FromAddon("https://gone", "Gone")))
        val all = translateSources(listOf(a, b), tracks, null, -1, emptyList(), null, TranslateSourceChoice.FromAddon(b.url, "SubDL"))
        assertEquals(all.size, all.toSet().size)
    }

    @Test
    fun `the list shows the file's tracks first, without picture or styled ones`() {
        val rows = translateSourceRows(listOf(b, a), listOf(track(0, codec = "PGS"), track(1, codec = "ASS"), track(2)), listOf("SubPool", "SubDL"))
        assertEquals(listOf(TranslateSource.InFile(track(2)), TranslateSource.AddOn(a), TranslateSource.AddOn(b)), rows)
    }

    @Test
    fun `a track in the file needs no check and only a few add-on files are loaded`() = runBlocking {
        val asked = ArrayList<String>()
        val files = (1..5).map { TranslateSource.AddOn(a.copy(url = "https://subs/$it.srt")) }
        val inFile = TranslateSource.InFile(track(0))
        assertEquals(inFile, firstUsableSource(files + inFile) { asked += it.url; false })
        assertEquals(MAX_SOURCE_TRIES, asked.size)
        assertNull(firstUsableSource(files) { false })
        assertEquals(files[1], firstUsableSource(files) { it.url.endsWith("2.srt") })
    }

    @Test
    fun `a release name is shown, a bare id is not`() {
        assertEquals("Arrival.2016.1080p.BluRay.x264.srt", translateReleaseLabel(a.copy(url = "https://subs/Arrival.2016.1080p.BluRay.x264.srt")))
        assertNull(translateReleaseLabel(a.copy(url = "https://subs/8f3a0b17c2.srt")))
    }
}

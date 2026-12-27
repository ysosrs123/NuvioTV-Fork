package com.nuvio.tv.data.repository

import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaCastMember
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShowFromPartsTest {
    private val show = "tt0000001"

    @Test
    fun `a library with only the second season starts late`() {
        assertEquals(ShowPart.STARTS_LATE, meta(season(2, 1..8)).showPart())
        assertEquals(ShowPart.STARTS_LATE, meta(season(1, 3..8)).showPart())
        assertEquals(ShowPart.STARTS_LATE, meta(season(1, 1..8) + season(3, 1..2)).showPart())
    }

    @Test
    fun `a list with numbers missing in between has gaps`() {
        assertEquals(ShowPart.HAS_GAPS, meta(season(1, 1..3) + season(1, 6..8)).showPart())
    }

    @Test
    fun `whole lists, films and anime entries are left alone`() {
        assertEquals(ShowPart.WHOLE, meta(season(1, 1..13) + season(2, 1..4)).showPart())
        assertEquals("counts on", ShowPart.WHOLE, meta(season(1, 1..12) + season(2, 13..24)).showPart())
        assertEquals("specials don't count", ShowPart.WHOLE, meta(season(0, 4..5) + season(1, 1..2)).showPart())
        assertEquals(ShowPart.WHOLE, meta(emptyList()).showPart())
        assertEquals(ShowPart.WHOLE, meta(season(2, 1..12), id = "kitsu:1").showPart())
        assertEquals(ShowPart.WHOLE, meta(season(2, 1..8), type = ContentType.MOVIE).showPart())
    }

    @Test
    fun `the missing season and the newest episodes come from the other source, the server keeps its own`() {
        val server = meta(season(2, 1..8, id = { s, e -> "server-$s-$e" }, title = "Server"))
        val other = meta(season(1, 1..13) + season(2, 1..12), logo = "logo")

        val joined = server.joinedWith(other)

        assertEquals((1..13).map { 1 to it } + (1..12).map { 2 to it }, joined.videos.map { it.season to it.episode })
        assertEquals("server-2-8", joined.videos.single { it.season == 2 && it.episode == 8 }.id)
        assertEquals("Server", joined.videos.single { it.season == 2 && it.episode == 8 }.title)
        assertEquals("$show:2:9", joined.videos.single { it.season == 2 && it.episode == 9 }.id)
        assertEquals("logo", joined.logo)
        assertEquals(ShowPart.WHOLE, joined.showPart())
    }

    @Test
    fun `an episode only the server has yet stays at the end`() {
        val joined = meta(season(2, 7..9)).joinedWith(meta(season(1, 1..2) + season(2, 1..8)))

        assertEquals(2 to 9, joined.videos.last().let { it.season to it.episode })
        assertEquals(11, joined.videos.size)
    }

    @Test
    fun `another numbering gives way to the longer list as a whole`() {
        val dvd = meta(season(2, 1..8, day = { _, e -> "2020-01-%02d".format(e) }, id = { s, e -> "server-$s-$e" }))
        val aired = meta(season(1, 1..9) + season(2, 1..9, day = { _, e -> "2021-06-%02d".format(e) }))
        assertEquals(aired.videos, dvd.joinedWith(aired).videos)

        val absolute = meta(season(1, 14..30, id = { s, e -> "server-$s-$e" }))
        val seasons = meta(season(1, 1..13) + season(2, 1..13))
        assertEquals(seasons.videos, absolute.joinedWith(seasons).videos)
    }

    @Test
    fun `a shorter list never takes anything away`() {
        val own = meta(season(1, 1..10) + season(2, 3..9))
        assertEquals(own.videos, own.joinedWith(meta(season(1, 1..4))).videos.filter { it in own.videos })
        assertEquals(own.videos.size, own.joinedWith(meta(season(1, 1..4))).videos.size)
        assertEquals(own.videos, own.joinedWith(meta(emptyList())).videos)
    }

    @Test
    fun `a day of difference between time zones is the same episode`() {
        val server = meta(season(2, 1..8, day = { _, e -> "2025-03-%02d".format(e) }))
        val other = meta(season(1, 1..2) + season(2, 1..9, day = { _, e -> "2025-03-%02dT01:00:00.000Z".format(e + 1) }))
        assertEquals(11, server.joinedWith(other).videos.size)
    }

    @Test
    fun `specials are the same only by date or title`() {
        val server = meta(season(0, 1..2, id = { _, e -> "server-0-$e" }, title = "Making of") + season(1, 2..3))
        val other = meta(
            season(0, 1..1, title = "Making of") + season(0, 2..2, title = "Christmas") + season(1, 1..3)
        )
        val specials = server.joinedWith(other).videos.filter { it.season == 0 }
        assertEquals(listOf("server-0-1", "$show:0:2"), specials.map { it.id })
        assertEquals("only here", 2, server.joinedWith(meta(season(1, 1..3))).videos.count { it.season == 0 })
    }

    @Test
    fun `only empty fields are filled`() {
        val photo = listOf(MetaCastMember(name = "A"))
        val other = meta(emptyList(), logo = "logo").copy(description = "theirs", ageRating = "TV-14", castMembers = photo, cast = listOf("A"))
        val filled = meta(emptyList()).copy(description = "own", ageRating = " ").joinedWith(other)

        assertEquals("own", filled.description)
        assertEquals("TV-14", filled.ageRating)
        assertEquals(photo, filled.castMembers)
    }

    @Test
    fun `a server's answer is thin although it names a cast`() {
        val server = meta(season(1, 1..2)).copy(cast = listOf("A", "B"), releaseInfo = "2026")
        assertTrue(server.isThin())
        assertFalse(server.copy(logo = "logo").isThin())
        assertFalse(server.copy(runtime = "45", country = "Australia", status = "Ended").isThin())
    }

    @Test
    fun `an open page takes the late seasons and keeps what it already shows`() {
        val answer = meta(season(2, 1..8, id = { s, e -> "server-$s-$e" }))
        val shown = answer.copy(description = "translated", logo = "shown logo")
        val others = meta(season(1, 1..13) + season(2, 1..12), logo = "other logo")

        val page = shown.withLateParts(others, null)!!

        assertEquals("translated", page.description)
        assertEquals("shown logo", page.logo)
        assertEquals(25, page.videos.size)
        assertEquals("server-2-1", page.videos.single { it.season == 2 && it.episode == 1 }.id)
        assertEquals("nothing to publish a second time", null, page.withLateParts(others, null))
        assertEquals(null, shown.withLateParts(null, null))
    }

    @Test
    fun `TMDB is asked only while episodes are missing, and fills what the add-ons left open`() {
        val answer = meta(season(2, 1..8))
        assertTrue(answer.stillLacksEpisodes(null))
        assertTrue(answer.stillLacksEpisodes(meta(season(2, 1..12))))
        assertFalse(answer.stillLacksEpisodes(meta(season(1, 1..13) + season(2, 1..12))))
        assertFalse(meta(season(1, 1..8)).stillLacksEpisodes(null))

        val page = answer.withLateParts(meta(season(2, 1..12)), meta(season(1, 1..13) + season(2, 1..12)))!!
        assertEquals(ShowPart.WHOLE, page.showPart())
        assertEquals(25, page.videos.size)
    }

    @Test
    fun `the season on screen stays when others come in beside it`() {
        assertEquals(2, seasonKept(2, listOf(1, 2)))
        assertEquals(null, seasonKept(2, listOf(1)))
    }

    @Test
    fun `dates with seven digits after the second are read`() {
        val server = meta(season(2, 1..8, day = { _, e -> "2026-10-%02dT00:00:00.0000000Z".format(e) }))
        val aired = meta(season(1, 1..2) + season(2, 1..9, day = { _, e -> "2026-10-%02d".format(e) }))
        val other = meta(season(1, 1..2) + season(2, 1..9, day = { _, e -> "2026-01-%02d".format(e) }))

        assertEquals(11, server.joinedWith(aired).videos.size)
        assertEquals("another show's numbering", other.videos, server.joinedWith(other).videos)
    }

    private fun season(
        number: Int,
        episodes: IntRange,
        day: (Int, Int) -> String? = { _, _ -> null },
        id: (Int, Int) -> String = { s, e -> "$show:$s:$e" },
        title: String = "Episode"
    ) = episodes.map {
        Video(id = id(number, it), title = title, released = day(number, it), thumbnail = null, season = number, episode = it, overview = null)
    }

    private fun meta(videos: List<Video>, id: String = show, type: ContentType = ContentType.SERIES, logo: String? = null) = Meta(
        id = id, type = type, name = "Show", poster = null, posterShape = PosterShape.POSTER, background = null, logo = logo,
        description = null, releaseInfo = null, imdbRating = null, genres = emptyList(), runtime = null, director = emptyList(),
        cast = emptyList(), videos = videos, country = null, awards = null, language = null, links = emptyList()
    )
}

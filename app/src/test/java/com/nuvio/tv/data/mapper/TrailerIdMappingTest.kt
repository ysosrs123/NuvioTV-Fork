package com.nuvio.tv.data.mapper

import com.nuvio.tv.data.remote.dto.MetaPreviewDto
import com.nuvio.tv.data.remote.dto.MetaTrailerDto
import com.nuvio.tv.data.remote.dto.TrailerStreamDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrailerIdMappingTest {

    @Test
    fun `addon trailer ids are reduced to youtube ids`() {
        val trailers = mapTrailers(
            trailers = listOf(
                MetaTrailerDto(source = "dQw4w9WgXcQ", type = "Trailer"),
                MetaTrailerDto(source = "https://www.youtube.com/watch?v=abcdefghijk&t=10"),
                MetaTrailerDto(source = "https://youtu.be/ABCDEFGHIJK"),
                MetaTrailerDto(source = "vi1234567890", name = "IMDb clip"),
                MetaTrailerDto(source = "https://vimeo.com/12345"),
                MetaTrailerDto(source = "not-an-id", ytId = "zyxwvutsrqp")
            ),
            trailerStreams = listOf(
                TrailerStreamDto(ytId = "dQw4w9WgXcQ"),
                TrailerStreamDto(ytId = "https://www.youtube.com/embed/0123456789a"),
                TrailerStreamDto(ytId = "tt0137523")
            )
        )

        assertEquals(
            listOf("dQw4w9WgXcQ", "abcdefghijk", "ABCDEFGHIJK", null, null, "zyxwvutsrqp", "0123456789a"),
            trailers.map { it.ytId }
        )
        assertEquals("vi1234567890", trailers[3].source)
        assertNull(trailers[4].ytId)
    }

    @Test
    fun `trailer id list keeps only playable ids`() {
        val ids = collectTrailerYtIds(
            trailers = listOf(
                MetaTrailerDto(source = "vi1234567890"),
                MetaTrailerDto(source = "https://youtu.be/ABCDEFGHIJK")
            ),
            trailerStreams = null
        )
        assertEquals(listOf("ABCDEFGHIJK"), ids)
    }

    @Test
    fun `a youtube page given as a trailer link is a youtube id, not a direct video`() {
        val trailers = mapTrailers(
            trailers = listOf(MetaTrailerDto(url = "https://www.youtube.com/watch?v=abcdefghijk")),
            trailerStreams = listOf(TrailerStreamDto(url = "https://youtu.be/ABCDEFGHIJK", title = "Teaser"))
        )

        assertEquals(listOf("abcdefghijk", "ABCDEFGHIJK"), trailers.map { it.ytId })
        assertEquals(listOf(null, null), trailers.map { it.url })
        assertEquals("Teaser", trailers[1].name)
    }

    @Test
    fun `a trailer takes its description from the stream with the same youtube video`() {
        val trailers = mapTrailers(
            trailers = listOf(
                MetaTrailerDto(source = "abcdefghijk", name = "Official Trailer"),
                MetaTrailerDto(source = "ABCDEFGHIJK", description = "Teaser")
            ),
            trailerStreams = listOf(
                TrailerStreamDto(ytId = "https://youtu.be/abcdefghijk", description = "1080p, English")
            )
        )

        assertEquals(listOf("Official Trailer", "Teaser"), trailers.map { it.name })
        assertEquals(listOf("1080p, English", null), trailers.map { it.description })
    }

    @Test
    fun `catalog items carry the same trailers, ids and links as the full mapping`() {
        val trailerDtos = listOf(
            MetaTrailerDto(source = "https://youtu.be/ABCDEFGHIJK"),
            MetaTrailerDto(url = "https://cdn.example/trailer.mp4", title = "Plex 1080p")
        )
        val streams = listOf(TrailerStreamDto(ytId = "dQw4w9WgXcQ"))

        val preview = MetaPreviewDto(
            id = "tt1",
            type = "movie",
            name = "Movie",
            trailers = trailerDtos,
            trailerStreams = streams
        ).toDomainOrNull(catalogType = "movie")!!

        assertEquals(mapTrailers(trailerDtos, streams), preview.trailers)
        assertEquals(collectTrailerYtIds(trailerDtos, streams), preview.trailerYtIds)
        assertEquals(collectTrailerUrls(trailerDtos, streams), preview.trailerUrls)
    }
}

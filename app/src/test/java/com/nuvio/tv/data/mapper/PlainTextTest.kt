package com.nuvio.tv.data.mapper

import com.nuvio.tv.data.remote.dto.MetaPreviewDto
import com.nuvio.tv.data.remote.dto.MetaResponseDto
import com.squareup.moshi.Moshi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PlainTextTest {
    @Test fun `codes for characters become the characters`() {
        assertEquals("Tom & Jerry", "Tom &amp; Jerry".plainCharacters())
        assertEquals("\"It's <b>\"", "&quot;It&#39;s &lt;b&gt;&quot;".plainCharacters())
        assertEquals("Ocean's 11\u2026", "Ocean&#x27;s 11&hellip;".plainCharacters())
        assertEquals("\uD83C\uDFAC", "&#127916;".plainCharacters())
        assertEquals("costs \$5 & \\1", "costs \$5 &amp; \\1".plainCharacters())
    }

    @Test fun `ordinary text stays as it is`() {
        listOf("Tom & Jerry", "R&B; soul", "Q&A", "a &unknown; code", "&#0; &#55296; &#9999999;", "&;", "").forEach {
            assertEquals(it, it.plainCharacters())
        }
        val plain = "No code here"
        assertSame(plain, plain.plainCharacters())
    }

    @Test fun `a text is only read once`() {
        assertEquals("write &lt; for <", "write &amp;lt; for &lt;".plainCharacters())
    }

    @Test fun `a poster and its page show the characters`() {
        val poster = MetaPreviewDto(id = "tt1", type = "series", name = "Tom &amp; Jerry", description = "Cat &amp; mouse")
            .toDomainOrNull(catalogType = "series")!!
        assertEquals("Tom & Jerry", poster.name)
        assertEquals("Cat & mouse", poster.description)

        val page = Moshi.Builder().build().adapter(MetaResponseDto::class.java).fromJson(
            """
            {"meta": {"id": "tt1", "type": "series", "name": "Tom &amp; Jerry", "description": "Cat &amp; mouse",
              "videos": [{"id": "tt1:1:1", "season": 1, "episode": 1, "name": "Cheese &amp; Crackers", "overview": "It&#39;s late."}]}}
            """.trimIndent()
        )!!.meta!!.toDomain()
        assertEquals("Tom & Jerry", page.name)
        assertEquals("Cat & mouse", page.description)
        assertEquals("Cheese & Crackers", page.videos.single().title)
        assertEquals("It's late.", page.videos.single().overview)
    }
}

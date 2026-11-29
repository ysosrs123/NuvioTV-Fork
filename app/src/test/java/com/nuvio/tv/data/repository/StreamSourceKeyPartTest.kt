package com.nuvio.tv.data.repository

import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.ContentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class StreamSourceKeyPartTest {

    private fun addon(catalogs: Int = 0, version: String = "1.0.0", baseUrl: String = "https://a.example/cfg") = Addon(
        id = "com.example.addon",
        name = "Example",
        version = version,
        description = null,
        logo = null,
        baseUrl = baseUrl,
        catalogs = List(catalogs) { CatalogDescriptor(type = ContentType.MOVIE, id = "cat$it", name = "Catalogue $it") },
        types = listOf(ContentType.MOVIE),
        resources = listOf(AddonResource("stream", listOf("movie", "series"), listOf("tt")))
    )

    @Test
    fun `catalogues do not change the key`() {
        assertEquals(streamSourceKeyPart(addon(catalogs = 0)), streamSourceKeyPart(addon(catalogs = 700)))
    }

    @Test
    fun `what changes stream answers changes the key`() {
        assertNotEquals(streamSourceKeyPart(addon()), streamSourceKeyPart(addon(version = "1.0.1")))
        assertNotEquals(streamSourceKeyPart(addon()), streamSourceKeyPart(addon(baseUrl = "https://a.example/other")))
    }
}

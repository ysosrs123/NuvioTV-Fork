package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogExtra
import com.nuvio.tv.domain.model.ContentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCatalogLoadSignatureTest {
    private fun catalog(id: String, name: String = "Row $id", options: List<String> = listOf("Action", "Drama")) =
        CatalogDescriptor(
            type = ContentType.MOVIE,
            id = id,
            name = name,
            extra = listOf(CatalogExtra(name = "genre", options = options)),
            showInHome = true
        )

    private fun addon(id: String, catalogs: List<CatalogDescriptor>, version: String = "1.0.0") = Addon(
        id = id,
        name = id,
        version = version,
        description = null,
        logo = null,
        baseUrl = "https://example.invalid/$id",
        catalogs = catalogs,
        types = listOf(ContentType.MOVIE),
        resources = listOf(AddonResource("catalog", listOf("movie"), listOf("tt")))
    )

    @Test
    fun `stays short however many catalogues there are`() {
        val options = List(15) { "Option number $it" }
        val addons = List(3) { a -> addon("addon$a", List(4_000) { catalog("c$it", options = options) }) }
        assertTrue(homeCatalogLoadSignature(addons, emptySet()).length <= 64)
    }

    @Test
    fun `same set-up in another order gives the same signature`() {
        val one = addon("one", listOf(catalog("a"), catalog("b")))
        val two = addon("two", listOf(catalog("c")))
        assertEquals(
            homeCatalogLoadSignature(listOf(one, two), listOf("x", "y")),
            homeCatalogLoadSignature(listOf(two, one.copy(catalogs = one.catalogs.reversed())), listOf("y", "x"))
        )
    }

    @Test
    fun `a change to a catalogue, an add-on or the hidden rows changes it`() {
        val base = listOf(addon("one", listOf(catalog("a"), catalog("b"))))
        val signature = homeCatalogLoadSignature(base, setOf("x"))
        assertNotEquals(signature, homeCatalogLoadSignature(listOf(addon("one", listOf(catalog("a"), catalog("b", name = "Other")))), setOf("x")))
        assertNotEquals(signature, homeCatalogLoadSignature(listOf(addon("one", listOf(catalog("a"), catalog("b", options = listOf("Action"))))), setOf("x")))
        assertNotEquals(signature, homeCatalogLoadSignature(listOf(addon("one", listOf(catalog("a")))), setOf("x")))
        assertNotEquals(signature, homeCatalogLoadSignature(listOf(addon("one", listOf(catalog("a"), catalog("b")), version = "1.0.1")), setOf("x")))
        assertNotEquals(signature, homeCatalogLoadSignature(base, setOf("x", "y")))
        assertNotEquals(signature, homeCatalogLoadSignature(base, emptySet()))
    }

    @Test
    fun `setting or lifting a rating limit changes it`() {
        val base = listOf(addon("one", listOf(catalog("a"))))
        val open = homeCatalogLoadSignature(base, emptySet())
        assertEquals(open, homeCatalogLoadSignature(base, emptySet(), ratingLimited = false))
        assertNotEquals(open, homeCatalogLoadSignature(base, emptySet(), ratingLimited = true))
    }
}

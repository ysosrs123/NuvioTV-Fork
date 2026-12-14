package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

class HomeLazyKeysTest {
    private val notes = mutableListOf<String>()

    @Before
    fun reset() = HomeLazyKeys.forgetForTest()

    @Test
    fun `keys without repeats come back as they are and note nothing`() {
        val keys = listOf("a", "b", "c")
        assertSame(keys, HomeLazyKeys.unique("rows", keys, notes::add))
        assertEquals(emptyList<String>(), notes)
    }

    @Test
    fun `a repeat gets a free suffix and the list is named once`() {
        val keys = listOf("catalog_x_1_0", "r__first", "catalog_x_1_0", "catalog_x_1_0#1")
        val out = HomeLazyKeys.unique("cards 1a", keys, notes::add)
        assertEquals(listOf("catalog_x_1_0", "r__first", "catalog_x_1_0#2", "catalog_x_1_0#1"), out)
        assertEquals(out.size, out.toSet().size)
        HomeLazyKeys.unique("cards 1a", keys, notes::add)
        assertEquals(1, notes.size)
        assertEquals(true, notes.single().startsWith("home repeated key list=cards 1a kind=catalog tag="))
    }

    @Test
    fun `the kind keeps the start and the double underscore ending of a key`() {
        assertEquals("row..first", HomeLazyKeys.kind("row__first"))
        assertEquals("collection", HomeLazyKeys.kind("collection_a_b_0"))
    }
}

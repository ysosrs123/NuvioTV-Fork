package com.nuvio.tv.core.plugin

import org.junit.Assert.assertEquals
import org.junit.Test

class PluginScraperConcurrencyTest {

    @Test
    fun `a box under 1_5 GB runs three scrapers at once`() {
        assertEquals(3, pluginScraperConcurrency(913))
        assertEquals(3, pluginScraperConcurrency(1_535))
    }

    @Test
    fun `a box under 2_5 GB runs six`() {
        assertEquals(6, pluginScraperConcurrency(1_536))
        assertEquals(6, pluginScraperConcurrency(1_936))
    }

    @Test
    fun `extension providers run one at a time under 1_5 GB, two under 2_5 GB, else four`() {
        assertEquals(1, extensionProvidersAtOnce(1_900 / 2))
        assertEquals(2, extensionProvidersAtOnce(1_936))
        assertEquals(4, extensionProvidersAtOnce(3_779))
        assertEquals(4, extensionProvidersAtOnce(0))
    }

    @Test
    fun `bigger boxes and unknown memory keep ten`() {
        assertEquals(10, pluginScraperConcurrency(2_560))
        assertEquals(10, pluginScraperConcurrency(3_779))
        assertEquals(10, pluginScraperConcurrency(0))
    }
}

package com.nuvio.tv.core.scout

import com.squareup.moshi.Moshi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ScoutPicksFinderRegionCacheTest {
    @Test
    fun `dropping kept details keeps rows and logos`() {
        val file = File.createTempFile("kept_rows", ".json")
        try {
            val adapter = Moshi.Builder().build().adapter(ScoutKeptFile::class.java)
            val original = ScoutKeptFile(
                rows = mapOf("row" to ScoutKeptRow(emptyList(), 123L)),
                details = mapOf("detail" to ScoutPickDetail(minutes = 100, rating = "PG")),
                logos = mapOf("logo" to "logo.png"),
                titlesAt = 456L
            )
            file.writeText(adapter.toJson(original))

            dropKeptDetailsOnDisk(file, adapter)

            val after = adapter.fromJson(file.readText())!!
            assertTrue(after.details.isEmpty())
            assertEquals(original.rows, after.rows)
            assertEquals(original.logos, after.logos)
            assertEquals(original.titlesAt, after.titlesAt)
        } finally {
            file.delete()
        }
    }
}

package com.nuvio.tv.domain.model

import java.io.File
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ScoreSourceTest {
    private val locale = Locale.getDefault()

    @Before
    fun english() = Locale.setDefault(Locale.US)

    @After
    fun back() = Locale.setDefault(locale)

    @Test
    fun `each source writes its score its own way`() {
        assertEquals("7.4", scoreText(7.4f, ScoreSource.IMDB))
        assertEquals("68", scoreText(6.8f, ScoreSource.TMDB))
        assertEquals("74", scoreText(7.35f, ScoreSource.TRAKT))
        assertEquals("8.0", scoreText(8f, ScoreSource.OTHER))
    }

    @Test
    fun `an unknown stored source is not guessed`() {
        assertEquals(ScoreSource.TRAKT, ScoreSource.fromStored("TRAKT"))
        assertNull(ScoreSource.fromStored(null))
        assertNull(ScoreSource.fromStored("something"))
    }

    /** The score field starts as IMDb's, so a list that fills it from TMDB has to say so. */
    @Test
    fun `a TMDB score never goes in without its source`() {
        val root = listOf("src/main/java", "app/src/main/java").map(::File).first { it.isDirectory }
        val unmarked = root.walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
            val lines = file.readLines()
            lines.indices.filter { i ->
                Regex("""\bimdbRating = .*[vV]oteAverage""").containsMatchIn(lines[i]) &&
                    "ScoreSource.TMDB" !in lines[i] && "ScoreSource.TMDB" !in lines.getOrElse(i + 1) { "" }
            }.map { "${file.name}:${it + 1}" }
        }.toList()
        assertTrue(unmarked.joinToString(), unmarked.isEmpty())
    }
}

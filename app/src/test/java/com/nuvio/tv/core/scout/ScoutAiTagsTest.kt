package com.nuvio.tv.core.scout

import com.nuvio.tv.core.scout.ask.AskCandidate
import com.nuvio.tv.core.scout.ask.AskParsed
import com.nuvio.tv.core.scout.ask.AskPick
import com.nuvio.tv.core.scout.ask.buildTagPrompt
import com.nuvio.tv.core.scout.ask.parseTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoutAiTagsTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = day * 1000

    private fun title(keywords: Int, name: String? = "Title", language: String = "ko") = ScoutTasteTitle(
        contentId = "movie:1",
        name = name,
        language = language,
        keywords = (1..keywords).map { ScoutKeyword(it, "word $it") }
    )

    @Test
    fun `only titles with fewer than five useful keywords need tags`() {
        assertTrue(title(4).scoutNeedsTags())
        assertFalse(title(5).scoutNeedsTags())
        assertTrue(title(4).copy(keywords = title(4).keywords + ScoutKeyword(99, "sequel")).scoutNeedsTags())
        assertFalse(title(0, name = null).scoutNeedsTags())
        assertTrue(title(2, language = "en").scoutNeedsTags())
    }

    @Test
    fun `fresh tags join the keywords once and never start a keyword search`() {
        val entry = ScoutAiTagEntry(listOf("revenge", "word 1", "small town"), now - day)
        val tagged = title(2).scoutWithTags(entry, now)
        assertEquals(listOf("word 1", "word 2", "revenge", "small town"), tagged.keywords.map { it.name })
        assertEquals(listOf(SCOUT_AI_TAG_ID, SCOUT_AI_TAG_ID), tagged.keywords.drop(2).map { it.id })
    }

    @Test
    fun `old tags, missing tags and titles with enough keywords stay as they were`() {
        val plain = title(2)
        assertSame(plain, plain.scoutWithTags(ScoutAiTagEntry(listOf("revenge"), now - SCOUT_AI_TAGS_MAX_AGE_MS), now))
        assertSame(plain, plain.scoutWithTags(null, now))
        assertSame(plain, plain.scoutWithTags(ScoutAiTagEntry(emptyList(), now), now))
        val full = title(6)
        assertSame(full, full.scoutWithTags(ScoutAiTagEntry(listOf("revenge"), now), now))
    }

    @Test
    fun `tags are well under six months old`() {
        assertTrue(SCOUT_AI_TAGS_MAX_AGE_MS < 180L * day)
        assertTrue(scoutTagsFresh(ScoutAiTagEntry(taggedAt = now - 149 * day), now))
        assertFalse(scoutTagsFresh(ScoutAiTagEntry(taggedAt = now - 150 * day), now))
        assertFalse(scoutTagsFresh(ScoutAiTagEntry(taggedAt = now + day), now))
    }

    @Test
    fun `the queue puts new titles first, keeps each once and skips titles already tagged`() {
        fun w(key: String) = ScoutAiTagWaiting(key, key)
        val queue = scoutTagQueue(listOf(w("a"), w("b")), listOf(w("c"), w("a"), w("d")), mapOf("d" to ScoutAiTagEntry(taggedAt = now)), now)
        assertEquals(listOf("c", "a", "b"), queue.map { it.key })
        assertEquals(400, scoutTagQueue(emptyList(), (1..500).map { w("t$it") }, emptyMap(), now).size)
    }

    @Test
    fun `an AI tag counts in the taste but gives no keyword id`() {
        val liked = title(1).copy(keywords = listOf(ScoutKeyword(5, "revenge"), ScoutKeyword(SCOUT_AI_TAG_ID, "friendship")))
        val vector = scoutTasteVector(listOf(liked to 1.0), emptySet())
        assertTrue((vector.keywords["friendship"] ?: 0.0) > 0.0)
        assertEquals(mapOf("revenge" to 5), vector.keywordIds)
    }

    @Test
    fun `a batch is never bigger than one answer can hold`() {
        assertTrue(SCOUT_AI_TAG_BATCH <= com.nuvio.tv.core.scout.ask.ASK_MAX_TITLES)
        val text = """[{"rowName":"","includeSeen":false,"titles":[""" + (1..SCOUT_AI_TAG_BATCH).joinToString(",") {
            """{"title":"$it","year":0,"type":"movie","reason":"revenge, small town"}"""
        } + "]}]"
        val parsed = com.nuvio.tv.core.scout.ask.AskConnectors.parseAnswer(text)!!
        assertEquals(SCOUT_AI_TAG_BATCH, parseTags(parsed, SCOUT_AI_TAG_BATCH, setOf("revenge", "small town")).size)
    }

    @Test
    fun `the tag list is the reviewed keywords without franchise or skipped words`() {
        assertEquals(listOf("friendship", "revenge"), scoutTagList(listOf("Revenge", "friendship", "reboot", "prequel", " revenge ", "", "sequel", "woman director")))
    }

    @Test
    fun `with AI sorting off or no key, titles stay exactly as they were`() {
        val titles = mapOf("movie:1" to title(2))
        val tagged = mapOf("movie:1" to ScoutAiTagEntry(listOf("revenge", "small town"), now))
        assertSame(titles, scoutTitlesWithTags(titles, tagged, on = false, now = now))
        assertEquals(4, scoutTitlesWithTags(titles, tagged, on = true, now = now).getValue("movie:1").keywords.size)
    }

    @Test
    fun `tagging runs at most once a day and rests a day after a failure`() {
        val waiting = listOf(ScoutAiTagWaiting("movie:1", "A"))
        assertTrue(scoutTagRoundDue(ScoutAiTagState(waiting = waiting), now))
        assertFalse(scoutTagRoundDue(ScoutAiTagState(waiting = emptyList()), now))
        assertFalse(scoutTagRoundDue(ScoutAiTagState(waiting = waiting, roundAt = now - day + 1000), now))
        assertTrue(scoutTagRoundDue(ScoutAiTagState(waiting = waiting, roundAt = now - day), now))
        assertFalse(scoutTagRoundDue(ScoutAiTagState(waiting = waiting, failedAt = now - 1000), now))
        assertTrue(scoutTagRoundDue(ScoutAiTagState(waiting = waiting, roundAt = now + day), now))
    }

    @Test
    fun `the prompt carries the tag list and title facts only`() {
        val prompt = buildTagPrompt(listOf(AskCandidate("movie:1", "Oldboy", 2003, false, "ko"), AskCandidate("tv:2", "Dark", 2017, true, "de")), listOf("revenge", "time travel"))
        assertTrue(prompt.user.contains("Tags: revenge, time travel"))
        assertTrue(prompt.user.contains("1. Oldboy (2003) - movie, Korean"))
        assertTrue(prompt.user.contains("2. Dark (2017) - series, German"))
        assertFalse(prompt.user.contains("liked"))
        assertFalse(prompt.user.contains("lives"))
    }

    @Test
    fun `an answer keeps listed numbers and listed tags, two to six of them`() {
        fun pick(title: String, reason: String) = AskPick(title = title, year = null, isSeries = null, reason = reason)
        val parsed = AskParsed("", listOf(
            pick("1", "Revenge, small town, made up"),
            pick("2", "revenge"),
            pick("9", "revenge, small town"),
            pick("#3", "a, b, c, d, e, f, g"),
            pick("x", "revenge, small town")
        ))
        val allowed = setOf("revenge", "small town", "a", "b", "c", "d", "e", "f", "g")
        assertEquals(mapOf(1 to listOf("revenge", "small town"), 3 to listOf("a", "b", "c", "d", "e", "f")), parseTags(parsed, 3, allowed))
    }
}

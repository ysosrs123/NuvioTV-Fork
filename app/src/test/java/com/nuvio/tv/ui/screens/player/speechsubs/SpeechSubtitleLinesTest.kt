package com.nuvio.tv.ui.screens.player.speechsubs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpeechSubtitleLinesTest {
    private fun spoken(text: String, startMs: Long, wordMs: Long = 300L, gapMs: Long = 50L): List<SpokenWord> {
        var at = startMs
        return text.split(' ').map { word ->
            SpokenWord(at, at + wordMs, word).also { at += wordMs + gapMs }
        }
    }

    @Test
    fun tokensJoinIntoWordsWithTheirOwnTimes() {
        val words = SpeechSubtitleLines.words(
            tokens = arrayOf(" is", " the", " h", "o", "le", "."),
            timestamps = floatArrayOf(0.56f, 0.72f, 0.88f, 0.96f, 1.04f, 1.12f),
            durations = floatArrayOf(0.16f, 0.16f, 0.08f, 0.08f, 0.08f, 0.08f),
            offsetMs = 10_000L,
        )
        assertEquals(listOf("is", "the", "hole."), words.map { it.text })
        assertEquals(10_560L, words[0].startMs)
        assertEquals(10_720L, words[0].endMs)
        assertEquals(10_880L, words[2].startMs)
        assertEquals(11_200L, words[2].endMs)
    }

    @Test
    fun aPauseOrASentenceEndStartsANewSubtitle() {
        val words = spoken("I thought he played pretty well.", 0) +
            spoken("He was good in the air", 2_400) +
            spoken("and found space.", 5_200)
        val cues = SpeechSubtitleLines.build(words)
        assertEquals(3, cues.size)
        assertEquals("I thought he played pretty well.", cues[0].text)
        assertEquals("He was good in the air", cues[1].text)
    }

    @Test
    fun longSpeechIsCutIntoTwoBalancedLinesAndSixSecondsAtMost() {
        val text = "the wallabies suffered a twenty three point thumping in their first match of the nations championship at twickenham"
        val cues = SpeechSubtitleLines.build(spoken(text, 0, wordMs = 250, gapMs = 30))
        assertTrue(cues.size >= 2)
        for (cue in cues) {
            assertTrue(cue.endMs - cue.startMs <= SpeechSubtitleLines.MAX_CUE_MS + 400)
            val lines = cue.text.split('\n')
            assertTrue(lines.size <= 2)
            assertTrue(lines.all { it.length <= SpeechSubtitleLines.MAX_LINE_CHARS })
        }
    }

    @Test
    fun subtitlesStayUpLongEnoughButNeverOverlapTheNext() {
        val words = listOf(SpokenWord(0, 200, "Yes."), SpokenWord(700, 900, "No."), SpokenWord(5_000, 5_300, "Maybe."))
        val cues = SpeechSubtitleLines.build(words)
        assertEquals(3, cues.size)
        assertTrue(cues[0].endMs <= cues[1].startMs)
        assertTrue(cues[2].endMs - cues[2].startMs >= SpeechSubtitleLines.MIN_CUE_MS)
    }

    @Test
    fun wrapPrefersABreakAfterAComma() {
        val wrapped = SpeechSubtitleLines.wrap("If you want to come with us tonight, you need to be ready by six")
        assertEquals("If you want to come with us tonight,\nyou need to be ready by six", wrapped)
        assertEquals("Short line", SpeechSubtitleLines.wrap("Short line"))
    }

    @Test
    fun srtRoundTrips() {
        val cues = listOf(SpeechCue(1_500, 3_250, "Hello there."), SpeechCue(3_600_000, 3_601_000, "Two\nlines"))
        assertEquals(cues, SpeechSrt.read(SpeechSrt.write(cues)))
    }

    private fun cpuinfo(vararg parts: String) =
        parts.withIndex().joinToString("") { (core, part) -> "processor\t: $core\nCPU part\t: $part\n" }

    @Test
    fun fastCoresAreRecognisedFromCpuinfo() {
        assertTrue(SpeechHardware.fastEnough(cpuinfo("0xd05", "0xd0b"), emptyList()))
        assertFalse(SpeechHardware.fastEnough(cpuinfo("0xd05", "0xd05", "0xd05", "0xd05"), List(4) { 2_000_000L }))
        assertFalse(SpeechHardware.fastEnough("", List(4) { 2_400_000L }))
    }

    @Test
    fun cortexA510CountsOnlyAtTheAm9ProsClockAndCoreCount() {
        val am9Pro = cpuinfo("0xd46", "0xd46", "0xd46", "0xd46")
        assertTrue(SpeechHardware.fastEnough(am9Pro, List(4) { 2_400_000L }))
        assertFalse(SpeechHardware.fastEnough(am9Pro, List(4) { 2_000_000L }))
        assertFalse(SpeechHardware.fastEnough(am9Pro, emptyList()))
        assertFalse(SpeechHardware.fastEnough(cpuinfo("0xd46", "0xd46"), List(2) { 2_400_000L }))
    }

    @Test
    fun loadingTheModelNeedsRoomForTheModelItself() {
        val mb = 1024L * 1024
        assertTrue(SpeechSubtitleEngine.enoughFreeMemory(1_300 * mb, modelLoaded = false))
        assertFalse(SpeechSubtitleEngine.enoughFreeMemory(900 * mb, modelLoaded = false))
        assertTrue(SpeechSubtitleEngine.enoughFreeMemory(400 * mb, modelLoaded = true))
        assertFalse(SpeechSubtitleEngine.enoughFreeMemory(200 * mb, modelLoaded = true))
        val peak = ParakeetModel.PEAK_MEMORY_BYTES
        assertTrue(SpeechSubtitleEngine.enoughFreeMemory(300 * mb + peak, modelLoaded = false))
        assertFalse(SpeechSubtitleEngine.enoughFreeMemory(300 * mb + peak - 1, modelLoaded = false))
        assertTrue(SpeechSubtitleEngine.enoughFreeMemory(700 * mb, modelLoaded = false, modelPeakBytes = 345 * mb))
    }

    @Test
    fun theModelsOwnFiguresMatchItsFiles() {
        assertEquals(ParakeetModel.DOWNLOAD_MB.toLong(), ParakeetModel.files.sumOf { it.size } / 1_000_000)
        assertTrue(ParakeetModel.PEAK_MEMORY_BYTES > ParakeetModel.files.sumOf { it.size })
    }
}

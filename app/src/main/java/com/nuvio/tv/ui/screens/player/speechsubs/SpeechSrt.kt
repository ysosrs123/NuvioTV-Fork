package com.nuvio.tv.ui.screens.player.speechsubs

/** Saves speech subtitles as SRT and reads them back, so a rewatch or resume has them at once. */
internal object SpeechSrt {
    fun write(cues: List<SpeechCue>): String = buildString {
        cues.forEachIndexed { index, cue ->
            append(index + 1).append('\n')
            append(time(cue.startMs)).append(" --> ").append(time(cue.endMs)).append('\n')
            append(cue.text).append("\n\n")
        }
    }

    fun read(text: String): List<SpeechCue> {
        val cues = ArrayList<SpeechCue>()
        for (block in text.replace("\r\n", "\n").split("\n\n")) {
            val lines = block.trim('\n').lines()
            val timing = lines.indexOfFirst { "-->" in it }
            if (timing < 0) continue
            val (from, to) = lines[timing].split("-->").map { it.trim() }.takeIf { it.size == 2 } ?: continue
            val start = parse(from) ?: continue
            val end = parse(to) ?: continue
            val body = lines.drop(timing + 1).joinToString("\n").trim()
            if (body.isNotEmpty() && end > start) cues += SpeechCue(start, end, body)
        }
        return cues.sortedBy { it.startMs }
    }

    private fun time(ms: Long): String {
        val total = ms.coerceAtLeast(0L)
        val h = total / 3_600_000
        val m = total / 60_000 % 60
        val s = total / 1_000 % 60
        val f = total % 1_000
        return "%02d:%02d:%02d,%03d".format(h, m, s, f)
    }

    private fun parse(value: String): Long? {
        val match = Regex("""(\d+):(\d{2}):(\d{2})[,.](\d{1,3})""").matchEntire(value.trim()) ?: return null
        val (h, m, s, f) = match.destructured
        return h.toLong() * 3_600_000 + m.toLong() * 60_000 + s.toLong() * 1_000 + f.padEnd(3, '0').toLong()
    }
}

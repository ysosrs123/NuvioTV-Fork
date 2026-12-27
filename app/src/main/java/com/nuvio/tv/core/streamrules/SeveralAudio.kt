package com.nuvio.tv.core.streamrules

import com.nuvio.tv.domain.model.Stream

/** Whether an add-on lists more than one audio language, as flags or as words ("Japanese | English 📝 French"). */
object SeveralAudio {
    private const val NAME = "english|japanese|french|german|italian|spanish|portuguese|chinese|mandarin|cantonese|korean|hindi|tamil|telugu|" +
        "malayalam|kannada|bengali|marathi|punjabi|gujarati|urdu|thai|vietnamese|indonesian|malay|filipino|tagalog|turkish|arabic|persian|" +
        "russian|ukrainian|polish|czech|slovak|hungarian|romanian|bulgarian|croatian|serbian|slovenian|greek|hebrew|dutch|swedish|" +
        "norwegian|danish|finnish|icelandic|lithuanian|latvian|estonian|latino"

    /** A separator has to stand between the names, so that words of a title don't make a list. */
    private val list = Regex("\\b(?:$NAME)(?:\\s*[|/,·•+&]\\s*(?:$NAME))+\\b", RegexOption.IGNORE_CASE)
    private val name = Regex(NAME, RegexOption.IGNORE_CASE)

    fun read(stream: Stream): Boolean =
        FlagLanguages.read(stream).size > 1 || listOfNotNull(stream.title, stream.description).any(::inWords)

    internal fun inWords(text: String): Boolean {
        for (line in text.lineSequence()) {
            val found = list.find(line) ?: continue
            if (FlagLanguages.afterSubtitleSign(line, found.range.first)) continue
            if (name.findAll(found.value).map { it.value.lowercase() }.distinct().count() in 2..FlagLanguages.MOST) return true
        }
        return false
    }
}

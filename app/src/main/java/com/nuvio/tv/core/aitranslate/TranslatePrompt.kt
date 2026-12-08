package com.nuvio.tv.core.aitranslate

data class TranslatePrompt(val system: String, val user: String)

/** Names from the cast list, the same for every batch of one title. */
data class TranslateGlossary(val names: List<String>) {
    companion object {
        val EMPTY = TranslateGlossary(emptyList())
        const val MAX_NAMES = 40

        fun of(names: List<String>): TranslateGlossary = TranslateGlossary(
            names.map { it.trim() }.filter { it.length in 2..60 }.distinct().take(MAX_NAMES)
        )
    }
}

/**
 * Everything a translation request carries: the title, the cast and character names, a few earlier
 * lines as context, and the lines themselves. Nothing about the viewer.
 */
internal fun buildTranslatePrompt(
    title: String?,
    language: TranslateLanguage,
    lines: List<String>,
    before: List<String>,
    glossary: TranslateGlossary
): TranslatePrompt {
    val lang = language.promptName
    val name = title?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
    val system = buildString {
        append("You translate film and TV subtitles from English into ").append(lang).append(". ")
        if (name != null) append("The title is ").append(name).append(". ")
        append("Write natural, spoken ").append(language.englishName)
        append(" that fits a subtitle: short, easy to read fast, same meaning and tone, ")
        append("keep names as they are, keep swearing at the same strength. Translate every line, even single words. ")
        append("Keep sound descriptions in their brackets, for example [door slams]. ")
        append("Reply with JSON only: {\"lines\": [...]} with exactly ").append(lines.size)
        append(" strings, one per numbered line, same order. Never merge or split lines.")
        if (glossary.names.isNotEmpty()) {
            append(" Cast and character names, spell them like this (in the script ").append(language.englishName)
            append(" subtitles normally use for them): ").append(glossary.names.joinToString(", ")).append('.')
        }
    }
    val user = buildString {
        if (before.isNotEmpty()) {
            append("Earlier lines (context only, do not translate):\n")
            before.forEach { append(it).append('\n') }
            append('\n')
        }
        append("Translate these lines:\n")
        lines.forEachIndexed { index, line -> append(index + 1).append(". ").append(line).append('\n') }
    }.trimEnd()
    return TranslatePrompt(system, user)
}

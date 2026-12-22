package com.nuvio.tv.ui.screens.player

/**
 * The text libass draws for an add-on ASS/SSA file. Every writer of that external track (the subtitle
 * itself, AutoSync's retimed copy, the restore after it) goes through [prepare], so a running translation
 * stays on screen whichever of them writes last.
 */
internal object LibassExternalText {
    /** Turns the untranslated text into the text to draw, while an ASS translation runs. */
    @Volatile var transform: ((String) -> String)? = null

    /** The last untranslated text handed to libass, retimed or not. */
    @Volatile var base: String? = null
        private set

    fun prepare(text: String): ByteArray {
        base = text
        val shown = transform?.let { runCatching { it(text) }.getOrNull() } ?: text
        return shown.toByteArray(Charsets.UTF_8)
    }

    fun clear() {
        base = null
    }
}

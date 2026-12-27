package com.nuvio.tv.ui.screens.player

import android.content.Context
import com.nuvio.tv.R

/**
 * The error page's text for a failure without a card: Arc's own sentences stay, the player's code words go.
 * The full text stays in the player's state, for the report and the recovery steps.
 */
internal fun plainPlayerError(context: Context, raw: String): String = plainPlayerError(
    raw = raw,
    sentences = PLAIN_SENTENCES.map { context.getString(it, "") } + startupWatchdogMessages(context),
    exhausted = context.getString(R.string.player_stream_fallback_exhausted),
    generic = context.getString(R.string.player_error_plain),
)

internal fun plainPlayerError(raw: String, sentences: Collection<String>, exhausted: String, generic: String): String {
    val text = tidy(raw)
    val lead = tidy(exhausted)
    if (lead.isNotEmpty() && text.startsWith(lead)) {
        val rest = text.removePrefix(lead).trim()
        return if (rest.isEmpty()) text else lead + "\n\n" + plainPlayerError(rest, sentences, "", generic)
    }
    val kept = sentences.map(::tidy).filter { it.isNotEmpty() && it in text }.distinct().sortedBy(text::indexOf)
    return when {
        kept.isNotEmpty() -> kept.joinToString("\n\n")
        text.isEmpty() || CODE_WORDS.containsMatchIn(raw) -> generic
        else -> text
    }
}

private fun tidy(text: String): String = text.replace(CODE_TAG, "").replace(SPACES, " ").replace(" \n", "\n").trim()

private val PLAIN_SENTENCES = listOf(
    R.string.player_error_stream_expired,
    R.string.player_error_stream_removed,
    R.string.player_error_stream_rate_limited,
    R.string.player_error_stream_unavailable,
    R.string.player_error_stream_blocked,
    R.string.player_error_source_invalid_content,
    R.string.player_error_unsupported_format,
    R.string.player_error_usenet_missing_parts,
    R.string.player_error_usenet_damaged_parts,
    R.string.player_error_usenet_provider_login,
    R.string.player_error_usenet_provider_quota,
    R.string.player_error_usenet_empty_release,
)

/** "[ERROR_CODE_IO_BAD_HTTP_STATUS]", and the empty brackets of a sentence that was filled in without a code. */
private val CODE_TAG = Regex("\\[(?:[A-Z][A-Z0-9_]+|custom error code|invalid error code)?]")
private val SPACES = Regex("[ \\t]+")

private val CODE_WORDS = Regex(
    "\\bERROR_CODE_|\\[custom error code]|\\[invalid error code]|\\bHTTP \\d{3}\\b|\\b\\w+(?:Exception|Error)\\b:?|MediaCodec|libmpv|\\b0x[0-9a-fA-F]+\\b|recovery budget"
)

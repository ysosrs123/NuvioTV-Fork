package com.nuvio.tv.data.mapper

private val CHARACTER_CODE = Regex("&(?:#([0-9]{1,7})|#[xX]([0-9a-fA-F]{1,6})|([a-zA-Z]{2,6}));")

private val NAMED = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
    "hellip" to "\u2026", "ndash" to "\u2013", "mdash" to "\u2014",
    "lsquo" to "\u2018", "rsquo" to "\u2019", "ldquo" to "\u201C", "rdquo" to "\u201D"
)

/** Some add-ons send text written for a web page, such as "Tom &amp; Jerry". Codes it doesn't know stay as they are. */
internal fun String.plainCharacters(): String {
    if (indexOf('&') < 0) return this
    return CHARACTER_CODE.replace(this) { code ->
        val (decimal, hex, name) = code.destructured
        val number = decimal.toIntOrNull() ?: hex.toIntOrNull(16)
        (if (number != null) number.asCharacters() else NAMED[name.lowercase()]) ?: code.value
    }
}

private fun Int.asCharacters(): String? =
    takeIf { it >= 32 && Character.isValidCodePoint(it) && it !in 0xD800..0xDFFF }?.let { String(Character.toChars(it)) }

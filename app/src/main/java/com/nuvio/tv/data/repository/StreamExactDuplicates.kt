package com.nuvio.tv.data.repository

import com.nuvio.tv.domain.model.Stream

/**
 * A source that lists the same entry twice gets one row for it: the same server file, the same link with the
 * same text, or the same torrent file. Entries that differ in any of these stay apart.
 */
internal fun List<Stream>.withoutExactDuplicates(): List<Stream> {
    if (size < 2) return this
    val seen = HashSet<String>(size * 2)
    val kept = filter { stream -> stream.exactDuplicateKey()?.let(seen::add) ?: true }
    return if (kept.size == size) this else kept
}

internal fun Stream.exactDuplicateKey(): String? {
    serverTarget?.let { return "server|${it.key()}" }
    val text = "${name.orEmpty()}|${title.orEmpty()}|${description.orEmpty()}"
    url?.takeIf { it.isNotBlank() }?.let { return "url|$it|$text" }
    val hash = infoHash?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    val file = fileIdx?.toString() ?: behaviorHints?.filename?.let { "name:$it" } ?: return null
    return "hash|$hash|$file|$text"
}

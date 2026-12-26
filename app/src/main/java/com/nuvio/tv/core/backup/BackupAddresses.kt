package com.nuvio.tv.core.backup

/** Tells an address anyone may read from one that carries a key, such as a personal link. In doubt it is private. */
internal object BackupAddresses {
    private const val KEY_LENGTH = 16
    private const val LONG_SEGMENT = 40
    private val address = Regex("https?://[^\\s\"'<>\\\\]+", RegexOption.IGNORE_CASE)
    private val badgePicture = Regex("\"imageURL\"\\s*:\\s*\"[^\"]*\"")
    private val separators = Regex("[-_.~%=:,;]")
    private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)

    fun holdsPrivate(value: BackupValue): Boolean = when (value) {
        is BackupValue.Text -> holdsPrivate(value.value)
        is BackupValue.Texts -> value.value.any(::holdsPrivate)
        else -> false
    }

    fun holdsPrivate(text: String): Boolean =
        address.findAll(text.replace("\\/", "/").replace(badgePicture, "")).any { isPrivate(it.value) }

    private fun isPrivate(url: String): Boolean {
        val rest = url.substringAfter("://")
        if ('?' in rest || '#' in rest) return true
        val host = rest.substringBefore('/')
        if ('@' in host) return true
        return rest.substringAfter('/', "").split('/').any(::looksLikeKey)
    }

    private fun looksLikeKey(segment: String): Boolean =
        segment.length >= LONG_SEGMENT || uuid.containsMatchIn(segment) ||
            segment.split(separators).any { word ->
                word.length >= KEY_LENGTH && word.any(Char::isDigit) && word.any(Char::isLetter)
            }
}

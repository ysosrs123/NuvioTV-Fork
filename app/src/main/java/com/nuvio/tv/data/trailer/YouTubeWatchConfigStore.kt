package com.nuvio.tv.data.trailer

import java.io.File
import java.util.Properties

/**
 * Keeps the watch-page config (API key and visitor id) on disk so a new app start can skip the
 * watch-page request. Blocking file access: call it off the main thread.
 */
internal class YouTubeWatchConfigStore(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis
) {
    data class Entry(val apiKey: String, val visitorData: String?, val fetchedAt: Long)

    /** The saved entry, or null when there is none, it cannot be read, or it is older than [ttlMs]. */
    fun load(ttlMs: Long): Entry? {
        val entry = runCatching {
            if (!file.isFile) return null
            val props = Properties()
            file.inputStream().use(props::load)
            val apiKey = props.getProperty(KEY_API)?.takeIf { it.isNotBlank() } ?: return null
            val fetchedAt = props.getProperty(KEY_FETCHED_AT)?.toLongOrNull() ?: return null
            Entry(apiKey, props.getProperty(KEY_VISITOR)?.takeIf { it.isNotBlank() }, fetchedAt)
        }.getOrNull() ?: return null
        val age = now() - entry.fetchedAt
        if (age < 0 || age > ttlMs) {
            clear()
            return null
        }
        return entry
    }

    fun save(entry: Entry) {
        runCatching {
            val props = Properties()
            props.setProperty(KEY_API, entry.apiKey)
            entry.visitorData?.let { props.setProperty(KEY_VISITOR, it) }
            props.setProperty(KEY_FETCHED_AT, entry.fetchedAt.toString())
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.outputStream().use { props.store(it, null) }
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) tmp.delete()
            }
        }
    }

    fun clear() {
        runCatching { file.delete() }
    }

    private companion object {
        const val KEY_API = "apiKey"
        const val KEY_VISITOR = "visitorData"
        const val KEY_FETCHED_AT = "fetchedAt"
    }
}

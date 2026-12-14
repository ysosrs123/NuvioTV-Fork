package com.nuvio.tv.core.aitranslate

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.security.MessageDigest

/**
 * Translations kept on this box per title, episode and language, so a rewatch (or another release of the
 * same film) costs nothing. The oldest files go first once the folder passes [maxBytes].
 */
class TranslationMemoryStore(private val dir: File, private val maxBytes: Long = DEFAULT_MAX_BYTES) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun load(contentKey: String, languageCode: String): TranslationMemory {
        val file = fileFor(contentKey, languageCode)
        if (!file.isFile) return TranslationMemory()
        val root = runCatching { json.parseToJsonElement(file.readText()).jsonObject }.getOrNull() ?: return TranslationMemory()
        // Older files may hold lines on the wrong subtitle; the next save replaces them.
        if ((root["v"] as? JsonPrimitive)?.contentOrNull != FORMAT.toString()) return TranslationMemory()
        val lines = (root["lines"] as? JsonObject).orEmpty().mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
        }.toMap()
        file.setLastModified(System.currentTimeMillis())
        return TranslationMemory(lines)
    }

    fun save(contentKey: String, languageCode: String, memory: TranslationMemory) {
        val lines = memory.snapshot()
        if (lines.isEmpty()) return
        dir.mkdirs()
        val body = buildJsonObject {
            put("v", FORMAT)
            put("lines", buildJsonObject { lines.forEach { (key, value) -> put(key, value) } })
        }.toString()
        val file = fileFor(contentKey, languageCode)
        val temp = File(dir, file.name + ".tmp")
        temp.writeText(body)
        if (!temp.renameTo(file)) {
            file.delete()
            temp.renameTo(file)
        }
        if (!trimmed) {
            trimmed = true
            trim()
        }
    }

    /** The folder is tidied once per app run; one more film's file past the limit is harmless until then. */
    @Volatile
    private var trimmed = false

    internal fun trim() {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.sortedByDescending { it.lastModified() } ?: return
        var total = 0L
        for (file in files) {
            total += file.length()
            if (total > maxBytes) file.delete()
        }
    }

    internal fun fileFor(contentKey: String, languageCode: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest("$contentKey|$languageCode".toByteArray())
        return File(dir, digest.take(16).joinToString("") { "%02x".format(it) } + ".json")
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 50L * 1024 * 1024
        const val FORMAT = 2
    }
}

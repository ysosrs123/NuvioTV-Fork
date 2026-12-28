package com.nuvio.tv.livetv.ondemand

import com.google.gson.GsonBuilder
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import com.nuvio.tv.data.cache.LookupDisk
import com.nuvio.tv.data.cache.Record
import com.nuvio.tv.livetv.model.PlaylistSource
import java.net.URLEncoder
import java.time.LocalDate

/** Persist only parsed Xtream metadata. Never persist portal sessions or playable URLs. */
internal class VodInfoDiskCache(private val disk: LookupDisk) {
    private val gson = GsonBuilder().disableHtmlEscaping()
        .registerTypeAdapter(LocalDate::class.java, object : TypeAdapter<LocalDate>() {
            override fun write(out: JsonWriter, value: LocalDate) { out.value(value.toString()) }
            override fun read(input: JsonReader): LocalDate = LocalDate.parse(input.nextString())
        }.nullSafe()).create()

    fun save(key: String, info: VodInfo, source: PlaylistSource, expires: Long) {
        if (source.isStalker || info.episodes.size > 3000) return
        try {
            val metadata = info.copy(episodes = info.episodes.map { it.copy(url = "") })
            val json = gson.toJson(metadata)
            // Some providers embed credentials in image paths as well.
            for (secret in listOf(source.xtreamUsername.trim(), source.xtreamPassword.trim())) {
                if (secret.isNotEmpty() && (json.contains(secret) ||
                        json.contains(URLEncoder.encode(secret, "UTF-8")) ||
                        json.contains(gson.toJson(secret).removeSurrounding("\"")))) return
            }
            disk.write("xtream:$key", json, expires)
        } catch (_: Exception) { /* A cache miss is safe. */ }
    }

    fun read(key: String, url: (VodEpisode) -> String): Record<VodInfo>? {
        val record = disk.read("xtream:$key", System.currentTimeMillis()) ?: return null
        return try {
            val info = gson.fromJson(record.value, VodInfo::class.java)
            Record(info.copy(episodes = info.episodes.map { it.copy(url = url(it)) }), record.expires)
        } catch (_: Exception) { null }
    }
}

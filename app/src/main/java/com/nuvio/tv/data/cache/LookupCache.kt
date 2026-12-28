package com.nuvio.tv.data.cache

import android.content.Context
import coil3.disk.DiskCache
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import okio.Path.Companion.toOkioPath
import java.io.File
import java.lang.reflect.Type
import java.util.zip.CRC32
import javax.inject.Inject
import javax.inject.Singleton

/** Only reproducible metadata goes here. Never store credentials, sync queues or history.
 * Uses Coil's journal, atomic edits and hashed filenames, separate from image eviction.
 * All disk operations must run on a worker thread.
 */
@Singleton
class LookupDisk internal constructor(directory: File) {
    @Inject constructor(@ApplicationContext context: Context) : this(context.cacheDir.resolve("lookups_v1"))

    internal val cache by lazy {
        DiskCache.Builder().directory(directory.toOkioPath()).maxSizeBytes(48L * 1024 * 1024).build()
    }

    internal fun read(key: String, now: Long): Record<String>? = try {
        cache.openSnapshot(key)?.use { snapshot ->
            val file = snapshot.data.toFile()
            if (file.length() !in 17L..(MAX_BYTES + 16L)) return null
            file.inputStream().buffered().use { stream ->
                val input = java.io.DataInputStream(stream)
                val expires = input.readLong()
                if (expires <= now) return null
                val checksum = input.readLong()
                val bytes = input.readBytes()
                if (CRC32().apply { update(bytes) }.value != checksum) return null
                Record(String(bytes, Charsets.UTF_8), expires)
            }
        }
    } catch (_: Exception) { null }

    internal fun write(key: String, json: String, expires: Long) {
        if (json.length > MAX_BYTES) return
        val bytes = json.toByteArray()
        if (bytes.size > MAX_BYTES) return
        try {
            val edit = cache.openEditor(key) ?: return
            try {
                java.io.DataOutputStream(edit.data.toFile().outputStream().buffered()).use {
                    it.writeLong(expires)
                    it.writeLong(CRC32().apply { update(bytes) }.value)
                    it.write(bytes)
                }
                edit.commit()
            } catch (error: Exception) {
                edit.abort()
            }
        } catch (_: Exception) {
            // Full or unavailable storage must never turn a successful lookup into a failure.
        }
    }

    private companion object { const val MAX_BYTES = 1024 * 1024 }
}

internal data class Record<V>(val value: V, val expires: Long)

internal inline fun <reified V : Any> LookupDisk?.lookup(
    namespace: String,
    capacity: Int,
    ttl: Long = 12 * 60 * 60_000L,
    noinline now: () -> Long = System::currentTimeMillis,
    noinline weight: (V) -> Int = { 1 }
) = LookupCache<V>(this, namespace, capacity, ttl, now, weight, object : TypeToken<V>() {}.type)

/** Admission is independent of persistence. A large show can bypass RAM and still hit disk. */
internal class LookupCache<V : Any>(
    private val disk: LookupDisk?,
    private val namespace: String,
    private val capacity: Int,
    private val ttl: Long,
    private val now: () -> Long,
    private val weight: (V) -> Int,
    private val type: Type
) {
    private val hot = LinkedHashMap<String, Record<V>>(16, 0.75f, true)
    private var size = 0

    fun peek(key: String): V? = synchronized(hot) {
        hot[key]?.takeIf { it.expires > now() }?.value
    }

    fun findHot(prefix: String): V? = synchronized(hot) {
        val time = now()
        hot.entries.lastOrNull { it.key.startsWith(prefix) && it.value.expires > time }?.value?.value
    }

    suspend fun load(key: String): V? {
        peek(key)?.let { return it }
        if (disk == null) return null
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { get(key) }
    }

    suspend fun save(key: String, value: V) {
        if (disk == null) set(key, value)
        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { set(key, value) }
    }

    operator fun get(key: String): V? {
        peek(key)?.let { return it }
        val record = disk?.read("$namespace:$key", now()) ?: return null
        val value = try { gson.fromJson<V>(record.value, type) } catch (_: Exception) { null } ?: return null
        return synchronized(hot) {
            peek(key) ?: value.also { admit(key, Record(it, record.expires)) }
        }
    }

    operator fun set(key: String, value: V) {
        val record = Record(value, now() + ttl)
        synchronized(hot) { admit(key, record) }
        if (disk != null) {
            val json = try { gson.toJson(value, type) } catch (_: Exception) { return }
            disk.write("$namespace:$key", json, record.expires)
        }
    }

    private fun admit(key: String, record: Record<V>) {
        hot.remove(key)?.let { size -= weight(it.value).coerceAtLeast(1) }
        val cost = weight(record.value).coerceAtLeast(1)
        if (cost > capacity) return
        hot[key] = record
        size += cost
        val iterator = hot.values.iterator()
        while (size > capacity) {
            size -= weight(iterator.next().value).coerceAtLeast(1)
            iterator.remove()
        }
    }

    private companion object {
        val gson = GsonBuilder().create()
    }
}

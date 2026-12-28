package com.nuvio.tv.livetv.sports

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** The ordinary guide clock drives refreshes only while an eligible source and visible lookup are active. */
internal suspend fun collectMappingUpdates(eligible: Flow<Boolean>, lookupAllowed: StateFlow<Boolean>,
    guideTick: StateFlow<Long>, clear: () -> Unit, refresh: suspend () -> Unit) {
    eligible.collectLatest { configured ->
        if (!configured) clear() else lookupAllowed.collectLatest { allowed ->
            if (allowed) guideTick.collect { refresh() }
        }
    }
}

/** Only public sports metadata. Neither the HTTP client nor its disk cache receives a playlist. */
internal class SportsMappingFeed(
    directory: File,
    endpoint: HttpUrl = "https://free.austreams.online/sports/".toHttpUrl(),
    private val clock: () -> Long = System::currentTimeMillis
) {
    val requests = java.util.concurrent.atomic.AtomicInteger()
    val decodes = java.util.concurrent.atomic.AtomicInteger()
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(5, TimeUnit.SECONDS).build()
    private val base = Resource(directory, endpoint, "base.bin", 10 * MAPPING_MINUTE, MappingBase::at, ::parseMappingBase)
    private val live = Resource(directory, endpoint, "live.bin", 5 * MAPPING_MINUTE, MappingAvailability::at) { doc ->
        MappingAvailability(doc.seconds("at"), doc.seconds("base"),
            doc.getValue("dn").jsonArray.mapNotNull { it.jsonPrimitive.longOrNull }.toSet())
    }

    fun cachedBase() = base.restore()
    suspend fun base(): MappingBase? {
        val cached = base.restore() ?: return base.refresh()
        // The small availability feed names the catalogue it belongs to. A missing event in
        // that feed alone is never evidence of a final score.
        val index = if (cached.hasLiveEvents && cached.fresh(clock())) {
            live.refresh(maxAge = MAPPING_MINUTE)
        } else live.restore()
        val announced = index?.base?.takeIf { it <= index.at && it <= clock() + 2 * MAPPING_MINUTE } ?: 0L
        return base.refresh(minimumAt = announced)
    }

    suspend fun availability() = live.refresh(minimumAt = base.restore()?.at ?: 0L)

    private inner class Resource<T : Any>(dir: File, root: HttpUrl, name: String, val interval: Long,
        val timestamp: (T) -> Long, val parse: (JsonObject) -> T) {
        val url = root.newBuilder().addPathSegment(name).build()
        val file = File(dir, "mapping-" + name)
        val gate = Mutex()
        private var restored = false
        private var data: T? = null
        private var etag = ""
        private var validatedAt = 0L
        private var retryAt = 0L
        private var failures = 0

        @Synchronized fun restore(): T? {
            if (restored) return data
            restored = true
            if (file.isFile && file.length() <= WIRE_LIMIT + 8192) runCatching {
                DataInputStream(file.inputStream().buffered()).use { input ->
                    val tag = input.readUTF()
                    val checked = input.readLong()
                    data = decode(bounded(input, WIRE_LIMIT))
                    etag = tag
                    val validated = maxOf(checked, file.lastModified().takeIf { it <= clock() } ?: 0)
                    if (validated <= clock()) validatedAt = validated
                }
            }
            return data
        }

        private fun decode(bytes: ByteArray): T = GZIPInputStream(ByteArrayInputStream(bytes)).use {
            val document = Json.parseToJsonElement(bounded(it, 4 * WIRE_LIMIT).decodeToString()).jsonObject
            require(clock() - document.seconds("at") in -120_000L..7_200_000L)
            decodes.incrementAndGet()
            parse(document)
        }

        suspend fun refresh(minimumAt: Long = 0L, maxAge: Long = interval): T? = gate.withLock {
            val cached = restore()
            val now = clock()
            val previousAt = cached?.let(timestamp) ?: 0L
            // A newer generation bypasses the ordinary TTL, never failure backoff. A CDN
            // still serving the old generation must not extend its lifetime by another TTL.
            if (now < retryAt || (failures == 0 && cached != null && previousAt >= minimumAt &&
                    now - validatedAt in 0 until maxAge)) return@withLock cached
            try {
                val request = Request.Builder().url(url).header("User-Agent", "okhttp/5.3.2")
                    .header("Accept-Encoding", "identity").apply {
                        if (data != null && etag.isNotEmpty()) header("If-None-Match", etag)
                    }.build()
                requests.incrementAndGet()
                client.newCall(request).consumeSportsResponse { response ->
                    if (response.code == 304) {
                        require(cached != null && previousAt >= minimumAt)
                        file.setLastModified(now)
                    }
                    else {
                        require(response.code == 200)
                        val body = requireNotNull(response.body)
                        require(body.contentLength() <= WIRE_LIMIT)
                        val bytes = bounded(body.byteStream(), WIRE_LIMIT)
                        val parsed = decode(bytes)
                        require(timestamp(parsed) >= maxOf(previousAt, minimumAt))
                        val tag = response.header("ETag").orEmpty().take(2048)
                        file.parentFile?.mkdirs()
                        val temp = File(file.path + ".tmp")
                        DataOutputStream(temp.outputStream().buffered()).use {
                            it.writeUTF(tag)
                            it.writeLong(now)
                            it.write(bytes)
                        }
                        check(temp.renameTo(file))
                        data = parsed
                        etag = tag
                    }
                }
                failures = 0
                validatedAt = now
                retryAt = 0L
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                retryAt = now + minOf(15L, 1L shl failures) * MAPPING_MINUTE
                failures = minOf(4, failures + 1)
            }
            data
        }
    }

    companion object {
        private const val WIRE_LIMIT = 4 * 1024 * 1024
        private fun bounded(input: InputStream, limit: Int): ByteArray {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) return output.toByteArray()
                require(output.size() + n <= limit)
                output.write(buffer, 0, n)
            }
        }
    }
}

internal data class MappingAvailability(val at: Long, val base: Long, val down: Set<Long>)
internal fun JsonObject.seconds(field: String): Long = get(field)?.jsonPrimitive?.longOrNull
    ?.takeIf { it in 1..4102444800L }?.times(1000L) ?: 0L

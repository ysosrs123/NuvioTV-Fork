package com.nuvio.tv.core.streamrules

import android.content.Context
import com.nuvio.tv.core.network.ArcHttpDispatchers.withSharedDispatcher
import com.nuvio.tv.core.network.IPv4FirstDns
import com.nuvio.tv.core.network.NoDelaySocketFactory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.Cache
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/** SeaDex's public list of the best anime releases (seadex.moe), asked for one title by its AniList id. */
@Singleton
class SeaDexClient internal constructor(private val http: OkHttpClient, private val baseUrl: String) {
    @Inject constructor(@Named("seadex") http: OkHttpClient) : this(http, "https://seadex.moe")

    /** [best] is null when SeaDex lists nothing usable for the title. */
    class Answer(val best: BestReleases?)

    /** Null when SeaDex couldn't be reached or didn't answer properly. */
    suspend fun bestFor(anilistId: Long): Answer? = withContext(Dispatchers.IO) {
        try {
            val url = "$baseUrl/api/collections/entries/records".toHttpUrl().newBuilder()
                .addQueryParameter("filter", "alID=$anilistId")
                .addQueryParameter("perPage", "1")
                .addQueryParameter("skipTotal", "1")
                .addQueryParameter("expand", "trs")
                .addQueryParameter("fields", FIELDS)
                .build()
            http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val source = response.body?.source() ?: return@use null
                if (source.request(MAX_BODY_BYTES + 1)) return@use null
                SeaDexParser.parse(source.readUtf8())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private companion object {
        const val MAX_BODY_BYTES = 4L * 1024 * 1024
        const val FIELDS = "alID,expand.trs.releaseGroup,expand.trs.isBest,expand.trs.tags,expand.trs.infoHash,expand.trs.files"
    }
}

internal object SeaDexParser {
    private val HASH = Regex("[0-9a-f]{40}")
    private val RESOLUTION = Regex("(?<![0-9])(2160|1080|720|576|480)p|[0-9]{3,4}x(2160|1080|720|576|480)(?![0-9])")
    private val DISC = Regex("(^|[^a-z0-9])(blu-?ray|bdrip|bd)([^a-z0-9]|$)")
    private val WEB = Regex("(^|[^a-z0-9])(web|web-?dl|web-?rip)([^a-z0-9]|$)")

    /** Players on a TV can't deband or apply patches, and 4:4:4 video has no hardware decoder there. */
    private val UNFIT_TAGS = setOf("YUV444P", "Deband Required", "Patch Required")
    private const val NO_GROUP = "nogrp"

    fun parse(body: String): SeaDexClient.Answer? {
        val items = (Json.parseToJsonElement(body) as? JsonObject)?.get("items") as? JsonArray ?: return null
        val torrents = ((items.firstOrNull() as? JsonObject)?.get("expand") as? JsonObject)?.get("trs") as? JsonArray
        val names = LinkedHashMap<String, BestRelease>()
        val listed = torrents.orEmpty().filterIsInstance<JsonObject>()
            .sortedByDescending { (it["isBest"] as? JsonPrimitive)?.booleanOrNull == true }
        val releases = listed.mapNotNull { torrent ->
            val best = (torrent["isBest"] as? JsonPrimitive)?.booleanOrNull == true
            val tags = (torrent["tags"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            if (tags.any { it in UNFIT_TAGS }) return@mapNotNull null
            val files = (torrent["files"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.text("name") }
            val release = BestRelease(
                group = torrent.text("releaseGroup")?.let(BestReleases::groupKey)?.takeIf { it != NO_GROUP && "Incomplete" !in tags },
                infoHash = torrent.text("infoHash")?.lowercase()?.takeIf(HASH::matches),
                resolution = files.firstNotNullOfOrNull(::resolutionOf),
                source = files.map(::sourceOf).firstOrNull { it != SourceType.UNKNOWN } ?: SourceType.UNKNOWN,
                needs = when {
                    "Dolby Vision" in tags -> setOf(HdrFormat.DV_ONLY, HdrFormat.DV_HDR10)
                    "HDR" in tags -> HdrFormat.entries.toSet()
                    else -> emptySet()
                },
                alternative = !best
            )
            files.forEach { name -> BestReleases.fileKey(name)?.let { names.putIfAbsent(it, release) } }
            release
        }.distinct()
        return SeaDexClient.Answer(releases.takeIf { it.isNotEmpty() }?.let { BestReleases(it, names) })
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun resolutionOf(name: String): Int? =
        RESOLUTION.find(name.lowercase())?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toIntOrNull()

    private fun sourceOf(name: String): SourceType {
        val text = name.lowercase()
        return when {
            text.contains("remux") -> SourceType.REMUX
            DISC.containsMatchIn(text) -> SourceType.BLURAY
            WEB.containsMatchIn(text) -> SourceType.WEB_DL
            else -> SourceType.UNKNOWN
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
object SeaDexModule {
    private const val TIMEOUT_SECONDS = 4L
    private const val KEEP_SECONDS = 3 * 24 * 60 * 60

    /** Its own client: no language, version or account header goes out, and answers stay on disk for three days. */
    @Provides
    @Singleton
    @Named("seadex")
    fun provideSeaDexHttpClient(@ApplicationContext context: Context): OkHttpClient = OkHttpClient.Builder()
        .dns(IPv4FirstDns())
        .socketFactory(NoDelaySocketFactory)
        .withSharedDispatcher()
        .cache(Cache(File(context.cacheDir, "http_cache_seadex"), 4L * 1024 * 1024))
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            if (!response.isSuccessful) response
            else response.newBuilder().removeHeader("Pragma").header("Cache-Control", "max-age=$KEEP_SECONDS").build()
        }
        .build()
}

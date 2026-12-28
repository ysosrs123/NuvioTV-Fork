package com.nuvio.tv.livetv.data

import android.util.Xml
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.dto.LiveCatalogChannelDto
import com.nuvio.tv.data.remote.dto.LiveCatalogResponseDto
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.PlaylistSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.xmlpull.v1.XmlSerializer
import retrofit2.Response
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset.UTC
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AddonLiveChannels @Inject constructor(
    private val addons: AddonRepository,
    private val api: AddonApi,
    private val preferences: LiveTvPreferences
) {
    data class Catalog(val addon: Addon, val descriptor: CatalogDescriptor) {
        val title = "${addon.displayName} · ${descriptor.name}"
        val hasGuide = addon.behaviorHints?.epgProvider == true && descriptor.supports("date")

        internal val installKey: String by lazy { fingerprint(addon.baseUrl) }

        internal fun sameList(source: PlaylistSource) = addon.id == source.addonId &&
            descriptor.apiType == source.addonCatalogType && descriptor.id == source.addonCatalogId
    }

    suspend fun catalogs(): List<Catalog> = channelCatalogs(addons.awaitInstalledAddons())

    private suspend fun catalog(source: PlaylistSource): Catalog {
        val installed = addons.awaitInstalledAddons(setOf(source.addonId)).filter { it.id == source.addonId }
        val original = installed.firstOrNull { fingerprint(it.baseUrl) == source.addonInstallKey }
        val candidates = channelCatalogs(original?.let(::listOf) ?: installed).filter { it.sameList(source) }
        return candidates.singleOrNull()
            ?: throw IOException("Check that the add-on for ${source.name} is enabled and still offers this channel list.")
    }

    internal suspend fun writePlaylist(source: PlaylistSource, out: Appendable): Catalog {
        val catalog = catalog(source)
        val descriptor = catalog.descriptor
        val genres = descriptor.genreOptions()
        val today = Instant.now().atOffset(UTC).toLocalDate().toString()
        val seen = HashSet<Pair<String, String>>()
        out.appendLine("#EXTM3U")

        suspend fun read(date: String?) {
            for (genre in genres.ifEmpty { listOf(null) }) {
                val filters = buildList {
                    if (date != null) add("date" to date)
                    if (genre != null) add("genre" to genre)
                }
                readPages(catalog, filters) { page ->
                    for (item in page) {
                        if (seen.size >= MAX_CHANNELS) break
                        val id = item.id?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                        val title = item.name?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                        val type = item.type?.trim()?.takeIf { it.lowercase(Locale.ROOT) in channelTypes } ?: descriptor.apiType
                        val ref = reference(type, id)
                        if (!seen.add(type to id)) continue
                        val group = genre ?: item.genres?.firstOrNull()?.takeIf { it.isNotBlank() } ?: descriptor.name
                        val logo = item.logo?.toHttpUrlOrNull() ?: item.poster?.toHttpUrlOrNull()
                        // Keep the original ID for XMLTV matching and the URL for stable playback identity.
                        out.append("#EXTINF:-1 tvg-id=\"").append(attribute(id)).append('"')
                        out.append(" group-title=\"").append(attribute(group)).append('"')
                        if (logo != null) out.append(" tvg-logo=\"").append(attribute(logo.toString())).append('"')
                        out.append(',').appendLine(singleLine(title)).appendLine(ref)
                    }
                    seen.size < MAX_CHANNELS
                }
                if (seen.size >= MAX_CHANNELS) break
            }
        }

        val datedOnly = descriptor.requires("date")
        if (!datedOnly) {
            try {
                read(null)
            } catch (e: IOException) {
                if (seen.isNotEmpty() || !catalog.hasGuide) throw e
            }
        }
        if (seen.isEmpty() && catalog.hasGuide) read(today)
        if (seen.isEmpty()) throw IOException("The add-on returned no channels for ${source.name}.")
        return catalog
    }

    internal suspend fun writeGuide(
        source: PlaylistSource,
        channels: List<LiveChannel>,
        fromMs: Long,
        toMs: Long,
        output: OutputStream
    ) {
        val catalog = catalog(source)
        if (!catalog.hasGuide) throw IOException("This add-on no longer provides a guide for ${source.name}.")
        val channelsById = channels.filter { it.sourceId == source.id && it.tvgId != null }.associateBy { it.tvgId!! }
        val xml = Xml.newSerializer()
        xml.setOutput(output, "UTF-8")
        xml.startDocument("UTF-8", true)
        xml.startTag(null, "tv")
        for ((id, channel) in channelsById) {
            xml.startTag(null, "channel").attribute(null, "id", id)
            xml.textElement("display-name", channel.name)
            xml.icon(channel.logo)
            xml.endTag(null, "channel")
        }

        val now = Instant.now().atOffset(UTC).toLocalDate()
        val start = maxOf(now.minusDays(1), Instant.ofEpochMilli(fromMs).atOffset(UTC).toLocalDate())
        val end = Instant.ofEpochMilli(toMs).atOffset(UTC).toLocalDate()
        val genres = if (catalog.descriptor.requires("genre")) catalog.descriptor.genreOptions() else emptyList()
        // Only programmes that cross midnight can appear in two daily responses.
        val continuing = HashMap<Pair<String, Long>, Long>()
        var date = start
        var emptyDays = 0
        while (date <= end && date < start.plusDays(MAX_GUIDE_DAYS)) {
            val dayStart = date.atStartOfDay().toInstant(UTC).toEpochMilli()
            val nextDay = date.plusDays(1)
            val dayEnd = nextDay.atStartOfDay().toInstant(UTC).toEpochMilli()
            continuing.values.removeAll { it <= dayStart }
            val writtenChannels = HashSet<String>()
            var programmes = 0
            for (genre in genres.ifEmpty { listOf(null) }) {
                val filters = listOf("date" to date.toString()) + listOfNotNull(genre?.let { "genre" to it })
                readPages(catalog, filters) { page ->
                    for (item in page) {
                        val id = item.id?.trim()?.let { attribute(it) }?.takeIf { it in channelsById } ?: continue
                        if (item.videos.isNullOrEmpty() || !writtenChannels.add(id)) continue
                        for (video in item.videos.orEmpty().filterNotNull()) {
                            val begins = timestamp(video.startTime) ?: continue
                            val ends = timestamp(video.endTime) ?: continue
                            val title = video.title?.takeIf { it.isNotBlank() } ?: continue
                            if (ends <= begins || ends <= maxOf(fromMs, dayStart) || begins >= minOf(toMs, dayEnd)) continue
                            if (begins < dayStart && (id to begins) in continuing) continue
                            if (ends > dayEnd) continuing[id to begins] = ends
                            xml.startTag(null, "programme").attribute(null, "channel", id)
                                .attribute(null, "start", xmlTime.format(Instant.ofEpochMilli(begins)))
                                .attribute(null, "stop", xmlTime.format(Instant.ofEpochMilli(ends)))
                            xml.textElement("title", title)
                            xml.textElement("desc", video.overview?.takeIf { it.isNotBlank() } ?: video.description)
                            xml.textElement("category", video.genres?.firstOrNull())
                            xml.icon(video.thumbnail?.toHttpUrlOrNull()?.toString())
                            xml.endTag(null, "programme")
                            programmes++
                        }
                    }
                    true
                }
            }
            emptyDays = if (date > now && programmes == 0) emptyDays + 1 else 0
            if (emptyDays >= 2) break
            date = nextDay
        }
        xml.endTag(null, "tv")
        xml.endDocument()
    }

    /** Resolve against the installed manifest so channel references survive URL and token changes. */
    suspend fun resolve(channel: LiveChannel, attempt: Int = 0): LiveChannel {
        if (!isReference(channel.url)) return channel
        val source = preferences.playlists.first().firstOrNull { it.id == channel.sourceId && it.isAddon && it.liveEnabled }
            ?: throw IOException("This add-on playlist is unavailable.")
        val catalog = catalog(source)
        val parts = channel.url.replaceFirst(REFERENCE_PREFIX, "https://").toHttpUrlOrNull()?.pathSegments
        if (parts?.size != 2) throw IOException("Update the add-on playlist to repair this channel.")
        val url = endpoint(catalog.addon.baseUrl, "stream", parts[0], parts[1])
        val response = request { api.getStreams(url) }
        val links = response.streams.orEmpty().mapNotNull { stream ->
            val raw = stream.url?.trim() ?: return@mapNotNull null
            val streamUrl = raw.substringBefore('|').trim().toHttpUrlOrNull() ?: return@mapNotNull null
            val info = listOfNotNull(stream.name, stream.title, stream.description).joinToString(" ")
            if (promotion.containsMatchIn(info)) return@mapNotNull null
            val headers = LinkedHashMap<String, String>()
            runCatching { M3uParser.readUrlHeaders(raw.substringAfter('|', ""), headers) }
            stream.behaviorHints?.proxyHeaders?.request.orEmpty().forEach { (key, value) ->
                headers[M3uParser.normalizeHeader(key)] = value
            }
            val safeHeaders = headers
                .filter { (key, value) -> key.isNotBlank() && key.all { it in '!'..'~' && it != ':' } &&
                    value.isNotBlank() && value.all { it == '\t' || it in ' '..'~' } }
            channel.copy(url = streamUrl.toString(), headers = channel.headers + safeHeaders)
        }.distinctBy { it.url to it.headers }
        if (links.isEmpty()) throw IOException("The add-on has no playable stream for ${channel.name} right now.")
        return links[Math.floorMod(attempt, links.size)]
    }

    private suspend fun readPages(
        catalog: Catalog,
        filters: List<Pair<String, String>>,
        consume: (List<LiveCatalogChannelDto>) -> Boolean
    ) {
        val descriptor = catalog.descriptor
        val limit = if (filters.any { it.first == "date" }) 1000 else 2000
        var skip = 0
        val seen = HashSet<Pair<String?, String?>>()
        repeat(MAX_PAGES) {
            val extras = buildList {
                addAll(filters)
                if (skip > 0 || descriptor.requires("skip") || descriptor.supports("limit")) add("skip" to skip.toString())
                if (descriptor.supports("limit")) add("limit" to limit.toString())
            }
            val url = endpoint(catalog.addon.baseUrl, "catalog", descriptor.apiType, descriptor.id, extras)
            val response = try {
                request { api.getLiveCatalog(url) }
            } catch (e: AddonHttpError) {
                // Older catalogs sometimes return a 4xx for a skip extra they never advertised.
                if (skip > 0 && !descriptor.supports("skip") && e.code in setOf(400, 404, 501)) return
                throw e
            }
            val page = response.metasDetailed?.takeIf { it.isNotEmpty() } ?: response.metas.orEmpty()
            val fresh = page.filterNotNull().filter { !it.id.isNullOrBlank() && seen.add(it.type to it.id) }
            if (fresh.isEmpty() || !consume(fresh)) return
            skip += page.size
            if (skip >= MAX_CHANNELS) return
            if (!descriptor.supports("skip") && !descriptor.supports("limit") &&
                descriptor.pageSize?.let { page.size < it } == true) return
            currentCoroutineContext().ensureActive()
        }
    }

    private suspend fun <T> request(call: suspend () -> Response<T>): T {
        val response = try {
            val first = call()
            if (first.code() == 429) {
                first.errorBody()?.close()
                delay((first.headers()["Retry-After"]?.toLongOrNull() ?: 60).coerceIn(1, 60) * 1000)
                call()
            } else first
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw IOException("The add-on did not return a readable response. Check that it is running and try again.")
        }
        response.errorBody()?.close()
        if (!response.isSuccessful) throw AddonHttpError(response.code())
        return response.body() ?: throw IOException("The add-on returned an empty response.")
    }

    private class AddonHttpError(val code: Int) : IOException("The add-on returned HTTP $code.")

    companion object {
        private const val REFERENCE_PREFIX = "reseq-addon://"
        internal const val GUIDE_PREFIX = "reseq-addon-epg://"
        private const val MAX_CHANNELS = 30_000
        private const val MAX_PAGES = 150
        private const val MAX_GUIDE_DAYS = 9L
        private val channelTypes = setOf("tv", "channel", "channels", "live")
        private val unsupportedList = Regex("""\b(live now|upcoming|highlights?|replays?|recaps?|catch.?up|vod|movies?|series)\b""")
        private val promotion = Regex("""\b(donate|donation|support us|buy me a coffee|patreon|ko-fi)\b""", RegexOption.IGNORE_CASE)
        private val xmlTime = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z", Locale.ROOT).withZone(UTC)

        private fun fingerprint(url: String) =
            MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8)).toHexString()

        internal fun availableCatalogs(catalogs: List<Catalog>, playlists: List<PlaylistSource>): List<Catalog> =
            catalogs.filter { catalog ->
                playlists.none { source ->
                    catalog.sameList(source) && (source.addonInstallKey == catalog.installKey ||
                        catalogs.count { it.sameList(source) } == 1)
                }
            }

        internal fun channelCatalogs(addons: List<Addon>): List<Catalog> = addons.filter { it.enabled }.flatMap { addon ->
            addon.catalogs.mapNotNull { descriptor ->
                val catalog = Catalog(addon, descriptor)
                val knownExtras = setOf("genre", "skip", "limit") + if (catalog.hasGuide) setOf("date") else emptySet()
                val required = descriptor.extra.filter { it.isRequired }.map { it.name } + descriptor.extraRequired
                val names = "${descriptor.id} ${descriptor.name}".lowercase(Locale.ROOT).replace('-', ' ').replace('_', ' ')
                catalog.takeIf {
                    descriptor.apiType.lowercase(Locale.ROOT) in channelTypes &&
                        !unsupportedList.containsMatchIn(names) &&
                        required.all { it.lowercase(Locale.ROOT) in knownExtras } &&
                        (!descriptor.requires("genre") || descriptor.genreOptions().isNotEmpty())
                }
            }
        }

        private fun CatalogDescriptor.supports(name: String) =
            extra.any { it.name == name } || extraSupported.any { it.equals(name, true) } || requires(name)

        private fun CatalogDescriptor.requires(name: String) =
            extra.any { it.name == name && it.isRequired } || extraRequired.any { it.equals(name, true) }

        private fun CatalogDescriptor.genreOptions(): List<String> {
            val options = extra.firstOrNull { it.name == "genre" }?.options ?: genres.takeIf { supports("genre") }.orEmpty()
            return options.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        }

        fun isReference(url: String): Boolean = url.startsWith(REFERENCE_PREFIX)

        internal fun reference(type: String, id: String): String =
            "https://channel.invalid/".toHttpUrl().newBuilder().addPathSegment(type).addPathSegment(id).build()
                .toString().replaceFirst("https://", REFERENCE_PREFIX)

        internal fun endpoint(
            baseUrl: String, resource: String, type: String, id: String, extras: List<Pair<String, String>> = emptyList()
        ): String {
            val base = baseUrl.trim().toHttpUrlOrNull() ?: throw IOException("The add-on address is invalid.")
            val builder = base.newBuilder()
            if (base.pathSegments.last().isEmpty() || base.pathSegments.last().equals("manifest.json", true)) {
                builder.removePathSegment(base.pathSegments.lastIndex)
            }
            builder.addPathSegment(resource).addPathSegment(type)
            if (extras.isEmpty()) builder.addPathSegment("$id.json")
            else {
                builder.addPathSegment(id)
                builder.addEncodedPathSegment(extras.joinToString("&") { (key, value) ->
                    "$key=" + java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")
                } + ".json")
            }
            return builder.fragment(null).build().toString()
        }

        private fun timestamp(raw: String?): Long? {
            if (raw.isNullOrBlank()) return null
            raw.toLongOrNull()?.let { return if (it < 100_000_000_000L) it * 1000 else it }
            return runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
                ?: runCatching { java.time.LocalDateTime.parse(raw).toInstant(UTC).toEpochMilli() }.getOrNull()
        }

        private fun singleLine(value: String) = value.replace('\r', ' ').replace('\n', ' ')
        private fun attribute(value: String) = singleLine(value).replace('"', '\'')

        private fun XmlSerializer.textElement(name: String, value: String?) {
            if (!value.isNullOrBlank()) startTag(null, name).text(value).endTag(null, name)
        }

        private fun XmlSerializer.icon(url: String?) {
            if (!url.isNullOrBlank()) startTag(null, "icon").attribute(null, "src", url).endTag(null, "icon")
        }
    }
}

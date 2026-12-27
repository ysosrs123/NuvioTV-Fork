package com.nuvio.tv.core.scout.ask

import com.nuvio.tv.domain.model.ScoreSource
import android.content.Context
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.aitranslate.AiSubtitleService
import com.nuvio.tv.core.aitranslate.TranslateConnectors
import com.nuvio.tv.core.aitranslate.TranslateMeter
import com.nuvio.tv.core.aitranslate.TranslateModels
import com.nuvio.tv.core.poster.CustomPosterScreen
import com.nuvio.tv.core.scout.ScoutArtwork
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.tmdb.TmdbCollectionSourceResolver
import com.nuvio.tv.core.tmdb.TmdbImageSizes
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.repository.WatchProgressRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

private const val LOOKUPS_AT_ONCE = 6
private const val MAX_BUSY_TRIES = 4
private const val BACKOFF_MS = 1_000L
private const val JITTER_MS = 500L
private const val RETRY_BUDGET_MS = 40_000L
private const val MODEL_RECHECK_MS = 7L * 24 * 60 * 60 * 1000
private const val QUESTION_MODEL_REST_MS = 60L * 60 * 1000
private const val MAX_RESPONSE_BYTES = 512L * 1024

interface AskTransport {
    /** Throws IOException when the service cannot be reached. */
    suspend fun send(request: AskHttpRequest): AskHttpResponse
}

/** Its own client: no logging interceptor, and no redirects, so a key header never follows one. */
@Singleton
class OkHttpAskTransport @Inject constructor() : AskTransport {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    override suspend fun send(request: AskHttpRequest): AskHttpResponse = runInterruptible(Dispatchers.IO) {
        val builder = Request.Builder()
        try {
            builder.url(request.url)
            request.headers.forEach { (name, value) -> builder.header(name, value) }
        } catch (_: IllegalArgumentException) {
            throw IOException("Bad request settings")
        }
        request.body?.let { builder.post(it.toRequestBody("application/json".toMediaType())) }
        client.newCall(builder.build()).execute().use { response ->
            val source = response.body.source()
            source.request(MAX_RESPONSE_BYTES)
            AskHttpResponse(response.code, source.buffer.clone().readUtf8())
        }
    }
}

data class AskItem(val meta: MetaPreview, val reason: String, val seen: Boolean = false, val watched: Boolean = false)

sealed interface AskSummaryOutcome {
    data class Written(val text: String) : AskSummaryOutcome
    data class Failed(val failure: AskFailure) : AskSummaryOutcome
}

sealed interface AskOutcome {
    data class Answer(val rowName: String, val items: List<AskItem>, val held: List<AskItem> = emptyList()) : AskOutcome
    data class Failed(val failure: AskFailure) : AskOutcome
}

interface AskTitleLookup {
    suspend fun lookup(pick: AskPick): MetaPreview?
}

@Singleton
class TmdbAskTitleLookup @Inject constructor(
    private val tmdbApi: TmdbApi,
    private val settings: TmdbSettingsDataStore
) : AskTitleLookup {
    override suspend fun lookup(pick: AskPick): MetaPreview? {
        val language = settings.settings.first().language
        val order = if (pick.isSeries == true) listOf(true, false) else listOf(false, true)
        for (series in order) {
            val results = try {
                val response = if (series) tmdbApi.searchTv(BuildConfig.TMDB_API_KEY, pick.title, language)
                else tmdbApi.searchMovies(BuildConfig.TMDB_API_KEY, pick.title, language)
                response.body()?.results.orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            bestTitleMatch(results, pick)?.toMeta(series)?.let { return it }
        }
        return null
    }

    private fun TmdbDiscoverResult.toMeta(series: Boolean): MetaPreview? {
        val shown = (title ?: name ?: originalTitle ?: originalName)?.takeIf { it.isNotBlank() } ?: return null
        val date = (if (series) firstAirDate else releaseDate)?.takeIf { it.isNotBlank() }
        return MetaPreview(
            id = "tmdb:$id",
            type = if (series) ContentType.SERIES else ContentType.MOVIE,
            rawType = if (series) "series" else "movie",
            name = shown,
            poster = image(posterPath, "w500") ?: image(backdropPath, "w780"),
            posterShape = PosterShape.POSTER,
            background = image(backdropPath, TmdbImageSizes.backdrop),
            logo = null,
            description = overview?.takeIf { it.isNotBlank() },
            releaseInfo = date?.take(4),
            released = date,
            imdbRating = voteAverage?.toFloat(),
            scoreSource = ScoreSource.TMDB,
            voteCount = voteCount,
            genres = emptyList()
        )
    }

    private fun image(path: String?, size: String): String? =
        path?.takeIf { it.isNotBlank() }?.let { "https://image.tmdb.org/t/p/$size$it" }
}

internal class AskEngine(
    private val transport: AskTransport,
    private val lookup: AskTitleLookup,
    /** The profile's AI spend for today, shared with subtitle translation; null counts nothing. */
    private val meter: () -> TranslateMeter? = { null },
    private val now: () -> Long = System::currentTimeMillis
) {
    private val newest = ConcurrentHashMap<AskProvider, Pair<String, Long>>()
    private val questionModelRests = ConcurrentHashMap<AskProvider, Long>()

    private suspend fun modelFor(config: AskConfig): String {
        val family = config.provider.family ?: return config.baseModel
        newest[config.provider]?.takeIf { now() - it.second < MODEL_RECHECK_MS }?.let { return it.first }
        val found = try {
            val response = transport.send(AskConnectors.modelsRequest(config))
            if (response.code in 200..299) AskConnectors.newestOfFamily(family, response.body) else null
        } catch (_: IOException) {
            null
        } ?: return config.baseModel
        newest[config.provider] = found to now()
        return found
    }

    /**
     * Each request is paid for before it goes, like a translation batch: the most it could cost is reserved
     * against the daily limit, then settled from the reply. A call that never got an answer keeps its reserve.
     */
    private suspend fun attempt(config: AskConfig, prompt: AskPrompt, model: String): AskReply {
        val meter = meter()
        val reserve = askReserveMicroUsd(model, prompt)
        if (meter != null && !meter.tryReserve(reserve)) return AskReply.Failed(AskFailure.DAILY_LIMIT)
        val response = try {
            transport.send(AskConnectors.answerRequest(config, prompt, model))
        } catch (_: IOException) {
            return AskReply.Failed(AskFailure.NETWORK)
        }
        meter?.add((TranslateConnectors.replyCostMicroUsd(config, model, response) ?: reserve) - reserve)
        return AskConnectors.parseReply(config, response)
    }

    /**
     * A busy service gets a few tries with growing waits, moving down its models because demand and
     * free limits are per model. No answer at all gets one more try: each can take the full time limit.
     */
    private suspend fun reply(config: AskConfig, prompt: AskPrompt, question: Boolean = false): AskReply {
        val base = modelFor(config)
        val lead = config.provider.questionModel
            ?.takeIf { question && now() >= (questionModelRests[config.provider] ?: 0L) }
        val model = lead ?: base
        val chain = listOfNotNull(lead) + base + config.provider.fallbacks
        val started = now()
        var current = model
        var result = attempt(config, prompt, model)
        var tries = 1
        while (true) {
            val failure = (result as? AskReply.Failed)?.failure ?: return result
            if (lead != null && tries == 1 && failure == AskFailure.RATE_LIMITED) {
                questionModelRests[config.provider] = now() + QUESTION_MODEL_REST_MS
            }
            if (failure == AskFailure.MODEL_GONE && model != config.baseModel && tries == 1) {
                newest.remove(config.provider)
                current = config.baseModel
                result = attempt(config, prompt, current)
                tries++
                continue
            }
            val retry = when (failure) {
                AskFailure.BUSY -> tries < MAX_BUSY_TRIES
                AskFailure.NETWORK -> tries < 2
                AskFailure.RATE_LIMITED -> tries < chain.size
                else -> false
            }
            if (!retry || now() - started > RETRY_BUDGET_MS) return result
            val next = chain[minOf(tries, chain.lastIndex)]
            if (failure != AskFailure.RATE_LIMITED || next == current) delay((BACKOFF_MS shl (tries - 1)) + Random.nextLong(JITTER_MS))
            current = next
            result = attempt(config, prompt, next)
            tries++
        }
    }

    suspend fun ask(config: AskConfig, question: String, taste: AskTaste, answerLanguage: String, seen: AskSeen = AskSeen()): AskOutcome {
        val today = Instant.ofEpochMilli(now()).atZone(ZoneId.systemDefault()).toLocalDate()
        val text = when (val reply = reply(config, buildAskPrompt(question, taste, answerLanguage, today.takeIf { it.year >= CLOCK_SET_YEAR }), question = true)) {
            is AskReply.Failed -> return AskOutcome.Failed(reply.failure)
            is AskReply.Text -> reply
        }
        val parsed = AskConnectors.parseAnswer(text.text, text.cutOff)
            ?: return AskOutcome.Failed(if (text.cutOff) AskFailure.CUT_OFF else AskFailure.BAD_ANSWER)
        val found = lookUpAll(parsed.picks.filter { plausibleYear(it.year, today.year) }).map { it.copy(seen = seen.blocks(it.meta), watched = seen.finished(it.meta)) }
        if (found.isEmpty()) return AskOutcome.Failed(AskFailure.NOTHING_FOUND)
        if (parsed.includeSeen) return AskOutcome.Answer(parsed.rowName, found)
        val (held, items) = found.partition(AskItem::seen)
        return AskOutcome.Answer(parsed.rowName, items, held)
    }

    suspend fun sortPicks(config: AskConfig, candidates: List<AskCandidate>, taste: AskTaste, answerLanguage: String): List<AskRanked>? {
        val text = reply(config, buildSortPrompt(candidates, taste, answerLanguage)) as? AskReply.Text ?: return null
        val parsed = AskConnectors.parseAnswer(text.text, text.cutOff) ?: return null
        return matchSorted(parsed, candidates)
    }

    suspend fun checkMood(config: AskConfig, mood: String, candidates: List<AskCandidate>): Set<String>? {
        val text = reply(config, buildMoodPrompt(mood, candidates)) as? AskReply.Text ?: return null
        if (text.cutOff) return null
        return parseMoodKeep(text.text, candidates.size)?.map { candidates[it - 1].key }?.toSet()
    }

    suspend fun tagTitles(config: AskConfig, candidates: List<AskCandidate>, tags: List<String>): Map<String, List<String>>? {
        val text = reply(config, buildTagPrompt(candidates, tags)) as? AskReply.Text ?: return null
        val parsed = AskConnectors.parseAnswer(text.text, text.cutOff) ?: return null
        return parseTags(parsed, candidates.size, tags.toSet()).mapKeys { candidates[it.key - 1].key }
    }

    suspend fun recipe(config: AskConfig, question: String, taste: AskTaste, today: LocalDate): AskRecipeDraft? {
        val text = reply(config, buildRecipePrompt(question, taste.leaveOutGenres, today)) as? AskReply.Text ?: return null
        if (text.cutOff) return null
        return parseRecipeDraft(text.text)
    }

    suspend fun writeSummary(config: AskConfig, taste: AskTaste, answerLanguage: String): AskSummaryOutcome =
        when (val reply = reply(config, buildSummaryPrompt(taste, answerLanguage))) {
            is AskReply.Failed -> AskSummaryOutcome.Failed(reply.failure)
            is AskReply.Text -> parseSummary(reply.text)?.let { AskSummaryOutcome.Written(it) }
                ?: AskSummaryOutcome.Failed(AskFailure.BAD_ANSWER)
        }

    suspend fun testKey(config: AskConfig): AskKeyTest = try {
        AskConnectors.parseKeyTest(config, transport.send(AskConnectors.modelsRequest(config)))
    } catch (_: IOException) {
        AskKeyTest.Failed(AskFailure.NETWORK)
    }

    private suspend fun lookUpAll(picks: List<AskPick>): List<AskItem> = coroutineScope {
        val gate = Semaphore(LOOKUPS_AT_ONCE)
        picks.map { pick ->
            async { gate.withPermit { lookup.lookup(pick) }?.let { AskItem(it, pick.reason) } }
        }.awaitAll().filterNotNull().distinctBy { it.meta.id }
    }
}

/** The most one request can cost: its prompt, counted generously, and a reply of the full length allowed. */
internal fun askReserveMicroUsd(model: String, prompt: AskPrompt): Long {
    val (input, output) = TranslateModels.microUsdPerToken(model)
    val inputTokens = (prompt.system.length + prompt.user.length) / 3 + 1
    return Math.round(inputTokens * input + ASK_MAX_OUTPUT_TOKENS * output)
}

internal fun plausibleYear(year: Int?, thisYear: Int): Boolean =
    thisYear < CLOCK_SET_YEAR || year == null || year <= thisYear + 1

internal const val CLOCK_SET_YEAR = 2025
private const val ASK_RECIPE_KEYWORDS = 3
private const val ASK_RECIPE_PAGES = 3

/** The only way a question leaves the box: this is everything the AI is told. */
private const val ART_RETRY_MS = 2_000L

@Singleton
class AskService @Inject constructor(
    @ApplicationContext private val context: Context,
    transport: OkHttpAskTransport,
    private val lookup: TmdbAskTitleLookup,
    private val artwork: ScoutArtwork,
    private val vault: AskKeyVault,
    private val watchProgress: dagger.Lazy<WatchProgressRepository>,
    private val resolver: TmdbCollectionSourceResolver,
    private val tasteSources: Set<@JvmSuppressWildcards AskTasteSource>,
    private val aiSubtitles: dagger.Lazy<AiSubtitleService>
) {
    private val engine = AskEngine(transport, lookup, meter = { aiSubtitles.get().meter })

    suspend fun ask(question: String): AskOutcome {
        val config = vault.current().activeConfig ?: return AskOutcome.Failed(AskFailure.NO_KEY)
        val taste = tasteSources.firstOrNull()?.taste() ?: AskTaste()
        return when (val outcome = engine.ask(config, question, taste, answerLanguage(), seen())) {
            is AskOutcome.Failed -> outcome
            is AskOutcome.Answer -> {
                val all = outcome.items + outcome.held
                val shown = artwork.follow(all.map(AskItem::meta), CustomPosterScreen.SEARCH)
                val merged = all.zip(shown) { item, meta -> item.copy(meta = meta) }
                outcome.copy(items = merged.take(outcome.items.size), held = merged.drop(outcome.items.size))
            }
        }
    }

    /** Artwork for a title named in the app, not by the AI. No key is used. */
    suspend fun titleArt(titles: List<AskPick>, onFound: (List<MetaPreview?>) -> Unit = {}): List<MetaPreview?> {
        var found = lookUpEach(titles)
        if (found.all { it == null }) {
            delay(ART_RETRY_MS)
            found = lookUpEach(titles)
        }
        onFound(found)
        val shown = artwork.follow(found.filterNotNull(), CustomPosterScreen.SEARCH).associateBy(MetaPreview::id)
        return found.map { meta -> meta?.let { shown[it.id] ?: it } }
    }

    private suspend fun lookUpEach(titles: List<AskPick>): List<MetaPreview?> = coroutineScope {
        titles.map { pick -> async { lookup.lookup(pick) } }.awaitAll()
    }

    private suspend fun seen(): AskSeen {
        val watched = watchProgress.get().tasteHistory.first()
        val started = watchProgress.get().allProgress.first()
        return withContext(Dispatchers.Default) {
            val watchedNames = watched.mapTo(HashSet()) { askSeenName(it.title, it.releaseInfo) }
            AskSeen(
                ids = (watched.map { it.contentId } + started.map { it.contentId }).toSet(),
                names = watchedNames + started.map { normaliseTitle(it.name) },
                watchedIds = watched.mapTo(HashSet()) { it.contentId },
                watchedNames = watchedNames
            )
        }
    }

    suspend fun testKey(config: AskConfig): AskKeyTest = engine.testKey(config)

    /** One question to the AI when a row is kept: only the request and left-out genres leave the box. */
    suspend fun recipeFor(question: String): AskRecipeResult {
        val config = vault.current().activeConfig ?: return AskRecipeResult.TryLater
        val today = LocalDate.now().takeIf { it.year >= CLOCK_SET_YEAR } ?: return AskRecipeResult.TryLater
        val taste = tasteSources.firstOrNull()?.taste() ?: AskTaste()
        val draft = engine.recipe(config, question, taste, today) ?: return AskRecipeResult.TryLater
        if (!draft.fits) return AskRecipeResult.None
        val ids = draft.keywords.take(ASK_RECIPE_KEYWORDS).mapNotNull { name ->
            val found = try {
                resolver.searchKeywords(name)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyMap()
            }
            found.entries.firstOrNull { it.value.equals(name, ignoreCase = true) }?.let { name to it.key }
        }.toMap()
        return draft.toRecipe(ids, today.year)?.let(AskRecipeResult::Made) ?: AskRecipeResult.None
    }

    suspend fun seenNow(): AskSeen = seen()

    /** A recipe's titles from TMDB, without the AI; null when TMDB did not answer. */
    suspend fun recipeTitles(recipe: AskRecipe, name: String): List<MetaPreview>? {
        val today = LocalDate.now().takeIf { it.year >= CLOCK_SET_YEAR } ?: return null
        val source = recipe.source(name, today)
        val seen = seen()
        val found = ArrayList<MetaPreview>()
        for (page in 1..ASK_RECIPE_PAGES) {
            val result = resolver.resolve(source, page).first { it !is NetworkResult.Loading }
            val row = (result as? NetworkResult.Success)?.data ?: return if (page == 1) null else found
            found += row.items.filterNot(seen::blocks)
            if (found.size >= ASK_MAX_TITLES || !row.hasMore) break
        }
        return found.distinctBy(MetaPreview::id).take(ASK_MAX_TITLES)
    }

    suspend fun sortPicks(candidates: List<AskCandidate>): List<AskRanked>? {
        val config = vault.current().activeConfig ?: return null
        return engine.sortPicks(config, candidates, tasteSources.firstOrNull()?.taste() ?: AskTaste(), answerLanguage())
    }

    /** Only the mood and the title names leave the box. */
    suspend fun checkMood(mood: String, candidates: List<AskCandidate>): Set<String>? {
        val config = vault.current().activeConfig ?: return null
        return engine.checkMood(config, mood, candidates)
    }

    /** Only title names, years, types and their own languages leave the box, with Arc's fixed tag list. */
    suspend fun tagTitles(candidates: List<AskCandidate>, tags: List<String>): Map<String, List<String>>? {
        val config = vault.current().activeConfig ?: return null
        return engine.tagTitles(config, candidates, tags)
    }

    suspend fun writeSummary(): AskSummaryOutcome {
        val config = vault.current().activeConfig ?: return AskSummaryOutcome.Failed(AskFailure.NO_KEY)
        val taste = (tasteSources.firstOrNull()?.taste() ?: AskTaste()).copy(summary = null)
        if (taste.likedTitles.isEmpty() && taste.dislikedTitles.isEmpty()) return AskSummaryOutcome.Failed(AskFailure.NOTHING_FOUND)
        return engine.writeSummary(config, taste, answerLanguage())
    }

    private fun answerLanguage(): String {
        val tag = context.getSharedPreferences("app_locale", Context.MODE_PRIVATE).getString("locale_tag", null)
        val locale = if (tag.isNullOrEmpty()) Locale.getDefault() else Locale.forLanguageTag(tag)
        return askAnswerLanguage(locale)
    }
}

package com.nuvio.tv.core.aitranslate

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.scout.ask.AskConfig
import com.nuvio.tv.core.scout.ask.AskHttpRequest
import com.nuvio.tv.core.scout.ask.AskHttpResponse
import com.nuvio.tv.core.scout.ask.AskKeyVault
import com.nuvio.tv.core.scout.ask.AskProvider
import com.nuvio.tv.core.scout.ask.AskTransport
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.domain.model.SubtitleFont
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Its own client: a whole batch can take longer than Scout's questions, and a key never follows a redirect. */
internal class TranslateHttpTransport : AskTransport {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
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
            val buffer = source.buffer.clone()
            AskHttpResponse(response.code, buffer.readUtf8(minOf(buffer.size, MAX_RESPONSE_BYTES)))
        }
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 1024L * 1024
    }
}

internal object SecondSubtitleStyleCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(style: SecondSubtitleStyle): String = buildJsonObject {
        put("size", style.sizePercent)
        style.textColor?.let { put("text", it) }
        put("position", style.position.name)
        put("fontSame", style.fontSameAsMain)
        style.font?.let { put("font", it.name) }
        style.backgroundColor?.let { put("background", it) }
        style.outline?.let { put("outline", it) }
        style.shadow?.let { put("shadow", it) }
        style.hdrTextColor?.let { put("hdrText", it) }
        put("textSame", style.textColor == null)
    }.toString()

    fun decode(raw: String?): SecondSubtitleStyle {
        if (raw.isNullOrBlank()) return SecondSubtitleStyle()
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return SecondSubtitleStyle()
        fun int(name: String) = (root[name] as? JsonPrimitive)?.intOrNull
        fun bool(name: String) = (root[name] as? JsonPrimitive)?.booleanOrNull
        fun text(name: String) = (root[name] as? JsonPrimitive)?.contentOrNull
        return SecondSubtitleStyle(
            sizePercent = (int("size") ?: SecondSubtitleStyle.DEFAULT_SIZE_PERCENT)
                .coerceIn(SecondSubtitleStyle.MIN_SIZE_PERCENT, SecondSubtitleStyle.MAX_SIZE_PERCENT),
            textColor = if (bool("textSame") == true) null else int("text") ?: SecondSubtitleStyle.SOFT_YELLOW,
            position = runCatching { SecondSubtitlePosition.valueOf(text("position").orEmpty()) }.getOrDefault(SecondSubtitlePosition.ABOVE_MAIN),
            font = text("font")?.let { name -> SubtitleFont.entries.firstOrNull { it.name == name } },
            fontSameAsMain = bool("fontSame") ?: true,
            backgroundColor = int("background"),
            outline = bool("outline"),
            shadow = bool("shadow"),
            hdrTextColor = int("hdrText")
        )
    }
}

/** Whether spending [nextMicroUsd] more keeps today's total within [limitCents]; null means no limit. */
internal fun withinLimit(spentMicroUsd: Long, nextMicroUsd: Long, limitCents: Int?): Boolean =
    limitCents == null || spentMicroUsd + nextMicroUsd <= limitCents * 10_000L

/** Character names make a better glossary than actors' names: they are what people say on screen. */
internal fun glossaryNames(characters: List<String?>, actors: List<String?> = emptyList()): List<String> {
    val skip = setOf("self", "himself", "herself", "themselves", "narrator", "voice", "additional voices")
    val fromCharacters = characters.asSequence().filterNotNull()
        .flatMap { it.split('/', ';') }
        .map { it.replace(Regex("\\(.*?\\)"), "").replace("\"", "").trim() }
        .filter { it.isNotEmpty() && it.lowercase() !in skip && !it.lowercase().startsWith("uncredited") }
    return (fromCharacters + actors.asSequence().filterNotNull().map { it.trim() })
        .distinct().take(TranslateGlossary.MAX_NAMES).toList()
}

@Singleton
class AiSubtitleService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val vault: AskKeyVault,
    private val profileManager: dagger.Lazy<ProfileManager>,
    private val tmdbService: TmdbService,
    private val tmdbApi: TmdbApi
) {
    private val prefs: SharedPreferences by lazy { context.getSharedPreferences("ai_subtitles", Context.MODE_PRIVATE) }
    internal val transport: AskTransport = TranslateHttpTransport()
    val memoryStore: TranslationMemoryStore by lazy { TranslationMemoryStore(File(context.cacheDir, "ai-translations")) }

    private val _secondStyle = MutableStateFlow(SecondSubtitleStyle())
    val secondStyle: StateFlow<SecondSubtitleStyle> = _secondStyle.asStateFlow()
    private var styleProfile: Int? = null

    private fun profile(): Int = profileManager.get().activeProfileId.value

    fun keys(): Map<AskProvider, AskConfig> = vault.current().configs.filterValues { it.key.isNotBlank() }

    fun configFor(language: TranslateLanguage): AskConfig? {
        val keys = keys()
        val provider = TranslateLanguages.serviceFor(language, keys.keys) ?: return null
        return keys[provider]
    }

    fun models(config: AskConfig, language: TranslateLanguage): List<String> =
        TranslateModels.chain(config, higherQuality(config.provider), language)

    fun higherQuality(provider: AskProvider): Boolean = prefs.getBoolean("p${profile()}_quality_${provider.id}", false)

    fun setHigherQuality(provider: AskProvider, on: Boolean) {
        prefs.edit().putBoolean("p${profile()}_quality_${provider.id}", on).apply()
    }

    fun hasConsent(provider: AskProvider): Boolean = prefs.getBoolean("p${profile()}_consent_${provider.id}", false)

    fun hasAnyConsent(): Boolean = AskProvider.entries.any(::hasConsent)

    fun giveConsent(provider: AskProvider) {
        prefs.edit().putBoolean("p${profile()}_consent_${provider.id}", true).apply()
    }

    /** Start translating by itself when a film has no subtitle in this profile's language (off by default). */
    var translateAutomatically: Boolean
        get() = prefs.getBoolean("p${profile()}_auto", AUTO_DEFAULT)
        set(value) { prefs.edit().putBoolean("p${profile()}_auto", value).apply() }

    /** Today's spending limit for this profile in US cents, or null for no limit. */
    var dailyLimitCents: Int?
        get() = limitCentsFor(profile())
        set(value) { prefs.edit().putInt("p${profile()}_limit_cents", value ?: -1).apply() }

    /** Spend today on this profile, in millionths of a US dollar: the stated price where the service gives one, else an estimate. */
    fun spentTodayMicroUsd(): Long = meter.spentToday()

    fun loadSecondStyle(): SecondSubtitleStyle {
        val id = profile()
        if (styleProfile != id) {
            _secondStyle.value = SecondSubtitleStyleCodec.decode(prefs.getString("p${id}_second_style", null))
            styleProfile = id
        }
        return _secondStyle.value
    }

    fun updateSecondStyle(change: (SecondSubtitleStyle) -> SecondSubtitleStyle) {
        val next = change(loadSecondStyle())
        _secondStyle.value = next
        prefs.edit().putString("p${profile()}_second_style", SecondSubtitleStyleCodec.encode(next)).apply()
    }

    private fun limitCentsFor(id: Int): Int? = prefs.getInt("p${id}_limit_cents", DEFAULT_LIMIT_CENTS).takeIf { it >= 0 }

    private val meterLock = Any()

    /**
     * Spend is kept per profile and per local day. A meter stays with the profile that was active when it was
     * taken, so a request is settled on the profile that paid for it even if the viewer switches meanwhile.
     */
    val meter: SpendMeter get() = meterFor(profile())

    private fun meterFor(id: Int): SpendMeter = SpendMeter(
        object : SpendStore {
            override fun read(): Pair<String?, Long> =
                prefs.getString("p${id}_meter_day", null) to prefs.getLong("p${id}_meter_micro", 0L)

            override fun write(day: String, microUsd: Long) {
                prefs.edit().putString("p${id}_meter_day", day).putLong("p${id}_meter_micro", microUsd).apply()
            }

            override fun limitCents(): Int? = limitCentsFor(id)
        },
        today = { LocalDate.now().toString() },
        lock = meterLock
    )

    /** Cast and character names from TMDB. Nothing about the viewer goes with it. */
    suspend fun glossary(contentId: String?, contentType: String?): TranslateGlossary {
        if (contentId.isNullOrBlank() || contentType.isNullOrBlank()) return TranslateGlossary.EMPTY
        return try {
            withContext(Dispatchers.IO) {
                val series = contentType.lowercase() in setOf("series", "tv")
                val tmdbId = tmdbService.ensureTmdbId(contentId, if (series) "tv" else "movie")?.toIntOrNull()
                    ?: return@withContext TranslateGlossary.EMPTY
                val key = BuildConfig.TMDB_API_KEY
                if (series) {
                    val cast = tmdbApi.getTvAggregateCredits(tmdbId, key, "en-US").body()?.cast.orEmpty()
                    TranslateGlossary.of(glossaryNames(cast.flatMap { member -> member.roles.orEmpty().map { it.character } }, cast.take(10).map { it.name }))
                } else {
                    val cast = tmdbApi.getMovieCredits(tmdbId, key, "en-US").body()?.cast.orEmpty()
                    TranslateGlossary.of(glossaryNames(cast.map { it.character }, cast.take(10).map { it.name }))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            TranslateGlossary.EMPTY
        }
    }

    companion object {
        /** US$1 a day per profile: about four films with Claude Sonnet, far more with the cheaper models. */
        const val DEFAULT_LIMIT_CENTS = 100
        const val AUTO_DEFAULT = false
        /** The limits a viewer can pick; null is no limit. */
        val LIMIT_CHOICES_CENTS: List<Int?> = listOf(25, 50, 100, 200, 500, 1000, 2000, null)

        fun get(context: Context): AiSubtitleService =
            EntryPointAccessors.fromApplication(context.applicationContext, AiSubtitleEntryPoint::class.java).aiSubtitleService()
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AiSubtitleEntryPoint {
    fun aiSubtitleService(): AiSubtitleService
}

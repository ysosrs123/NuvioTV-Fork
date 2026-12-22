package com.nuvio.tv.core.scout.ask

import com.nuvio.tv.BuildConfig

object ScoutAskFeature {
    val available: Boolean get() = BuildConfig.SCOUT_ENABLED
}

enum class AskFormat { OPENAI, CLAUDE, GEMINI }

enum class AskProvider(
    val id: String,
    val format: AskFormat,
    val baseUrl: String,
    val baseModel: String,
    val fallbacks: List<String>,
    val family: Regex?,
    val effort: String?,
    val freeTier: Boolean,
    /** A stronger model tried first for a viewer's own question; sorting and mood checks stay on the base model. */
    val questionModel: String? = null,
    val questionThinking: String? = null
) {
    OPENROUTER("openrouter", AskFormat.OPENAI, "https://openrouter.ai/api/v1", OpenRouterModels.LUNA, listOf(OpenRouterModels.LUNA, OpenRouterModels.GEMINI_FLASH_LITE), null, "low", false),
    GEMINI("gemini", AskFormat.GEMINI, "https://generativelanguage.googleapis.com/v1beta", "gemini-flash-lite-latest", listOf("gemini-3.1-flash-lite", "gemini-3.5-flash-lite"), null, null, true, "gemini-3.6-flash", "low"),
    GROQ("groq", AskFormat.OPENAI, "https://api.groq.com/openai/v1", "openai/gpt-oss-120b", emptyList(), null, "low", true),
    CHATGPT("chatgpt", AskFormat.OPENAI, "https://api.openai.com/v1", "gpt-6-luna", emptyList(), Regex("gpt-[\\d.]+-luna"), "low", false),
    CLAUDE("claude", AskFormat.CLAUDE, "https://api.anthropic.com/v1", "claude-sonnet-5-5", listOf("claude-haiku-5-5"), Regex("claude-sonnet-\\d[\\d-]*"), "low", false);

    companion object {
        fun fromId(id: String?): AskProvider? = entries.firstOrNull { it.id == id }
    }
}

data class AskConfig(
    val provider: AskProvider,
    val key: String,
    val model: String = ""
) {
    val baseModel: String get() = provider.baseModel
    val effectiveBase: String get() = provider.baseUrl.trimEnd('/')

    override fun toString(): String = "AskConfig(${provider.id}, model=$baseModel)"
}

enum class AskFailure {
    NO_KEY, BAD_KEY, NO_CREDIT, RATE_LIMITED, MODEL_GONE, REGION, DECLINED, CUT_OFF, BUSY, NETWORK, BAD_ANSWER, NOTHING_FOUND, REJECTED,
    /** This profile's AI daily limit is used up. */
    DAILY_LIMIT
}

data class AskTaste(
    val likedTitles: List<String> = emptyList(),
    val dislikedTitles: List<String> = emptyList(),
    val leaveOutGenres: List<String> = emptyList(),
    val summary: String? = null
)

/** What a user has rated. With no source bound, only the question is sent. */
interface AskTasteSource {
    suspend fun taste(): AskTaste
}

data class AskPick(
    val title: String,
    val year: Int?,
    val isSeries: Boolean?,
    val reason: String
)

data class AskParsed(val rowName: String, val picks: List<AskPick>, val includeSeen: Boolean = false)

sealed interface AskKeyTest {
    data object Good : AskKeyTest
    data class Failed(val failure: AskFailure) : AskKeyTest
}

/**
 * The models Arc runs through an OpenRouter key, each held to the provider it was tested on. OpenRouter's own
 * choice of provider changed both quality and speed, and providers that keep prompts are never used.
 */
object OpenRouterModels {
    const val LUNA = "openai/gpt-6-luna"
    const val GEMINI_FLASH_LITE = "google/gemini-3.1-flash-lite"
    const val TERRA = "openai/gpt-6.1-terra"
    const val GEMINI_FLASH = "google/gemini-3.6-flash"

    fun providerFor(model: String): String? = when (model) {
        LUNA, TERRA -> "openai"
        GEMINI_FLASH_LITE, GEMINI_FLASH -> "google-ai-studio"
        else -> null
    }

    /** Luna and Terra take no temperature; Gemini Flash-Lite thinks little by default and is left that way. */
    fun takesReasoning(model: String): Boolean = model == LUNA || model == TERRA
}

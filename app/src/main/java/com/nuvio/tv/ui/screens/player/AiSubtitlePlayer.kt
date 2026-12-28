@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.StyleSpan
import android.util.Log
import android.util.TypedValue
import android.view.ViewGroup
import androidx.media3.common.text.Cue
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.nuvio.tv.R
import com.nuvio.tv.core.aitranslate.AiSubtitleService
import com.nuvio.tv.core.aitranslate.AssTranslation
import com.nuvio.tv.core.aitranslate.SecondSubtitlePosition
import com.nuvio.tv.core.aitranslate.SecondSubtitleStyle
import com.nuvio.tv.core.aitranslate.SourceLine
import com.nuvio.tv.core.aitranslate.TranslateLanguage
import com.nuvio.tv.core.aitranslate.TranslateLanguages
import com.nuvio.tv.core.aitranslate.TranslateModels
import com.nuvio.tv.core.aitranslate.TranslateProgress
import com.nuvio.tv.core.aitranslate.TranslateStop
import com.nuvio.tv.core.aitranslate.TranslationMemory
import com.nuvio.tv.core.aitranslate.TranslationRun
import com.nuvio.tv.core.scout.ask.AskConfig
import com.nuvio.tv.core.scout.ask.AskProvider
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.domain.model.Subtitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

private const val TAG = "AiSubtitles"
private const val WATCH_INTERVAL_MS = 500L
private const val SAVE_EVERY_MS = 15_000L
private const val GLOSSARY_WAIT_MS = 2_500L

/** Where the translated text goes: in place of the English line, or as a second line above it. */
enum class AiTranslateTarget { MAIN, SECOND }

/** What the second subtitle line shows. */
sealed interface SecondSubtitleChoice {
    data object Off : SecondSubtitleChoice
    /** The English source line, while the main line shows its translation. */
    data object Original : SecondSubtitleChoice
    data class Ai(val languageCode: String) : SecondSubtitleChoice
    data class Human(val subtitle: Subtitle) : SecondSubtitleChoice
}

/** What the subtitle panel shows for AI subtitles. */
data class AiSubtitleUi(
    val translating: Boolean = false,
    val target: AiTranslateTarget = AiTranslateTarget.MAIN,
    val languageCode: String? = null,
    val serviceName: String? = null,
    val rougher: Boolean = false,
    val progress: TranslateProgress = TranslateProgress(),
    val consentProvider: AskProvider? = null,
    val second: SecondSubtitleChoice = SecondSubtitleChoice.Off,
    /** Moves a second subtitle that is its own file; the first subtitle's delay doesn't touch it. */
    val secondDelayMs: Int = 0,
    val secondStyle: SecondSubtitleStyle = SecondSubtitleStyle(),
    /** English add-on subtitles of this video, kept even when the panel shows only preferred languages. */
    val englishSources: List<Subtitle> = emptyList(),
    /** The English subtitle the running translation is made from. */
    val source: Subtitle? = null,
    /** The text track inside the file the running translation is made from. */
    val sourceTrack: TrackInfo? = null,
    val sourceChoice: TranslateSourceChoice = TranslateSourceChoice.Automatic,
    /** The add-on subtitle the viewer picked in the panel by hand. */
    val pickedUrl: String? = null
)

/**
 * The translation row: the language the viewer wants and the English subtitle it can come from, an add-on file
 * ([source]) or a text track inside the file ([track]). [existingLanguageKey] is the panel's key of that language
 * when subtitles in it already exist; the row then sits under that language instead of under None.
 */
data class AiTranslateOffer(
    val language: TranslateLanguage,
    val source: Subtitle?,
    val existingLanguageKey: String? = null,
    val track: TrackInfo? = null
) {
    val languageExists: Boolean get() = existingLanguageKey != null
}

/**
 * Offered when an English text subtitle exists and the viewer's preferred language is not English; [translateSources]
 * has the order. Styled ASS/SSA and picture subtitles in the file are left out: Arc does not draw them as text it can swap.
 */
internal fun aiTranslateOffer(
    preferredLanguage: String?,
    addonSubtitles: List<Subtitle>,
    internalTracks: List<TrackInfo>,
    selected: Subtitle?,
    installedAddonOrder: List<String> = emptyList(),
    releaseName: String? = null,
    choice: TranslateSourceChoice = TranslateSourceChoice.Automatic,
    pickedUrl: String? = null
): AiTranslateOffer? {
    val language = TranslateLanguages.forPreference(preferredLanguage) ?: return null
    if (TranslateLanguages.isEnglish(preferredLanguage)) return null
    val existing = existingLanguageKey(preferredLanguage, addonSubtitles, internalTracks)
    val shownTrack = internalTracks.firstOrNull { it.isSelected }?.index ?: -1
    val first = translateSources(addonSubtitles, internalTracks, selected, shownTrack, installedAddonOrder, releaseName, choice, pickedUrl)
        .firstOrNull() ?: return null
    return AiTranslateOffer(language, (first as? TranslateSource.AddOn)?.subtitle, existing, (first as? TranslateSource.InFile)?.track)
}

/**
 * English picked by a viewer who translates into [preferredLanguage] is what the translation starts from, by hand or
 * by Arc itself, and not the language they want to read.
 */
internal fun isTranslationSource(chosen: String, preferredLanguage: String?, agreedToTranslation: Boolean): Boolean =
    agreedToTranslation && TranslateLanguages.isEnglish(chosen) &&
        TranslateLanguages.forPreference(preferredLanguage) != null && !TranslateLanguages.isEnglish(preferredLanguage)

internal fun existingLanguageKey(preferredLanguage: String?, addonSubtitles: List<Subtitle>, internalTracks: List<TrackInfo>): String? {
    val wanted = normalizeOverlayLanguageKey(preferredLanguage)
    val present = addonSubtitles.any { normalizeOverlayLanguageKey(it.lang) == wanted } ||
        internalTracks.any { normalizeOverlayLanguageKey(it.language) == wanted }
    return wanted.takeIf { present }
}

/** The language row the translate row sits under, or null for its place under None. */
internal fun translateRowUnder(offer: AiTranslateOffer?, languageKeys: List<String>): String? =
    offer?.existingLanguageKey?.takeIf { it in languageKeys }

/** The next video resumes a translation only when the viewer chose it over subtitles in their language, or had none. */
internal fun resumesTranslation(offer: AiTranslateOffer, choseOverExisting: Boolean): Boolean =
    !offer.languageExists || choseOverExisting

/**
 * Whether the watcher may start a translation by itself. Subtitles turned off always win, and embedded tracks
 * must be known first so a film with its own subtitle in the viewer's language is not translated for nothing.
 */
internal fun aiAutoStartAllowed(
    sittingTranslation: Boolean,
    translateAutomatically: Boolean,
    stoppedByViewer: Boolean,
    subtitlesOff: Boolean,
    tracksRead: Boolean
): Boolean = when {
    subtitlesOff || !tracksRead -> false
    sittingTranslation -> true
    else -> translateAutomatically && !stoppedByViewer
}

/**
 * Every English subtitle that can be translated, the selected one first, then the panel's own order with plain
 * text files before styled ASS/SSA ones.
 */
internal fun englishSourcesInOrder(
    addonSubtitles: List<Subtitle>,
    selected: Subtitle?,
    installedAddonOrder: List<String>,
    releaseName: String? = null
): List<Subtitle> {
    val ranked = rankedSubtitles(addonSubtitles, selected, installedAddonOrder) { TranslateLanguages.isEnglish(it.lang) }
    val first = ranked.firstOrNull()?.takeIf { selected != null && it.url == selected.url }
    val fit = ranked.associateWith { SubtitleReleaseMatch.score(releaseName, SubtitleReleaseMatch.nameOf(it)) }
    return listOfNotNull(first) + ranked.filterNot { it === first }
        .sortedWith(compareBy({ isStyledSubtitleUrl(it.url) }, { -(fit[it] ?: 0) }))
}

/** The playing release's name, for matching subtitles to it. */
internal fun PlayerRuntimeController.aiReleaseName(): String? =
    currentFilename?.takeIf { it.isNotBlank() }

/** Add-on subtitles in the viewer's language, best first. They count only when one of them loads for this video. */
internal fun preferredLanguageEntries(
    preferredLanguage: String?,
    addonSubtitles: List<Subtitle>,
    selected: Subtitle?,
    installedAddonOrder: List<String>
): List<Subtitle> {
    val wanted = normalizeOverlayLanguageKey(preferredLanguage)
    return rankedSubtitles(addonSubtitles, selected, installedAddonOrder) { normalizeOverlayLanguageKey(it.lang) == wanted }
}

/** An embedded track in the viewer's language always plays, so it is trusted without loading it. */
internal fun embeddedLanguagePresent(preferredLanguage: String?, internalTracks: List<TrackInfo>): Boolean {
    val wanted = normalizeOverlayLanguageKey(preferredLanguage)
    return internalTracks.any { normalizeOverlayLanguageKey(it.language) == wanted }
}

private fun rankedSubtitles(
    subtitles: List<Subtitle>,
    selected: Subtitle?,
    installedAddonOrder: List<String>,
    keep: (Subtitle) -> Boolean
): List<Subtitle> {
    val order = installedAddonOrder.withIndex().associate { (index, name) -> name to index }
    val ranked = subtitles.filter(keep)
        .withIndex()
        .sortedWith(compareBy({ if (it.value.isStreamProvided) 0 else 1 }, { order[it.value.addonName] ?: Int.MAX_VALUE }, { it.index }))
        .map { it.value }
    val first = selected?.takeIf(keep) ?: return ranked
    return listOf(first) + ranked.filterNot { it.url == first.url }
}

/**
 * A file with fewer different lines than this is a notice from the add-on, such as a season pack saying it has no
 * file for this episode, not a subtitle.
 */
private const val MIN_SUBTITLE_LINES = 5
internal const val MAX_SOURCE_TRIES = 3

internal fun isRealSubtitle(cues: List<CuesWithTiming>): Boolean =
    cues.asSequence()
        .map { entry -> entry.cues.mapNotNull { it.text?.toString()?.trim() }.filter { it.isNotEmpty() }.joinToString("\n") }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(MIN_SUBTITLE_LINES)
        .count() >= MIN_SUBTITLE_LINES

/** The first of [candidates] that loads as a real subtitle for this video, trying a few at most. */
internal suspend fun firstUsableSubtitle(candidates: List<Subtitle>, loads: suspend (Subtitle) -> Boolean): Subtitle? {
    for (candidate in candidates.take(MAX_SOURCE_TRIES)) {
        if (loads(candidate)) return candidate
    }
    return null
}

/** The full subtitle list, with every language, before "Show only preferred languages" narrows it. */
internal fun PlayerRuntimeController.rememberAiEnglishSources(subtitles: List<Subtitle>) {
    val english = subtitles.filter { TranslateLanguages.isEnglish(it.lang) }
    val video = currentVideoId
    val sameVideo = aiSubs.sourcesVideo == video
    val current = if (sameVideo) _uiState.value.aiSubtitles.englishSources else emptyList()
    val merged = mergeEnglishSources(current, english)
    if (sameVideo && merged.size == current.size) return
    aiSubs.sourcesVideo = video
    _uiState.update { it.copy(aiSubtitles = it.aiSubtitles.copy(englishSources = merged)) }
}

internal fun mergeEnglishSources(current: List<Subtitle>, found: List<Subtitle>): List<Subtitle> =
    (current + found).distinctBy { it.url }

/** What the offer looks at: the panel's list plus the English subtitles it may have filtered out. */
internal fun offerCandidates(shown: List<Subtitle>, englishSources: List<Subtitle>): List<Subtitle> =
    mergeEnglishSources(shown, englishSources)

/**
 * What the automatic start may translate from, or null while that is not known yet. The shown list can be empty
 * because "Show only preferred languages" hid every other language, so the English subtitles kept aside for this
 * video count too. A shown list left over from the previous video does not.
 */
internal fun aiAutoCandidates(
    loading: Boolean,
    shown: List<Subtitle>,
    shownIsStale: Boolean,
    englishSources: List<Subtitle>,
    sourcesAreThisVideos: Boolean
): List<Subtitle>? {
    if (loading || (shown.isNotEmpty() && shownIsStale)) return null
    return offerCandidates(shown, if (sourcesAreThisVideos) englishSources else emptyList()).ifEmpty { null }
}

internal fun isStyledSubtitleUrl(url: String): Boolean {
    val path = url.substringBefore('?').lowercase()
    return path.endsWith(".ass") || path.endsWith(".ssa")
}

/** One running translation of the selected English subtitle. */
internal class AiTranslationSession(
    val language: TranslateLanguage,
    val config: AskConfig,
    val target: AiTranslateTarget,
    val memory: TranslationMemory,
    val contentKey: String,
    val videoId: String?,
    val run: TranslationRun,
    /** The English track inside the file being translated, or null for an add-on file. */
    val track: TrackInfo? = null
) {
    var linesVersion: Int = -1
    var englishChecked: Boolean = false
    /** An add-on ASS/SSA file that libass draws: the translated copy replaces its text. */
    var libassAss: Boolean = false
    var assSeen: String? = null
    var assAppliedVersion: Int = -1
    var assAppliedAtMs: Long = 0L
    var assJob: Job? = null
    var job: Job? = null
    var linesJob: Job? = null
    var helperJobs: List<Job> = emptyList()
    /** Saved translations and the cast list are in, so the first batch does not resend known lines. */
    @Volatile var ready: Boolean = false
    var cuesSeen: List<CuesWithTiming>? = null
    var savedVersion: Int = 0
}

internal class AiSubtitlePlayerState {
    var service: AiSubtitleService? = null
    var watchJob: Job? = null
    @Volatile var session: AiTranslationSession? = null
    @Volatile var positionMs: Long = 0L
    var pending: Pair<AiTranslateTarget, TranslateLanguage>? = null
    /**
     * Set while the viewer has translation on in this sitting (this player, not closed since). Only then does
     * the next episode or film start it again by itself; a new start of the player never does.
     */
    var sittingTranslation: Boolean = false
    /** The viewer turned translation on although subtitles in their language existed. */
    var sittingOverExisting: Boolean = false
    /** The viewer stopped a translation in this sitting: "Translate automatically" leaves the next videos alone. */
    var stoppedByViewer: Boolean = false
    var autoTriedOn: String? = null
    var sourceChoice: TranslateSourceChoice = TranslateSourceChoice.Automatic
    /** The film or series [sourceChoice] was made for. */
    var sourceChoiceTitle: String? = null
    var pickedUrl: String? = null
    /** Loading candidate subtitles before a translation starts. */
    var sourceCheckJob: Job? = null
    /** A source that was loaded to check it, kept so the player does not download it a second time. */
    @Volatile var checkedBody: Pair<String, String>? = null
    var lastSaveMs: Long = 0L
    /** The video the watcher last saw, and the add-on subtitle list at that moment: it may still be the last episode's. */
    var videoSeen: String? = null
    var staleList: List<Subtitle>? = null
    /** Translated copies of the cues on screen, by cue identity, with the memory version they came from. */
    val cueCache = java.util.IdentityHashMap<Cue, Pair<Int, Cue?>>()
    var secondShown: Boolean = false
    var sourcesVideo: String? = null
    var measuredFor: Triple<Any?, Float, Int>? = null
    var measuredPx: Int = 0

    var second: SecondSubtitleChoice = SecondSubtitleChoice.Off
    @Volatile var humanCues: List<CuesWithTiming> = emptyList()
    var humanJob: Job? = null
    /** The next episode's file for the second line is looked for in this language. */
    var secondLanguageWanted: String? = null
    val secondPresentation = SubtitlePresentation()
    var secondViewRef: WeakReference<SubtitleView>? = null
    var appliedSecondStyle: SubtitleStyleSettings? = null
    var lastLayout: Long = Long.MIN_VALUE
    var shownMainTexts: List<CharSequence> = emptyList()
}

internal fun PlayerRuntimeController.aiService(): AiSubtitleService =
    aiSubs.service ?: AiSubtitleService.get(context).also { aiSubs.service = it }

private fun PlayerRuntimeController.aiContentKey(): String =
    listOf(contentId ?: currentVideoId.orEmpty(), currentVideoId.orEmpty(), currentSeason?.toString().orEmpty(), currentEpisode?.toString().orEmpty())
        .joinToString("|")

/** Starts watching for a remembered translation to resume, and for the source subtitle to change. */
internal fun PlayerRuntimeController.startAiSubtitles() {
    if (aiSubs.watchJob?.isActive == true) return
    _uiState.update { it.copy(aiSubtitles = it.aiSubtitles.copy(secondStyle = aiService().loadSecondStyle())) }
    aiSubs.watchJob = scope.launch {
        while (isActive) {
            runCatching { watchAiSubtitles() }.onFailure { if (it is CancellationException) throw it else Log.w(TAG, "watch failed: ${it.message}") }
            delay(WATCH_INTERVAL_MS)
        }
    }
}

private fun PlayerRuntimeController.aiTitleKey(): String? = contentId ?: currentVideoId

private fun PlayerRuntimeController.setTranslateSourceChoice(choice: TranslateSourceChoice) {
    aiSubs.sourceChoice = choice
    aiSubs.sourceChoiceTitle = aiTitleKey()
    _uiState.update { it.copy(aiSubtitles = it.aiSubtitles.copy(sourceChoice = choice)) }
}

/** A running translation starts again from the newly picked subtitle; without one the pick waits for the next start. */
private fun PlayerRuntimeController.chooseTranslateSource(choice: TranslateSourceChoice) {
    setTranslateSourceChoice(choice)
    val session = aiSubs.session?.takeIf { it.target == AiTranslateTarget.MAIN } ?: return
    val running = _uiState.value.aiSubtitles.let { ui -> ui.sourceTrack?.let { TranslateSource.InFile(it) } ?: ui.source?.let { TranslateSource.AddOn(it) } }
    val wanted = currentTranslateSources().firstOrNull()
    aiReport("translate from ${choice::class.simpleName}")
    if (wanted == null || wanted.toChoice() == running?.toChoice()) return
    requestAiTranslation(AiTranslateTarget.MAIN, session.language.code)
}

private fun PlayerRuntimeController.currentTranslateSources(): List<TranslateSource> {
    val state = _uiState.value
    return translateSources(
        offerCandidates(state.addonSubtitles, state.aiSubtitles.englishSources), state.subtitleTracks, state.selectedAddonSubtitle,
        state.selectedSubtitleTrackIndex, state.installedSubtitleAddonOrder, aiReleaseName(), aiSubs.sourceChoice, aiSubs.pickedUrl
    )
}

private fun PlayerRuntimeController.watchAiSubtitles() {
    if (isUsingMpvEngine()) {
        if (aiSubs.session != null) stopAiTranslation(remember = false)
        return
    }
    if (currentVideoId != aiSubs.videoSeen) {
        // The previous video's list stays until the new one loads; the first video has none to wait out.
        aiSubs.staleList = if (aiSubs.videoSeen == null) null else _uiState.value.addonSubtitles
        aiSubs.videoSeen = currentVideoId
        aiSubs.sourceCheckJob?.cancel()
        aiSubs.checkedBody = null
        (aiSubs.second as? SecondSubtitleChoice.Human)?.let { old ->
            selectSecondSubtitle(SecondSubtitleChoice.Off)
            aiSubs.secondLanguageWanted = normalizeOverlayLanguageKey(old.subtitle.lang)
        }
        if (aiSubs.sourceChoice != TranslateSourceChoice.Automatic && aiSubs.sourceChoiceTitle != aiTitleKey()) {
            setTranslateSourceChoice(TranslateSourceChoice.Automatic)
        }
    }
    aiSubs.secondLanguageWanted?.let { language ->
        val state = _uiState.value
        if (state.addonSubtitles !== aiSubs.staleList) {
            secondSubtitleFiles(state.addonSubtitles, state.installedSubtitleAddonOrder)[language]?.firstOrNull()?.let {
                aiSubs.secondLanguageWanted = null
                selectSecondSubtitle(SecondSubtitleChoice.Human(it))
            }
        }
    }
    val session = aiSubs.session
    if (session != null) {
        if (session.videoId != currentVideoId) {
            stopAiTranslation(remember = false)
            return
        }
        val track = session.track
        if (session.libassAss) {
            val base = LibassExternalText.base
            if (session.ready && base != null && base !== session.assSeen) {
                val first = session.assSeen == null
                session.assSeen = base
                feedAiLines(session, first) { AssTranslation.dialogue(base).map { SourceLine(it.startMs, it.key) } }
            }
            applyAssTranslationSoon(session)
        } else if (track != null) {
            val state = _uiState.value
            val stillSelected = state.selectedAddonSubtitle == null && state.selectedSubtitleTrackIndex == track.index
            val found = if (session.ready && stillSelected) EmbeddedTextLines.linesOf(track.trackId, track.language) else null
            if (found != null && found.first != session.linesVersion) {
                val first = session.linesVersion < 0
                session.linesVersion = found.first
                feedAiLines(session, first) { found.second }
            }
        } else {
            val cues = sidecarTimedCues
            val selected = _uiState.value.selectedAddonSubtitle
            if (session.ready && cues.isNotEmpty() && cues !== session.cuesSeen && selected != null && TranslateLanguages.isEnglish(selected.lang) &&
                activeSidecarSubtitleKey != null
            ) {
                val first = session.cuesSeen == null
                session.cuesSeen = cues
                feedAiLines(session, first) { sourceLinesOf(cues) }
            }
        }
        if (session.memory.version != session.savedVersion) saveAiMemorySoon(session)
        return
    }
    maybeResumeAiTranslation()
}

/**
 * Hands the source lines to the run. A track inside the file grows as the player reads ahead, so its language is
 * checked once enough lines are in; an add-on file is checked on its first lines.
 */
private fun PlayerRuntimeController.feedAiLines(session: AiTranslationSession, first: Boolean, linesOf: () -> List<SourceLine>) {
    session.linesJob?.cancel()
    session.linesJob = scope.launch(Dispatchers.Default) {
        val lines = linesOf()
        if (!session.englishChecked && (session.track == null || lines.size >= EMBEDDED_LANGUAGE_CHECK_LINES)) {
            session.englishChecked = true
            if (!TranslateLanguages.looksEnglish(lines.map { it.key })) {
                scope.launch {
                    aiReport("source not english, translation stopped")
                    stopAiTranslation(remember = false)
                    showAiNotice(context.getString(R.string.ai_subs_no_english))
                }
                return@launch
            }
        }
        val run = session.run
        // A run that stopped (refused key, limit reached) stays stopped; a finished one picks up new lines.
        val restart = first || (session.job?.isActive != true && run.progress.value.stop == TranslateStop.NONE)
        if (restart && aiSubs.session === session) {
            session.job?.cancel()
            session.job = scope.launch(Dispatchers.Default) { run.run(lines) }
        } else {
            run.updateLines(lines)
        }
    }
}

private const val EMBEDDED_LANGUAGE_CHECK_LINES = 40
private const val ASS_APPLY_EVERY_MS = 15_000L

/**
 * Hands libass a fresh translated copy of the ASS file. libass parses the whole file again each time, so new
 * translations are gathered for a while first, and applied at once when the run has caught up.
 */
private fun PlayerRuntimeController.applyAssTranslationSoon(session: AiTranslationSession) {
    val version = session.memory.version
    if (version == session.assAppliedVersion || session.assJob?.isActive == true) return
    val now = System.currentTimeMillis()
    if (now - session.assAppliedAtMs < ASS_APPLY_EVERY_MS && session.run.progress.value.running) return
    val handler = _exoPlayer?.getAssHandlerCompat() ?: return
    val base = LibassExternalText.base ?: return
    session.assAppliedVersion = version
    session.assAppliedAtMs = now
    session.assJob = scope.launch(Dispatchers.Default) {
        val bytes = LibassExternalText.prepare(base)
        synchronized(handler) {
            if (aiSubs.session === session && LibassExternalText.base === base) handler.setExternalTrack(bytes)
        }
    }
}

private fun PlayerRuntimeController.restoreAssText() {
    val handler = _exoPlayer?.getAssHandlerCompat() ?: return
    val base = LibassExternalText.base ?: return
    scope.launch(Dispatchers.Default) {
        val bytes = LibassExternalText.prepare(base)
        synchronized(handler) { handler.setExternalTrack(bytes) }
    }
}

private fun PlayerRuntimeController.saveAiMemorySoon(session: AiTranslationSession) {
    val now = System.currentTimeMillis()
    if (now - aiSubs.lastSaveMs < SAVE_EVERY_MS && session.run.progress.value.running) return
    aiSubs.lastSaveMs = now
    session.savedVersion = session.memory.version
    val store = aiService().memoryStore
    scope.launch(Dispatchers.IO) {
        runCatching { store.save(session.contentKey, session.language.code, session.memory) }
    }
}

/**
 * The next episode in the same sitting picks translation up again while the viewer left it on; with
 * "Translate automatically" on, any film without a subtitle in the profile's language starts it.
 */
private fun PlayerRuntimeController.maybeResumeAiTranslation() {
    if (!aiSubs.sittingTranslation && !aiService().translateAutomatically) return
    val video = currentVideoId ?: return
    if (aiSubs.autoTriedOn == video) return
    val state = _uiState.value
    val candidates = aiAutoCandidates(
        loading = state.isLoadingAddonSubtitles,
        shown = state.addonSubtitles,
        shownIsStale = state.addonSubtitles === aiSubs.staleList,
        englishSources = state.aiSubtitles.englishSources,
        sourcesAreThisVideos = aiSubs.sourcesVideo == video
    ) ?: if (!state.isLoadingAddonSubtitles && hasScannedTextTracksOnce && embeddedEnglishSource(state.subtitleTracks, -1) != null) {
        emptyList()
    } else return
    if (!aiAutoStartAllowedNow(state)) {
        if (hasScannedTextTracksOnce) aiSubs.autoTriedOn = video
        return
    }
    aiSubs.autoTriedOn = video
    val service = aiService()
    val selected = state.selectedAddonSubtitle?.takeIf { picked -> state.addonSubtitles.any { it.url == picked.url } }
    val preferred = state.subtitleStyle.preferredLanguage
    val order = state.installedSubtitleAddonOrder
    val release = aiReleaseName()
    val offer = aiTranslateOffer(preferred, candidates, state.subtitleTracks, selected, order, release, aiSubs.sourceChoice, aiSubs.pickedUrl) ?: return
    val config = service.configFor(offer.language) ?: return
    if (!service.hasConsent(config.provider)) return
    // The automatic start never translates over subtitles in the viewer's language that play for this video.
    val checkOwnLanguage = !resumesTranslation(offer, aiSubs.sittingTranslation && aiSubs.sittingOverExisting)
    if (checkOwnLanguage && embeddedLanguagePresent(preferred, state.subtitleTracks)) return
    val ownLanguage = if (checkOwnLanguage) preferredLanguageEntries(preferred, candidates, selected, order) else emptyList()
    val sources = translateSources(
        candidates, state.subtitleTracks, selected, state.subtitleTracks.firstOrNull { it.isSelected }?.index ?: -1,
        order, release, aiSubs.sourceChoice, aiSubs.pickedUrl
    )
    aiSubs.sourceCheckJob?.cancel()
    aiSubs.sourceCheckJob = scope.launch {
        if (ownLanguage.isNotEmpty() && firstUsableSubtitle(ownLanguage) { loadsAsSubtitle(it) } != null) return@launch
        if (ownLanguage.isNotEmpty()) aiReport("no ${offer.language.code} subtitle loads for this video")
        val source = firstUsableSource(sources) { loadsAsSubtitle(it) }
        if (source == null) {
            aiReport("no english source loads")
            return@launch
        }
        if (currentVideoId != video || aiSubs.session != null || !aiAutoStartAllowedNow(_uiState.value)) return@launch
        aiReport(if (aiSubs.sittingTranslation) "resume on new video" else "automatic start")
        startAiTranslation(AiTranslateTarget.MAIN, offer.language, source, config, offer.languageExists && !checkOwnLanguage)
        showAiNotice(context.getString(R.string.ai_subs_auto_notice, translateLanguageLabel(offer.language), providerLabel(config.provider)))
    }
}

private fun PlayerRuntimeController.aiAutoStartAllowedNow(state: PlayerUiState): Boolean = aiAutoStartAllowed(
    sittingTranslation = aiSubs.sittingTranslation,
    translateAutomatically = aiService().translateAutomatically,
    stoppedByViewer = aiSubs.stoppedByViewer,
    subtitlesOff = viewerTurnedSubtitlesOff(state),
    tracksRead = hasScannedTextTracksOnce
)

/**
 * Whether [subtitle] gives a real subtitle for the playing video. The one already showing is judged by its lines;
 * any other is downloaded once, and kept for the player when it is picked.
 */
private suspend fun PlayerRuntimeController.loadsAsSubtitle(subtitle: Subtitle): Boolean {
    if (activeSidecarSubtitleKey == subtitle.url) {
        val shown = sidecarTimedCues
        if (shown.isNotEmpty()) return isRealSubtitle(shown)
    }
    val body = try {
        downloadSubtitleBody(subtitle.url, subtitle.lang, subtitle.headers)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        aiReport("subtitle unusable lang=${subtitle.lang} source=${subtitle.addonName}: ${e.message}")
        return false
    }
    val cues = withContext(Dispatchers.Default) { parseSidecarTimedCuesRobust(body, subtitle.url).cues }
    if (!isRealSubtitle(cues)) {
        aiReport("subtitle unusable lang=${subtitle.lang} source=${subtitle.addonName}: lines=${cues.size}")
        return false
    }
    aiSubs.checkedBody = subtitle.url to body
    return true
}

/** The body [loadsAsSubtitle] downloaded for [url], handed over once. */
internal fun PlayerRuntimeController.takeCheckedSubtitleBody(url: String): String? {
    val (checkedUrl, body) = aiSubs.checkedBody ?: return null
    if (checkedUrl != url) return null
    aiSubs.checkedBody = null
    return body
}

private fun PlayerRuntimeController.viewerTurnedSubtitlesOff(state: PlayerUiState): Boolean =
    subtitleDisabledByPersistedPreference ||
        rememberedTrackPreference?.subtitle == PlayerRuntimeController.RememberedSubtitleSelection.Disabled ||
        (isUserExplicitSubtitleSelection && state.selectedAddonSubtitle == null && state.selectedSubtitleTrackIndex == -1)

internal fun sourceLinesOf(cues: List<CuesWithTiming>): List<SourceLine> {
    val lines = ArrayList<SourceLine>(cues.size)
    for (entry in cues) {
        val text = entry.cues.mapNotNull { it.text }.joinToString("\n")
        val key = TranslationMemory.keyOf(text)
        if (key.isNotEmpty()) lines += SourceLine(entry.startTimeUs / 1_000L, key)
    }
    return lines
}

internal fun PlayerRuntimeController.onAiSubtitleEvent(event: PlayerEvent.AiSubtitles) {
    when (event) {
        is PlayerEvent.AiSubtitles.Translate -> requestAiTranslation(event.target, event.languageCode)
        is PlayerEvent.AiSubtitles.TranslateFrom -> chooseTranslateSource(event.choice)
        is PlayerEvent.AiSubtitles.Consent -> {
            val pending = aiSubs.pending
            val provider = _uiState.value.aiSubtitles.consentProvider
            aiSubs.pending = null
            _uiState.update { it.copy(aiSubtitles = it.aiSubtitles.copy(consentProvider = null)) }
            aiReport("consent ${if (event.agreed) "given" else "declined"} service=${provider?.id}")
            if (event.agreed && pending != null && provider != null) {
                aiService().giveConsent(provider)
                requestAiTranslation(pending.first, pending.second.code)
            }
        }
        PlayerEvent.AiSubtitles.Stop -> {
            aiSubs.sourceCheckJob?.cancel()
            stopAiTranslation(remember = true)
        }
        is PlayerEvent.AiSubtitles.Second -> {
            aiSubs.secondLanguageWanted = null
            selectSecondSubtitle(event.choice)
        }
        is PlayerEvent.AiSubtitles.SecondDelay -> {
            _uiState.update { it.copy(aiSubtitles = it.aiSubtitles.copy(secondDelayMs = secondDelayAfter(it.aiSubtitles.secondDelayMs, event.changeMs))) }
            lastSidecarCueSignature = null
            renderSidecarCuesAtCurrentPosition()
        }
        is PlayerEvent.AiSubtitles.SecondStyle -> {
            aiService().updateSecondStyle(event.change)
            val style = aiService().secondStyle.value
            aiSubs.appliedSecondStyle = null
            lastSidecarCueSignature = null
            _uiState.update { it.copy(aiSubtitles = it.aiSubtitles.copy(secondStyle = style)) }
            renderSidecarCuesAtCurrentPosition()
        }
    }
}

private fun PlayerRuntimeController.requestAiTranslation(target: AiTranslateTarget, languageCode: String) {
    val language = TranslateLanguages.all.firstOrNull { it.code == languageCode } ?: return
    val state = _uiState.value
    // The second line sits above the English subtitle on screen, so it is always made from an add-on file.
    val sources = if (target == AiTranslateTarget.MAIN) currentTranslateSources() else englishSourcesInOrder(
        offerCandidates(state.addonSubtitles, state.aiSubtitles.englishSources), state.selectedAddonSubtitle, state.installedSubtitleAddonOrder,
        aiReleaseName()
    ).filterNot { isStyledSubtitleUrl(it.url) }.map { TranslateSource.AddOn(it) }
    if (sources.isEmpty()) {
        aiReport("no english source")
        showAiNotice(context.getString(R.string.ai_subs_no_english))
        return
    }
    val service = aiService()
    val config = service.configFor(language)
    if (config == null) {
        aiReport("no key lang=${language.code}")
        showAiNotice(context.getString(R.string.ai_subs_needs_key))
        return
    }
    if (!service.hasConsent(config.provider)) {
        aiReport("consent asked service=${config.provider.id}")
        aiSubs.pending = target to language
        _uiState.update { it.copy(aiSubtitles = it.aiSubtitles.copy(consentProvider = config.provider)) }
        return
    }
    val overExisting = existingLanguageKey(state.subtitleStyle.preferredLanguage, state.addonSubtitles, state.subtitleTracks) != null
    val video = currentVideoId
    // The selected subtitle can be one that does not load, such as a season pack without this episode.
    aiSubs.sourceCheckJob?.cancel()
    aiSubs.sourceCheckJob = scope.launch {
        val source = firstUsableSource(sources) { loadsAsSubtitle(it) }
        if (currentVideoId != video) return@launch
        if (source == null) {
            aiReport("no english source loads")
            showAiNotice(context.getString(R.string.ai_subs_no_english))
            return@launch
        }
        startAiTranslation(target, language, source, config, overExisting)
    }
}

private fun PlayerRuntimeController.startAiTranslation(
    target: AiTranslateTarget,
    language: TranslateLanguage,
    from: TranslateSource,
    config: AskConfig,
    overExisting: Boolean
) {
    val source = (from as? TranslateSource.AddOn)?.subtitle
    val track = (from as? TranslateSource.InFile)?.track
    stopAiTranslation(remember = false)
    val service = aiService()
    if (target == AiTranslateTarget.MAIN) {
        aiSubs.sittingTranslation = true
        aiSubs.sittingOverExisting = overExisting
        aiSubs.stoppedByViewer = false
        aiSubs.autoTriedOn = currentVideoId
    }
    val contentKey = aiContentKey()
    val selected = _uiState.value.selectedAddonSubtitle
    if (source != null && selected?.url != source.url) {
        autoSubtitleSelected = true
        selectAddonSubtitle(source)
        runSelectedAutomaticSubtitleSync(source) // AutoSync hook
    } else if (track != null && (selected != null || _uiState.value.selectedSubtitleTrackIndex != track.index)) {
        onEvent(PlayerEvent.OnSelectSubtitleTrack(track.index, openPanel = false), showPlaybackControls = false)
    }
    val title = _uiState.value.contentName ?: _uiState.value.title
    val memory = TranslationMemory()
    val run = TranslationRun(
        transport = service.transport,
        config = config,
        models = service.models(config, language),
        language = language,
        title = title,
        glossary = com.nuvio.tv.core.aitranslate.TranslateGlossary.EMPTY,
        memory = memory,
        meter = service.meter,
        positionMs = { aiSubs.positionMs },
        canSend = { _uiState.value.postPlayMode !is PostPlayMode.StillWatching },
        log = ::aiReport,
        busyBeforeSwitch = TranslateModels.busyBeforeSwitch(config.provider),
        linesKeepComing = track != null,
    )
    val session = AiTranslationSession(language, config, target, memory, contentKey, currentVideoId, run, track)
    aiSubs.session = session
    if (track != null) {
        AiEmbeddedCueSwap.transform = { cues -> embeddedTranslatedCues(session, cues) }
    }
    if (source != null && target == AiTranslateTarget.MAIN && isStyledSubtitleUrl(source.url) && shouldKeepAssOnLibassMediaPath()) {
        session.libassAss = true
        LibassExternalText.transform = { text ->
            if (aiSubs.session === session) AssTranslation.translate(text) { key -> session.memory.get(key) } else text
        }
    }
    if (target == AiTranslateTarget.SECOND) {
        aiSubs.second = SecondSubtitleChoice.Ai(language.code)
        attachSecondSubtitleView(exoSubtitleViewRef?.get())
    } else if (aiSubs.second is SecondSubtitleChoice.Ai) {
        aiSubs.second = SecondSubtitleChoice.Off
    }
    _uiState.update {
        it.copy(
            aiSubtitles = it.aiSubtitles.copy(
                translating = true,
                target = target,
                languageCode = language.code,
                source = source,
                sourceTrack = track,
                serviceName = providerLabel(config.provider),
                rougher = TranslateModels.isRougher(config.provider),
                progress = TranslateProgress(running = true),
                second = aiSubs.second
            )
        )
    }
    val load = scope.launch {
        // Earlier translations and the cast names load while the subtitle downloads.
        val loaded = withContext(Dispatchers.IO) { runCatching { service.memoryStore.load(contentKey, language.code) }.getOrNull() }
        loaded?.let { memory.putAll(it.snapshot()) }
        session.savedVersion = memory.version
        aiReport("memory loaded lines=${memory.size}")
        val glossary = async { service.glossary(contentId, contentType) }
        withTimeoutOrNull(GLOSSARY_WAIT_MS) { glossary.await() }?.let { run.glossary = it }
        session.ready = true
        lastSidecarCueSignature = null
        if (track != null) AiEmbeddedCueSwap.refresh()
        run.glossary = glossary.await()
        aiReport("glossary names=${run.glossary.names.size}")
    }
    val progressWatch = scope.launch {
        run.progress.collect { progress ->
            if (aiSubs.session !== session) return@collect
            _uiState.update { it.copy(aiSubtitles = it.aiSubtitles.copy(progress = progress)) }
            if (progress.stop != TranslateStop.NONE) showAiNotice(stopText(progress.stop))
            lastSidecarCueSignature = null
            if (session.track != null) AiEmbeddedCueSwap.refresh()
        }
    }
    session.helperJobs = listOf(load, progressWatch)
    aiReport(
        "start lang=${language.code} service=${config.provider.id} models=${service.models(config, language).joinToString("+")} " +
            "target=${target.name.lowercase()} source=${source?.addonName ?: "file track " + track?.codec} engine=exo"
    )
}

/** The cues of a track inside the file, each English line with its translation once it has one. */
private fun PlayerRuntimeController.embeddedTranslatedCues(session: AiTranslationSession, cues: List<Cue>): List<Cue> {
    if (aiSubs.session !== session || session.target != AiTranslateTarget.MAIN || cues.isEmpty()) return cues
    return cues.map { cachedTranslation(it, session.memory) ?: it }
}

internal fun PlayerRuntimeController.stopAiTranslation(remember: Boolean) {
    val session = aiSubs.session ?: return
    aiSubs.session = null
    if (session.track != null) {
        AiEmbeddedCueSwap.transform = null
        AiEmbeddedCueSwap.refresh()
    }
    if (session.libassAss) {
        session.assJob?.cancel()
        LibassExternalText.transform = null
        restoreAssText()
    }
    session.job?.cancel()
    session.linesJob?.cancel()
    session.helperJobs.forEach { it.cancel() }
    val progress = session.run.progress.value
    aiReport("off lang=${session.language.code} by_viewer=$remember done=${progress.done}/${progress.total}")
    val store = aiService().memoryStore
    scope.launch(Dispatchers.IO) { runCatching { store.save(session.contentKey, session.language.code, session.memory) } }
    if (remember && session.target == AiTranslateTarget.MAIN) {
        aiSubs.sittingTranslation = false
        aiSubs.stoppedByViewer = true
    }
    if (aiSubs.second is SecondSubtitleChoice.Ai || aiSubs.second == SecondSubtitleChoice.Original) aiSubs.second = SecondSubtitleChoice.Off
    lastSidecarCueSignature = null
    _uiState.update {
        it.copy(aiSubtitles = it.aiSubtitles.copy(translating = false, progress = TranslateProgress(), second = aiSubs.second, source = null, sourceTrack = null))
    }
    renderSidecarCuesAtCurrentPosition()
}

/** The player is closing: the translations made since the last save are written on their own thread. */
internal fun PlayerRuntimeController.saveAiTranslationOnExit() {
    val session = aiSubs.session ?: return
    if (session.memory.version == session.savedVersion) return
    val store = aiService().memoryStore
    Thread({ runCatching { store.save(session.contentKey, session.language.code, session.memory) } }, "ai-subtitles-save").start()
}

/** The viewer picked another subtitle in the panel: a translation shown in its place stops. */
internal fun PlayerRuntimeController.onAiSubtitleManualChange(subtitle: Subtitle?) {
    if (aiSubs.pickedUrl != subtitle?.url) {
        aiSubs.pickedUrl = subtitle?.url
        _uiState.update { it.copy(aiSubtitles = it.aiSubtitles.copy(pickedUrl = subtitle?.url)) }
    }
    aiSubs.sourceCheckJob?.cancel()
    val session = aiSubs.session ?: return
    if (session.target == AiTranslateTarget.MAIN || subtitle == null || !TranslateLanguages.isEnglish(subtitle.lang)) {
        stopAiTranslation(remember = session.target == AiTranslateTarget.MAIN)
    }
}

private fun PlayerRuntimeController.selectSecondSubtitle(choice: SecondSubtitleChoice) {
    aiSubs.humanJob?.cancel()
    aiSubs.humanCues = emptyList()
    when (choice) {
        is SecondSubtitleChoice.Ai -> {
            requestAiTranslation(AiTranslateTarget.SECOND, choice.languageCode)
            return
        }
        is SecondSubtitleChoice.Human -> {
            if (aiSubs.session?.target == AiTranslateTarget.SECOND) stopAiTranslation(remember = false)
            val subtitle = choice.subtitle
            aiSubs.humanJob = scope.launch {
                val cues = runCatching {
                    val body = downloadSubtitleBody(subtitle.url, subtitle.lang, subtitle.headers)
                    withContext(Dispatchers.Default) { parseSidecarTimedCuesRobust(body, subtitle.url).cues }
                }.getOrElse { if (it is CancellationException) throw it else emptyList() }
                if (cues.isEmpty()) showAiNotice(context.getString(R.string.ai_subs_second_failed))
                aiReport("second file cues=${cues.size}")
                aiSubs.humanCues = cues
                lastSidecarCueSignature = null
                renderSidecarCuesAtCurrentPosition()
            }
        }
        SecondSubtitleChoice.Off, SecondSubtitleChoice.Original -> {
            if (aiSubs.session?.target == AiTranslateTarget.SECOND) stopAiTranslation(remember = false)
        }
    }
    aiSubs.second = choice
    attachSecondSubtitleView(exoSubtitleViewRef?.get())
    aiReport("second " + when (choice) {
        SecondSubtitleChoice.Off -> "off"
        SecondSubtitleChoice.Original -> "original"
        is SecondSubtitleChoice.Ai -> "ai lang=${choice.languageCode}"
        is SecondSubtitleChoice.Human -> "file lang=${choice.subtitle.lang} source=${choice.subtitle.addonName}"
    })
    lastSidecarCueSignature = null
    _uiState.update {
        val sameFile = it.aiSubtitles.second == choice
        it.copy(aiSubtitles = it.aiSubtitles.copy(second = choice, secondDelayMs = if (sameFile) it.aiSubtitles.secondDelayMs else 0))
    }
    renderSidecarCuesAtCurrentPosition()
}

internal fun secondDelayAfter(currentMs: Int, changeMs: Int?): Int =
    if (changeMs == null) 0 else (currentMs + changeMs).coerceIn(SUBTITLE_DELAY_MIN_MS, SUBTITLE_DELAY_MAX_MS)

/** The add-on files the second line can show, by language, the add-on order first; styled files need the main line's renderer. */
internal fun secondSubtitleFiles(subtitles: List<Subtitle>, installedAddonOrder: List<String>): Map<String, List<Subtitle>> {
    val order = installedAddonOrder.withIndex().associate { (index, name) -> name to index }
    return subtitles.distinctBy { it.url }
        .filterNot { isStyledSubtitleUrl(it.url) }
        .groupBy { normalizeOverlayLanguageKey(it.lang) }
        .minus("__unknown__")
        .mapValues { (_, files) -> files.sortedWith(compareBy({ if (it.isStreamProvided) 0 else 1 }, { order[it.addonName] ?: Int.MAX_VALUE })) }
}

private fun PlayerRuntimeController.showAiNotice(text: String) {
    _uiState.update { it.copy(playerNotice = text) }
    playerNoticeJob?.cancel()
    playerNoticeJob = scope.launch {
        delay(4_000L)
        _uiState.update { it.copy(playerNotice = null) }
    }
}

private fun PlayerRuntimeController.stopText(stop: TranslateStop): String = context.getString(
    when (stop) {
        TranslateStop.BAD_KEY -> R.string.ai_subs_stop_bad_key
        TranslateStop.OUT_OF_ALLOWANCE -> R.string.ai_subs_stop_allowance
        TranslateStop.CREDIT_LOW -> R.string.ai_subs_stop_openrouter_credit
        TranslateStop.DAILY_LIMIT -> return context.getString(
            R.string.ai_subs_stop_daily_limit,
            aiService().dailyLimitCents?.let(::formatUsdCents).orEmpty()
        )
        TranslateStop.MODELS_REFUSED -> R.string.ai_subs_stop_models
        TranslateStop.REJECTED -> R.string.ai_subs_stop_rejected
        TranslateStop.FAILING -> R.string.ai_subs_stop_failing
        TranslateStop.BUSY -> R.string.ai_subs_stop_busy
        TranslateStop.NO_LINES, TranslateStop.NONE -> R.string.ai_subs_no_english
    }
)

/** Goes into the playback recorder that "Report a problem" sends, and the log. */
private fun aiReport(line: String) {
    Log.i(TAG, line)
    com.nuvio.tv.core.report.PlaybackRecorder.event(com.nuvio.tv.core.report.RecorderEvent.AI_SUBTITLES, line)
}

internal fun formatUsdCents(cents: Int): String = "US$" + String.format(java.util.Locale.ROOT, "%.2f", cents / 100.0)

internal fun providerLabel(provider: AskProvider): String = when (provider) {
    AskProvider.OPENROUTER -> "OpenRouter"
    AskProvider.GEMINI -> "Gemini"
    AskProvider.GROQ -> "Groq"
    AskProvider.CHATGPT -> "OpenAI"
    AskProvider.CLAUDE -> "Claude"
}

/** The main line's cues, with the translation in place of each English line that has one. */
internal fun PlayerRuntimeController.aiMainCues(active: List<Cue>): List<Cue> {
    val session = aiSubs.session ?: return active
    if (session.target != AiTranslateTarget.MAIN || session.track != null || active.isEmpty()) return active
    if (!TranslateLanguages.isEnglish(_uiState.value.selectedAddonSubtitle?.lang)) return active
    return active.map { cachedTranslation(it, session.memory) ?: it }
}

/** The translation of [cue] built once per memory version, so a cue on screen costs nothing per tick. */
private fun PlayerRuntimeController.cachedTranslation(cue: Cue, memory: TranslationMemory): Cue? = synchronized(aiSubs.cueCache) {
    val version = memory.version
    aiSubs.cueCache[cue]?.takeIf { it.first == version }?.let { return it.second }
    if (aiSubs.cueCache.size > CUE_CACHE_SIZE) aiSubs.cueCache.clear()
    translatedCue(cue, memory).also { aiSubs.cueCache[cue] = version to it }
}

private const val CUE_CACHE_SIZE = 64

/** Each cue whose English text is in [memory] gets its translation; position and timing stay as they are. */
internal fun translateCues(active: List<Cue>, memory: TranslationMemory): List<Cue> =
    active.map { translatedCue(it, memory) ?: it }

private fun translatedCue(cue: Cue, memory: TranslationMemory): Cue? {
    val text = cue.text ?: return null
    val translated = memory.get(TranslationMemory.keyOf(text)) ?: return null
    return cue.buildUpon().setText(keepWholeLineStyle(text, translated)).build()
}

/** A line that was italic from start to end stays italic in translation. */
internal fun keepWholeLineStyle(original: CharSequence, translated: String): CharSequence {
    if (original !is Spanned || original.isEmpty()) return translated
    val italic = original.getSpans(0, original.length, StyleSpan::class.java).any { span ->
        (span.style and Typeface.ITALIC) != 0 && original.getSpanStart(span) <= firstVisible(original) &&
            original.getSpanEnd(span) >= original.length - trailingBlank(original)
    }
    if (!italic) return translated
    return SpannableString(translated).apply { setSpan(StyleSpan(Typeface.ITALIC), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
}

private fun firstVisible(text: CharSequence): Int = text.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)

private fun trailingBlank(text: CharSequence): Int = text.length - 1 - text.indexOfLast { !it.isWhitespace() }

/** The second line's cues at this moment, before sanitising and styling. */
internal fun PlayerRuntimeController.aiSecondCues(englishActive: List<Cue>, undelayedUs: Long): List<Cue> =
    when (val choice = aiSubs.second) {
        SecondSubtitleChoice.Off -> emptyList()
        SecondSubtitleChoice.Original ->
            if (aiSubs.session?.target == AiTranslateTarget.MAIN) englishActive else emptyList()
        is SecondSubtitleChoice.Ai -> {
            val session = aiSubs.session
            if (session == null || session.target != AiTranslateTarget.SECOND) emptyList()
            else englishActive.mapNotNull { cachedTranslation(it, session.memory) }
        }
        is SecondSubtitleChoice.Human -> collectActiveSidecarCues(
            aiSubs.humanCues, (undelayedUs - _uiState.value.aiSubtitles.secondDelayMs * 1_000L).coerceAtLeast(0L)
        )
    }.map { cue -> cue.buildUpon().clearPositionForSecondLine().build() }

/** The second line places itself; an add-on file's own positions would put it on top of the main line. */
private fun Cue.Builder.clearPositionForSecondLine(): Cue.Builder =
    setLine(Cue.DIMEN_UNSET, Cue.LINE_TYPE_FRACTION).setPosition(Cue.DIMEN_UNSET).setSize(Cue.DIMEN_UNSET)

internal fun PlayerRuntimeController.aiSignature(): Long {
    val session = aiSubs.session
    var hash = (session?.memory?.version?.toLong() ?: -1L)
    hash = hash * 31 + (session?.target?.ordinal ?: -1)
    hash = hash * 31 + aiSubs.second.hashCode()
    hash = hash * 31 + aiSubs.humanCues.size
    hash = hash * 31 + _uiState.value.aiSubtitles.secondStyle.hashCode()
    return hash
}

/** Puts the second subtitle view next to the main one, in the same frame, so both follow the picture. */
internal fun PlayerRuntimeController.attachSecondSubtitleView(main: SubtitleView?) {
    if (aiSubs.second == SecondSubtitleChoice.Off) return
    val parent = main?.parent as? ViewGroup
    val existing = aiSubs.secondViewRef?.get()
    if (main == null || parent == null) return
    if (existing != null && existing.parent === parent) return
    (existing?.parent as? ViewGroup)?.removeView(existing)
    val second = SubtitleView(main.context).apply {
        id = R.id.ai_second_subtitle_view
        isFocusable = false
    }
    val index = parent.indexOfChild(main) + 1
    parent.addView(second, index, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    aiSubs.secondViewRef = WeakReference(second)
    aiSubs.appliedSecondStyle = null
    aiSubs.lastLayout = Long.MIN_VALUE
}

/** Draws [cues] on the second line with its own style, placed above the main line or at the top. Main thread. */
internal fun PlayerRuntimeController.showSecondSubtitle(cues: List<Cue>, mainTexts: List<CharSequence>) {
    if (aiSubs.second == SecondSubtitleChoice.Off) {
        if (aiSubs.secondShown) {
            aiSubs.secondViewRef?.get()?.setCues(emptyList())
            aiSubs.secondShown = false
        }
        return
    }
    val view = aiSubs.secondViewRef?.get() ?: return
    aiSubs.secondShown = true
    val ui = _uiState.value
    val styleSetting = ui.aiSubtitles.secondStyle
    val style = styleSetting.resolve(ui.subtitleStyle, ui.isHdrVideo)
    if (aiSubs.appliedSecondStyle != style) {
        aiSubs.appliedSecondStyle = style
        view.applySecondLineStyle(style)
        aiSubs.lastLayout = Long.MIN_VALUE
    }
    aiSubs.shownMainTexts = mainTexts
    placeSecondLine(view, styleSetting, style)
    val placed = if (styleSetting.position == SecondSubtitlePosition.TOP) {
        cues.map { it.buildUpon().setLine(0.06f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START).build() }
    } else cues
    val edgeSpan = subtitleEdgeSpan(style)
    val lineHeightSpan = subtitleLineHeightSpan(view.context, style)
    view.setCues(placed.map { aiSubs.secondPresentation.apply(it, style, ui.isEditingHdrSubtitleStyle, false, edgeSpan, lineHeightSpan) })
}

/** Keeps the second line clear of the main one when the main line grows, the controls lift it, or the view resizes. */
internal fun PlayerRuntimeController.relayoutSecondSubtitle() {
    if (aiSubs.second == SecondSubtitleChoice.Off) return
    if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return
    val view = aiSubs.secondViewRef?.get() ?: return
    val style = aiSubs.appliedSecondStyle ?: return
    placeSecondLine(view, _uiState.value.aiSubtitles.secondStyle, style)
}

private fun PlayerRuntimeController.placeSecondLine(view: SubtitleView, setting: SecondSubtitleStyle, style: SubtitleStyleSettings) {
    val main = exoSubtitleViewRef?.get() ?: return
    val height = view.height
    if (height <= 0 || setting.position == SecondSubtitlePosition.TOP) {
        if (setting.position == SecondSubtitlePosition.TOP) view.setBottomPaddingFraction(0f)
        return
    }
    val mainFraction = (main.getTag(R.id.subtitle_view_bottom_fraction_tag) as? Float) ?: 0.08f
    val mainPadding = main.paddingBottom
    val mainStyle = _uiState.value.effectiveSubtitleStyle
    val metrics = view.resources.displayMetrics
    val mainSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, EXO_SUBTITLE_BASE_SP * mainStyle.size / 100f, metrics)
    val secondSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, EXO_SUBTITLE_BASE_SP * style.size / 100f, metrics)
    // Measured only when the main line's text, size or the width changes, not on every tick.
    val measureKey = Triple<Any?, Float, Int>(aiSubs.shownMainTexts, mainSizePx, view.width)
    if (aiSubs.measuredFor?.let { it.first === measureKey.first && it.second == mainSizePx && it.third == view.width } != true) {
        aiSubs.measuredFor = measureKey
        aiSubs.measuredPx = mainBlockHeightPx(aiSubs.shownMainTexts, mainSizePx, view.width, resolvedSubtitleTypeface(view.context, mainStyle))
    }
    val blockPx = aiSubs.measuredPx
    val key = (mainFraction.toBits().toLong() * 31 + mainPadding) * 31 + blockPx * 31 + height
    if (key == aiSubs.lastLayout) return
    aiSubs.lastLayout = key
    val mainBottom = mainPadding + (height - mainPadding) * mainFraction
    val gap = secondSizePx * SECOND_LINE_GAP
    view.setPadding(0, 0, 0, 0)
    view.setBottomPaddingFraction(secondLineBottomFraction(mainBottom, blockPx.toFloat(), gap, height.toFloat()))
}

private const val SECOND_LINE_GAP = 0.25f
/** Media3 pads each cue box by this share of the text size. */
private const val AI_SUBTITLE_INNER_PADDING_RATIO = 0.125f

/** Where the second line's bottom sits, as a share of the view's height: just above the main line. */
internal fun secondLineBottomFraction(mainBottomPx: Float, mainBlockPx: Float, gapPx: Float, heightPx: Float): Float {
    if (heightPx <= 0f) return 0f
    return ((mainBottomPx + mainBlockPx + gapPx) / heightPx).coerceIn(0f, 0.9f)
}

private fun mainBlockHeightPx(texts: List<CharSequence>, textSizePx: Float, viewWidth: Int, typeface: Typeface): Int {
    if (texts.isEmpty() || viewWidth <= 0) return 0
    val padding = textSizePx * AI_SUBTITLE_INNER_PADDING_RATIO
    val width = (viewWidth - padding * 2).toInt().coerceAtLeast(1)
    val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        textSize = textSizePx
        this.typeface = typeface
    }
    return texts.sumOf { text ->
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setAlignment(Layout.Alignment.ALIGN_CENTER).build().height
    } + (padding * 2 * texts.size).toInt()
}

private fun SubtitleView.applySecondLineStyle(style: SubtitleStyleSettings) {
    setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, EXO_SUBTITLE_BASE_SP * (style.size / 100f))
    setApplyEmbeddedFontSizes(false)
    val edges = exoSubtitleEdges(style)
    setStyle(
        CaptionStyleCompat(
            style.textColor,
            edges.background,
            android.graphics.Color.TRANSPARENT,
            edges.edgeType,
            edges.edgeColor,
            resolvedSubtitleTypeface(context, style)
        )
    )
    setApplyEmbeddedStyles(true)
}

internal fun PlayerRuntimeController.clearSecondSubtitle() {
    aiSubs.secondViewRef?.get()?.setCues(emptyList())
}

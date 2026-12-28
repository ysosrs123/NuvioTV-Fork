package com.nuvio.tv.ui.screens.search

import androidx.compose.foundation.BorderStroke
import com.nuvio.tv.ui.v2.components.arcControlFocusContent
import com.nuvio.tv.ui.v2.components.arcControlSurface
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.arcLook
import com.nuvio.tv.ui.v2.components.sidebarPageContent

import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.appearance.V2Atmosphere
import com.nuvio.tv.ui.v2.components.nuvioControlSurface
import com.nuvio.tv.ui.v2.components.nuvioV2Focus
import com.nuvio.tv.ui.v2.components.GlassRole
import com.nuvio.tv.ui.v2.components.nuvioGlass

import com.nuvio.tv.ui.util.isRtlLayout
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.screens.home.HeroBackdropState

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.focusGroup
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.ui.util.recompositionHighlighter
import com.nuvio.tv.ui.util.dpadRepeatThrottle
import com.nuvio.tv.ui.util.ImeTeardownKeyBypass
import com.nuvio.tv.ui.util.imeTeardownKeyBypass
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.nuvio.tv.ui.util.RtlKeyUtils
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.nuvio.tv.ui.light.Button
import com.nuvio.tv.ui.light.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.nuvio.tv.ui.light.IconButton as TvIconButton
import com.nuvio.tv.ui.light.IconButtonDefaults as TvIconButtonDefaults
import androidx.tv.material3.Text
import com.nuvio.tv.ui.components.CatalogRowSection
import com.nuvio.tv.ui.components.EmptyScreenState
import com.nuvio.tv.ui.components.ErrorState
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.rememberPosterCardStyle
import com.nuvio.tv.domain.model.DiscoverLocation
import com.nuvio.tv.domain.model.stableKey
import android.view.inputmethod.CompletionInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R

/** Skeleton rows shown while a search is pending, matching the two mobile renders. */
private const val SEARCH_SKELETON_ROW_COUNT = 2
private const val VOICE_SEARCH_PAUSE_MS = 2_000L

internal fun voiceSearchWords(final: String?, partial: String): String =
    final?.withoutBidiMarks()?.trim()?.takeIf(String::isNotEmpty) ?: partial.withoutBidiMarks().trim()

private fun String.withoutBidiMarks(): String = replace("\u200E", "").replace("\u200F", "")

internal fun voiceSearchWordsOnError(error: Int, partial: String): String? = when (error) {
    SpeechRecognizer.ERROR_CLIENT,
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> null
    else -> partial.withoutBidiMarks().trim().takeIf(String::isNotEmpty)
}

private const val IME_FOCUS_RESET_WINDOW_MS = 500L

private val NAVIGATION_KEYS = setOf(
    KeyEvent.KEYCODE_DPAD_UP,
    KeyEvent.KEYCODE_DPAD_DOWN,
    KeyEvent.KEYCODE_DPAD_LEFT,
    KeyEvent.KEYCODE_DPAD_RIGHT,
    KeyEvent.KEYCODE_DPAD_CENTER,
    KeyEvent.KEYCODE_ENTER,
    KeyEvent.KEYCODE_NUMPAD_ENTER
)

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SearchScreen(
    viewModel: SearchViewModel = hiltViewModel(),
    onNavigateToDetail: (String, String, String) -> Unit,
    onNavigateToSeeAll: (catalogId: String, addonId: String, type: String) -> Unit = { _, _, _ -> },
    onOpenDiscover: () -> Unit = {},
    onAskScout: (String) -> Unit = {},
    askAccess: com.nuvio.tv.ui.screens.scout.ask.AskAccessViewModel = hiltViewModel()
) {
    val askHasKey by askAccess.hasKey.collectAsState()
    var askLineFocusCount by remember { mutableStateOf(0) }
    val askLineFocus = remember { FocusRequester() }
    val isV2 = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null
    val artworkAccent = com.nuvio.tv.ui.v2.appearance.LocalArtworkAccent.current
    var focusedResultsRow by remember { mutableStateOf<String?>(null) }
    val uiState by viewModel.uiState.collectAsState()
    var resultPicked by remember(uiState.query, uiState.submittedQuery) { mutableStateOf(false) }
    if (resultPicked) com.nuvio.tv.ui.v2.appearance.HoldArtworkAccent()
    val watchedMovieIds by viewModel.watchedMovieIds.collectAsState()
    val watchedSeriesIds by viewModel.watchedSeriesIds.collectAsState()
    val context = LocalContext.current
    val view = LocalView.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val strVoiceNoSpeech = stringResource(R.string.search_voice_no_speech)
    val strVoiceMicPermission = stringResource(R.string.search_voice_mic_permission)
    val strVoiceFailed = stringResource(R.string.search_voice_failed)
    val strVoiceUnavailable = stringResource(R.string.search_voice_unavailable)
    val voiceFocusRequester = remember { FocusRequester() }
    val searchFocusRequester = remember { FocusRequester() }
    val discoverFirstItemFocusRequester = remember { FocusRequester() }
    val recentClearHistoryFocusRequester = remember { FocusRequester() }
    val discoverButtonFocusRequester = remember { FocusRequester() }
    var isSearchFieldFocused by remember { mutableStateOf(false) }
    // Track the whole input row, including voice and Discover.
    var inputRowHasFocus by remember { mutableStateOf(false) }
    var isRecentSearchSectionFocused by remember { mutableStateOf(false) }
    var focusResults by remember { mutableStateOf(false) }
    var pendingFocusMoveToResultsQuery by remember { mutableStateOf<String?>(null) }
    var isVoiceListening by remember { mutableStateOf(false) }
    var voiceRmsLevel by remember { mutableStateOf(0f) }
    var voicePartial by remember { mutableStateOf("") }
    val voiceTry = remember { VoiceTry() }
    var discoverFocusedItemIndex by rememberSaveable { mutableStateOf(0) }
    var restoreDiscoverFocus by rememberSaveable { mutableStateOf(false) }
    var pendingDiscoverRestoreOnResume by rememberSaveable { mutableStateOf(false) }
    val restoringSearchFocus = remember { mutableStateOf(viewModel.hasSavedSearchFocus) }
    val didRestoreSearchFocus = remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    // Latches the Back-to-field step until the user navigates, types or submits. Focus alone cannot
    // lift it: closing the Fire TV keyboard moves focus into the recent searches with no key press,
    // which would otherwise re-enable this handler.
    var backToFieldLatched by remember { mutableStateOf(false) }
    var openKeyboardAfterLatch by remember { mutableStateOf(false) }
    val fieldLeave = remember { SearchFieldLeave() }
    val onVoiceQueryResultState = rememberUpdatedState<(String) -> Unit> { recognized ->
        if (recognized.isNotBlank()) {
            backToFieldLatched = false
            viewModel.onEvent(SearchEvent.QueryChanged(recognized))
            viewModel.onEvent(SearchEvent.SubmitSearch)
            focusResults = false
            if (askHasKey && com.nuvio.tv.ui.screens.scout.ask.askLineSentence(recognized)) {
                pendingFocusMoveToResultsQuery = null
                askLineFocusCount++
            } else {
                pendingFocusMoveToResultsQuery = recognized
            }
        } else {
            com.nuvio.tv.ui.components.ArcNotice.makeText(context, strVoiceNoSpeech, Toast.LENGTH_SHORT).show()
        }
    }
    val isVoiceSearchAvailable = remember(context) { SpeechRecognizer.isRecognitionAvailable(context) }
    val topInputFocusRequester = remember(isVoiceSearchAvailable) {
        if (isVoiceSearchAvailable) voiceFocusRequester else searchFocusRequester
    }
    // Whichever of voice/text field was focused last is where Up or Back from results returns to.
    var lastInputWasVoice by remember { mutableStateOf(isVoiceSearchAvailable) }
    val lastInputFocusRequester =
        if (isVoiceSearchAvailable && lastInputWasVoice) voiceFocusRequester else searchFocusRequester
    val speechRecognizer = remember(context, isVoiceSearchAvailable) {
        if (isVoiceSearchAvailable) {
            runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        } else {
            null
        }
    }
    val buildRecognizeIntent: () -> Intent = {
        voicePartial = ""
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, VOICE_SEARCH_PAUSE_MS)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, VOICE_SEARCH_PAUSE_MS)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
    }
    val hasRecordAudioPermission by remember(context) {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var recordAudioPermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val requestAudioPermission = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        recordAudioPermissionGranted = granted
        if (granted) {
            isVoiceListening = true
            runCatching {
                speechRecognizer?.cancel()
                voiceTry.start(android.os.SystemClock.elapsedRealtime())
                speechRecognizer?.startListening(buildRecognizeIntent())
            }.onFailure {
                isVoiceListening = false
                com.nuvio.tv.ui.components.ArcNotice.makeText(context, strVoiceUnavailable, Toast.LENGTH_SHORT).show()
            }
        } else {
            com.nuvio.tv.ui.components.ArcNotice.makeText(context, strVoiceMicPermission, Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(hasRecordAudioPermission) {
        recordAudioPermissionGranted = hasRecordAudioPermission
    }
    DisposableEffect(speechRecognizer) {
        val listener = object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = voiceTry.ready()
            override fun onBeginningOfSpeech() = voiceTry.speech()
            override fun onRmsChanged(rmsdB: Float) {
                voiceTry.rms(rmsdB)
                // Normalize RMS dB to 0..1 range. Typical values: -2 (silence) to 10 (loud).
                voiceRmsLevel = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit

            override fun onError(error: Int) {
                isVoiceListening = false
                voiceRmsLevel = 0f
                Log.w("SearchScreen", "Voice recognition error: $error")
                Log.i("SearchScreen", voiceTry.line("error $error", android.os.SystemClock.elapsedRealtime()))
                val heardSoFar = voiceSearchWordsOnError(error, voicePartial)
                voicePartial = ""
                if (heardSoFar != null) {
                    onVoiceQueryResultState.value(heardSoFar)
                    return
                }
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                        com.nuvio.tv.ui.components.ArcNotice.makeText(context, strVoiceNoSpeech, Toast.LENGTH_SHORT).show()
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                    SpeechRecognizer.ERROR_CLIENT -> Unit
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        com.nuvio.tv.ui.components.ArcNotice.makeText(context, strVoiceMicPermission, Toast.LENGTH_SHORT).show()
                    else ->
                        com.nuvio.tv.ui.components.ArcNotice.makeText(context, strVoiceFailed, Toast.LENGTH_SHORT).show()
                }
            }

            override fun onResults(results: Bundle?) {
                isVoiceListening = false
                voiceRmsLevel = 0f
                val recognized = voiceSearchWords(
                    results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull(),
                    voicePartial
                )
                voicePartial = ""
                Log.i(
                    "SearchScreen",
                    voiceTry.line(
                        "result ${recognized.split(' ').count { it.isNotBlank() }} words",
                        android.os.SystemClock.elapsedRealtime()
                    )
                )
                onVoiceQueryResultState.value(recognized)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.takeIf(String::isNotBlank)
                    ?.let {
                        voicePartial = it
                        voiceTry.partial()
                    }
            }
        }

        speechRecognizer?.setRecognitionListener(listener)
        onDispose {
            speechRecognizer?.setRecognitionListener(null)
            speechRecognizer?.destroy()
        }
    }
    val launchVoiceSearch: () -> Unit = {
        if (!isVoiceSearchAvailable || speechRecognizer == null) {
            com.nuvio.tv.ui.components.ArcNotice.makeText(context, strVoiceUnavailable, Toast.LENGTH_SHORT).show()
        } else if (!recordAudioPermissionGranted) {
            requestAudioPermission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            isVoiceListening = true
            runCatching {
                speechRecognizer.cancel()
                voiceTry.start(android.os.SystemClock.elapsedRealtime())
                speechRecognizer.startListening(buildRecognizeIntent())
            }.onFailure {
                isVoiceListening = false
                com.nuvio.tv.ui.components.ArcNotice.makeText(context, strVoiceUnavailable, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val posterCardStyle = rememberPosterCardStyle(uiState.posterCardWidthDp, uiState.posterCardCornerRadiusDp)

    val trimmedQuery = remember(uiState.query) { uiState.query.trim() }
    val trimmedSubmittedQuery = remember(uiState.submittedQuery) { uiState.submittedQuery.trim() }

    // Stable per-row state maps — mirrors ClassicHomeContent pattern so
    // CatalogRowSection keeps focus when placeholder→real data transitions.
    val searchRowStates = remember { mutableMapOf<String, LazyListState>() }
    val searchRowFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val searchRowEntryFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val searchRowFocusedItemIndex = remember { mutableMapOf<String, Int>() }
    // Clears the row-local focus index so the row's entry requester moves to the first card.
    // Scoped to one row so a Back in one does not reset what the others remember.
    var focusResetCounter by remember { mutableIntStateOf(0) }
    var focusResetRowKey by remember { mutableStateOf<String?>(null) }
    // Mirrors the focused index for the active row. The map above is a plain MutableMap,
    // so its values cannot drive recomposition of the Back handler.
    val focusedResultItemIndex = remember { mutableIntStateOf(viewModel.savedFocusItemIndex.coerceAtLeast(0)) }
    var lastFocusedRowKey by remember { mutableStateOf(viewModel.savedFocusRowKey) }
    var posterOptionsRowKey by remember { mutableStateOf<String?>(null) }

    val saveSearchFocusForDetail: (String) -> Unit = { rowKey ->
        viewModel.savedFocusRowKey = rowKey
        viewModel.savedFocusItemIndex = searchRowFocusedItemIndex[rowKey] ?: 0
        viewModel.savedRowScrollPositions = searchRowStates.mapValues {
            it.value.firstVisibleItemIndex to it.value.firstVisibleItemScrollOffset
        }
        viewModel.hasSavedSearchFocus = true
    }

    // Clean up stale keys when the catalog rows change.
    val visibleRowKeys = remember(uiState.catalogRows) {
        uiState.catalogRows.mapTo(mutableSetOf()) {
            it.stableKey()
        }
    }
    // Stable list of non-empty catalog rows — mirrors ClassicHomeContent's
    // visibleHomeRows pattern so the LazyColumn receives a remember'd list.
    val visibleCatalogRows = remember(uiState.catalogRows) {
        uiState.catalogRows.filter { it.items.isNotEmpty() }
    }
    val rowTitleClashes = remember(visibleCatalogRows) { searchRowTitleClashes(visibleCatalogRows) }
    // Down from the field can come before a target is known; the first row with titles takes it then.
    val firstRealRowKey = remember(visibleCatalogRows) {
        visibleCatalogRows.firstOrNull { row ->
            row.items.firstOrNull()?.id?.startsWith("__placeholder_") != true
        }?.stableKey()
    }
    val focusTargetRowKey = uiState.focusTargetRowKey ?: firstRealRowKey
    LaunchedEffect(visibleRowKeys) {
        searchRowStates.keys.retainAll(visibleRowKeys)
        searchRowFocusRequesters.keys.retainAll(visibleRowKeys)
        searchRowEntryFocusRequesters.keys.retainAll(visibleRowKeys)
        searchRowFocusedItemIndex.keys.retainAll(visibleRowKeys)
    }

    val isDiscoverMode = remember(uiState.discoverLocation, trimmedQuery, trimmedSubmittedQuery) {
        shouldShowDiscoverInSearch(
            discoverLocation = uiState.discoverLocation,
            query = trimmedQuery,
            submittedQuery = trimmedSubmittedQuery
        )
    }
    LaunchedEffect(isDiscoverMode) {
        if (isDiscoverMode) viewModel.ensureDiscoverLoaded()
    }
    val hasPendingUnsubmittedQuery = remember(isDiscoverMode, trimmedQuery, trimmedSubmittedQuery) {
        !isDiscoverMode &&
            trimmedQuery.length >= MIN_SEARCH_QUERY_LENGTH &&
            trimmedQuery != trimmedSubmittedQuery
    }
    val showRecentSearches = remember(
        trimmedQuery,
        uiState.recentSearches
    ) {
        trimmedQuery.isEmpty() &&
            uiState.recentSearches.isNotEmpty()
    }
    val canMoveToResults = remember(
        isDiscoverMode,
        uiState.discoverResults,
        trimmedSubmittedQuery,
        uiState.catalogRows
    ) {
        if (isDiscoverMode) {
            false
        } else {
            trimmedSubmittedQuery.length >= MIN_SEARCH_QUERY_LENGTH &&
                uiState.catalogRows.any { it.items.isNotEmpty() }
        }
    }
    val showAskLine = askHasKey && !isDiscoverMode && com.nuvio.tv.ui.screens.scout.ask.askLineWanted(
        query = trimmedQuery,
        noResults = trimmedSubmittedQuery.length >= MIN_SEARCH_QUERY_LENGTH &&
            !uiState.isSearching &&
            !hasPendingUnsubmittedQuery &&
            uiState.catalogRows.none { it.items.isNotEmpty() }
    )
    LaunchedEffect(askLineFocusCount, showAskLine) {
        if (askLineFocusCount > 0 && showAskLine) runCatching { askLineFocus.requestFocus() }
    }
    val submitCurrentQuery: (String) -> Unit = { submittedQuery ->
        viewModel.onEvent(SearchEvent.SubmitSearch)
        // Submitting moves focus into the results without a key event on an on-screen keyboard.
        backToFieldLatched = false
        focusResults = false
        if (submittedQuery.length >= MIN_SEARCH_QUERY_LENGTH) {
            pendingFocusMoveToResultsQuery = submittedQuery
        } else {
            pendingFocusMoveToResultsQuery = null
        }
    }
    val handleQueryChanged: (String) -> Unit = { nextQuery ->
        // A real edit is user intent. An IME that re-commits the same text on dismiss is not.
        if (nextQuery != uiState.query) backToFieldLatched = false
        val previousQuery = uiState.query.trim()
        val trimmedNextQuery = nextQuery.trim()
        val selectedSuggestion = trimmedNextQuery.length >= MIN_SEARCH_QUERY_LENGTH &&
            trimmedNextQuery != trimmedSubmittedQuery &&
            uiState.suggestions.any { it.equals(trimmedNextQuery, ignoreCase = true) } &&
            trimmedNextQuery.startsWith(previousQuery, ignoreCase = true) &&
            trimmedNextQuery.length - previousQuery.length > 1

        focusResults = false
        pendingFocusMoveToResultsQuery = null
        viewModel.onEvent(SearchEvent.QueryChanged(nextQuery))
        if (selectedSuggestion) {
            submitCurrentQuery(trimmedNextQuery)
        }
    }
    val handleQueryCleared: () -> Unit = {
        backToFieldLatched = false
        focusResults = false
        pendingFocusMoveToResultsQuery = null
        viewModel.onEvent(SearchEvent.ClearQuery)
    }
    val listState = rememberLazyListState()
    // Lands on the results like a typed search; the field stays read-only meanwhile so no keyboard
    // opens over them. The latch is lifted once focus leaves the input row, so Back from the
    // results still steps back to the field.
    var linkLatch by remember { mutableStateOf(false) }
    var linkLatchFocused by remember { mutableStateOf(false) }
    val submitFromOutsideField: suspend (String) -> Unit = { query ->
        backToFieldLatched = true
        linkLatch = true
        linkLatchFocused = false
        submitAfterFocusMove(
            settle = {
                listState.scrollToItem(0)
                repeat(2) { withFrameNanos { } }
            },
            focusInput = {
                topInputFocusRequester.requestFocus()
                keyboardController?.hide()
            },
            submit = {
                viewModel.onEvent(SearchEvent.QueryChanged(query))
                submitCurrentQuery(query)
                backToFieldLatched = true
            }
        )
    }
    val submitRecentSearch: (String) -> Unit = { recentQuery ->
        val trimmedRecentQuery = recentQuery.trim()
        if (trimmedRecentQuery.isNotEmpty()) {
            coroutineScope.launch { submitFromOutsideField(trimmedRecentQuery) }
        }
    }

    LaunchedEffect(focusResults, isDiscoverMode, uiState.discoverResults.size) {
        if (focusResults && isDiscoverMode && uiState.discoverResults.isNotEmpty()) {
            delay(100)
            runCatching { discoverFirstItemFocusRequester.requestFocus() }
            focusResults = false
            pendingFocusMoveToResultsQuery = null
        }
    }

    // Moves in once the view model says this query's rows are ready, without waiting for every
    // catalog: a slow one can take seconds after the first rows are usable.
    LaunchedEffect(
        pendingFocusMoveToResultsQuery,
        uiState.focusReadyQuery,
        uiState.submittedQuery,
        canMoveToResults,
        isDiscoverMode
    ) {
        val pendingQuery = pendingFocusMoveToResultsQuery ?: return@LaunchedEffect
        if (uiState.submittedQuery.trim() != pendingQuery) return@LaunchedEffect
        if (uiState.focusReadyQuery != pendingQuery || !canMoveToResults) return@LaunchedEffect

        if (isDiscoverMode) {
            focusResults = true
        } else {
            // Use explicit first-item focus for deterministic landing on the first real row.
            delay(80)
            focusResults = true
        }
        pendingFocusMoveToResultsQuery = null
    }

    val initialFocusRequester = topInputFocusRequester

    LaunchedEffect(Unit) {
        if (viewModel.hasSavedSearchFocus) return@LaunchedEffect
        if (pendingDiscoverRestoreOnResume || restoreDiscoverFocus) return@LaunchedEffect
        if (SearchLaunchQuery.pending.value != null) return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        runCatching { initialFocusRequester.requestFocus() }
    }

    LaunchedEffect(Unit) {
        SearchLaunchQuery.pending.filterNotNull().collect {
            val query = SearchLaunchQuery.take() ?: return@collect
            submitFromOutsideField(query)
        }
    }
    LaunchedEffect(inputRowHasFocus, linkLatch) {
        if (!linkLatch) return@LaunchedEffect
        if (inputRowHasFocus) {
            linkLatchFocused = true
        } else if (linkLatchFocused) {
            backToFieldLatched = false
            linkLatch = false
        }
    }

    // Restore the Discover button after returning.
    LaunchedEffect(restoreDiscoverFocus) {
        if (!restoreDiscoverFocus) return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        runCatching { discoverButtonFocusRequester.requestFocus() }
        restoreDiscoverFocus = false
    }

    // Push search suggestions to the native keyboard suggestion bar. Keyed on the query as well
    // as the list: the keyboard rebuilds its strip as the query changes, so completions have to
    // be pushed again even when the list is unchanged.
    LaunchedEffect(uiState.query, uiState.suggestions) {
        val imm = context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            ?: return@LaunchedEffect
        val completions = uiState.suggestions.mapIndexed { index, name ->
            CompletionInfo(index.toLong(), index, name)
        }.toTypedArray()
        imm.displayCompletions(view, completions)
    }

    var isScreenActive by remember { mutableStateOf(true) }
    val latestPendingDiscoverRestore by rememberUpdatedState(pendingDiscoverRestoreOnResume)
    val latestInitialFocusRequester by rememberUpdatedState(initialFocusRequester)
    val latestShouldKeepSearchFocus by rememberUpdatedState(
        focusResults || uiState.isSearching || isVoiceListening
    )
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isScreenActive = true
                if (latestPendingDiscoverRestore) {
                    restoreDiscoverFocus = true
                    pendingDiscoverRestoreOnResume = false
                } else if (viewModel.hasSavedSearchFocus || didRestoreSearchFocus.value) {
                    // Returning from details — don't steal focus, CatalogRowSection
                    // already restored it or will restore it via focusedItemIndex.
                    didRestoreSearchFocus.value = false
                } else if (!latestShouldKeepSearchFocus) {
                    // Keep resume and entry consistent; ON_RESUME also fires on entry.
                    coroutineScope.launch {
                        repeat(2) { withFrameNanos { } }
                        runCatching { latestInitialFocusRequester.requestFocus() }
                    }
                }
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                isScreenActive = false
                keyboardController?.hide()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val imeTeardownKeyBypass = remember { ImeTeardownKeyBypass() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .imeTeardownKeyBypass(imeTeardownKeyBypass)
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                    keyEvent.nativeKeyEvent.keyCode in NAVIGATION_KEYS
                ) {
                    if (backToFieldLatched && isSearchFieldFocused &&
                        keyEvent.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                    ) {
                        openKeyboardAfterLatch = true
                    }
                    backToFieldLatched = false
                    fieldLeave.keyPressed(SystemClock.uptimeMillis())
                }
                false
            }
            .background(NuvioTheme.colors.Background),
        contentAlignment = Alignment.TopCenter
    ) {
        if (isV2) V2Atmosphere(background = LocalV2Appearance.current!!.settingsBackground, titlePage = isDiscoverMode)

        // The row focus lands on may sit below rows that are still loading, out of view and not
        // built yet, so bring it into view for its focus request to run.
        LaunchedEffect(focusResults, focusTargetRowKey) {
            val targetKey = focusTargetRowKey ?: return@LaunchedEffect
            if (!focusResults || isDiscoverMode) return@LaunchedEffect
            if (listState.layoutInfo.visibleItemsInfo.any { it.key == targetKey }) return@LaunchedEffect
            val rowIndex = visibleCatalogRows.indexOfFirst { it.stableKey() == targetKey }
            // The input field is the first item of the list.
            if (rowIndex >= 0) listState.scrollToItem(rowIndex + 1)
        }

        // Step back within Search before falling through to the root handler.
        val focusedRowKey = lastFocusedRowKey
        val focusedItemIndex = focusedResultItemIndex.intValue
        BackHandler(
            enabled = isScreenActive && !inputRowHasFocus && !backToFieldLatched &&
                (isRecentSearchSectionFocused || (!isDiscoverMode && focusedRowKey != null))
        ) {
            if (!isRecentSearchSectionFocused && focusedItemIndex > 0 && focusedRowKey != null) {
                searchRowFocusedItemIndex[focusedRowKey] = 0
                focusedResultItemIndex.intValue = 0
                focusResetRowKey = focusedRowKey
                focusResetCounter++
                coroutineScope.launch {
                    // Let the reset take effect so the entry requester moves to the first card.
                    repeat(2) { withFrameNanos { } }
                    searchRowStates[focusedRowKey]?.scrollToItem(0)
                    searchRowEntryFocusRequesters[focusedRowKey]
                        ?.let { runCatching { it.requestFocus() } }
                }
            } else {
                focusResults = false
                pendingFocusMoveToResultsQuery = null
                backToFieldLatched = true
                coroutineScope.launch {
                    listState.scrollToItem(0)
                    runCatching { lastInputFocusRequester.requestFocus() }
                    // The focus request can start an input session and show the keyboard.
                    keyboardController?.hide()
                }
            }
        }

        // The field stays read-only while latched, so no input session starts there. An OK on it
        // lifts the latch; open the keyboard once the field takes input again.
        LaunchedEffect(backToFieldLatched, openKeyboardAfterLatch) {
            if (backToFieldLatched || !openKeyboardAfterLatch) return@LaunchedEffect
            openKeyboardAfterLatch = false
            repeat(2) { withFrameNanos { } }
            if (isSearchFieldFocused) keyboardController?.show()
        }

        // Skip the initial composition; there is nothing stale to reset yet.
        var lastScrollResetQuery by remember { mutableStateOf(uiState.query) }
        LaunchedEffect(uiState.query) {
            if (uiState.query == lastScrollResetQuery) return@LaunchedEffect
            lastScrollResetQuery = uiState.query
            // Clear stale focus so the restorer cannot return to an item from the previous query.
            searchRowFocusedItemIndex.clear()
            focusedResultItemIndex.intValue = 0
            // Clear saved offsets too; rebuilt rows can otherwise inherit the old query's position.
            viewModel.savedRowScrollPositions = emptyMap()
            listState.scrollToItem(0)
            // Snapshot the states because scrollToItem suspends.
            searchRowStates.values.toList().forEach { it.scrollToItem(0) }
        }

        LazyColumn(
            modifier = Modifier
                .sidebarPageContent()
                .fillMaxSize()
                .recompositionHighlighter()
                .dpadRepeatThrottle(),
            state = listState,
            contentPadding = PaddingValues(
                top = if (isDiscoverMode) 10.dp else NuvioTheme.spacing.lg,
                bottom = NuvioTheme.spacing.lg
            ),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
        ) {
            item(key = "search_input") {
                SearchInputField(
                    modifier = Modifier.onFocusChanged { inputRowHasFocus = it.hasFocus },
                    query = uiState.query,
                    canMoveToResults = canMoveToResults && !showAskLine,
                    voiceFocusRequester = if (isVoiceSearchAvailable) voiceFocusRequester else null,
                    searchFocusRequester = searchFocusRequester,
                    readOnly = backToFieldLatched,
                    onSearchFieldFocusChanged = { focused ->
                        isSearchFieldFocused = focused
                        fieldLeave.fieldFocusChanged(focused, SystemClock.uptimeMillis())
                        imeTeardownKeyBypass.onTextFieldFocusChanged(focused)
                        if (focused) lastInputWasVoice = false
                    },
                    onVoiceFocusChanged = { focused -> if (focused) lastInputWasVoice = true },
                    onQueryChanged = handleQueryChanged,
                    onQueryCleared = handleQueryCleared,
                    onSubmit = {
                        submitCurrentQuery(uiState.query.trim())
                    },
                    showVoiceSearch = isVoiceSearchAvailable,
                    isVoiceListening = isVoiceListening,
                    voiceRmsLevel = voiceRmsLevel,
                    onVoiceSearch = launchVoiceSearch,
                    onMoveToResults = {
                        // D-pad down from the text field is the user's confirmation that the
                        // live-search results are useful, even before a particular card opens.
                        viewModel.onEvent(SearchEvent.RememberSearchFromTextInput)
                        focusResults = true
                    },
                    onOpenDiscover = {
                        // Arm the restore so coming back lands on this button rather than the
                        // default entry focus.
                        pendingDiscoverRestoreOnResume = true
                        onOpenDiscover()
                    },
                    discoverFocusRequester = discoverButtonFocusRequester,
                    showDiscoverButton = uiState.discoverLocation == DiscoverLocation.IN_SEARCH,
                    keyboardController = keyboardController,
                    clearHistoryFocusRequester = if (showRecentSearches) recentClearHistoryFocusRequester else null,
                    isScreenActive = isScreenActive
                )
            }

            if (showAskLine) {
                item(key = "ask_scout") {
                    com.nuvio.tv.ui.screens.scout.ask.AskSearchLine(
                        query = trimmedQuery,
                        onClick = { onAskScout(trimmedQuery) },
                        modifier = Modifier.focusRequester(askLineFocus)
                    )
                }
            }

            if (isDiscoverMode) {
                if (showRecentSearches) {
                    item(key = "recent_searches") {
                        RecentSearchesSection(
                            recentSearches = uiState.recentSearches,
                            onSearchSelected = submitRecentSearch,
                            onClearHistory = {
                                viewModel.onEvent(SearchEvent.ClearRecentSearches)
                            },
                            onRemoveSearch = { query ->
                                viewModel.onEvent(SearchEvent.RemoveRecentSearch(query))
                            },
                            onSectionFocusChanged = { focused ->
                                if (focused && !isRecentSearchSectionFocused && fieldLeave.wasNotTheViewer(SystemClock.uptimeMillis())) {
                                    backToFieldLatched = true
                                    coroutineScope.launch {
                                        withFrameNanos { }
                                        runCatching { searchFocusRequester.requestFocus() }
                                        keyboardController?.hide()
                                    }
                                }
                                isRecentSearchSectionFocused = focused
                            },
                            clearHistoryFocusRequester = recentClearHistoryFocusRequester,
                            emptyHistoryFocusRequester = searchFocusRequester,
                            modifier = Modifier.padding(horizontal = 52.dp)
                        )
                    }
                } else {
                    item(key = "search_start") {
                        EmptyScreenState(
                            title = stringResource(R.string.search_start_title),
                            subtitle = stringResource(R.string.search_start_subtitle),
                            icon = Icons.Default.Search
                        )
                    }
                }
            } else {
                // The "press Done to search" hint is gone: search now runs as you type, so the
                // instruction is wrong, and it was re-appearing on every keystroke. Neither the
                // mobile nor the desktop client shows an equivalent message.

                when {
                    trimmedSubmittedQuery.length < MIN_SEARCH_QUERY_LENGTH && !hasPendingUnsubmittedQuery -> {
                        item {
                            if (showRecentSearches) {
                                RecentSearchesSection(
                                    recentSearches = uiState.recentSearches,
                                    onSearchSelected = submitRecentSearch,
                                    onClearHistory = {
                                        viewModel.onEvent(SearchEvent.ClearRecentSearches)
                                    },
                                    onRemoveSearch = { query ->
                                        viewModel.onEvent(SearchEvent.RemoveRecentSearch(query))
                                    },
                                    onSectionFocusChanged = { focused ->
                                        isRecentSearchSectionFocused = focused
                                    },
                                    clearHistoryFocusRequester = recentClearHistoryFocusRequester,
                                    emptyHistoryFocusRequester = searchFocusRequester,
                                    modifier = Modifier.padding(horizontal = 52.dp)
                                )
                            } else {
                                EmptyScreenState(
                                    title = stringResource(R.string.search_start_title),
                                    subtitle = if (uiState.discoverLocation == DiscoverLocation.OFF) {
                                        stringResource(R.string.search_start_subtitle_no_discover)
                                    } else {
                                        stringResource(R.string.search_start_subtitle)
                                    },
                                    icon = Icons.Default.Search
                                )
                            }
                        }
                    }

                    // Nothing to show yet, either still waiting on the debounce or on the first
                    // responses. Mobile renders skeleton rows for both, so this does too. Unlike
                    // mobile it only applies with an empty screen: mobile swaps results out for
                    // skeletons on every keystroke, which on a remote reads as flicker because each
                    // letter outlasts the debounce, so existing results are kept instead.
                    (hasPendingUnsubmittedQuery || uiState.isSearching) && visibleCatalogRows.isEmpty() -> {
                        items(SEARCH_SKELETON_ROW_COUNT, key = { "search_skeleton_$it" }, contentType = { "catalog_row" }) { index ->
                            val skeletonRow = remember(index) {
                                com.nuvio.tv.domain.model.CatalogRow(
                                    addonId = "__skeleton",
                                    addonName = "",
                                    addonBaseUrl = "",
                                    catalogId = "skeleton_$index",
                                    catalogName = "",
                                    type = com.nuvio.tv.domain.model.ContentType.MOVIE,
                                    items = (0 until 8).map { i ->
                                        com.nuvio.tv.domain.model.MetaPreview(
                                            id = "__placeholder_skeleton_${index}_$i",
                                            type = com.nuvio.tv.domain.model.ContentType.MOVIE,
                                            name = " ",
                                            poster = com.nuvio.tv.domain.model.PLACEHOLDER_IMAGE_URL,
                                            posterShape = com.nuvio.tv.domain.model.PosterShape.POSTER,
                                            background = null,
                                            logo = null,
                                            description = null,
                                            releaseInfo = " ",
                                            imdbRating = null,
                                            genres = emptyList()
                                        )
                                    },
                                    isLoading = true
                                )
                            }
                            CatalogRowSection(
                                catalogRow = skeletonRow,
                                onItemClick = { _, _, _ -> },
                                posterCardStyle = posterCardStyle,
                                showAddonName = uiState.catalogAddonNameEnabled,
                                modifier = Modifier.padding(bottom = 24.dp)
                            )
                        }
                    }

                    uiState.error != null && uiState.catalogRows.isEmpty() -> {
                        item {
                            ErrorState(
                                message = uiState.error ?: stringResource(R.string.search_error_failed),
                                onRetry = { viewModel.onEvent(SearchEvent.Retry) }
                            )
                        }
                    }

                    !uiState.isSearching && !hasPendingUnsubmittedQuery && visibleCatalogRows.isEmpty() -> {
                        item {
                            EmptyScreenState(
                                title = stringResource(R.string.search_no_results_title),
                                subtitle = stringResource(R.string.search_no_results_subtitle),
                                icon = Icons.Default.Search
                            )
                        }
                    }

                    else -> {
                        itemsIndexed(
                            items = visibleCatalogRows,
                            key = { _, item -> item.stableKey() },
                            contentType = { _, _ -> "catalog_row" }
                        ) { index, catalogRow ->
                            val catalogKey = catalogRow.stableKey()
                            val isPlaceholder = catalogRow.isLoading &&
                                catalogRow.items.firstOrNull()?.id?.startsWith("__placeholder_") == true
                            val hasEnoughForSeeAll = !isPlaceholder && catalogRow.items.size >= 15

                            val listState = searchRowStates.getOrPut(catalogKey) {
                                val saved = viewModel.savedRowScrollPositions[catalogKey]
                                LazyListState(
                                    firstVisibleItemIndex = saved?.first ?: 0,
                                    firstVisibleItemScrollOffset = saved?.second ?: 0
                                )
                            }
                            val rowFocusRequester = searchRowFocusRequesters.getOrPut(catalogKey) { FocusRequester() }
                            val entryFocusRequester = searchRowEntryFocusRequesters.getOrPut(catalogKey) { FocusRequester() }

                            CatalogRowSection(
                                catalogRow = catalogRow,
                                modifier = if (isV2) Modifier.onFocusChanged { state ->
                                    if (state.hasFocus) focusedResultsRow = catalogKey
                                    else if (focusedResultsRow == catalogKey) focusedResultsRow = null
                                }.focusGroup() else Modifier,
                                onItemFocus = { item ->
                                    if (isV2) {
                                        resultPicked = true
                                        artworkAccent?.select("${item.apiType}:${item.id}", item.poster)
                                    }
                                },
                                posterCardStyle = posterCardStyle,
                                showSeeAll = hasEnoughForSeeAll,
                                updatingLabel = if (catalogKey in uiState.updatingRowKeys) {
                                    stringResource(R.string.search_row_updating)
                                } else {
                                    null
                                },
                                showPosterLabels = uiState.posterLabelsEnabled,
                                showAddonName = uiState.catalogAddonNameEnabled ||
                                    catalogKey in rowTitleClashes.addonNameKeys,
                                showCatalogTypeSuffix = uiState.catalogTypeSuffixEnabled ||
                                    catalogKey in rowTitleClashes.typeSuffixKeys,
                                enableRowFocusRestorer = true,
                                rowFocusRequester = rowFocusRequester,
                                entryFocusRequester = entryFocusRequester,
                                // Anchor Up to the field; geometric focus varies with the card.
                                upFocusRequester = if (index == 0) lastInputFocusRequester else null,
                                listState = listState,
                                restorerFocusedIndex = if (restoringSearchFocus.value && catalogKey == viewModel.savedFocusRowKey) {
                                    viewModel.savedFocusItemIndex
                                } else {
                                    searchRowFocusedItemIndex[catalogKey] ?: -1
                                },
                                focusResetToken = if (catalogKey == focusResetRowKey) {
                                    "${uiState.query}#$focusResetCounter"
                                } else {
                                    uiState.query
                                },
                                isItemWatched = { item ->
                                    val isSeries = item.apiType.equals("series", ignoreCase = true) || item.apiType.equals("tv", ignoreCase = true)
                                    if (isSeries) item.id in watchedSeriesIds else item.id in watchedMovieIds
                                },
                                focusedItemIndex = when {
                                    restoringSearchFocus.value && catalogKey == viewModel.savedFocusRowKey ->
                                        viewModel.savedFocusItemIndex
                                    // The remembered card, not item 0. A query change clears
                                    // the map, so a new search still lands on the first item.
                                    focusResults && catalogKey == focusTargetRowKey ->
                                        searchRowFocusedItemIndex[catalogKey] ?: 0
                                    else -> -1
                                },
                                onItemFocused = { itemIndex ->
                                    if (focusResults) {
                                        focusResults = false
                                    }
                                    if (restoringSearchFocus.value) {
                                        restoringSearchFocus.value = false
                                        didRestoreSearchFocus.value = true
                                        viewModel.hasSavedSearchFocus = false
                                    }
                                    // User manually navigated to a row — cancel any
                                    // pending auto-focus so it doesn't steal focus later.
                                    pendingFocusMoveToResultsQuery = null
                                    searchRowFocusedItemIndex[catalogKey] = itemIndex
                                    focusedResultItemIndex.intValue = itemIndex
                                    // Prefetch meta for the focused item to warm cache for detail screen.
                                    catalogRow.items.getOrNull(itemIndex)?.let { item ->
                                        HeroBackdropState.selectPageArtwork("${item.rawType}:${item.id}",
                                            viewModel.getCachedBackdrop(item.id, item.rawType) ?: item.backdropUrl)
                                        viewModel.prefetchMetaOnFocus(item.id, item.rawType)
                                    }
                                    lastFocusedRowKey = catalogKey
                                },
                                onItemClick = { id, type, addonBaseUrl ->
                                    lastFocusedRowKey = catalogKey
                                    saveSearchFocusForDetail(catalogKey)
                                    val clickedItem = catalogRow.items.firstOrNull { it.id == id && it.apiType == type }
                                    val loaded = viewModel.getCachedBackdrop(id, type)
                                    clickedItem?.let { item ->
                                        HeroBackdropState.updateForPoster(item, enriched = loaded?.let { item.copy(background = it) })
                                    }
                                    HeroBackdropState.planHeightWith(id, type, clickedItem?.description)
                                    onNavigateToDetail(id, type, addonBaseUrl)
                                },
                                onItemLongPress = { item, addonBaseUrl ->
                                    posterOptionsRowKey = catalogKey
                                    viewModel.posterOptions.show(item, addonBaseUrl)
                                },
                                onSeeAll = {
                                    onNavigateToSeeAll(
                                        catalogRow.catalogId,
                                        catalogRow.addonId,
                                        catalogRow.apiType
                                    )
                                }
                            )
                        }

                        // Results are up but more catalogs are still answering, as on mobile.
                        if (uiState.isSearching || hasPendingUnsubmittedQuery) {
                            item(key = "search_loading_more", contentType = "catalog_row") {
                                val skeletonRow = remember {
                                    com.nuvio.tv.domain.model.CatalogRow(
                                        addonId = "__skeleton",
                                        addonName = "",
                                        addonBaseUrl = "",
                                        catalogId = "skeleton_more",
                                        catalogName = "",
                                        type = com.nuvio.tv.domain.model.ContentType.MOVIE,
                                        items = (0 until 8).map { i ->
                                            com.nuvio.tv.domain.model.MetaPreview(
                                                id = "__placeholder_skeleton_more_$i",
                                                type = com.nuvio.tv.domain.model.ContentType.MOVIE,
                                                name = " ",
                                                poster = com.nuvio.tv.domain.model.PLACEHOLDER_IMAGE_URL,
                                                posterShape = com.nuvio.tv.domain.model.PosterShape.POSTER,
                                                background = null,
                                                logo = null,
                                                description = null,
                                                releaseInfo = " ",
                                                imdbRating = null,
                                                genres = emptyList()
                                            )
                                        },
                                        isLoading = true
                                    )
                                }
                                CatalogRowSection(
                                    catalogRow = skeletonRow,
                                    onItemClick = { _, _, _ -> },
                                    posterCardStyle = posterCardStyle,
                                    showAddonName = uiState.catalogAddonNameEnabled,
                                    modifier = Modifier.padding(bottom = 24.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val posterOptionsState by viewModel.posterOptions.state.collectAsState()
    com.nuvio.tv.ui.components.posteroptions.PosterOptionsHost(
        state = posterOptionsState,
        controller = viewModel.posterOptions,
        onNavigateToDetail = { id, type, addonBaseUrl ->
            // Consume it, so a later navigation cannot reuse this row.
            posterOptionsRowKey?.let(saveSearchFocusForDetail)
            posterOptionsRowKey = null
            val clickedItem = uiState.catalogRows
                .flatMap { it.items }
                .firstOrNull { it.id == id && it.apiType == type }
                ?: uiState.discoverResults.firstOrNull { it.id == id && it.apiType == type }
            clickedItem?.let { HeroBackdropState.updateForPoster(it) }
            HeroBackdropState.planHeightWith(id, type, clickedItem?.description)
            onNavigateToDetail(id, type, addonBaseUrl)
        }
    )
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RecentSearchesSection(
    recentSearches: List<String>,
    onSearchSelected: (String) -> Unit,
    onClearHistory: () -> Unit,
    onRemoveSearch: (String) -> Unit,
    onSectionFocusChanged: (Boolean) -> Unit,
    clearHistoryFocusRequester: FocusRequester,
    emptyHistoryFocusRequester: FocusRequester,
    modifier: Modifier = Modifier
) {
    val isRtl = isRtlLayout()
    val searchFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val removeFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var pendingDownwardFocus by remember { mutableStateOf<Pair<String, String>?>(null) }
    // Downward focus enters the query column. The remove buttons are reached with right.
    val firstSearchFocusRequester = searchFocusRequesters.getOrPut(recentSearches.first()) {
        FocusRequester()
    }
    LaunchedEffect(recentSearches, pendingDownwardFocus) {
        val visibleQueries = recentSearches.toSet()
        searchFocusRequesters.keys.retainAll(visibleQueries)
        removeFocusRequesters.keys.retainAll(visibleQueries)

        val (removedQuery, replacementQuery) = pendingDownwardFocus
            ?: return@LaunchedEffect
        if (removedQuery !in visibleQueries) {
            removeFocusRequesters[replacementQuery]?.let { requester ->
                runCatching { requester.requestFocus() }
            }
            pendingDownwardFocus = null
        }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .focusGroup()
            .onFocusChanged { state ->
                onSectionFocusChanged(state.hasFocus || state.isFocused)
            },
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.search_recent_title),
                style = androidx.tv.material3.MaterialTheme.typography.titleMedium,
                color = NuvioTheme.colors.TextPrimary
            )
            var isClearHistoryFocused by remember { mutableStateOf(false) }
            Button(
                onClick = onClearHistory,
                modifier = Modifier
                    .onFocusChanged { isClearHistoryFocused = it.isFocused }
                    .recentSearchSurface(isClearHistoryFocused)
                    .focusRequester(clearHistoryFocusRequester)
                    .focusProperties {
                        down = firstSearchFocusRequester
                    },
                colors = ButtonDefaults.colors(
                    containerColor = if (LocalV2Appearance.current != null) Color.Transparent else NuvioTheme.colors.BackgroundCard,
                    contentColor = NuvioTheme.colors.TextPrimary,
                    focusedContainerColor = if (LocalV2Appearance.current != null) Color.Transparent else NuvioTheme.colors.FocusBackground,
                    focusedContentColor = recentSearchFocusedContent(NuvioTheme.colors.Primary)
                ),
                shape = ButtonDefaults.shape(RoundedCornerShape(NuvioTheme.radii.md))
            ) {
                Text(text = stringResource(R.string.search_recent_clear))
            }
        }

        recentSearches.forEachIndexed { index, recentQuery ->
            key(recentQuery) {
                val searchFocusRequester = searchFocusRequesters.getOrPut(recentQuery) {
                    FocusRequester()
                }
                val removeFocusRequester = removeFocusRequesters.getOrPut(recentQuery) {
                    FocusRequester()
                }
                val previousRemoveFocusRequester = if (index == 0) {
                    clearHistoryFocusRequester
                } else {
                    removeFocusRequesters.getOrPut(recentSearches[index - 1]) { FocusRequester() }
                }
                val nextRemoveFocusRequester = recentSearches.getOrNull(index + 1)?.let {
                    removeFocusRequesters.getOrPut(it) { FocusRequester() }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    var isSearchFocused by remember(recentQuery) { mutableStateOf(false) }
                    val searchScale by animateFloatAsState(
                        targetValue = if (LocalV2Appearance.current == null && isSearchFocused) 1.02f else 1f,
                        animationSpec = tween(durationMillis = 140),
                        label = "recentSearchScale"
                    )
                    Button(
                        onClick = { onSearchSelected(recentQuery) },
                        modifier = Modifier
                            .weight(1f)
                            .recentSearchSurface(isSearchFocused)
                            .focusRequester(searchFocusRequester)
                            .focusProperties {
                                if (isRtl) {
                                    left = removeFocusRequester
                                } else {
                                    right = removeFocusRequester
                                }
                            }
                            .onFocusChanged { isSearchFocused = it.isFocused }
                            .graphicsLayer {
                                scaleX = searchScale
                                scaleY = searchScale
                                transformOrigin = TransformOrigin(
                                    pivotFractionX = if (isRtl) 1f else 0f,
                                    pivotFractionY = 0.5f
                                )
                            },
                        colors = ButtonDefaults.colors(
                            containerColor = if (LocalV2Appearance.current != null) Color.Transparent else NuvioTheme.colors.BackgroundCard,
                            contentColor = NuvioTheme.colors.TextPrimary,
                            focusedContainerColor = if (LocalV2Appearance.current != null) Color.Transparent else NuvioTheme.colors.FocusBackground,
                            focusedContentColor = recentSearchFocusedContent(NuvioTheme.colors.Primary)
                        ),
                        scale = ButtonDefaults.scale(focusedScale = 1f),
                        shape = ButtonDefaults.shape(RoundedCornerShape(NuvioTheme.radii.md))
                    ) {
                        Text(
                            text = recentQuery,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    var isRemoveFocused by remember(recentQuery) { mutableStateOf(false) }
                    TvIconButton(
                        onClick = {
                            val nextQuery = recentSearches.getOrNull(index + 1)
                            val previousQuery = recentSearches.getOrNull(index - 1)
                            when {
                                nextQuery != null -> {
                                    pendingDownwardFocus = recentQuery to nextQuery
                                }
                                previousQuery != null -> {
                                    runCatching {
                                        removeFocusRequesters.getValue(previousQuery).requestFocus()
                                    }
                                }
                                else -> {
                                    runCatching { emptyHistoryFocusRequester.requestFocus() }
                                }
                            }
                            onRemoveSearch(recentQuery)
                        },
                        modifier = Modifier
                            .recentSearchSurface(isRemoveFocused)
                            .focusRequester(removeFocusRequester)
                            .focusProperties {
                                up = previousRemoveFocusRequester
                                down = nextRemoveFocusRequester ?: FocusRequester.Cancel
                                if (isRtl) {
                                    right = searchFocusRequester
                                } else {
                                    left = searchFocusRequester
                                }
                            }
                            .onFocusChanged { isRemoveFocused = it.isFocused }
                            .size(36.dp)
                            .then(
                                if (isRemoveFocused && LocalV2Appearance.current == null) {
                                    Modifier.border(
                                        width = NuvioTheme.spacing.xxs,
                                        color = NuvioTheme.colors.FocusRing,
                                        shape = RoundedCornerShape(NuvioTheme.radii.md)
                                    )
                                } else {
                                    Modifier
                                }
                            ),
                        colors = TvIconButtonDefaults.colors(
                            containerColor = Color.Transparent,
                            focusedContainerColor = if (LocalV2Appearance.current != null) Color.Transparent else NuvioTheme.colors.FocusBackground,
                            contentColor = NuvioTheme.colors.TextPrimary,
                            focusedContentColor = NuvioTheme.colors.TextPrimary
                        ),
                        scale = TvIconButtonDefaults.scale(focusedScale = 1f),
                        shape = TvIconButtonDefaults.shape(
                            shape = RoundedCornerShape(NuvioTheme.radii.md)
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(
                                R.string.cd_remove_recent_search,
                                recentQuery
                            ),
                            modifier = Modifier.size(18.dp),
                            tint = if (isRemoveFocused) recentSearchFocusedContent(NuvioTheme.colors.TextPrimary, NuvioTheme.colors.TextPrimary)
                                else NuvioTheme.colors.TextPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchInputField(
    modifier: Modifier = Modifier,
    query: String,
    canMoveToResults: Boolean,
    voiceFocusRequester: FocusRequester?,
    searchFocusRequester: FocusRequester,
    readOnly: Boolean = false,
    onSearchFieldFocusChanged: (Boolean) -> Unit,
    onVoiceFocusChanged: (Boolean) -> Unit,
    onQueryChanged: (String) -> Unit,
    onQueryCleared: () -> Unit,
    onSubmit: () -> Unit,
    showVoiceSearch: Boolean,
    isVoiceListening: Boolean,
    voiceRmsLevel: Float,
    onVoiceSearch: () -> Unit,
    onMoveToResults: () -> Unit,
    onOpenDiscover: () -> Unit,
    discoverFocusRequester: FocusRequester? = null,
    showDiscoverButton: Boolean,
    keyboardController: androidx.compose.ui.platform.SoftwareKeyboardController?,
    clearHistoryFocusRequester: FocusRequester?,
    isScreenActive: Boolean = true
) {
    val isV2 = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null
    var fieldFocused by remember { mutableStateOf(false) }
    var swallowOkRelease by remember { mutableStateOf(false) }
    var isDiscoverButtonFocused by remember { mutableStateOf(false) }
    var isVoiceButtonFocused by remember { mutableStateOf(false) }
    val isRtl = isRtlLayout()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = NuvioTheme.spacing.xxxl)
            .focusGroup(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showDiscoverButton) {
            IconButton(
                onClick = onOpenDiscover,
                modifier = Modifier
                    .then(
                        discoverFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier
                    )
                    .onFocusChanged { isDiscoverButtonFocused = it.isFocused }
                    .searchButtonShell(isV2)
                    .size(NuvioTheme.spacing.huge)
                    .searchButtonSurface(isDiscoverButtonFocused, isV2)
            ) {
                Icon(
                    imageVector = Icons.Default.Explore,
                    contentDescription = stringResource(R.string.cd_open_discover),
                    tint = searchButtonContent(isDiscoverButtonFocused, isV2)
                )
            }

            Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
        }

        if (showVoiceSearch) {
            val themeAccent = NuvioTheme.colors.Secondary

            // Pulsating animation (constant rhythm while listening)
            val pulseTransition = rememberInfiniteTransition(label = "voicePulse")
            val pulseScale by pulseTransition.animateFloat(
                initialValue = 1f,
                targetValue = 1.35f,
                animationSpec = infiniteRepeatable(
                    animation = tween(800, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "pulseScale"
            )
            val pulseAlpha by pulseTransition.animateFloat(
                initialValue = 0.5f,
                targetValue = 0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(800, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "pulseAlpha"
            )

            // RMS-based ring — smoothly follows mic input level
            val animatedRms = animateFloatAsState(
                targetValue = if (isVoiceListening) voiceRmsLevel else 0f,
                animationSpec = tween(100),
                label = "rmsRing"
            )

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(72.dp) // extra room for rings
            ) {
                // Layer 1: Pulsating ring (constant rhythm)
                if (isVoiceListening) {
                    Canvas(modifier = Modifier.matchParentSize()) {
                        val radius = (size.minDimension / 2f) * pulseScale
                        drawCircle(
                            color = themeAccent.copy(alpha = pulseAlpha * 0.4f),
                            radius = radius
                        )
                    }
                }

                // Layer 2: RMS level ring (voice-reactive)
                if (isVoiceListening) {
                    Canvas(modifier = Modifier.matchParentSize()) {
                        val level = animatedRms.value
                        if (level <= 0.01f) return@Canvas
                        val rmsRadius = (size.minDimension / 2f) * (1f + level * 0.35f)
                        drawCircle(
                            color = themeAccent.copy(alpha = 0.25f + level * 0.25f),
                            radius = rmsRadius,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = 2.5f + level * 3f
                            )
                        )
                    }
                }

                // Layer 3: Actual button
                IconButton(
                    onClick = onVoiceSearch,
                    modifier = Modifier
                        .then(
                            if (voiceFocusRequester != null) {
                                Modifier.focusRequester(voiceFocusRequester)
                            } else {
                                Modifier
                            }
                        )
                        .onFocusChanged {
                            isVoiceButtonFocused = it.isFocused
                            onVoiceFocusChanged(it.isFocused)
                        }
                        .then(
                            if (isVoiceListening) Modifier.nuvioControlSurface(RoundedCornerShape(NuvioTheme.radii.md))
                            else Modifier.searchButtonShell(isV2)
                        )
                        .size(NuvioTheme.spacing.huge)
                        .then(
                            if (isVoiceListening) {
                                Modifier
                                    .border(NuvioTheme.spacing.xxs, themeAccent, RoundedCornerShape(NuvioTheme.radii.md))
                                    .background(themeAccent.copy(alpha = 0.15f), RoundedCornerShape(NuvioTheme.radii.md))
                            } else {
                                Modifier.searchButtonSurface(isVoiceButtonFocused, isV2)
                            }
                        )
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = stringResource(R.string.cd_voice_search),
                        tint = if (isVoiceListening) themeAccent else searchButtonContent(isVoiceButtonFocused, isV2)
                    )
                }
            }

            Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
        }

        // The Leanback IME restarts its input session when the field regains focus or is selected
        // again, and within milliseconds reports an empty value that nobody typed. Such an edit
        // is dropped so the query survives.
        var focusGainedAtMs by remember { mutableLongStateOf(Long.MIN_VALUE) }

        // Hold the TextFieldValue here instead of using the String overload. That overload starts
        // its selection at 0 whenever the field is recreated, which happens each time this
        // LazyColumn item scrolls out and back in, so the cursor landed before the query.
        var fieldValue by remember {
            mutableStateOf(TextFieldValue(text = query, selection = TextRange(query.length)))
        }
        val shownQuery = remember { arrayOf(query) }
        if (shownQuery[0] != query) {
            fieldValue = resyncSearchField(fieldValue, query)
            shownQuery[0] = query
        }

        OutlinedTextField(
            value = fieldValue,
            onValueChange = { newValue ->
                val isImeResetOnFocus = newValue.text.isEmpty() && fieldValue.text.isNotEmpty() &&
                    SystemClock.uptimeMillis() - focusGainedAtMs < IME_FOCUS_RESET_WINDOW_MS
                if (!isImeResetOnFocus) {
                    val edited = searchFieldEdit(fieldValue, newValue)
                    fieldValue = newValue
                    edited?.let(onQueryChanged)
                }
            },
            readOnly = readOnly,
            modifier = Modifier
                .weight(1f)
                .nuvioV2Focus(fieldFocused, RoundedCornerShape(NuvioTheme.radii.md), stationary = true)
                .then(if (isV2) Modifier.nuvioGlass(com.nuvio.tv.ui.v2.components.GlassRole.CONTROL,
                    focused = fieldFocused, shape = RoundedCornerShape(NuvioTheme.radii.md)) else Modifier)
                .focusRequester(searchFocusRequester)
                .focusProperties {
                    canFocus = isScreenActive
                }
                .onFocusChanged { focusState ->
                    fieldFocused = focusState.isFocused
                    if (focusState.isFocused) focusGainedAtMs = SystemClock.uptimeMillis()
                    onSearchFieldFocusChanged(focusState.isFocused)
                }
                .onPreInterceptKeyBeforeSoftKeyboard { keyEvent ->
                    val event = keyEvent.nativeKeyEvent
                    if (event.keyCode != KeyEvent.KEYCODE_DPAD_CENTER) return@onPreInterceptKeyBeforeSoftKeyboard false
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        swallowOkRelease = false
                        return@onPreInterceptKeyBeforeSoftKeyboard false
                    }
                    val swallow = swallowOkRelease
                    if (event.action == KeyEvent.ACTION_UP) swallowOkRelease = false
                    swallow
                }
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER &&
                        keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN
                    ) {
                        // Selecting the field reopens the keyboard, which resets the same way.
                        focusGainedAtMs = SystemClock.uptimeMillis()
                    }
                    when (keyEvent.nativeKeyEvent.keyCode) {
                        // This OK reached the app, so the keyboard was not taking keys and opens on
                        // it. Its release must not reach the keyboard, which would type a letter.
                        KeyEvent.KEYCODE_DPAD_CENTER -> {
                            if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                                keyEvent.nativeKeyEvent.repeatCount == 0
                            ) {
                                swallowOkRelease = true
                            }
                        }

                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                                onSubmit()
                            }
                            return@onPreviewKeyEvent true
                        }

                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (canMoveToResults) {
                                if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                                    keyboardController?.hide()
                                    onMoveToResults()
                                }
                                return@onPreviewKeyEvent true
                            }
                        }

                        else -> {
                            val clearHistoryKey = RtlKeyUtils.getClearHistoryDpadKey(isRtl)
                            if (keyEvent.nativeKeyEvent.keyCode == clearHistoryKey) {
                                if (clearHistoryFocusRequester != null) {
                                    if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                                        keyboardController?.hide()
                                        runCatching { clearHistoryFocusRequester.requestFocus() }
                                    }
                                    return@onPreviewKeyEvent true
                                }
                            }
                        }
                    }
                    false
                },
            keyboardOptions = KeyboardOptions.Default.copy(
                 imeAction = ImeAction.Done,
                 autoCorrectEnabled = false
             ),
            keyboardActions = KeyboardActions(
                onDone = {
                    onSubmit()
                    keyboardController?.hide()
                }
            ),
            singleLine = true,
            shape = RoundedCornerShape(NuvioTheme.radii.md),
            placeholder = {
                Text(
                    text = stringResource(R.string.search_placeholder),
                    color = NuvioTheme.colors.TextTertiary
                )
            },
            textStyle = androidx.tv.material3.MaterialTheme.typography.bodyMedium.copy(
                textDirection = TextDirection.Content
            ),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = if (isV2) Color.Transparent else NuvioTheme.colors.BackgroundCard,
                unfocusedContainerColor = if (isV2) Color.Transparent else NuvioTheme.colors.BackgroundCard,
                focusedIndicatorColor = if (isV2) Color.Transparent else NuvioTheme.colors.FocusRing,
                unfocusedIndicatorColor = if (isV2) Color.Transparent else NuvioTheme.colors.Border,
                focusedTextColor = NuvioTheme.colors.TextPrimary,
                unfocusedTextColor = NuvioTheme.colors.TextPrimary,
                cursorColor = NuvioTheme.colors.FocusRing
            )
        )

        // Clear button, requested in review. Placed beside the field rather than as a trailing
        // icon so it is reachable with the D-pad, matching the voice button's treatment.
        if (query.isNotEmpty()) {
            var isClearButtonFocused by remember { mutableStateOf(false) }
            Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
            IconButton(
                onClick = {
                    // Clearing drops this button from the row, so hand focus back first.
                    runCatching { searchFocusRequester.requestFocus() }
                    onQueryCleared()
                },
                modifier = Modifier
                    .onFocusChanged { isClearButtonFocused = it.isFocused }
                    .searchButtonShell(isV2)
                    .size(NuvioTheme.spacing.huge)
                    .searchButtonSurface(isClearButtonFocused, isV2)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.cd_clear_search),
                    tint = searchButtonContent(isClearButtonFocused, isV2)
                )
            }
        }
    }
}

/**
 * The field after the query changed. A query that catches up with what was typed keeps the field as it is; a change
 * from elsewhere (voice, a recent search, clear) replaces the text with the cursor at the end.
 */
/**
 * The text to send for an edit, or null when only the cursor or selection moved. It compares with the field as it is
 * now, not the query the screen last drew, so typing and deleting within one frame both reach the search.
 */
internal fun searchFieldEdit(current: TextFieldValue, edited: TextFieldValue): String? =
    edited.text.takeIf { it != current.text }

/**
 * Moves focus to the input row before the query changes. The new query takes the focused recent
 * search away, and focus that then falls on the field meets a layout that is still empty.
 */
internal suspend fun submitAfterFocusMove(
    settle: suspend () -> Unit,
    focusInput: () -> Unit,
    submit: () -> Unit
) {
    settle()
    runCatching(focusInput)
    submit()
}

internal fun resyncSearchField(field: TextFieldValue, query: String): TextFieldValue =
    if (field.text == query) field else TextFieldValue(text = query, selection = TextRange(query.length))

/** Arc's Pure Black gives the search bar's icon buttons its pale pill, like its other focused controls; the other Arc looks keep the ring and glass. */
internal fun searchButtonTakesArcControl(arc: Boolean, look: ArcLook): Boolean = !arc || look == ArcLook.PURE_BLACK

/** Arc's Pure Black gives the recent searches, their X buttons and Clear history its pale pill; elsewhere they keep their focus. */
internal fun recentSearchTakesPill(arc: Boolean, look: ArcLook): Boolean = arc && look == ArcLook.PURE_BLACK

@Composable
private fun Modifier.recentSearchSurface(focused: Boolean): Modifier =
    if (recentSearchTakesPill(LocalV2Appearance.current != null, arcLook())) {
        arcControlSurface(focused, RoundedCornerShape(NuvioTheme.radii.md), NuvioTheme.colors.BackgroundCard)
    } else {
        nuvioControlSurface(RoundedCornerShape(NuvioTheme.radii.md))
    }

@Composable
private fun recentSearchFocusedContent(original: Color, arc: Color = Color.White): Color {
    val isArc = LocalV2Appearance.current != null
    return when {
        recentSearchTakesPill(isArc, arcLook()) -> arcControlFocusContent(arc)
        isArc -> arc
        else -> original
    }
}

@Composable
private fun Modifier.searchButtonShell(isV2: Boolean): Modifier =
    if (searchButtonTakesArcControl(isV2, arcLook())) this
    else nuvioControlSurface(RoundedCornerShape(NuvioTheme.radii.md))

@Composable
private fun Modifier.searchButtonSurface(focused: Boolean, isV2: Boolean): Modifier =
    if (!searchButtonTakesArcControl(isV2, arcLook())) this
    else arcControlSurface(
        focused,
        RoundedCornerShape(NuvioTheme.radii.md),
        NuvioTheme.colors.BackgroundCard,
        BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border)
    )

@Composable
private fun searchButtonContent(focused: Boolean, isV2: Boolean): Color =
    if (focused && searchButtonTakesArcControl(isV2, arcLook())) arcControlFocusContent(NuvioTheme.colors.TextPrimary)
    else NuvioTheme.colors.TextPrimary

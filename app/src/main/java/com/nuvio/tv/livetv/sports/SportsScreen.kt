@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nuvio.tv.livetv.sports

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.ui.ChannelLogo
import com.nuvio.tv.livetv.ui.LivePlayerSurface
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.livetv.ui.guideBackdrop
import com.nuvio.tv.livetv.ui.drawGuideBackdrop
import com.nuvio.tv.livetv.ui.LiveTextField
import com.nuvio.tv.livetv.ui.ThemeGlow
import com.nuvio.tv.livetv.ui.drawThemeGlow
import com.nuvio.tv.livetv.ui.formatClock
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Asks the Sports page to do something when it opens (from Settings, a reminder…). */
object SportsLaunch {
    @Volatile private var openPicker = false
    @Volatile private var openEvent: String? = null

    fun openPicker() { openPicker = true }
    @Volatile private var openArrange = false
    /** Open Follow Teams & Leagues straight on Arrange My Sports (from Sports settings). */
    fun openArrange() { openArrange = true; openPicker = true }
    fun takeOpenArrange(): Boolean = openArrange.also { openArrange = false }
    fun takeOpenPicker(): Boolean = openPicker.also { openPicker = false }
    fun openEvent(id: String) { openEvent = id }
    fun takeOpenEvent(): String? = openEvent.also { openEvent = null }

    /** A replay from the start, for Live TV to start when it opens. */
    data class Catchup(val channelKey: String, val program: com.nuvio.tv.livetv.model.EpgProgram)

    /** Live TV was opened from the Sports page (Back goes back there), and on which game. */
    @Volatile private var returnTo: String? = null
    @Volatile private var focusEvent: String? = null
    @Volatile private var returnSetAt = 0L
    fun openedFromSports(eventId: String) { returnTo = eventId; focusEvent = eventId; returnSetAt = System.currentTimeMillis() }
    fun takeReturnToSports(): Boolean = (returnTo != null).also { returnTo = null }
    fun clearReturn() { returnTo = null; focusEvent = null }
    /** Live TV closed some other way: Back there no longer goes to Sports. */
    fun dropReturn() {
        // Not while Live TV is still opening (its screens are swapped in once on the way).
        if (System.currentTimeMillis() - returnSetAt > 5_000) returnTo = null
    }
    fun takeFocusEvent(): String? = focusEvent.also { focusEvent = null }

    @Volatile private var catchup: Catchup? = null
    fun catchup(c: Catchup) { catchup = c }
    fun takeCatchup(): Catchup? = catchup.also { catchup = null }
}

internal const val CHIP_MINE = "mine"
internal const val CHIP_LIVE = "live"
internal const val CHIP_TV_NOW = "tv_now"
internal const val CHIP_LOCALS = "locals"
internal const val CHIP_LOCAL_SPORT = "locals:"
internal const val CHIP_ALL = "all"
/** A league from the top bar: "lg:" + its id. */
internal const val CHIP_LEAGUE = "lg:"
/** A sport you follow: My Teams' rows for that sport only ("sp:" + the sport's name). */
internal const val CHIP_SPORT = "sp:"
/** Tables: your leagues' tables (see SportsTables). */
internal const val CHIP_TABLES = "tables"

/** Width of the game list next to the video window. */
private val LIST_WIDTH = 470.dp

/**
 * The Sports page. With the video window on (the default): the games on the left and a video
 * window on the right, where games play while you browse. With it off: the same cards, two to a
 * row across the whole width, and games open full screen.
 *
 *  - OK on a game: its game page (channels, score by period, scoring plays, follow, remind).
 *  - Hold OK on a game: watch it straight away (in the window, or full screen when it's off).
 *  - On the game page, OK on a channel plays it in the window; OK on it again goes full screen.
 *
 * The window is the same video player as Live TV's preview and full screen, so the picture
 * carries on without restarting from the list to the game page, to full screen and back.
 */
@Composable
fun SportsScreen(
    /** Live TV is playing the picked channel: open it full screen. */
    onOpenLive: () -> Unit,
    onOpenGuide: () -> Unit = onOpenLive,
    onChannelMultiview: (String) -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onFindInNuvio: (com.nuvio.tv.livetv.ui.GuideLookup) -> Unit = {},
    viewModel: SportsViewModel = hiltViewModel(),
    initialEventId: String? = null,
    onCloseInitialEvent: (() -> Unit)? = null
) {
    val follows by viewModel.follows.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val now by viewModel.now.collectAsStateWithLifecycle()
    val use24h by viewModel.use24h.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val matching by viewModel.matching.collectAsStateWithLifecycle()
    val problem by viewModel.problem.collectAsStateWithLifecycle()
    val hasChannels by viewModel.hasChannels.collectAsStateWithLifecycle()
    val playingKey by viewModel.playingKey.collectAsStateWithLifecycle()
    val previewState by viewModel.previewState.collectAsStateWithLifecycle()
    val liveSettings by viewModel.liveSettings.collectAsStateWithLifecycle()
    val pictureShapes by viewModel.pictureShapes.collectAsStateWithLifecycle()
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var previewOptions by remember { mutableStateOf(false) }
    var previewFocused by remember { mutableStateOf(false) }
    var returnFocusToPreview by remember { mutableStateOf(false) }
    val previewFocus = remember { FocusRequester() }
    val backdrop by viewModel.backdrop.collectAsStateWithLifecycle()

    var day by rememberSaveable { mutableIntStateOf(0) }
    var chip by rememberSaveable { mutableStateOf<String?>(null) }
    var openId by rememberSaveable(initialEventId) { mutableStateOf(initialEventId) }
    val request by rememberUpdatedState(SportsPageRequest(day, chip, openId))
    val projection by remember(viewModel) { viewModel.page(snapshotFlow { request }) }
        .collectAsStateWithLifecycle(initialValue = null)
    val page = projection?.takeIf { it.request.day == day && it.request.chip == chip &&
        it.filters.follows == follows && it.filters.settings == settings }
    val events = page?.events.orEmpty()
    val calendarFixture = remember(viewModel, initialEventId) { initialEventId?.let(viewModel::calendarFixture) }
        ?.takeIf { it.source != EventSource.MAPPED || projection?.filters?.hasMappingSource == true }
    val hubMatches = projection?.matches.orEmpty()
    val matches = if (calendarFixture != null && calendarFixture.guideHits.isNotEmpty() && openId == calendarFixture.id) {
        val verified by remember(viewModel, calendarFixture) { viewModel.repo.calendarChannels(calendarFixture) }
            .collectAsStateWithLifecycle(initialValue = emptyList())
        hubMatches + (calendarFixture.id to verified)
    } else hubMatches
    var picker by rememberSaveable { mutableStateOf(false) }
    var fixFor by remember { mutableStateOf<SportsEvent?>(null) }
    // A league's whole table, opened from a game page (Back goes back to the game).
    var tableReq by remember { mutableStateOf<TableRequest?>(null) }
    // Back from a game (or Pick Your Teams): the highlight goes back to where you were.
    val requesters = remember { HashMap<String, FocusRequester>() }
    fun requesterFor(id: String) = requesters.getOrPut(id) { FocusRequester() }
    var returnTo by remember { mutableStateOf<String?>(null) }
    // Kept while a game is open, so the list is where you left it when you come back.
    val listState = rememberLazyListState()
    // My Teams rows: where each row and the page were, and the card last highlighted.
    val rowsState = rememberLazyListState()
    val rowStates = remember { HashMap<String, androidx.compose.foundation.lazy.LazyListState>() }
    // The card last highlighted (not page state: moving the highlight mustn't redraw the page).
    val rowCursor = remember(chip) { SportsRowCursor() }
    var rowsReturning by remember { mutableStateOf(false) }

    // ---- the video window: the shared player, shown where the page puts its slot
    val videoOn = settings.videoWindow && hasChannels
    val playerRef by viewModel.playback.playerFlow.collectAsStateWithLifecycle()
    val surfaceOn = videoOn || fullscreen
    DisposableEffect(surfaceOn) {
        if (surfaceOn) viewModel.attachPlayer()
        onDispose { if (surfaceOn) viewModel.detachPlayer() }
    }
    // A game playing in the window: keep the TV awake (no screen saver), as Live TV does.
    val playingNow by viewModel.playingNow.collectAsStateWithLifecycle()
    com.nuvio.tv.livetv.ui.KeepScreenAwake(videoOn && playingNow)
    var slot by remember { mutableStateOf<Rect?>(null) }
    var root by remember { mutableStateOf<Rect?>(null) }
    fun expandPreview() {
        if (!previewState.hasPreviewContent) return
        if (previewState.catchupTitle != null) { onOpenLive(); return }
        returnFocusToPreview = previewFocused
        fullscreen = true
    }
    val previewDescription = stringResource(R.string.sports_preview_fullscreen)
    val videoSlot: @Composable (Modifier) -> Unit = { m ->
        VideoSlot(m.focusRequester(previewFocus).onFocusChanged { previewFocused = it.isFocused }
            .semantics { contentDescription = previewDescription }
            .combinedClickable(enabled = previewState.hasPreviewContent, role = Role.Button,
                onLongClickLabel = "Playback options", onLongClick = { previewOptions = true }, onClick = ::expandPreview)) { slot = it }
    }

    DisposableEffect(fullscreen) {
        if (com.nuvio.tv.BuildConfig.IS_DEBUG_BUILD) android.util.Log.i("SportsFullscreen", "active=$fullscreen")
        com.nuvio.tv.livetv.ui.LiveTvFullscreen.active.value = fullscreen
        if (!fullscreen) viewModel.repo.setViewing(true)
        onDispose {
            if (fullscreen) com.nuvio.tv.livetv.ui.LiveTvFullscreen.active.value = false
            else viewModel.repo.setViewing(false)
        }
    }
    LaunchedEffect(fullscreen) {
        if (!fullscreen && returnFocusToPreview) {
            returnFocusToPreview = false
            delay(80)
            runCatching { previewFocus.requestFocus() }
        }
    }
    LaunchedEffect(Unit) {
        if (initialEventId != null) return@LaunchedEffect
        // Back from watching a game: the highlight goes back on it.
        SportsLaunch.takeFocusEvent()?.let { if (openId == null) { returnTo = it; rowsReturning = true } }
        SportsLaunch.takeOpenEvent()?.let { openId = it }
        if (SportsLaunch.takeOpenPicker() || viewModel.isFirstVisit()) picker = true
    }

    /** Full screen in Live TV (from the start when the game is over). */
    fun watch(ev: SportsEvent, m: ChannelMatch?) {
        if (m == null) {
            LiveTvNotice.show("No channel found for ${ev.title}. Open it and use Fix Channel to pick one.")
            return
        }
        SportsLaunch.openedFromSports(ev.id)
        if (m.channel.sourceId == SportsAddonSource.SOURCE_ID) {
            viewModel.playback.playSportsAddon(m.channel, ev)
            onOpenLive()
            return
        }
        if (ev.state == GameState.POST) {
            if (viewModel.watchFromStart(ev, m)) onOpenLive()
            else LiveTvNotice.show("${ev.title} has finished, and ${m.channel.name} can't replay it")
            return
        }
        viewModel.watch(ev, m)
        onOpenLive()
    }
    fun fromStart(ev: SportsEvent, m: ChannelMatch) {
        SportsLaunch.openedFromSports(ev.id)
        if (viewModel.watchFromStart(ev, m)) onOpenLive()
        else LiveTvNotice.show("${m.channel.name} can't replay this from the start")
    }
    /** A channel picked on the game page: in the window (again: full screen), or full screen. */
    fun choose(ev: SportsEvent, m: ChannelMatch) {
        when {
            videoOn && canExpandSportsPreview(previewState, m.channel.key) -> {
                viewModel.playback.selectSportsEvent(m.channel.key, ev)
                expandPreview()
            }
            !videoOn -> watch(ev, m)
            ev.state == GameState.POST -> watch(ev, m)
            playingKey == m.channel.key -> watch(ev, m)
            else -> viewModel.playHere(ev, m)
        }
    }
    /** Hold OK on a game: its best channel, straight away. */
    fun quickWatch(ev: SportsEvent) {
        val m = matches[ev.id]?.firstOrNull()
        when {
            m == null -> openId = ev.id
            videoOn && ev.state != GameState.POST -> viewModel.playHere(ev, m)
            else -> watch(ev, m)
        }
    }

    // Hold Back: full screen on what's playing in the window (like Live TV's guide). Nothing
    // playing: Back works as usual.
    val hostActivity = androidx.compose.ui.platform.LocalContext.current as? com.nuvio.tv.MainActivity
    var backStartedHere by remember { mutableStateOf(false) }
    fun backToFullscreen() {
        val key = playingKey ?: return
        events.firstOrNull { ev -> matches[ev.id]?.any { it.channel.key == key } == true }?.let { SportsLaunch.openedFromSports(it.id) }
        expandPreview()
    }
    com.nuvio.tv.livetv.ui.FrameMeter("Sports")
    Box(
        Modifier
            .fillMaxSize()
            .guideBackdrop(backdrop)
            .onGloballyPositioned { root = it.boundsInRoot() }
            .onPreviewKeyEvent { e ->
                if (fullscreen) return@onPreviewKeyEvent false
                if (e.key != Key.Back) return@onPreviewKeyEvent false
                val native = e.nativeKeyEvent
                val canGo = videoOn && playingKey != null && playingNow
                when {
                    e.type == KeyEventType.KeyDown && native.repeatCount == 0 && !native.isLongPress -> { backStartedHere = true; false }
                    // Remotes that repeat a held button: go while it's still held.
                    e.type == KeyEventType.KeyDown -> {
                        if (!backStartedHere || !canGo) return@onPreviewKeyEvent false
                        backStartedHere = false
                        // The rest of this press is swallowed (letting go isn't also a Back).
                        hostActivity?.longPressBackHeld?.value = true
                        backToFullscreen()
                        true
                    }
                    // Remotes that don't repeat: held half a second or more, judged on release.
                    e.type == KeyEventType.KeyUp -> {
                        val started = backStartedHere
                        backStartedHere = false
                        if (started && canGo && native.eventTime - native.downTime >= 500) { backToFullscreen(); true } else false
                    }
                    else -> false
                }
            }
    ) {
        if (!fullscreen) {
            // The same soft glow in the theme colour as the top of the guide.
            ThemeGlow(Modifier.fillMaxWidth().height(SPORTS_GLOW_HEIGHT))
            val computed = projection
            val selectedFixture = calendarFixture?.takeIf { it.id == openId }
            val opened = selectedFixture?.takeIf { it.source == EventSource.GUIDE } ?: computed?.opened?.takeIf { it.id == openId }
                ?: openId?.let { id -> computed?.known?.firstOrNull { it.id == id && it.source != EventSource.GUIDE } } ?: selectedFixture
            if (initialEventId == null && openId != null && computed?.request == request && opened == null && computed.known.isNotEmpty()) openId = null
            when {
                onCloseInitialEvent != null && opened == null && tableReq == null -> {
                    BackHandler(onBack = onCloseInitialEvent)
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        LiveText(if (computed == null || loading) "Loading fixture…" else "Fixture details unavailable", color = SportsLook.Dim, size = 16.sp)
                    }
                }
                picker -> SportsPicker(viewModel = viewModel, onClose = { picker = false; returnTo = null; rowsReturning = false; viewModel.repo.markSetUp() })
                tableReq != null -> {
                    BackHandler { tableReq = null }
                    TablesPage(
                        viewModel = viewModel,
                        follows = follows,
                        settings = settings,
                        now = now,
                        use24h = use24h,
                        videoOn = videoOn,
                        videoSlot = videoSlot,
                        header = {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 2.dp)) {
                                LiveText("‹  " + (opened?.title ?: "Sports"), color = SportsLook.Dim, size = 12.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
                                Spacer(Modifier.width(10.dp))
                                LiveText("Tables", size = 22.sp, weight = FontWeight.Black)
                            }
                        },
                        request = tableReq,
                        focusTable = true,
                        onOpen = { ev -> tableReq = null; openId = ev.id },
                        onQuickWatch = ::quickWatch
                    )
                }
                opened != null -> GamePage(
                    ev = opened,
                    leagueFixtures = page?.dayEvents.orEmpty(),
                    matches = matches[opened.id].orEmpty(),
                    follows = follows,
                    settings = settings,
                    now = now,
                    use24h = use24h,
                    matching = matching,
                    hasChannels = hasChannels,
                    videoOn = videoOn,
                    playingKey = playingKey,
                    videoSlot = videoSlot,
                    previewFocus = previewFocus.takeIf { videoOn && previewState.hasPreviewContent },
                    viewModel = viewModel,
                    onChoose = { m -> choose(opened, m) },
                    onChannelMultiview = onChannelMultiview,
                    onFromStart = { m -> fromStart(opened, m) },
                    onFix = { fixFor = opened },
                    onTable = { tableReq = TableRequest(opened.leagueId, opened.sides.map { it.team.id }.toSet()) },
                    onOpenGame = { ev -> openId = ev.id },
                    onQuickWatch = ::quickWatch,
                    onClose = onCloseInitialEvent ?: {
                        returnTo = rowCursor.openedFrom?.eventId ?: opened.id
                        rowsReturning = true
                        openId = null
                    }
                )
                else -> SportsHub(
                    page = page,
                    pageFilters = projection?.filters,
                    rowsState = rowsState,
                    rowState = { key, start -> rowStates.getOrPut(key) { androidx.compose.foundation.lazy.LazyListState(start) } },
                    rowCursor = rowCursor,
                    rowsReturning = rowsReturning,
                    onRowsReturned = { rowsReturning = false },
                    matches = matches,
                    follows = follows,
                    settings = settings,
                    now = now,
                    use24h = use24h,
                    loading = loading,
                    matching = matching,
                    problem = problem,
                    hasChannels = hasChannels,
                    videoOn = videoOn,
                    playingKey = playingKey,
                    day = day,
                    onDay = { day = it },
                    chip = chip,
                    onChip = { chip = it },
                    listState = listState,
                    requesterFor = ::requesterFor,
                    returnTo = returnTo,
                    onReturned = { returnTo = null; rowsReturning = false },
                    videoSlot = videoSlot,
                    previewFocus = previewFocus.takeIf { videoOn && previewState.hasPreviewContent },
                    viewModel = viewModel,
                    onOpen = { ev -> openId = ev.id },
                    onQuickWatch = ::quickWatch,
                    onPick = { picker = true }
                )
            }
        }
        // The picture, on top of the page where its slot is (one view for every page, so it
        // never restarts), then the rounded corners and the "nothing playing" note over it.
        if (surfaceOn) VideoLayer(slot, root, playerRef, playing = previewState.hasPreviewContent,
            label = previewState.catchupTitle ?: viewModel.playback.playingChannel?.name, backdrop = backdrop,
            fullscreen = fullscreen, focused = previewFocused,
            aspectMode = if (fullscreen) com.nuvio.tv.livetv.ui.aspectModeOf(liveSettings.aspectMode) else null,
            pictureShape = com.nuvio.tv.livetv.player.PictureShape.of(previewState.channelKey?.let { pictureShapes[it] }),
            onAttached = { viewModel.onSurfaceAttached() })
        if (fullscreen) {
            com.nuvio.tv.livetv.ui.LiveTvPlayerScreen(
                onBack = { fullscreen = false },
                onBackToGroups = { fullscreen = false; onOpenGuide() },
                onFindInNuvio = { fullscreen = false; onFindInNuvio(it) },
                onOpenSettings = { fullscreen = false; onOpenSettings() },
                embedded = true
            )
        }
    }
    if (previewOptions) com.nuvio.tv.livetv.ui.LiveDialog(onDismiss = { previewOptions = false }) {
        SportsMenuRow("Stop playback") { viewModel.playback.stop(); previewOptions = false }
        val channel = viewModel.playback.playingChannel
        if (channel != null && previewState.channelKey == channel.key && previewState.catchupTitle == null) {
            SportsMenuRow(stringResource(R.string.open_in_multiview)) {
                previewOptions = false
                onChannelMultiview(channel.key)
            }
        }
        SportsMenuRow("Cancel") { previewOptions = false }
    }
    fixFor?.let { ev -> FixChannelDialog(ev, matches[ev.id].orEmpty(), settings.hideScores, viewModel) { fixFor = null } }
}

/** How far down the theme glow reaches (as in the guide). */
private val SPORTS_GLOW_HEIGHT = 220.dp

/** Where the video goes on a page: reports its place on screen, and clears it when it leaves. */
@Composable
private fun VideoSlot(modifier: Modifier, onBounds: (Rect?) -> Unit) {
    DisposableEffect(Unit) { onDispose { onBounds(null) } }
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black)
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
    )
}

@Composable
private fun FocusedMatch(content: @Composable () -> Unit) = content()

@Composable
private fun VideoLayer(slot: Rect?, root: Rect?, player: androidx.media3.common.Player?, playing: Boolean, label: String?, backdrop: String,
    fullscreen: Boolean, focused: Boolean, aspectMode: com.nuvio.tv.ui.screens.player.AspectMode?,
    pictureShape: com.nuvio.tv.livetv.player.PictureShape, onAttached: () -> Unit) {
    val density = LocalDensity.current
    val placed = slot != null && root != null && slot.width > 1f
    val place = if (fullscreen) Modifier.fillMaxSize().background(Color.Black) else if (placed) with(density) {
        Modifier
            .offset { IntOffset((slot!!.left - root!!.left).toInt(), (slot.top - root.top).toInt()) }
            .size(slot!!.width.toDp(), slot.height.toDp())
    } else Modifier.size(1.dp)
    LivePlayerSurface(player = player, useSurfaceView = true, modifier = place, onAttached = onAttached,
        aspectMode = aspectMode, pictureShape = pictureShape)
    if (fullscreen || !placed) return
    val bg = NuvioTheme.colors.Background
    val backdropResolved = com.nuvio.tv.livetv.ui.resolveBackdrop(backdrop)
    val accent = NuvioTheme.colors.Secondary
    val glowTop = NuvioTheme.colors.BackgroundElevated
    Box(
        place
            .border(if (focused) 3.dp else 0.dp, if (focused) NuvioTheme.colors.Secondary else Color.Transparent, RoundedCornerShape(14.dp))
            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .drawBehind {
                // Rounded corners: exactly what's behind them (the page colour and the glow) over
                // the picture's square corners, then the rounded window cut back out.
                val dx = slot!!.left - root!!.left
                val dy = slot.top - root.top
                translate(-dx, -dy) {
                    drawGuideBackdrop(backdropResolved, root.width, root.height)
                    drawThemeGlow(accent, glowTop, root.width, SPORTS_GLOW_HEIGHT.toPx())
                }
                drawRoundRect(
                    color = Color.Black,
                    cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                    blendMode = if (playing) androidx.compose.ui.graphics.BlendMode.Clear else androidx.compose.ui.graphics.BlendMode.SrcOver
                )
            },
        contentAlignment = Alignment.Center
    ) {
        if (!playing) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(20.dp)) {
                LiveText("▶", color = SportsLook.Dim, size = 26.sp)
                Spacer(Modifier.height(6.dp))
                LiveText("Pick a game to watch here", color = Color.White, size = 14.sp, weight = FontWeight.Bold)
                LiveText("Hold OK on a game, or open it and pick a channel", color = SportsLook.Dim, size = 11.sp)
            }
        } else if (!label.isNullOrBlank()) {
            LiveText(label, color = Color.White, size = 11.sp,
                modifier = Modifier.align(Alignment.BottomStart).background(Color.Black.copy(alpha = 0.65f)).padding(8.dp))
        }
    }
}

// ------------------------------------------------------------------ the list

@Composable
private fun SportsHub(
    page: SportsPageLists?,
    pageFilters: SportsPageFilters?,
    rowsState: androidx.compose.foundation.lazy.LazyListState,
    rowState: (String, Int) -> androidx.compose.foundation.lazy.LazyListState,
    rowCursor: SportsRowCursor,
    rowsReturning: Boolean,
    onRowsReturned: () -> Unit,
    matches: Map<String, List<ChannelMatch>>,
    follows: SportsFollows,
    settings: SportsSettings,
    now: Long,
    use24h: Boolean,
    loading: Boolean,
    matching: Boolean,
    problem: String?,
    hasChannels: Boolean,
    videoOn: Boolean,
    playingKey: String?,
    day: Int,
    onDay: (Int) -> Unit,
    chip: String?,
    onChip: (String) -> Unit,
    listState: androidx.compose.foundation.lazy.LazyListState,
    requesterFor: (String) -> FocusRequester,
    returnTo: String?,
    onReturned: () -> Unit,
    videoSlot: @Composable (Modifier) -> Unit,
    previewFocus: FocusRequester?,
    viewModel: SportsViewModel,
    onOpen: (SportsEvent) -> Unit,
    onQuickWatch: (SportsEvent) -> Unit,
    onPick: () -> Unit
) {
    // Back from the feed returns directly to the Sports menu. Nested pages handle Back first.
    val openSidebar = com.nuvio.tv.LocalOpenSidebar.current
    val sidebarOpen = com.nuvio.tv.LocalSidebarExpanded.current
    val firstChip = remember { FocusRequester() }
    val filtersState = rememberLazyListState()
    val filtersFocus = remember { FocusRequester() }
    val menuScope = androidx.compose.runtime.rememberCoroutineScope()
    var filtersFocused by remember { mutableStateOf(false) }
    var daysFocused by remember { mutableStateOf(false) }
    BackHandler(enabled = !sidebarOpen) {
        if (filtersFocused || daysFocused) openSidebar()
        else menuScope.launch {
            // Followed sports can scroll the first button out of the lazy row.
            filtersState.scrollToItem(0)
            androidx.compose.runtime.withFrameNanos { }
            firstChip.requestFocus()
        }
    }

    // ---- what this day holds
    val active = pageFilters?.active.orEmpty()
    val followedSports = pageFilters?.followedSports.orEmpty()
    // Picking a filter puts the highlight on its first event, or My Sports' big card.
    var contentJump by remember { mutableIntStateOf(0) }
    val pickChip: (String) -> Unit = { c -> onChip(c); contentJump++ }
    val dayTabReqs = remember { HashMap<Int, FocusRequester>() }
    // The day tabs' row: kept so the day you're on is on screen whenever the row isn't in use
    // (Up from the buttons below goes to it; a day scrolled off the row can't be reached).
    val tabsState = rememberLazyListState(initialFirstVisibleItemIndex = SportsRepository.DAYS_BACK - 1)
    val tabsScope = androidx.compose.runtime.rememberCoroutineScope()
    fun showPickedDay() {
        val i = (day + SportsRepository.DAYS_BACK - 1).coerceAtLeast(0)
        tabsScope.launch { runCatching { tabsState.animateScrollToItem(i) } }
    }
    LaunchedEffect(day) { showPickedDay() }
    fun dayTabReq(offset: Int) = dayTabReqs.getOrPut(offset) { FocusRequester() }
    val effectiveChip = pageFilters.displayChip(chip, follows)
    DisposableEffect(viewModel, effectiveChip) {
        viewModel.repo.tvNowVisible.value = effectiveChip == CHIP_TV_NOW
        onDispose { viewModel.repo.tvNowVisible.value = false }
    }
    val rowsSport: Sport? = effectiveChip.takeIf { it.startsWith(CHIP_SPORT) }?.let { c -> followedSports.firstOrNull { CHIP_SPORT + it.name == c } }
    val rowsPage = effectiveChip == CHIP_MINE || rowsSport != null
    val leagueView = effectiveChip.takeIf { it.startsWith(CHIP_LEAGUE) }?.removePrefix(CHIP_LEAGUE)
    var dayLoading by remember(day, effectiveChip) { mutableStateOf(false) }
    var dayProblem by remember(day, effectiveChip) { mutableStateOf<String?>(null) }
    LaunchedEffect(day, effectiveChip, active) {
        // Today already loads through the live feed; other dates load only when opened.
        if (pageFilters == null || day == 0 || effectiveChip != CHIP_ALL) return@LaunchedEffect
        viewModel.repo.channelLookupAllowed.collectLatest { allowed ->
            if (!allowed) return@collectLatest
            dayLoading = true
            try {
                dayProblem = viewModel.repo.loadDay(day)
            } finally {
                dayLoading = false
            }
        }
    }
    val dayEvents = page?.dayEvents.orEmpty()
    val shown = page?.shown.orEmpty()
    val liveCount = page?.liveCount ?: 0
    val allEvents = effectiveChip == CHIP_ALL || effectiveChip.startsWith(CHIP_LOCALS)
    val columns = if (videoOn || allEvents) 1 else 2
    var focusedEventId by remember(day, effectiveChip) { mutableStateOf<String?>(null) }
    // Reading focus in the panel keeps cursor moves out of the page and video layout.
    val hasHighlight = allEvents && shown.isNotEmpty()
    val centreFocus = remember { FocusRequester() }

    var focusedOnce by remember { mutableStateOf(false) }
    val hasContent = shown.isNotEmpty()
    var entryComplete by remember(day, effectiveChip, contentJump) { mutableStateOf(false) }
    val entryIndex = if (allEvents) page?.entryIndex ?: 0 else 0
    val entryId = shown.getOrNull(entryIndex)?.id
    LaunchedEffect(day, effectiveChip, contentJump, entryId, entryIndex, page?.entrySettled, hasChannels) {
        if (page == null || rowsPage || effectiveChip == CHIP_TABLES || entryComplete) return@LaunchedEffect
        if (!hasContent) {
            if (!focusedOnce) runCatching { firstChip.requestFocus() }
            return@LaunchedEffect
        }
        val previous = returnTo
        val index = previous?.let { id -> shown.indexOfFirst { it.id == id }.takeIf { it >= 0 } } ?: entryIndex
        // One heading and an optional playlist hint precede the rows of fixtures.
        listState.scrollToItem(1 + (if (hasChannels) 0 else 1) + index / columns)
        androidx.compose.runtime.withFrameNanos { }
        if (entryComplete) return@LaunchedEffect
        runCatching { requesterFor(shown[index].id).requestFocus() }
        focusedOnce = true
        entryComplete = previous != null || !allEvents || page.entrySettled
        if (previous != null) onReturned()
    }

    // Only a problem is worth a line (scores update quietly in the background), and it sits in
    // the bottom corner so nothing on the page moves when it comes and goes.
    val status: String? = dayProblem ?: problem
    val statusLine: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {
        // Top corner: a spinner while your channels are being searched for games; gone when done.
        if (dayLoading) {
            Row(
                Modifier.align(Alignment.TopEnd).padding(end = 32.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                com.nuvio.tv.livetv.ui.LoadingSpinner()
                Spacer(Modifier.width(8.dp))
                LiveText("Getting events for this date…", color = SportsLook.Dim, size = 11.sp, weight = FontWeight.Bold)
            }
        }
        status?.let {
            Row(Modifier.align(Alignment.BottomEnd).padding(end = 32.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                LiveText(it, color = NuvioTheme.colors.Error, size = 10.sp)
                Spacer(Modifier.width(12.dp))
                SportsAction("Retry", onClick = { viewModel.repo.refreshNow() })
            }
        }
    }
    val header: @Composable (Modifier) -> Unit = { hm ->
        Row(hm, verticalAlignment = Alignment.CenterVertically) {
            LiveText("Sports", size = 26.sp, weight = FontWeight.Black)
            Spacer(Modifier.width(14.dp))
            val lv = leagueView?.let { SportsCatalog.league(it) }
            if (effectiveChip == CHIP_TV_NOW) {
                LiveText("Sport on TV now", color = SportsLook.Dim, size = 12.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
            } else if (lv != null) {
                LiveText("${lv.name} · the next 7 days", color = SportsLook.Dim, size = 12.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
            } else {
                // A week back to a week ahead; opens on Yesterday and Today, and scrolls.
                val dayFmt = remember { SimpleDateFormat("EEE d", Locale.getDefault()) }
                LazyRow(
                    Modifier.weight(1f)
                        .onFocusChanged { daysFocused = it.hasFocus; if (!it.hasFocus) showPickedDay() }
                        .keepFocusWhileHeld(vertical = false),
                    state = tabsState,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    contentPadding = PaddingValues(end = 12.dp)
                ) {
                    items((-SportsRepository.DAYS_BACK..SportsRepository.DAYS_AHEAD).toList(), key = { it }) { offset ->
                        val label = when (offset) {
                            -1 -> "Yesterday"
                            0 -> "Today"
                            1 -> "Tomorrow"
                            else -> dayFmt.format(Date(viewModel.repo.dayStart(offset) + 12 * 3_600_000L))
                        }
                        DayTab(label, selected = day == offset, modifier = Modifier.focusRequester(dayTabReq(offset)), onClick = { onDay(offset); contentJump++ })
                    }
                }
            }
        }
    }
    val filters: @Composable (Modifier) -> Unit = { m ->
        LazyRow(m.focusRequester(filtersFocus).focusRestorer().onFocusChanged { filtersFocused = it.hasFocus }.keepFocusWhileHeld(vertical = false), state = filtersState, horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) {
            // ↑ from the filters on All Events: the day you're looking at (on screen: it's the one picked).
            val upTo = if (!rowsPage && effectiveChip != CHIP_TV_NOW) Modifier.focusProperties {
                up = if (tabsState.layoutInfo.visibleItemsInfo.any { it.key == day }) dayTabReq(day) else FocusRequester.Default
            } else if (rowsPage) Modifier.focusProperties { down = requesterFor("hero") } else Modifier
            item(key = CHIP_MINE) {
                FilterIcon("★", "My Sports", effectiveChip == CHIP_MINE,
                    Modifier.focusRequester(firstChip).then(upTo).onPreviewKeyEvent { e ->
                        if (e.key == Key.DirectionLeft && e.type == KeyEventType.KeyDown && !sidebarOpen) {
                            openSidebar()
                            true
                        } else false
                    }, withLabel = true) { pickChip(CHIP_MINE) }
            }
            // Today's verified fixtures flow from finished to live to upcoming, then by start time.
            item(key = CHIP_ALL) {
                FilterIcon(
                    "▦", if (liveCount > 0) "All Events · $liveCount live" else "All Events",
                    effectiveChip == CHIP_ALL, upTo, withLabel = true
                ) { pickChip(CHIP_ALL) }
            }
            if (pageFilters?.showLocals(effectiveChip) == true) {
                item(key = CHIP_LOCALS) {
                    FilterIcon("⌂", "Locals", effectiveChip == CHIP_LOCALS, upTo, withLabel = true) { pickChip(CHIP_LOCALS) }
                }
                val localChoices = if (rowsSport != null) listOf(rowsSport).filter { it in page?.localSports.orEmpty() }
                    else if (effectiveChip.startsWith(CHIP_LOCALS)) page?.localSports.orEmpty() else emptyList()
                items(localChoices, key = { CHIP_LOCAL_SPORT + it.name }) { sport ->
                    val key = CHIP_LOCAL_SPORT + sport.name
                    FilterIcon(sport.icon, sport.label + " Locals", effectiveChip == key, upTo, withLabel = true) { pickChip(key) }
                }
            }
            item(key = CHIP_TV_NOW) {
                FilterIcon("▣", "TV Now", effectiveChip == CHIP_TV_NOW, upTo, withLabel = true) { pickChip(CHIP_TV_NOW) }
            }
            // Your leagues' tables.
            item(key = "preferences") { FilterIcon("＋", "Choose Sports", false, upTo, withLabel = true) { onPick() } }
            item(key = CHIP_TABLES) { FilterIcon("🏆", "Tables", effectiveChip == CHIP_TABLES, upTo, withLabel = true) { pickChip(CHIP_TABLES) } }
            // Sports you follow: My Teams for that sport only.
            if (followedSports.size > 1) {
                item(key = "sep1") { ChipGap() }
                items(followedSports, key = { CHIP_SPORT + it.name }) { s -> FilterIcon(s.icon, s.label, effectiveChip == CHIP_SPORT + s.name, upTo) { pickChip(CHIP_SPORT + s.name) } }
            }
        }
    }
    val list: @Composable (Modifier) -> Unit = { m ->
        GameList(
            modifier = m,
            shown = shown,
            columns = columns,
            todayTimeline = allEvents && day == 0,
            matches = matches,
            follows = follows,
            settings = settings,
            now = now,
            use24h = use24h,
            loading = page == null || (shown.isEmpty() && (loading || dayLoading)),
            hasChannels = hasChannels,
            playingKey = playingKey,
            listState = listState,
            requesterFor = requesterFor,
            previewFocus = if (hasHighlight) centreFocus else previewFocus,
            onFocusEvent = { focusedEventId = it },
            emptyChip = effectiveChip,
            anyToday = dayEvents.isNotEmpty(),
            onShowAll = { pickChip(CHIP_ALL) },
            onPick = onPick,
            onOpen = onOpen,
            onQuickWatch = onQuickWatch
        )
    }

    // Where your teams stand ("2nd in Premier League", by their rows' names): their leagues' tables.
    val tables by viewModel.repo.standings.collectAsStateWithLifecycle()
    LaunchedEffect(follows.teams, settings.hideScores) {
        viewModel.repo.backgroundAllowed.collectLatest { allowed ->
            if (allowed && !settings.hideScores) viewModel.repo.loadTeamTables()
        }
    }
    val places = remember(tables, follows, settings.hideScores) {
        if (settings.hideScores) emptyMap()
        else follows.teams.mapNotNull { t -> tables[t.leagueId]?.placeText(t.teamId)?.let { t.key to it } }.toMap()
    }

    // ---- Tables: your leagues' tables
    if (effectiveChip == CHIP_TABLES) {
        TablesPage(
            viewModel = viewModel,
            follows = follows,
            settings = settings,
            now = now,
            use24h = use24h,
            videoOn = videoOn,
            videoSlot = videoSlot,
            header = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LiveText("Sports", size = 26.sp, weight = FontWeight.Black)
                    Spacer(Modifier.width(14.dp))
                    filters(Modifier.weight(1f))
                }
            },
            request = null,
            focusTable = false,
            onOpen = onOpen,
            onQuickWatch = onQuickWatch
        )
        return
    }

    // ---- My Teams: rows (the next big game, Live & Upcoming, a row per team and league)
    if (rowsPage) {
        val teamPage = page?.teams ?: remember { MyTeamsPage(emptyList(), emptyList()) }
        Box(Modifier.fillMaxSize()) {
            MyTeamsRows(
                loading = loading || page == null,
                page = teamPage,
                places = places,
                sport = rowsSport,
                follows = follows,
                settings = settings,
                matches = matches,
                now = now,
                use24h = use24h,
                playingKey = playingKey,
                videoOn = videoOn,
                videoSlot = videoSlot,
                previewFocus = previewFocus,
                header = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LiveText("Sports", size = 26.sp, weight = FontWeight.Black)
                        Spacer(Modifier.width(14.dp))
                        filters(Modifier.weight(1f))
                    }
                },
                columnState = rowsState,
                rowState = rowState,
                requesterFor = requesterFor,
                cursor = rowCursor,
                filtersFocus = filtersFocus,
                autoFocus = page != null && (!focusedOnce || rowsReturning),
                returning = rowsReturning,
                returnEventId = returnTo?.takeIf { rowsReturning }?.let { page?.fixtureByAiring?.get(it)?.id ?: it },
                onReturned = { focusedOnce = true; onRowsReturned(); onReturned() },
                entryRequest = if (page != null) contentJump else null,
                onOpen = onOpen,
                onQuickWatch = onQuickWatch,
                onPick = onPick
            )
            LiveText(
                if (videoOn) "OK: game info  ·  Hold OK: watch it in the window  ·  ◀ ▶ through a row" else "OK: game info  ·  Hold OK: watch it  ·  ◀ ▶ through a row",
                color = NuvioTheme.colors.TextTertiary, size = 10.sp,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 60.dp, bottom = 8.dp)
            )
            statusLine()
        }
        return
    }

    Box(Modifier.fillMaxSize().onPreviewKeyEvent { key ->
        if (key.type == KeyEventType.KeyDown) entryComplete = true
        false
    }) {
    if (videoOn || allEvents) {
        // Stops above the hint line at the bottom, so no game sits behind it.
        Row(Modifier.fillMaxSize().padding(start = 56.dp, end = 28.dp, top = 20.dp, bottom = 26.dp)) {
            Column(Modifier.width(LIST_WIDTH).fillMaxHeight()) {
                header(Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                filters(Modifier.fillMaxWidth())
                list(Modifier.weight(1f))
            }
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f).fillMaxHeight().padding(top = 4.dp)) {
                if (videoOn && (!allEvents || previewFocus != null)) {
                    videoSlot(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                    Spacer(Modifier.height(10.dp))
                }
                FocusedMatch {
                    val highlighted = if (allEvents) shown.firstOrNull { it.id == focusedEventId }
                        ?: shown.getOrNull(page?.entryIndex ?: 0) else null
                    if (highlighted != null) {
                        val extras = rememberGameExtras(highlighted, viewModel, browsingList = true)
                        val cricketTable = rememberCricketTable(highlighted, extras, viewModel, settings.hideScores, preview = true)
                        LiveText(highlighted.title, size = 16.sp, weight = FontWeight.Bold, maxLines = 2)
                        Spacer(Modifier.height(6.dp))
                        MatchCentre(highlighted, extras, cricketTable, dayEvents, settings.hideScores, use24h, SportsCatalog.regionOf(settings) == "US",
                            Modifier.fillMaxSize().focusRequester(centreFocus).focusProperties {
                                left = requesterFor(highlighted.id)
                                previewFocus?.let { up = it }
                            })
                    } else if (videoOn && (!allEvents || previewFocus != null)) {
                        NowPlayingPanel(page?.takeIf { it.playingKey == playingKey }?.playing, matches, settings, now, use24h, playingKey, viewModel)
                    }
                }
            }
        }
    } else {
        Column(Modifier.fillMaxSize().padding(start = 56.dp, end = 36.dp, top = 20.dp, bottom = 26.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                header(Modifier.weight(1f))
                filters(Modifier.width(470.dp))
            }
            Spacer(Modifier.height(4.dp))
            list(Modifier.weight(1f))
        }
    }
    LiveText(
        if (videoOn) "OK: game info  ·  Hold OK: watch it in the window" else "OK: game info  ·  Hold OK: watch it",
        color = NuvioTheme.colors.TextTertiary, size = 10.sp,
        modifier = Modifier.align(Alignment.BottomStart).padding(start = 60.dp, bottom = 8.dp)
    )
    statusLine()
    }
}

@Composable
private fun GameList(
    modifier: Modifier,
    shown: List<SportsEvent>,
    columns: Int,
    todayTimeline: Boolean,
    matches: Map<String, List<ChannelMatch>>,
    follows: SportsFollows,
    settings: SportsSettings,
    now: Long,
    use24h: Boolean,
    loading: Boolean,
    hasChannels: Boolean,
    playingKey: String?,
    listState: androidx.compose.foundation.lazy.LazyListState,
    requesterFor: (String) -> FocusRequester,
    previewFocus: FocusRequester?,
    onFocusEvent: (String) -> Unit,
    emptyChip: String,
    anyToday: Boolean,
    onShowAll: () -> Unit,
    onPick: () -> Unit,
    onOpen: (SportsEvent) -> Unit,
    onQuickWatch: (SportsEvent) -> Unit
) {
    fun playing(ev: SportsEvent) = playingKey != null && matches[ev.id]?.any { it.channel.key == playingKey } == true
    LazyColumn(
        state = listState,
        // The occupied video window is a remote target; an empty window is not.
        modifier = modifier.keepFocusWhileHeld(neverRight = previewFocus == null)
            .focusProperties { previewFocus?.let { right = it } },
        // Room for the highlight's glow and bigger size at the edges.
        contentPadding = PaddingValues(start = 8.dp, end = 10.dp, top = 2.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!hasChannels) item(key = "nochannels") {
            LiveText(
                "Open a game for sports add-on streams, or add a playlist in Live TV settings.",
                color = SportsLook.Dim, size = 12.sp, modifier = Modifier.padding(vertical = 4.dp)
            )
        }
        if (loading) {
            item(key = "ph_label") { SectionHeader(if (emptyChip == CHIP_TV_NOW) "SPORT ON TV NOW" else "ALL EVENTS") }
            items(3, key = { "ph_$it" }) { PlaceholderCard() }
            return@LazyColumn
        }
        fun cardRows(prefix: String, list: List<SportsEvent>) {
            items((list.size + columns - 1) / columns, key = { prefix + list[it * columns].id }) { ri ->
                val start = ri * columns
                val rowSize = minOf(columns, list.size - start)
                val slot = if (todayTimeline && start + rowSize == list.size) Modifier.fillParentMaxHeight() else Modifier
                Row(slot, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    repeat(rowSize) { i ->
                        val ev = list[start + i]
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            LiveText(
                                if (emptyChip == CHIP_ALL) remember(ev.startMs, ev.hasTime, use24h, androidx.compose.ui.platform.LocalConfiguration.current) { eventTimelineLabel(ev, use24h) }
                                else if (ev.hasTime) clock(ev.startMs, use24h) else "Time to be confirmed",
                                color = SportsLook.Dim, size = 11.sp, weight = FontWeight.Bold,
                                modifier = Modifier.padding(start = 4.dp)
                            )
                            GameCard(
                                ev = ev,
                                follows = follows,
                                now = now,
                                use24h = use24h,
                                hideScores = settings.hideScores,
                                playing = playing(ev),
                                modifier = Modifier.focusRequester(requesterFor(ev.id))
                                    .onFocusChanged { if (it.isFocused) onFocusEvent(ev.id) },
                                onClick = { onOpen(ev) },
                                onLongClick = { onQuickWatch(ev) }
                            )
                        }
                    }
                    repeat(columns - rowSize) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (shown.isNotEmpty()) {
            item(key = "timeline_label") {
                val title = when {
                    emptyChip == CHIP_TV_NOW -> "SPORT ON TV NOW"
                    emptyChip.startsWith(CHIP_LOCALS) -> "LOCALS"
                    else -> "ALL EVENTS"
                }
                SectionHeader(title, count = shown.size)
            }
            cardRows("event_", shown)
        }
        val hasContent = shown.isNotEmpty()
        if (!hasContent) item(key = "empty") {
            EmptyDay(chip = emptyChip, loading = false, anyToday = anyToday, followsEmpty = follows.isEmpty, onShowAll = onShowAll, onPick = onPick)
        }
    }
}

/**
 * Under the video window: the game that's playing (both teams on their bands with the score and
 * clock), its latest scoring, and the channel it's on. A hint when nothing's playing.
 */
@Composable
private fun NowPlayingPanel(
    ev: SportsEvent?,
    matches: Map<String, List<ChannelMatch>>,
    settings: SportsSettings,
    now: Long,
    use24h: Boolean,
    playingKey: String?,
    viewModel: SportsViewModel
) {
    val match = ev?.let { e -> matches[e.id]?.firstOrNull { it.channel.key == playingKey } }
    if (ev == null) {
        Box(Modifier.fillMaxWidth().sportsFrame(false, accent = NuvioTheme.colors.Secondary).padding(14.dp)) {
            LiveText(
                if (playingKey == null) "Hold OK on a game to watch it here while you browse. OK opens the game info."
                else "Playing a channel that isn't showing a game from this page.",
                color = SportsLook.Dim, size = 12.sp, maxLines = 3
            )
        }
        return
    }
    ScoreboardStrip(ev, settings.hideScores, now, use24h, height = 88.dp)
    Spacer(Modifier.height(8.dp))
    val plays = rememberScoringPlays(ev, settings.hideScores, viewModel)
    val sport = SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f).sportsFrame(false, accent = NuvioTheme.colors.Secondary).padding(horizontal = 11.dp, vertical = 9.dp)) {
            LiveText("LATEST SCORING", color = SportsLook.Dim, size = 9.sp, weight = FontWeight.Black)
            Spacer(Modifier.height(4.dp))
            if (plays.isEmpty()) LiveText(if (settings.hideScores) "Scores are hidden" else "No scoring yet", color = SportsLook.Dim, size = 10.sp)
            plays.takeLast(2).reversed().forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OneLine(listOfNotNull(p.clock, p.teamAbbr, p.text).joinToString(" · "), Color.White, 10.sp, modifier = Modifier.weight(1f))
                    if (p.awayScore != null && p.homeScore != null) {
                        LiveText(if (sport.homeFirst) " ${p.homeScore}–${p.awayScore}" else " ${p.awayScore}–${p.homeScore}", size = 10.sp, weight = FontWeight.Black)
                    }
                }
            }
        }
        Column(Modifier.width(132.dp).sportsFrame(false, accent = NuvioTheme.colors.Secondary).padding(horizontal = 11.dp, vertical = 9.dp)) {
            LiveText("WATCHING ON", color = SportsLook.Dim, size = 9.sp, weight = FontWeight.Black)
            Spacer(Modifier.height(4.dp))
            OneLine(match?.channel?.name.orEmpty(), Color.White, 11.sp, FontWeight.ExtraBold)
            match?.quality?.let { LiveText(it, color = NuvioTheme.colors.Secondary, size = 9.sp, weight = FontWeight.Black) }
            matches[ev.id]?.firstOrNull { it.channel.key != playingKey }?.let {
                OneLine("Also on ${it.channel.name}", SportsLook.Dim, 9.sp)
            }
        }
    }
}

/** A game's two bands with the status column: the info under the video, the top of the game page. */
@Composable
private fun ScoreboardStrip(
    ev: SportsEvent,
    hideScores: Boolean,
    now: Long,
    use24h: Boolean,
    height: androidx.compose.ui.unit.Dp,
    big: Boolean = false,
    /** The teams can be highlighted: OK on one opens its card. */
    onTeam: ((Side) -> Unit)? = null,
    /** Before the game (the game page): each team's place, form and chances, and the time column. */
    preGame: Map<String, PreGameTeam>? = null,
    extras: GameExtras? = null
) {
    val league = SportsCatalog.league(ev.leagueId)
    val sport = league?.sport ?: Sport.OTHER
    val sides = ev.ordered(sport)
    val pre = big && ev.state == GameState.PRE && sides.size == 2
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
    val wide = maxWidth > 640.dp
    Row(Modifier.fillMaxWidth().height(height).sportsFrame(false, accent = NuvioTheme.colors.Secondary)) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (sides.size == 2) {
                val showScore = ev.hasScore && !hideScores
                val lead = if (showScore) sides.maxByOrNull { it.score?.toDoubleOrNull() ?: 0.0 } else null
                val tied = showScore && sides[0].score == sides[1].score
                sides.forEach { s ->
                    TeamBand(
                        side = s, showScore = showScore, dim = showScore && !tied && s != lead, followed = false,
                        modifier = Modifier.weight(1f).then(if (onTeam != null) Modifier.teamSelectable { onTeam(s) } else Modifier),
                        logo = if (big) 44.dp else 30.dp, name = if (big) 19.sp else 13.sp, score = if (big) 34.sp else 22.sp,
                        extra = listOfNotNull(s.record, if (s.home) "Home" else "Away").joinToString(" · "),
                        trailing = preGame?.get(s.team.id)?.takeIf { pre }?.let { t -> @Composable { PreGameTeamStats(t, wide) } }
                    )
                }
            } else {
                EventBand(ev, league, sport, Modifier.fillMaxSize(), big = big)
            }
        }
        if (pre) PreGameTimeColumn(ev, sides, extras, now, use24h, Modifier.width(if (wide) 210.dp else 150.dp))
        else StatusColumn(ev, playing = false, now = now, use24h = use24h, hideScores = hideScores, modifier = Modifier.width(if (big) 150.dp else 124.dp))
    }
    }
}

@Composable
private fun EmptyDay(chip: String, loading: Boolean, anyToday: Boolean, followsEmpty: Boolean, onShowAll: () -> Unit, onPick: () -> Unit) {
    Column(Modifier.padding(top = 24.dp, start = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LiveText(
            when {
                loading && !anyToday -> "Getting today's games…"
                chip.startsWith(CHIP_LOCALS) -> "No local events for this selection."
                chip == CHIP_MINE && followsEmpty -> "You're not following any teams yet."
                chip == CHIP_MINE -> "Nothing from your teams on this day."
                chip == CHIP_TV_NOW -> "No sports are airing on your TV guide right now."
                else -> "No verified events on this day."
            },
            size = 17.sp, weight = FontWeight.Bold
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (chip != CHIP_ALL && anyToday) SportsAction("See Everything", onClick = onShowAll)
            if (chip == CHIP_MINE) SportsAction("⚙  Choose Sports", onClick = onPick)
        }
    }
}

/** A rounded pill button, in the Sports look (Pick Your Teams uses it too). */
@Composable
internal fun SportsPill(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    @Suppress("UNUSED_PARAMETER") small: Boolean = false,
    onClick: () -> Unit
) = SportsAction(text, modifier, selected, onClick = onClick)

// ------------------------------------------------------------------ the game page

@Composable
private fun GamePage(
    ev: SportsEvent,
    leagueFixtures: List<SportsEvent>,
    matches: List<ChannelMatch>,
    follows: SportsFollows,
    settings: SportsSettings,
    now: Long,
    use24h: Boolean,
    matching: Boolean,
    hasChannels: Boolean,
    videoOn: Boolean,
    playingKey: String?,
    videoSlot: @Composable (Modifier) -> Unit,
    previewFocus: FocusRequester?,
    viewModel: SportsViewModel,
    onChoose: (ChannelMatch) -> Unit,
    onChannelMultiview: (String) -> Unit,
    onFromStart: (ChannelMatch) -> Unit,
    onFix: () -> Unit,
    /** OK on the Table panel: the league's whole table. */
    onTable: () -> Unit,
    /** A game picked on a team's card. */
    onOpenGame: (SportsEvent) -> Unit,
    onQuickWatch: (SportsEvent) -> Unit,
    onClose: () -> Unit
) {
    DisposableEffect(ev.id) {
        viewModel.repo.focusEvent(ev.id)
        onDispose { viewModel.repo.focusEvent(null) }
    }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(ev.id, ev.state, ev.startMs, owner) {
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            viewModel.repo.channelLookupAllowed.collectLatest { allowed ->
                if (!allowed) return@collectLatest
                sportsCatching { viewModel.repo.loadEventChannels(ev) }
                viewModel.repo.browsingAllowed.collectLatest { optionalAllowed ->
                    if (optionalAllowed) {
                        sportsCatching { viewModel.repo.loadBroadcasts(ev) }
                        sportsCatching { viewModel.repo.loadEventChannels(ev) }
                        while (true) {
                            sportsCatching { viewModel.repo.refreshFreeEvent(ev) }
                            delay(90_000)
                        }
                    }
                }
            }
        }
    }

    var geminiOpen by remember(ev.id) { mutableStateOf(false) }
    var geminiKey by remember(ev.id) { mutableStateOf(false) }
    if (geminiKey) SportsGeminiKeyDialog(viewModel.gemini.account) { geminiKey = false }
    if (geminiOpen) SportsGeminiLookupDialog(viewModel.gemini, ev, SportsCatalog.regionName(SportsCatalog.regionOf(settings))) { geminiOpen = false }
    BackHandler(onBack = onClose)
    // A team's card: Up to the teams at the top, OK on one.
    var cardTeam by remember(ev.id) { mutableStateOf<TeamInfo?>(null) }
    cardTeam?.let { t ->
        TeamCard(
            team = t, row = null, table = null, viewModel = viewModel, follows = follows, settings = settings,
            now = now, use24h = use24h,
            onOpen = { g -> cardTeam = null; if (g.id != ev.id) onOpenGame(g) },
            onWatch = { g -> cardTeam = null; onQuickWatch(g) },
            onDismiss = { cardTeam = null }
        )
    }
    val league = SportsCatalog.league(ev.leagueId)
    val sport = league?.sport ?: Sport.OTHER
    val sides = ev.ordered(sport)
    val first = remember(ev.id) { FocusRequester() }
    val addonMatches = rememberSportsAddonMatches(ev, viewModel)
    val watchChoices = remember(matches, addonMatches) { matches + addonMatches.orEmpty() }
    val channelList = rememberLazyListState()
    var menuChannel by remember(ev.id) { mutableStateOf<LiveChannel?>(null) }
    var returnChannelKey by rememberSaveable(ev.id) { mutableStateOf<String?>(null) }
    val returnFocus = remember(ev.id) { FocusRequester() }
    menuChannel?.let { channel ->
        com.nuvio.tv.livetv.ui.LiveDialog(onDismiss = { menuChannel = null }) {
            val action = remember { FocusRequester() }
            LiveText(channel.name, size = 18.sp, weight = FontWeight.Bold)
            SportsMenuRow(stringResource(R.string.open_in_multiview), Modifier.focusRequester(action)) {
                menuChannel = null
                returnChannelKey = channel.key
                onChannelMultiview(channel.key)
            }
            SportsMenuRow("Cancel") { menuChannel = null }
            LaunchedEffect(Unit) { action.requestFocus() }
        }
    }
    var askRecord by remember(ev.id) { mutableStateOf(false) }
    if (askRecord) {
        val pad by viewModel.recordPadding.collectAsStateWithLifecycle()
        RecordDialog(
            ev = ev, matches = matches, padding = pad, use24h = use24h, hideScores = settings.hideScores,
            onRecord = { m, minutes -> askRecord = false; LiveTvNotice.show(viewModel.record(ev, m, minutes)) },
            onDismiss = { askRecord = false }
        )
    }
    val firstAction = remember(ev.id) { FocusRequester() }
    LaunchedEffect(ev.id) {
        if (returnChannelKey != null) return@LaunchedEffect
        delay(120)
        runCatching { if (watchChoices.isNotEmpty()) first.requestFocus() else firstAction.requestFocus() }
    }
    val returnIndex = returnChannelKey?.let { key -> watchChoices.indexOfFirst { it.channel.key == key } } ?: -1
    LaunchedEffect(returnChannelKey, returnIndex) {
        if (returnChannelKey == null) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            if (returnIndex < 0) {
                runCatching { firstAction.requestFocus() }
            } else {
                channelList.scrollToItem(returnIndex)
                androidx.compose.runtime.snapshotFlow { channelList.layoutInfo.visibleItemsInfo.any { it.index == returnIndex } }
                    .first { it }
                if (returnFocus.requestFocus()) returnChannelKey = null
            }
        }
    }

    // More about the game, in the space under it all (see SportsGameExtras), and before it
    // starts, each team's place, form and chances beside its name.
    val extras = rememberGameExtras(ev, viewModel)
    val cricketTable = rememberCricketTable(ev, extras, viewModel, settings.hideScores)
    val tables by viewModel.repo.standings.collectAsStateWithLifecycle()
    LaunchedEffect(ev.leagueId, ev.state, settings.hideScores) {
        if (ev.state == GameState.PRE && !settings.hideScores && league != null && league.sport != Sport.CRICKET && viewModel.repo.mayHaveTable(league))
            runCatching { viewModel.repo.standings(ev.leagueId) }
    }
    val preGame = if (ev.state == GameState.PRE && sides.size == 2 && !settings.hideScores)
        preGameTeams(ev, sides, if (league?.sport == Sport.CRICKET) cricketTable else tables[ev.leagueId], extras) else null

    val top: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
            LiveText("‹  Sports", color = SportsLook.Dim, size = 12.sp, weight = FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
            LiveText(listOfNotNull(league?.name, ev.subtitle?.takeIf { sides.size == 2 }).joinToString(" · "), color = SportsLook.Dim, size = 12.sp)
        }
        ScoreboardStrip(ev, settings.hideScores, now, use24h, height = if (sides.size == 2) 124.dp else 100.dp, big = true, onTeam = { cardTeam = it.team },
            preGame = preGame, extras = extras.takeIf { !settings.hideScores })
    }
    val channels: @Composable () -> Unit = {
        SectionHeader(if (addonMatches.isNullOrEmpty()) "WATCH ON YOUR CHANNELS" else "WATCH SOURCES")
        when {
            watchChoices.isNotEmpty() -> LazyColumn(
                // Two channels showing (the rest scroll), so the panels underneath stay on screen.
                Modifier.heightIn(max = 126.dp).keepFocusWhileHeld(horizontal = false),
                state = channelList,
                verticalArrangement = Arrangement.spacedBy(7.dp),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
            ) {
                itemsIndexed(watchChoices, key = { _, m -> m.channel.key }) { i, m ->
                    SportsChannelRow(
                        m = m,
                        finished = ev.state == GameState.POST,
                        playing = videoOn && playingKey == m.channel.key,
                        now = now,
                        eventStartMs = ev.startMs,
                        use24h = use24h,
                        paused = ev.isPausedOngoingCricket(now),
                        modifier = (if (i == 0) Modifier.focusRequester(first) else Modifier)
                            .then(if (m.channel.key == returnChannelKey) Modifier.focusRequester(returnFocus) else Modifier)
                            .focusProperties {
                                previewFocus?.let { preview ->
                                    right = preview
                                    if (i == 0) up = preview
                                }
                            },
                        onLongClick = if (m.channel.sourceId == SportsAddonSource.SOURCE_ID) null else ({ menuChannel = m.channel }),
                        onClick = { onChoose(m) }
                    )
                }
            }
            addonMatches == null -> LiveText("Checking sports add-ons…", color = SportsLook.Dim, size = 12.sp)
            matching -> LiveText("Looking through your channels…", color = SportsLook.Dim, size = 12.sp)
            !hasChannels -> LiveText("No matching stream yet. Add a sports add-on or IPTV playlist to watch from here.", color = SportsLook.Dim, size = 12.sp)
            // Too far off to have been looked for yet: say when it will be.
            ev.startMs - System.currentTimeMillis() > SportsMatcher.AHEAD_MS -> LiveText(
                "Your channels are checked for this game from " +
                    java.text.SimpleDateFormat(if (use24h) "EEE HH:mm" else "EEE h:mm a", java.util.Locale.getDefault())
                        .format(java.util.Date(ev.startMs - SportsMatcher.AHEAD_MS)) +
                    ". Know where it's on? Pick a channel now and it's remembered.",
                color = SportsLook.Dim, size = 12.sp, maxLines = 3
            )
            else -> LiveText(
                "Not in your channels' guides right now. Guides update during the day, so check back closer to the start. " +
                    "Know where it's on? Pick a channel and it's remembered.",
                color = SportsLook.Dim, size = 12.sp, maxLines = 3
            )
        }
        Spacer(Modifier.height(10.dp))
        // One line (short labels; any that don't fit scroll into view as the highlight moves).
        LazyRow(
            Modifier.fillMaxWidth().keepFocusWhileHeld(vertical = false),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
        ) {
            var firstSet = false
            fun f(): Modifier = if (!firstSet) { firstSet = true; Modifier.focusRequester(firstAction) } else Modifier
            val replay = matches.firstOrNull { it.catchup }
            if (replay != null && (ev.state == GameState.LIVE || ev.state == GameState.POST)) {
                val m = f()
                item { SportsAction("⏮  From start", modifier = m, onClick = { onFromStart(replay) }) }
            }
            if (ev.state == GameState.PRE && ev.hasTime) {
                val m = f()
                item {
                    val on = follows.reminders.any { it.eventId == ev.id }
                    SportsAction(if (on) "🔔  Reminder set" else "🔔  Remind me", modifier = m, selected = on, onClick = {
                        viewModel.repo.toggleReminder(ev)
                        LiveTvNotice.show(if (on) "Reminder cancelled" else "We'll remind you before it starts")
                    })
                }
                // With a reminder: switch to the game by itself just before it starts.
                if (follows.reminders.any { it.eventId == ev.id }) {
                    item {
                        val auto = follows.reminders.firstOrNull { it.eventId == ev.id }?.autoSwitch ?: settings.autoSwitch
                        SportsAction(if (auto) "⏩  Auto-switch on" else "⏩  Auto-switch", selected = auto, onClick = {
                            viewModel.repo.setAutoSwitch(ev, !auto)
                            LiveTvNotice.show(if (auto) "It'll ask before switching" else "It'll switch to the game a minute before it starts")
                        })
                    }
                }
            }
            // Record: pick the channel and how long.
            if (ev.hasTime && (ev.state == GameState.PRE || ev.state == GameState.LIVE) && matches.isNotEmpty()) {
                val m = f()
                item {
                    val rec = isRecording(ev)
                    SportsAction(if (rec) "Recording set" else "Record", modifier = m, selected = rec, dot = Color(0xFFE53935), onClick = {
                        if (rec) { viewModel.cancelRecording(ev); LiveTvNotice.show("Recording cancelled") } else askRecord = true
                    })
                }
            }
            sides.forEach { side ->
                val m = f()
                item {
                    val following = follows.followsTeam(side.team)
                    SportsAction(
                        if (following) "★  ${side.team.name}" else "☆  ${side.team.name}",
                        modifier = m, selected = following,
                        onClick = { viewModel.repo.toggleTeam(side.team) }
                    )
                }
            }
            val m = f()
            item { SportsAction(if (matches.isEmpty()) "Pick a channel" else "Fix channel", modifier = m, onClick = onFix) }
            val hasFullTable = if (league?.sport == Sport.CRICKET) cricketTable?.leagueId == ev.leagueId &&
                (ev.caCompetitionId == null || ev.leagueId in CricketAustralia.domesticTables)
            else extras?.table?.isNotEmpty() == true || (league != null && viewModel.repo.mayHaveTable(league))
            if (!settings.hideScores && hasFullTable) {
                item { SportsAction("Full table", onClick = onTable) }
            }
            ev.scheduleUrl?.let { url ->
                item {
                    val uri = androidx.compose.ui.platform.LocalUriHandler.current
                    SportsAction("Schedule source", onClick = {
                        runCatching { uri.openUri(url) }.onFailure { LiveTvNotice.show("Unable to open the schedule") }
                    })
                }
            }
            item { SportsAction("Ask AI", onClick = { if (viewModel.gemini.configured()) geminiOpen = true else geminiKey = true }) }
        }
    }
    Row(Modifier.fillMaxSize().padding(start = 56.dp, end = 28.dp, top = 20.dp, bottom = 14.dp)) {
        Column(Modifier.width(LIST_WIDTH).fillMaxHeight()) {
            top()
            Spacer(Modifier.height(4.dp))
            channels()
            val players = rememberCricketPlayers(ev, viewModel, settings.hideScores)
            val pinnedExtras = if (players.isEmpty()) extras else (extras ?: GameExtras()).copy(playerLines = players)
            PinnedMatchStats(ev, pinnedExtras, cricketTable, settings.hideScores, use24h, Modifier.weight(1f))
        }
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f).fillMaxHeight().padding(top = 4.dp)) {
            if (videoOn && previewFocus != null) {
                videoSlot(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                Spacer(Modifier.height(10.dp))
            }
            MatchCentre(ev, extras, cricketTable, leagueFixtures, settings.hideScores, use24h, SportsCatalog.regionOf(settings) == "US",
                Modifier.fillMaxSize())
        }
    }
}

internal fun periodHeading(sport: Sport): String = when (sport) {
    Sport.CRICKET -> "BY INNINGS"
    Sport.BASEBALL -> "BY INNING"
    Sport.HOCKEY -> "BY PERIOD"
    Sport.FOOTBALL, Sport.RUGBY, Sport.RUGBY_LEAGUE -> "BY HALF"
    Sport.AMERICAN_FOOTBALL -> "BY QUARTER"
    else -> "BY PERIOD"
}

@Composable
internal fun CricketInningsTable(sides: List<Side>) {
    val innings = sides.map(::cricketInningsScores)
    val count = innings.maxOf { it.size }.coerceIn(1, 2)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.width(48.dp))
            repeat(count) { i ->
                LiveText(if (i == 0) "1st innings" else "2nd innings", color = SportsLook.Dim,
                    size = 10.sp, modifier = Modifier.weight(1f))
            }
        }
        sides.forEachIndexed { index, side ->
            Box(Modifier.fillMaxWidth().height(1.dp).background(SportsLook.Divider))
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                LiveText(side.team.abbr, size = 12.sp, weight = FontWeight.Bold, modifier = Modifier.width(48.dp))
                repeat(count) { i ->
                    val score = innings[index].getOrNull(i)
                    Column(Modifier.weight(1f)) {
                        LiveText(score?.runs ?: "Yet to bat", size = if (score == null) 11.sp else 16.sp,
                            weight = FontWeight.Bold)
                        score?.overs?.let { LiveText(it, color = SportsLook.Dim, size = 11.sp) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PeriodTable(sides: List<Side>) {
    val n = sides.maxOf { it.periods.size }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(1f))
            (1..n).forEach { LiveText(if (it > 9) "E$it" else "$it", color = SportsLook.Faint, size = 10.sp, weight = FontWeight.Bold, modifier = Modifier.width(30.dp)) }
            LiveText("T", color = SportsLook.Faint, size = 10.sp, weight = FontWeight.Bold, modifier = Modifier.width(30.dp))
        }
        sides.forEach { s ->
            Box(Modifier.fillMaxWidth().height(1.dp).background(SportsLook.Divider))
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(teamColor(s.team)))
                Spacer(Modifier.width(7.dp))
                LiveText(s.team.name, size = 12.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
                (0 until n).forEach { i -> LiveText(s.periods.getOrNull(i) ?: "–", size = 12.sp, modifier = Modifier.width(30.dp)) }
                LiveText(s.score.orEmpty(), size = 13.sp, weight = FontWeight.Black, modifier = Modifier.width(30.dp))
            }
        }
    }
}

@Composable
internal fun StandingRow(st: Standing) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(SportsLook.Divider))
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        LiveText(
            st.pos, size = 11.sp, weight = FontWeight.Black,
            color = if (st.pos == "1") Color(0xFFFFCE54) else Color.White, modifier = Modifier.width(28.dp)
        )
        OneLine(st.name, Color.White, 12.sp, FontWeight.Bold, modifier = Modifier.weight(1f))
        st.detail?.let { LiveText(it, color = SportsLook.Dim, size = 11.sp, weight = FontWeight.Bold) }
    }
}

@Composable
internal fun PlayRow(p: ScoringPlay, sport: Sport) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(SportsLook.Divider))
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        LiveText(p.clock, color = SportsLook.Dim, size = 10.sp, weight = FontWeight.Bold, modifier = Modifier.width(64.dp))
        p.teamAbbr?.let { LiveText("$it  ", size = 11.sp, weight = FontWeight.Black) }
        LiveText(p.text, color = Color.White, size = 12.sp, maxLines = 4, modifier = Modifier.weight(1f))
        if (p.awayScore != null && p.homeScore != null) {
            LiveText(
                if (sport.homeFirst) "  ${p.homeScore} – ${p.awayScore}" else "  ${p.awayScore} – ${p.homeScore}",
                size = 11.sp, weight = FontWeight.Black
            )
        }
    }
}

// ------------------------------------------------------------------ fixing the channel

@Composable
private fun FixChannelDialog(ev: SportsEvent, matches: List<ChannelMatch>, hideScores: Boolean, viewModel: SportsViewModel, onDismiss: () -> Unit) {
    var picking by remember { mutableStateOf(matches.isEmpty()) }
    var chosen by remember { mutableStateOf<LiveChannel?>(null) }
    val pick = chosen
    if (pick != null) {
        val networks = ev.broadcasts
        val league = SportsCatalog.league(ev.leagueId)
        val teams = ev.ordered(league?.sport ?: Sport.OTHER).map { it.team }
        if (networks.isEmpty() && teams.isEmpty() && league?.kind != LeagueKind.EVENT) {
            LaunchedEffect(pick.key) {
                viewModel.repo.pickChannel(ev, pick.key, forNetworks = false)
                LiveTvNotice.show("Saved: ${ev.title} on ${pick.name}")
                onDismiss()
            }
            return
        }
        val first = remember { FocusRequester() }
        SportsDialog(onDismiss = onDismiss, width = 520.dp, header = { GameHeaderBands(ev, hideScores) }) {
            LiveText("Use ${pick.name} for more games?", size = 18.sp, weight = FontWeight.Bold, maxLines = 2)
            LiveText(
                (if (networks.isNotEmpty()) "${ev.title} is on ${networks.joinToString(", ")}. " else "") +
                    "Pick a network or a team, and their games from now on use ${pick.name} too (a team's own channel, say).",
                color = SportsLook.Dim, size = 12.sp, maxLines = 3
            )
            Spacer(Modifier.height(10.dp))
            var firstUsed = false
            fun firstMod(): Modifier = if (!firstUsed) { firstUsed = true; Modifier.focusRequester(first) } else Modifier
            networks.firstOrNull()?.let { n ->
                SportsMenuRow("Yes, every $n game", firstMod()) {
                    viewModel.repo.pickChannel(ev, pick.key, forNetworks = true)
                    LiveTvNotice.show("Saved: $n games use ${pick.name}")
                    onDismiss()
                }
            }
            // A race series, a golf tour, a fight promotion: every event of it on this channel.
            if (league?.kind == LeagueKind.EVENT) {
                SportsMenuRow("Yes, every ${league.name} event", firstMod()) {
                    viewModel.repo.pickChannel(ev, pick.key, forNetworks = false, forLeague = true)
                    LiveTvNotice.show("Saved: ${league.name} events use ${pick.name}")
                    onDismiss()
                }
            }
            teams.forEach { t ->
                SportsMenuRow("Yes, every ${t.name} game", firstMod()) {
                    viewModel.repo.pickChannel(ev, pick.key, forNetworks = false, forTeam = t)
                    LiveTvNotice.show("Saved: ${t.name} games use ${pick.name}")
                    onDismiss()
                }
            }
            SportsMenuRow("Just this game", firstMod()) {
                viewModel.repo.pickChannel(ev, pick.key, forNetworks = false)
                LiveTvNotice.show("Saved: ${ev.title} on ${pick.name}")
                onDismiss()
            }
        }
        LaunchedEffect(Unit) { delay(80); runCatching { first.requestFocus() } }
        return
    }
    if (picking) {
        ChannelPickerDialog(
            title = "Pick the channel for ${ev.title}",
            initial = "",
            viewModel = viewModel,
            onPick = { chosen = it },
            onDismiss = onDismiss
        )
        return
    }
    val first = remember { FocusRequester() }
    SportsDialog(onDismiss = onDismiss, width = 560.dp, header = { GameHeaderBands(ev, hideScores) }) {
        LiveText("Fix the channel", size = 18.sp, weight = FontWeight.Bold)
        LiveText("Take wrong channels off the list, or pick the right one.", color = SportsLook.Dim, size = 12.sp, maxLines = 2)
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.heightIn(max = 260.dp).keepFocusWhileHeld(horizontal = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            itemsIndexed(matches, key = { _, m -> m.channel.key }) { i, m ->
                ChannelLine(
                    channel = m.channel,
                    detail = "Not this channel",
                    modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
                    onClick = {
                        viewModel.repo.blockChannel(ev, m.channel.key)
                        LiveTvNotice.show("${m.channel.name} won't be used for this game")
                    }
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        SportsMenuRow("Pick the right channel…") { picking = true }
        SportsMenuRow("Done") { onDismiss() }
    }
    LaunchedEffect(Unit) { delay(80); runCatching { first.requestFocus() } }
}

/** A channel in a Sports pop-up: logo, name, and a note on the right; white when highlighted. */
@Composable
private fun ChannelLine(channel: LiveChannel, detail: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .clip(SportsLook.SmallShape)
            .background(if (focused) NuvioTheme.colors.FocusBackground.copy(alpha = 0.25f) else Color.Transparent)
            .border(if (focused) NuvioTheme.focusRing.border(2.dp) else androidx.compose.foundation.BorderStroke(0.dp, Color.Transparent), SportsLook.SmallShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ChannelLogo(channel.logo, 22.dp)
        Spacer(Modifier.width(10.dp))
        LiveText(channel.name, color = Color.White, size = 14.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        LiveText(detail, color = SportsLook.Dim, size = 11.sp)
    }
}

/** Type part of a channel's name; OK on one picks it. */
@Composable
private fun ChannelPickerDialog(
    title: String,
    initial: String,
    viewModel: SportsViewModel,
    onPick: (LiveChannel) -> Unit,
    onDismiss: () -> Unit
) {
    var q by remember { mutableStateOf(initial) }
    val all by viewModel.repo.channelsForPicker.collectAsStateWithLifecycle()
    val list = remember(q, all) {
        val n = SportsCatalog.norm(q).trim()
        if (n.length < 2) emptyList()
        else all.asSequence().filter { SportsCatalog.norm(it.name).contains(n) }.take(80).toList()
    }
    val field = remember { FocusRequester() }
    val firstResult = remember { FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    SportsDialog(onDismiss = onDismiss, width = 640.dp) {
        LiveText(title, size = 18.sp, weight = FontWeight.Bold, maxLines = 2)
        Spacer(Modifier.height(10.dp))
        // ✓ on the keyboard: down to the channels found (no need to press Back first).
        LiveTextField(
            value = q, onValueChange = { q = it }, hint = "Type part of the channel's name", focusRequester = field,
            onDone = {
                keyboard?.hide()
                if (list.isNotEmpty()) runCatching { firstResult.requestFocus() }
            }
        )
        Spacer(Modifier.height(8.dp))
        if (q.trim().length >= 2 && list.isEmpty()) {
            LiveText("No channel names match.", color = SportsLook.Dim, size = 12.sp)
        }
        LazyColumn(Modifier.heightIn(max = 330.dp).keepFocusWhileHeld(horizontal = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            itemsIndexed(list, key = { _, ch -> ch.key }) { i, ch ->
                ChannelLine(channel = ch, detail = listOf(ch.sourceName, ch.group).filter { it.isNotBlank() }.joinToString(" · "), modifier = if (i == 0) Modifier.focusRequester(firstResult) else Modifier, onClick = { onPick(ch) })
            }
        }
    }
    LaunchedEffect(Unit) { delay(80); runCatching { field.requestFocus() } }
}

/** "1:00 PM" etc., also used by the picker and host. */
internal fun clock(ms: Long, use24h: Boolean): String = formatClock(ms, use24h)

/**
 * A game's scoring plays, kept up to date: asked again when the score changes, and every 30
 * seconds while it's on. (ESPN's play list can lag a little behind the score, so asking only
 * when the score changed could leave the newest goal out until the next one.)
 */
@Composable
private fun rememberScoringPlays(ev: SportsEvent, hideScores: Boolean, viewModel: SportsViewModel): List<ScoringPlay> {
    var plays by remember(ev.id) { mutableStateOf<List<ScoringPlay>>(emptyList()) }
    val latest = androidx.compose.runtime.rememberUpdatedState(ev)
    LaunchedEffect(ev.id, ev.state, ev.away?.score, ev.home?.score, hideScores) {
        if (hideScores) return@LaunchedEffect
        viewModel.repo.browsingAllowed.collectLatest { allowed ->
            if (!allowed) return@collectLatest
            while (true) {
                val e = latest.value
                if (e.state != GameState.PRE) plays = viewModel.plays(e)
                if (e.state != GameState.LIVE) break
                delay(30_000)
            }
        }
    }
    return plays
}

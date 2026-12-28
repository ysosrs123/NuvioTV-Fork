package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.domain.model.ScoreSource
import androidx.compose.ui.unit.Constraints
import com.nuvio.tv.ui.v2.components.nuvioControlSurface
import com.nuvio.tv.ui.components.SourceBadgeRow
import com.nuvio.tv.core.util.formatRuntimeMinutes
import com.nuvio.tv.ui.theme.NuvioMotion

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.clipToBounds
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.tv.material3.Border
import com.nuvio.tv.ui.light.Button
import com.nuvio.tv.ui.light.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import com.nuvio.tv.ui.light.IconButton
import com.nuvio.tv.ui.light.IconButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.compose.asPainter
import coil3.imageLoader
import coil3.memory.MemoryCache
import com.nuvio.tv.core.image.titleLogoCacheKey
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import android.util.Log
import com.nuvio.tv.R
import com.nuvio.tv.core.calendar.FilmHomeRelease
import com.nuvio.tv.core.calendar.homeRelease
import com.nuvio.tv.core.tracking.TrackingRatingState
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MDBListRatings
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.NextToWatch
import com.nuvio.tv.domain.model.isSeriesWithWatchableEpisodes
import com.nuvio.tv.domain.model.isWatchedAsOneItem
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.MDBListRatingsRow
import com.nuvio.tv.ui.components.SynopsisDescription
import com.nuvio.tv.ui.theme.NuvioTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Stop
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import com.nuvio.tv.data.local.DetailButtonLabels
import androidx.compose.ui.graphics.painter.Painter
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.nuvio.tv.ui.util.localizedGenreLabel
import com.nuvio.tv.ui.util.rememberLongPressKeyTracker
import com.nuvio.tv.ui.util.contentTextDirection
import com.nuvio.tv.ui.util.rememberRawSvgPainter
import java.util.Locale
import kotlin.math.roundToInt

private val ACTION_ROW_FOCUS_ROOM = 8.dp
private val DETAIL_CAPTION_GAP = 8.dp
private val DETAIL_CAPTION_MAX_WIDTH = 200.dp
private val DETAIL_CAPTION_END_ROOM = 80.dp
private val DETAIL_ROUND_ICON = 22.dp
internal val DETAIL_PILL_ICON = 18.dp
private val DETAIL_PILL_RADIUS = 12.dp

private val HERO_HEIGHT = 540.dp
/** Lines planned for a text that is not known yet. */
private const val HERO_USUAL_SYNOPSIS_LINES = 4
/** A synopsis is never cut shorter than this to make room. */
private const val HERO_FEWEST_SYNOPSIS_LINES = 3
private val HERO_LOGO_HEIGHT = 100.dp
/** Free space kept above the title when the column fills the hero. */
private val HERO_TOP_ROOM = 16.dp
/** How far a full column may reach into the empty strip below its last row before the synopsis is cut. */
private val HERO_BOTTOM_GIVE = 12.dp
private const val HERO_OPENING_MS = 2_000L
/** Until the page's own focus has settled on Play and a cut description is known. */
private const val EARLY_PRESS_FRAMES = 3
private val HERO_RATINGS_GAP = 14.dp
private val HERO_INFO_ROW = 30.dp
private val HERO_SOURCE_ROW = 24.dp
/** Each row is rounded to whole pixels on its own; this keeps the sum inside the reserve. */
private val HERO_ROUNDING_ROOM = 2.dp
private val SYNOPSIS_READ_MORE_GAP = 4.dp
private val SYNOPSIS_HIGHLIGHT_INSET = 12.dp
private const val HERO_SYNOPSIS_WIDTH = 0.6f

/** Most synopsis lines the details page shows before Read more. */
internal fun heroSynopsisLineCap(sourceBadgesShown: Boolean): Int = if (sourceBadgesShown) 6 else 8

/** Height of a synopsis [textHeight] high, and Read more when the text goes on. */
internal fun heroSynopsisHeight(textHeight: Dp, truncated: Boolean, readMoreLine: Dp): Dp =
    textHeight + if (truncated) SYNOPSIS_READ_MORE_GAP + readMoreLine else 0.dp

/** Least height of the hero. On a screen shorter than the hero its bottom rows would be out of sight. */
internal fun heroMinimumHeight(viewport: Dp): Dp = if (viewport > 0.dp) minOf(HERO_HEIGHT, viewport) else HERO_HEIGHT

@Composable
internal fun rememberHeroMinimumHeight(): Dp {
    val viewport = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height
    return heroMinimumHeight(with(LocalDensity.current) { viewport.toDp() })
}

/** Height of the line of facts above the buttons, the same with and without an age rating or a rating logo. */
internal fun heroFactsHeight(textLine: Dp): Dp = maxOf(HERO_INFO_ROW, textLine)

/** Height of the hero's row of buttons with text lines of [textLine]. */
internal fun heroButtonsHeight(textLine: Dp): Dp = maxOf(48.dp, textLine + 28.dp)

/** Height of the source badges with the gap below them. */
internal fun heroSourceRowHeight(textLine: Dp): Dp = maxOf(HERO_SOURCE_ROW, textLine + 4.dp) + HERO_RATINGS_GAP

/**
 * Room under the hero buttons: the source badges, the synopsis and the rows that may not come.
 * [sourceRow] and [ratings] are 0 when they are switched off.
 */
internal fun heroTextReserve(sourceRow: Dp, synopsis: Dp, credit: Dp, ratings: Dp): Dp =
    sourceRow + synopsis + credit + ratings

/**
 * What the title gets on top of its [usual] distance to the buttons, up to [wanted] in all. It only takes room that is
 * [free], so on a full page it shrinks before the synopsis does.
 */
internal fun heroTitleSpace(wanted: Dp, usual: Dp, free: Dp): Dp = minOf(wanted - usual, free).coerceAtLeast(0.dp)

/** The [height] kept under the buttons, the [lines] of synopsis it holds and the [maxLines] a later text may have. */
internal data class HeroTextPlan(val lines: Int, val maxLines: Int, val height: Dp)

/**
 * Fits a synopsis of [lines] lines into [room]. It is cut short only as far as needed; [linesBesideHighlight] is how
 * many it has at the narrower width of a cut text. [heightWith] is the whole text block with that many lines.
 */
internal fun planHeroText(
    lines: Int,
    linesBesideHighlight: Int,
    cap: Int,
    room: Dp,
    heightWith: (lines: Int, cut: Boolean) -> Dp
): HeroTextPlan {
    fun shown(most: Int) = if (linesBesideHighlight > most) most else minOf(lines, most)
    fun height(most: Int) = heightWith(shown(most), linesBesideHighlight > most)
    val choices = cap downTo HERO_FEWEST_SYNOPSIS_LINES
    val most = choices.firstOrNull { height(it) <= room + HERO_BOTTOM_GIVE } ?: HERO_FEWEST_SYNOPSIS_LINES
    val later = choices.firstOrNull { heightWith(it, true) <= room + HERO_BOTTOM_GIVE } ?: HERO_FEWEST_SYNOPSIS_LINES
    val maxLines = if (linesBesideHighlight > most) most else maxOf(linesBesideHighlight, later)
    return HeroTextPlan(shown(most), maxLines, minOf(height(most), room).coerceAtLeast(0.dp))
}

/** How far the page moves up for a text that came later: [total], of which the title gives up [fromTitle] below it. */
internal data class HeroLateRise(val total: Dp, val fromTitle: Dp) {
    companion object { val NONE = HeroLateRise(0.dp, 0.dp) }
}

/**
 * The move that brings the last rows back into view when the text needs [needed] and only [planned] was kept for it.
 * [room] is all there is under the buttons, [titleSpace] the part of it the title took, [below] what the screen shows
 * under the hero. Nothing moves for less than the empty strip under the last row.
 */
internal fun heroLateRise(needed: Dp, planned: Dp, room: Dp, titleSpace: Dp, below: Dp): HeroLateRise {
    val short = needed - planned - below
    val free = room - planned
    if (short <= HERO_BOTTOM_GIVE || free <= 0.dp) return HeroLateRise.NONE
    val total = minOf(short, free)
    return HeroLateRise(total, (total - (free - titleSpace)).coerceIn(0.dp, titleSpace.coerceAtLeast(0.dp)))
}

/**
 * The hero's text plan, made once for the title: by the placeholder if there is one, otherwise by the page's first
 * frame. Read and written while composing only.
 */
internal class HeroOpening {
    /** The one move for a late text; null until it was made. It outlives the hero leaving the list. */
    var lateRise: HeroLateRise? by mutableStateOf(null)
    val facts = HeroFactLine()
    /** The facts were on screen before the details came, so they are not hidden while the text waits. */
    var factsShown = false
    var sourceShown = false
    private var playFocused = false
    /** The last way the viewer pressed before the page was there; Play lets go of the focus that way. */
    var pressedEarly: FocusDirection? = null

    /** The opening with [Play][PlayButton] in focus is on screen. */
    fun shownBeforeDetails(source: Boolean) {
        factsShown = true
        sourceShown = source
        playFocused = true
    }

    /** Whether Play had the focus before the details came, once. */
    fun takePlayFocus(): Boolean = playFocused.also { playFocused = false }
    private var madeFor: List<Any>? = null
    private var plan: HeroTextPlan? = null
    private var datesLine: Boolean? = null

    /** Whether the line of release dates has its place. The first answer stays, so the title never moves for it. */
    fun keepsDatesLine(wanted: Boolean?): Boolean {
        if (datesLine == null) datesLine = wanted
        return datesLine == true
    }

    fun planFor(settings: List<Any>, room: Dp, make: () -> HeroTextPlan): HeroTextPlan {
        val made = plan?.takeIf { madeFor == settings } ?: make().also {
            plan = it
            madeFor = settings
        }
        return if (made.height <= room) made else made.copy(height = room.coerceAtLeast(0.dp))
    }
}

/** Adds a late arrival after the ones already there, so it never pushes them. */
internal fun <T> MutableList<T>.arrive(item: T, here: Boolean) {
    if (here && item !in this) add(item)
}

private enum class LateRow { CREDIT, RATINGS }
private enum class LateAction { RATE, TRAILER, BELL }

/**
 * Where the hero's column starts: planned to end at the bottom of the hero. [grown] is how much its text
 * is taller than its room; that part goes below the last row instead of lifting what is above it.
 */
internal fun heroColumnTop(hero: Int, column: Int, grown: Int): Int = (hero - (column - grown)).coerceAtLeast(0)

/** Keeps the text the page opened with when nobody has a description for the title. */
internal fun Meta.orOpeningText(opening: String?): Meta =
    if (description.isNullOrBlank() && opening != null) copy(description = opening) else this

/**
 * The facts the page opened with where the details have none. With [keepShown] they stay until TMDB answers, so a
 * line does not change to the add-on's words and back.
 */
internal fun Meta.withOpening(facts: com.nuvio.tv.ui.screens.home.OpeningFacts?, keepShown: Boolean = false): Meta {
    if (facts == null) return this
    fun <T> pick(own: T?, opened: T?, there: (T) -> Boolean): T? {
        val mine = own?.takeIf(there)
        val shown = opened?.takeIf(there)
        return if (keepShown) shown ?: own else mine ?: shown ?: own
    }
    fun text(own: String?, opened: String?) = pick(own, opened) { it.isNotBlank() }
    fun rated(score: Float?) = score != null && score > 0f
    val openedScore = rated(facts.imdbRating) && (keepShown || !rated(imdbRating))
    return copy(
        genres = pick(genres, facts.genres) { it.isNotEmpty() }.orEmpty(),
        releaseInfo = text(releaseInfo, facts.releaseInfo),
        runtime = text(runtime, facts.runtime),
        status = text(status, facts.status),
        imdbRating = pick(imdbRating, facts.imdbRating) { it > 0f },
        scoreSource = if (openedScore) facts.scoreSource else scoreSource,
        ageRating = text(ageRating, facts.ageRating),
        country = text(country, facts.country),
        language = text(language, facts.language)
    )
}

internal enum class HeroFactKind { DATE, GENRES, STATUS, RUNTIME, AGE, IMDB, TMDB, LAST }

/** The order of the line of facts. What comes after the line was shown joins at its end, so nothing on it moves. */
internal class HeroFactLine {
    private val order = mutableListOf<HeroFactKind>()
    private val late = mutableSetOf<HeroFactKind>()
    private val words = mutableMapOf<HeroFactKind, String>()
    private var tmdbScore: Float? = null
    private var seen = false

    /** [here] in the usual order; [hidden] while the line cannot be seen yet. */
    fun arrange(here: List<HeroFactKind>, hidden: Boolean): List<HeroFactKind> {
        if (!seen) {
            order.clear()
            late.clear()
        }
        val first = order.isEmpty()
        here.forEach { fact ->
            if (fact !in order) {
                order += fact
                if (!first) late += fact
            }
        }
        if (!hidden && order.isNotEmpty()) seen = true
        return order.filter { it in here }
    }

    /** The words [fact] was first seen with. Others would be wider or narrower and move what stands behind them. */
    fun words(fact: HeroFactKind, now: String, hidden: Boolean): String =
        words[fact] ?: now.also { if (!hidden && it.isNotEmpty()) words[fact] = it }

    /** TMDB's score stays where it was seen, also when the details come with another score. */
    fun tmdbScore(now: Float?, hidden: Boolean): Float? = (now ?: tmdbScore).also { if (!hidden) tmdbScore = it }

    fun isLate(fact: HeroFactKind): Boolean = fact in late

    /** [fact] has faded in; it is simply there when the hero is built again. */
    fun arrived(fact: HeroFactKind) { late -= fact }
}

/** Whether the source row has a place from the first frame. A caught-up series has nothing to look for. */
internal fun heroSourceRowPlanned(row: HeroSourceRow, caughtUp: Boolean): Boolean = row != HeroSourceRow.OFF && !caughtUp

/** What a title's hero has shown so far. Read and written while composing and measuring only. */
private class HeroPlan {
    val lateRows = mutableListOf<LateRow>()
    val lateActions = mutableListOf<LateAction>()
    var source = false
    var grownPx = 0
    var pageRise = 0
    var trailerRise = 0
}

/**
 * Whether the tracking Rate button is shown. It is kept for the whole opening once it has been
 * available, so it never appears and disappears while the page settles.
 */
internal fun heroRateShown(availableNow: Boolean, availableDuringOpening: Boolean): Boolean =
    availableNow || availableDuringOpening

internal fun detailActionsIconOnly(labels: DetailButtonLabels, arcLook: Boolean): Boolean =
    arcLook && labels == DetailButtonLabels.ON_FOCUS

internal fun detailActionCaption(label: String, iconOnly: Boolean, focused: Boolean): String? =
    label.takeIf { iconOnly && focused }

/** A round button has no name to say it is on, so it fills instead; buttons with their name keep the old body. */
internal fun detailActionShowsOn(on: Boolean, iconOnly: Boolean): Boolean = on && iconOnly

private enum class ScoutRatePhase { CLOSED, OPENING, OPEN, CLOSING }

/**
 * The Rate button opens its three choices in place. While focus moves between the two, both stay
 * composed for a frame with the outgoing one at no width, so focus never falls out of the row.
 * The choices stay open until one is picked or Back is pressed.
 */
@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
private fun ScoutRateAction(
    rating: com.nuvio.tv.domain.model.ScoutRating?,
    onRate: (com.nuvio.tv.domain.model.ScoutRating?) -> Unit,
    onFocused: () -> Unit,
    onOpenChanged: (Boolean) -> Unit,
    iconOnly: Boolean = false
) {
    var phase by remember { mutableStateOf(ScoutRatePhase.CLOSED) }
    val buttonFocus = remember { FocusRequester() }
    val choiceFocus = remember { FocusRequester() }
    val initial = rating ?: com.nuvio.tv.domain.model.ScoutRating.LIKE

    DisposableEffect(Unit) { onDispose { onOpenChanged(false) } }

    LaunchedEffect(phase) {
        onOpenChanged(phase != ScoutRatePhase.CLOSED)
        when (phase) {
            ScoutRatePhase.OPENING -> {
                withFrameNanos { }
                runCatching { choiceFocus.requestFocus() }
                phase = ScoutRatePhase.OPEN
            }
            ScoutRatePhase.CLOSING -> {
                withFrameNanos { }
                runCatching { buttonFocus.requestFocus() }
                phase = ScoutRatePhase.CLOSED
            }
            else -> Unit
        }
    }

    if (phase != ScoutRatePhase.OPEN) {
        Box(if (phase == ScoutRatePhase.OPENING) Modifier.width(0.dp).clipToBounds() else Modifier) {
            val label = rating?.let { stringResource(with(it) { com.nuvio.tv.ui.scout.scoutRatingLabelRes(this) }) }
                ?: stringResource(R.string.scout_rate)
            ScoutRateButton(
                rating = rating,
                label = label,
                focusRequester = buttonFocus,
                onClick = { phase = ScoutRatePhase.OPENING },
                onFocused = onFocused,
                iconOnly = iconOnly
            )
        }
    }
    if (phase != ScoutRatePhase.CLOSED) {
        val v2 = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null
        val shape = RoundedCornerShape(if (v2) 14.dp else 999.dp)
        val startKey = if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) {
            Key.DirectionRight
        } else {
            Key.DirectionLeft
        }
        Row(
            modifier = (if (phase == ScoutRatePhase.CLOSING) Modifier.width(0.dp).clipToBounds() else Modifier)
                .background(NuvioTheme.colors.TextPrimary.copy(alpha = 0.09f), shape)
                .onFocusChanged { state ->
                    if (!state.hasFocus && phase == ScoutRatePhase.OPEN) phase = ScoutRatePhase.CLOSED
                    if (state.hasFocus) onFocused()
                }
                .onPreviewKeyEvent { event ->
                    if (event.nativeKeyEvent.keyCode != AndroidKeyEvent.KEYCODE_BACK) return@onPreviewKeyEvent false
                    if (event.nativeKeyEvent.action == AndroidKeyEvent.ACTION_UP) phase = ScoutRatePhase.CLOSING
                    true
                }
                .focusGroup()
                .focusProperties {
                    up = FocusRequester.Cancel
                    down = FocusRequester.Cancel
                },
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            com.nuvio.tv.domain.model.ScoutRating.entries.forEach { choice ->
                com.nuvio.tv.ui.scout.ScoutRateChip(
                    rating = choice,
                    selected = rating == choice,
                    onClick = {
                        onRate(if (rating == choice) null else choice)
                        phase = ScoutRatePhase.CLOSING
                    },
                    focusRequester = choiceFocus.takeIf { choice == initial },
                    modifier = Modifier
                        .focusProperties {
                            if (choice == com.nuvio.tv.domain.model.ScoutRating.entries.last()) end = FocusRequester.Cancel
                        }
                        .then(
                            if (choice == com.nuvio.tv.domain.model.ScoutRating.entries.first()) {
                                Modifier.onKeyEvent { it.key == startKey }
                            } else Modifier
                        )
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun HeroContentSection(
    meta: Meta,
    nextEpisode: Video?,
    nextToWatch: NextToWatch?,
    onPlayClick: () -> Unit,
    isPlayEnabled: Boolean = true,
    onPlayLongPress: (() -> Unit)? = null,
    isInLibrary: Boolean,
    isLibraryPending: Boolean = false,
    onToggleLibrary: () -> Unit,
    onLibraryLongPress: () -> Unit,
    isMovieWatched: Boolean,
    isMovieWatchedPending: Boolean,
    onToggleMovieWatched: () -> Unit,
    ratingState: TrackingRatingState = TrackingRatingState(),
    onRateClick: () -> Unit = {},
    trailerAvailable: Boolean = false,
    onTrailerClick: () -> Unit = {},
    showRandomEpisodeButton: Boolean = false,
    episodeShuffle: com.nuvio.tv.domain.model.EpisodeShuffleSettings = com.nuvio.tv.domain.model.EpisodeShuffleSettings(),
    shuffleActionPending: Boolean = false,
    onRandomEpisodeClick: () -> Unit = {},
    randomEpisodeFocusRequester: FocusRequester? = null,
    scoutTitle: com.nuvio.tv.domain.model.ScoutTitle? = null,
    scoutAliasId: String? = null,
    hideLogoDuringTrailer: Boolean = false,
    mdbListRatings: MDBListRatings? = null,
    mdbListRatingOrder: List<String> = com.nuvio.tv.domain.model.MDBListSettings.DEFAULT_RATING_ORDER,
    hideMetaInfoImdb: Boolean = false,
    tmdbRating: Float? = null,
    showFullReleaseDate: Boolean = true,
    isTrailerPlaying: Boolean = false,
    playButtonFocusRequester: FocusRequester? = null,
    restorePlayFocusToken: Int = 0,
    onHeroActionFocused: () -> Unit = {},
    onMoveDownFromActions: (() -> Unit)? = null,
    onPlayFocusRestored: () -> Unit = {},
    onShowFullDescription: () -> Unit = {},
    onTruncationChanged: (Boolean) -> Unit = {},
    onActionsFocusChanged: (Boolean) -> Unit = {},
    sourceSignal: () -> com.nuvio.tv.core.stream.SourcePrefetchSignal? = { null },
    sourceRow: HeroSourceRow = HeroSourceRow.OFF,
    heroLogoUrl: String? = null,
    detailButtonLabels: DetailButtonLabels = DetailButtonLabels.ALWAYS,
    textHeld: Boolean = false,
    textMayGrow: Boolean = false,
    ratingsExpected: Boolean = false,
    opening: HeroOpening = remember(meta.id, meta.apiType) { HeroOpening() },
    atPageTop: () -> Boolean = { true },
    beforeDetails: Boolean = false,
    /** A text that only says how much room the synopsis needs. */
    heightText: String? = null,
    release: HeroRelease = HeroRelease(),
    onBell: () -> Unit = {}
) {
    if (beforeDetails) SideEffect { opening.shownBeforeDetails(sourceRow != HeroSourceRow.OFF) }
    val playStartsFocused = remember(opening) { beforeDetails || opening.takePlayFocus() }
    val focusManager = LocalFocusManager.current
    val moveDown by rememberUpdatedState(onMoveDownFromActions)
    if (playStartsFocused) LaunchedEffect(opening) {
        playButtonFocusRequester?.requestFocusAfterFrames(0)
        if (beforeDetails) return@LaunchedEffect
        val way = opening.pressedEarly ?: return@LaunchedEffect
        opening.pressedEarly = null
        repeat(EARLY_PRESS_FRAMES) { withFrameNanos { } }
        val down = moveDown
        if (way == FocusDirection.Down && down != null) down() else focusManager.moveFocus(way)
    }
    val factsShown = beforeDetails || opening.factsShown
    val context = LocalContext.current
    val v2Hero = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null
    val iconOnly = detailActionsIconOnly(detailButtonLabels, v2Hero)
    val captionReserve = if (iconOnly) {
        with(LocalDensity.current) { MaterialTheme.typography.labelMedium.lineHeight.toDp() } + DETAIL_CAPTION_GAP
    } else 0.dp
    val isSeriesApi = remember(meta.apiType) {
        meta.apiType.equals("series", ignoreCase = true) || meta.apiType.equals("tv", ignoreCase = true)
    }
    val canToggleWatched = remember(meta.apiType, meta.videos) {
        (beforeDetails && isSeriesApi) || meta.isWatchedAsOneItem() || meta.isSeriesWithWatchableEpisodes()
    }
    var failedLogoUrls by remember(meta.id, meta.apiType) { mutableStateOf(emptySet<String>()) }
    // Keep the Home title artwork stable while Details receives staged metadata.
    val logoUrl = sequenceOf(heroLogoUrl, meta.logo)
        .firstOrNull { !it.isNullOrBlank() && it !in failedLogoUrls }
    val cachedLogo = remember(context, logoUrl) {
        logoUrl?.let { context.imageLoader.memoryCache?.get(MemoryCache.Key(titleLogoCacheKey(it))) }
            ?.image?.asPainter(context)
    }
    val logoModel = remember(context, logoUrl, cachedLogo) {
        logoUrl?.let { logo ->
            ImageRequest.Builder(context)
                .data(logo)
                .memoryCacheKey(titleLogoCacheKey(logo))
                .crossfade(cachedLogo == null)
                .build()
        }
    }
    var logoLoaded by remember(logoUrl) { mutableStateOf(false) }
    val shouldShowLogo =
        logoUrl != null && !com.nuvio.tv.ui.components.titlesAsText()
    val libraryAddPainter = rememberRawSvgPainter(rawIconRes = com.nuvio.tv.R.raw.library_add_plus)
    val trailerPainter = rememberRawSvgPainter(rawIconRes = com.nuvio.tv.R.raw.trailer_play_button)
    val strCreator = stringResource(R.string.hero_creator)
    val strDirector = stringResource(R.string.hero_director)
    val strWriter = stringResource(R.string.hero_writer)
    val creditLine = remember(meta.director, meta.writer, isSeriesApi) {
        val directorLine = meta.director.takeIf { it.isNotEmpty() }?.joinToString(", ")
        val writerLine = meta.writer.takeIf { it.isNotEmpty() }?.joinToString(", ")
        when {
            !directorLine.isNullOrBlank() -> {
                if (isSeriesApi) strCreator.format(directorLine) else strDirector.format(directorLine)
            }
            !writerLine.isNullOrBlank() -> strWriter.format(writerLine)
            else -> null
        }
    }

    // When the logo is hidden for the trailer it stays in layout (so nothing jumps) and the
    // whole block slides down and fades together. Leaving the trailer snaps back instantly.
    val hideForTrailer = isTrailerPlaying && hideLogoDuringTrailer
    val hideSlideOffset by animateDpAsState(
        targetValue = if (hideForTrailer) 140.dp else 0.dp,
        animationSpec = if (hideForTrailer) tween(600) else snap(),
        label = "heroHideSlide"
    )
    val logoHideAlpha by animateFloatAsState(
        targetValue = if (hideForTrailer) 0f else 1f,
        animationSpec = if (hideForTrailer) tween(NuvioMotion.tokens.durations.overlay) else snap(),
        label = "logoHideAlpha"
    )
    // Animate logo properties for trailer mode
    val logoHeight = animateDpAsState(
        targetValue = if (isTrailerPlaying && !hideLogoDuringTrailer) 60.dp else HERO_LOGO_HEIGHT,
        animationSpec = tween(600),
        label = "logoHeight"
    )
    val logoBottomPadding = animateDpAsState(
        targetValue = if (isTrailerPlaying && !hideLogoDuringTrailer) NuvioTheme.spacing.xl else NuvioTheme.spacing.lg,
        animationSpec = tween(600),
        label = "logoPadding"
    )
    val logoMaxWidth = animateFloatAsState(
        targetValue = if (isTrailerPlaying && !hideLogoDuringTrailer) 0.25f else 0.4f,
        animationSpec = tween(600),
        label = "logoWidth"
    )
    // During a trailer the hero fills the screen so the logo sits at the bottom
    // on screens taller than the hero (lower-density TV boxes).
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val heroMinimum = rememberHeroMinimumHeight()
    val heroHeight = animateDpAsState(
        targetValue = if (isTrailerPlaying) maxOf(HERO_HEIGHT, screenHeight) else heroMinimum,
        animationSpec = tween(600),
        label = "heroHeight"
    )
    var openingOver by remember(meta.id, meta.apiType) { mutableStateOf(false) }
    var rateSeen by remember(meta.id, meta.apiType) { mutableStateOf(false) }
    LaunchedEffect(meta.id, meta.apiType) {
        kotlinx.coroutines.delay(HERO_OPENING_MS)
        openingOver = true
    }
    LaunchedEffect(ratingState.isAvailable) {
        if (ratingState.isAvailable) rateSeen = true
    }
    val showRate = heroRateShown(ratingState.isAvailable, rateSeen && !openingOver)
    val heroTextAlpha by animateFloatAsState(
        targetValue = if (textHeld) 0f else 1f,
        animationSpec = tween(NuvioMotion.tokens.durations.fast),
        label = "heroTextAlpha"
    )
    val density = LocalDensity.current
    val typography = MaterialTheme.typography
    val textGap = NuvioTheme.spacing.md
    val creditLineHeight = with(density) { typography.labelLarge.lineHeight.toDp() }
    val ratingsRowHeight = NuvioTheme.spacing.xl
    val sourceRowHeight = rememberHeroSourceRowHeight()
    val factsHeight = heroFactsHeight(creditLineHeight)
    val datesLine = opening.keepsDatesLine(release.datesLine)
    val plan = remember(meta.id, meta.apiType, density, sourceRow) {
        HeroPlan().apply { source = opening.sourceShown && sourceRow != HeroSourceRow.OFF }
    }
    val sourceArrived = remember(sourceSignal) { derivedStateOf { sourceSignal() != null } }
    if (textHeld) plan.lateRows.clear()
    plan.lateRows.arrive(LateRow.CREDIT, !creditLine.isNullOrBlank())
    plan.lateRows.arrive(LateRow.RATINGS, mdbListRatings?.isEmpty() == false)
    plan.lateActions.arrive(LateAction.RATE, showRate)
    plan.lateActions.arrive(LateAction.TRAILER, trailerAvailable)
    plan.lateActions.arrive(LateAction.BELL, release.bellOn != null)
    if (heroSourceRowPlanned(sourceRow, nextToWatch?.isCaughtUp == true) ||
        (sourceRow != HeroSourceRow.OFF && sourceArrived.value)
    ) {
        plan.source = true
    }
    val showSourceRow = plan.source
    val textTitleHeight = if (shouldShowLogo) 0.dp else rememberHeroTitleHeight(meta.name)
    val textPlan = rememberHeroTextPlan(
        opening = opening,
        description = meta.description ?: heightText.orEmpty(),
        textHeld = textHeld || textMayGrow,
        // A logo can still take the place of a short text title.
        titleHeight = when {
            shouldShowLogo -> HERO_LOGO_HEIGHT
            com.nuvio.tv.ui.components.titlesAsText() -> textTitleHeight
            else -> maxOf(HERO_LOGO_HEIGHT, textTitleHeight)
        },
        captionReserve = captionReserve,
        sourceLineEnabled = sourceRow != HeroSourceRow.OFF,
        ratingsExpected = ratingsExpected,
        datesLine = datesLine
    )
    val synopsisLines = textPlan.maxLines
    // Each has its own, so a logo that takes the place of a text title starts at the right one.
    val textTitleSpace = rememberHeroTitleSpace(textPlan.height, textTitleHeight, NuvioTheme.spacing.sm, captionReserve, datesLine)
    val logoTitleSpace = rememberHeroTitleSpace(textPlan.height, captionReserve = captionReserve, datesLine = datesLine)
    val titleInTrailer = isTrailerPlaying && !hideLogoDuringTrailer
    val logoSpace = animateDpAsState(
        targetValue = if (titleInTrailer) 0.dp else logoTitleSpace,
        animationSpec = tween(600),
        label = "logoSpace"
    )
    val lateRise = rememberHeroLateRise(
        textPlan = textPlan,
        description = meta.description.orEmpty(),
        titleHeight = if (shouldShowLogo) HERO_LOGO_HEIGHT else textTitleHeight,
        titleSpace = if (shouldShowLogo) logoTitleSpace else textTitleSpace,
        captionReserve = captionReserve,
        sourceLineEnabled = sourceRow != HeroSourceRow.OFF,
        creditShown = !creditLine.isNullOrBlank(),
        ratingsExpected = ratingsExpected,
        datesLine = datesLine
    )
    val risen = remember(opening) { Animatable(if (opening.lateRise == null) 0f else 1f) }
    val leftForSynopsis = remember(opening) { booleanArrayOf(false) }
    LaunchedEffect(opening, lateRise, textHeld) {
        if (textHeld || lateRise.total <= 0.dp || opening.lateRise != null) return@LaunchedEffect
        if (!atPageTop() || leftForSynopsis[0]) return@LaunchedEffect
        opening.lateRise = lateRise
    }
    LaunchedEffect(opening, opening.lateRise != null) {
        if (opening.lateRise != null) risen.animateTo(1f, tween(NuvioMotion.tokens.durations.overlay))
    }
    // Original glides between the page's place and the trailer's; Arc goes there at once.
    val trailerPlace = updateTransition(isTrailerPlaying, label = "heroTrailerPlace").animateFloat(
        transitionSpec = { tween(600) },
        label = "heroTrailerPlaceShare"
    ) { playing -> if (playing) 1f else 0f }
    val trailerShare = { if (v2Hero) (if (isTrailerPlaying) 1f else 0f) else trailerPlace.value }
    val titleStays = Modifier.graphicsLayer {
        translationY = (opening.lateRise ?: HeroLateRise.NONE).fromTitle.toPx() * risen.value * (1f - trailerShare())
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .drawWithContent {
                drawContent()
                com.nuvio.tv.core.performance.DetailEntryTrace.mark("hero_draw", once = true)
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .layout { measurable, constraints ->
                    val column = measurable.measure(
                        constraints.copy(minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity)
                    )
                    val hero = heroHeight.value.roundToPx()
                    val top = heroColumnTop(hero, column.height, plan.grownPx)
                    if (isTrailerPlaying) plan.trailerRise = hero - top else plan.pageRise = hero - top
                    val late = (opening.lateRise ?: HeroLateRise.NONE).total.roundToPx()
                    layout(column.width, maxOf(hero, top + column.height - late)) {
                        val share = trailerShare()
                        val page = plan.pageRise + late * risen.value
                        val rise = page + (plan.trailerRise - page) * share
                        column.placeRelative(0, hero - rise.roundToInt())
                    }
                }
                .graphicsLayer { translationY = hideSlideOffset.toPx() }
                .padding(start = detailStartInset, end = NuvioTheme.spacing.xxxl, bottom = NuvioTheme.spacing.lg),
            verticalArrangement = Arrangement.Bottom
        ) {
            // Logo/Title — always visible during trailer, animates size
            if (shouldShowLogo) {
                Box(
                    modifier = titleStays
                        .spaceBelow { logoSpace.value }
                        .layout { measurable, constraints ->
                            val wide = (constraints.maxWidth * logoMaxWidth.value).roundToInt()
                            val high = logoHeight.value.roundToPx().coerceIn(constraints.minHeight, constraints.maxHeight)
                            val gap = logoBottomPadding.value.roundToPx()
                            val logo = measurable.measure(Constraints.fixed(wide, (high - gap).coerceAtLeast(0)))
                            layout(wide, high) { logo.place(0, 0) }
                        }
                        .graphicsLayer { alpha = logoHideAlpha },
                    contentAlignment = Alignment.CenterStart
                ) {
                    // A remote logo must never leave the title blank while it loads.
                    if (!logoLoaded && cachedLogo == null && !isTrailerPlaying) {
                        Text(meta.name, style = MaterialTheme.typography.displayMedium,
                            color = NuvioTheme.colors.TextPrimary, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                    }
                    // Paint the already decoded Home image on the very first frame, even
                    // before AsyncImage has a state. Keep it during any larger-size decode.
                    if (!logoLoaded && cachedLogo != null) {
                        Image(
                            painter = cachedLogo, contentDescription = null,
                            modifier = Modifier.matchParentSize(),
                            contentScale = ContentScale.Fit, alignment = Alignment.CenterStart
                        )
                    }
                    AsyncImage(
                        model = logoModel,
                        contentDescription = meta.name,
                        onSuccess = { logoLoaded = true },
                        onError = {
                            if (cachedLogo == null) logoUrl?.let { failedLogoUrls = failedLogoUrls + it }
                        },
                        modifier = Modifier.matchParentSize(),
                        contentScale = ContentScale.Fit,
                        alignment = Alignment.CenterStart
                    )
                }
            } else {
                // Text title hides entirely during trailer
                AnimatedVisibility(
                    visible = !isTrailerPlaying || com.nuvio.tv.ui.components.titlesAsText(),
                    enter = fadeIn(tween(NuvioMotion.tokens.durations.overlay)),
                    exit = fadeOut(tween(NuvioMotion.tokens.durations.overlay))
                ) {
                    Text(
                        text = meta.name,
                        style = com.nuvio.tv.ui.components.titleStyle(MaterialTheme.typography.displayMedium),
                        color = NuvioTheme.colors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = titleStays.spaceBelow { if (isTrailerPlaying) 0.dp else textTitleSpace }
                            .fillMaxWidth(0.6f).padding(bottom = NuvioTheme.spacing.sm)
                            .graphicsLayer { alpha = logoHideAlpha }
                    )
                }
            }

            // Everything below the logo fades out during trailer
            AnimatedVisibility(
                visible = isTrailerPlaying && !hideLogoDuringTrailer,
                enter = fadeIn(tween(600)),
                // Gone at once: its line under the title would hold the page up and then let it drop.
                exit = ExitTransition.None
            ) {
                Text(
                    text = stringResource(R.string.hero_press_back_trailer),
                    style = MaterialTheme.typography.labelMedium,
                    color = NuvioTheme.colors.TextTertiary,
                    modifier = Modifier.padding(bottom = NuvioTheme.spacing.sm)
                )
            }

            // Everything below the logo fades out during trailer
            AnimatedVisibility(
                visible = !isTrailerPlaying,
                enter = EnterTransition.None,
                exit = ExitTransition.None
            ) {
                val actionsAlpha by transition.animateFloat(
                    transitionSpec = { tween(NuvioMotion.tokens.durations.overlay) },
                    label = "heroActionsAlpha"
                ) { state -> if (state == EnterExitState.Visible) 1f else 0f }
                Column(
                    modifier = Modifier.graphicsLayer {
                        alpha = actionsAlpha
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
                ) {
                    Box(
                        modifier = Modifier
                            .height(factsHeight)
                            .graphicsLayer {
                                alpha = if (factsShown) 1f else heroTextAlpha
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                            },
                        contentAlignment = Alignment.CenterStart
                    ) {
                        HeroFacts(
                            meta = meta,
                            line = opening.facts,
                            held = textHeld && !factsShown,
                            beforeDetails = beforeDetails,
                            hideImdbRating = hideMetaInfoImdb,
                            showFullReleaseDate = showFullReleaseDate && !datesLine,
                            tmdbRating = tmdbRating
                        )
                    }
                    if (datesLine) {
                        Box(
                            modifier = Modifier
                                .height(creditLineHeight)
                                .graphicsLayer {
                                    alpha = heroTextAlpha
                                    compositingStrategy = CompositingStrategy.ModulateAlpha
                                },
                            contentAlignment = Alignment.CenterStart
                        ) {
                            val text = heroDatesText(release, meta.released)
                            if (text.isNotEmpty()) {
                                HeroArrival(Modifier) {
                                    Text(
                                        text = text,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = NuvioTheme.extendedColors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.wrapContentHeight(unbounded = true)
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(textGap))

                    var rateOpen by remember { mutableStateOf(false) }
                    val latestActionsFocusChanged by rememberUpdatedState(onActionsFocusChanged)
                    DisposableEffect(Unit) { onDispose { latestActionsFocusChanged(false) } }
                    Row(
                        modifier = Modifier
                            .then(
                                if (com.nuvio.tv.domain.model.ScoutFeature.available) {
                                    Modifier
                                        .offset(x = -ACTION_ROW_FOCUS_ROOM)
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = ACTION_ROW_FOCUS_ROOM)
                                } else Modifier
                            )
                            .then(
                                if (iconOnly) Modifier.padding(end = DETAIL_CAPTION_END_ROOM, bottom = captionReserve)
                                else Modifier
                            )
                            .onFocusChanged { onActionsFocusChanged(it.hasFocus) }
                            .onPreviewKeyEvent { event ->
                            if (event.key == Key.DirectionDown && onMoveDownFromActions != null && !rateOpen) {
                                if (event.type == KeyEventType.KeyDown) onMoveDownFromActions()
                                true
                            } else false
                        },
                        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CompositionLocalProvider(com.nuvio.tv.ui.light.LocalStartsFocused provides playStartsFocused) {
                            PlayButton(
                                text = when {
                                    !isPlayEnabled -> stringResource(R.string.playback_unavailable)
                                    beforeDetails -> stringResource(R.string.detail_btn_play)
                                    else -> nextToWatch?.displayText
                                },
                                enabled = isPlayEnabled,
                                onClick = onPlayClick,
                                onLongPress = onPlayLongPress,
                                focusRequester = playButtonFocusRequester,
                                restoreFocusToken = restorePlayFocusToken,
                                labelSlot = if (isSeriesApi) PlayLabelSlot.EPISODE else PlayLabelSlot.TITLE,
                                onFocusRestored = {
                                    onHeroActionFocused()
                                    onPlayFocusRestored()
                                }
                            )
                        }

                        ActionIconButton(
                            icon = if (isInLibrary) Icons.Default.Bookmark else null,
                            painter = if (!isInLibrary) {
                                libraryAddPainter
                            } else {
                                null
                            },
                            contentDescription = if (isInLibrary) stringResource(R.string.hero_remove_from_library) else stringResource(R.string.hero_add_to_library),
                            onClick = onToggleLibrary,
                            onLongPress = onLibraryLongPress,
                            busy = isLibraryPending,
                            selected = detailActionShowsOn(isInLibrary, iconOnly),
                            selectedContainerColor = NuvioTheme.colors.Secondary,
                            selectedContentColor = NuvioTheme.colors.OnSecondary,
                            iconOnly = iconOnly,
                            onFocused = onHeroActionFocused
                        )

                        if (canToggleWatched) {
                            ActionIconButton(
                                icon = if (isMovieWatched) Icons.Filled.CheckCircle else Icons.Outlined.CheckCircle,
                                contentDescription = if (isMovieWatched) {
                                    stringResource(R.string.hero_mark_unwatched)
                                } else {
                                    stringResource(R.string.hero_mark_watched)
                                },
                                onClick = onToggleMovieWatched,
                                enabled = !isMovieWatchedPending,
                                selected = isMovieWatched,
                                toggleable = true,
                                iconOnly = iconOnly,
                                selectedContainerColor = NuvioTheme.colors.Secondary,
                                selectedContentColor = NuvioTheme.colors.OnSecondary,
                                onFocused = onHeroActionFocused
                            )
                        }

                        if (showRandomEpisodeButton) {
                            ActionIconButton(
                                icon = if (episodeShuffle.enabled) Icons.Default.Stop else Icons.Default.Shuffle,
                                contentDescription = stringResource(
                                    if (episodeShuffle.enabled) R.string.shuffle_stop else R.string.random_episode_title
                                ),
                                onClick = { if (!shuffleActionPending) onRandomEpisodeClick() },
                                focusRequester = randomEpisodeFocusRequester,
                                iconOnly = iconOnly,
                                onFocused = onHeroActionFocused
                            )
                        }

                        if (scoutTitle != null) {
                            val scoutRatings: com.nuvio.tv.ui.scout.ScoutRatingViewModel = androidx.hilt.navigation.compose.hiltViewModel()
                            val scoutProfile = scoutRatings.profile.collectAsStateWithLifecycle().value
                            if (scoutProfile.settings.ratingsEnabled) {
                                val scoutAliases = setOfNotNull(scoutAliasId?.takeIf(String::isNotBlank)) - scoutTitle.id
                                ScoutRateAction(
                                    rating = scoutProfile.rating(scoutTitle.id)
                                        ?: scoutAliases.firstNotNullOfOrNull(scoutProfile::rating),
                                    onRate = { scoutRatings.setRatingMerging(scoutTitle, scoutAliases, it) },
                                    onFocused = onHeroActionFocused,
                                    iconOnly = iconOnly,
                                    onOpenChanged = { rateOpen = it }
                                )
                            }
                        }

                        for (action in plan.lateActions) key(action) {
                            when (action) {
                                LateAction.RATE -> if (showRate) {
                                    if (iconOnly) {
                                        V2RatingIconAction(
                                            rating = ratingState.rating,
                                            onClick = onRateClick,
                                            onFocused = onHeroActionFocused
                                        )
                                    } else {
                                        RatingActionButton(
                                            rating = ratingState.rating,
                                            onClick = onRateClick,
                                            onFocused = onHeroActionFocused
                                        )
                                    }
                                }
                                LateAction.BELL -> release.bellOn?.let { on ->
                                    HeroArrival(Modifier) {
                                        ActionIconButton(
                                            icon = if (on) Icons.Default.Notifications else Icons.Default.NotificationsNone,
                                            contentDescription = stringResource(
                                                if (on) R.string.calendar_cd_bell_on else R.string.calendar_cd_bell_off
                                            ),
                                            onClick = onBell,
                                            selected = on,
                                            toggleable = true,
                                            iconOnly = iconOnly,
                                            selectedContainerColor = NuvioTheme.colors.Secondary,
                                            selectedContentColor = NuvioTheme.colors.OnSecondary,
                                            onFocused = onHeroActionFocused
                                        )
                                    }
                                }
                                LateAction.TRAILER -> if (trailerAvailable) {
                                    val trailerAlpha = remember { androidx.compose.animation.core.Animatable(0f) }
                                    LaunchedEffect(Unit) {
                                        trailerAlpha.animateTo(1f, tween(NuvioMotion.tokens.durations.fast))
                                    }
                                    Box(Modifier.graphicsLayer { alpha = trailerAlpha.value }) {
                                        ActionIconButtonPainter(
                                            painter = trailerPainter,
                                            iconOnly = iconOnly,
                                            contentDescription = stringResource(R.string.hero_play_trailer),
                                            onClick = onTrailerClick,
                                            onFocused = onHeroActionFocused
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.lg))

                    DisposableEffect(plan) { onDispose { plan.grownPx = 0 } }
                    Column(
                        modifier = Modifier
                            .graphicsLayer {
                                alpha = heroTextAlpha
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                            }
                            .layout { measurable, constraints ->
                                val content = measurable.measure(
                                    constraints.copy(
                                        minHeight = 0,
                                        maxHeight = androidx.compose.ui.unit.Constraints.Infinity
                                    )
                                )
                                val reserve = textPlan.height.roundToPx()
                                val height = maxOf(reserve, content.height)
                                plan.grownPx = height - reserve
                                layout(content.width, height) { content.placeRelative(0, 0) }
                            }
                    ) {
                        if (showSourceRow && nextToWatch?.isCaughtUp == true) {
                            Spacer(modifier = Modifier.height(sourceRowHeight))
                        } else if (showSourceRow) {
                            SourceBadgeRow(
                                signal = sourceSignal,
                                showBadges = sourceRow == HeroSourceRow.BADGES,
                                waiting = !openingOver,
                                modifier = Modifier
                                    .fillMaxWidth(0.75f)
                                    .height(sourceRowHeight - HERO_RATINGS_GAP)
                            )
                            Spacer(modifier = Modifier.height(HERO_RATINGS_GAP))
                        }

                        meta.description?.let { description ->
                            HeroSynopsis(
                                description = description,
                                maxLines = synopsisLines,
                                modifier = Modifier.fillMaxWidth(HERO_SYNOPSIS_WIDTH)
                            ) { shown, onCutShort ->
                                SynopsisDescription(
                                    description = description,
                                    onShowFullDescription = onShowFullDescription,
                                    upFocusRequester = playButtonFocusRequester,
                                    onFocused = {
                                        leftForSynopsis[0] = true
                                        onHeroActionFocused()
                                    },
                                    onTruncationChanged = { cut ->
                                        onCutShort(cut)
                                        onTruncationChanged(cut)
                                    },
                                    maxLines = synopsisLines,
                                    highlightInGaps = true,
                                    modifier = shown
                                )
                            }
                        }

                        for (row in plan.lateRows) key(row) {
                            when (row) {
                                LateRow.CREDIT -> if (!creditLine.isNullOrBlank()) {
                                    HeroArrival(Modifier.padding(top = textGap)) {
                                        Text(
                                            text = creditLine,
                                            style = MaterialTheme.typography.labelLarge.copy(
                                                textDirection = creditLine.contentTextDirection()
                                            ),
                                            color = NuvioTheme.extendedColors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            // Some scripts are taller than the line; they do not make the row taller.
                                            modifier = Modifier
                                                .fillMaxWidth(HERO_SYNOPSIS_WIDTH)
                                                .height(creditLineHeight)
                                                .wrapContentHeight(unbounded = true)
                                        )
                                    }
                                }
                                LateRow.RATINGS -> mdbListRatings?.takeIf { !it.isEmpty() }?.let { shown ->
                                    HeroArrival(Modifier.padding(top = HERO_RATINGS_GAP).heightIn(min = ratingsRowHeight)) {
                                        MDBListRatingsRow(ratings = shown, order = mdbListRatingOrder)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A row that came after the page opened: it fades in where it stands. */
@Composable
private fun HeroArrival(modifier: Modifier, content: @Composable () -> Unit) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(NuvioMotion.tokens.durations.fast)) }
    Box(modifier.graphicsLayer { alpha = shown.value }) { content() }
}

/** The description on screen and whether it was cut short, which makes its lines a little narrower. */
private class ShownSynopsis(var text: String, var cutShort: Boolean = false)

/** Draws the content at [alpha] through a layer with [room] around it, so a highlight outside the bounds stays whole. */
private fun Modifier.fadedLayer(room: Dp, blend: BlendMode, below: () -> Int = { 0 }, alpha: () -> Float): Modifier =
    drawWithContent {
        val edge = room.toPx()
        val paint = Paint().apply {
            this.alpha = alpha()
            blendMode = blend
        }
        val area = Rect(-edge, -edge, size.width + edge, maxOf(size.height, below().toFloat()) + edge)
        drawContext.canvas.saveLayer(area, paint)
        drawContent()
        drawContext.canvas.restore()
    }

/**
 * Fades a fuller description over the one before it, in the same place. The words that leave are drawn as plain
 * text, so the highlight stays on the description when it was there.
 */
@Composable
private fun HeroSynopsis(
    description: String,
    maxLines: Int,
    modifier: Modifier,
    content: @Composable (modifier: Modifier, onCutShort: (Boolean) -> Unit) -> Unit
) {
    val last = remember { ShownSynopsis(description) }
    val leaving = remember(description) {
        mutableStateOf(ShownSynopsis(last.text, last.cutShort).takeIf { it.text != description })
    }
    val shown = remember(description) { Animatable(if (leaving.value == null) 1f else 0f) }
    val leavingHeight = remember { intArrayOf(0) }
    LaunchedEffect(description) {
        last.text = description
        shown.animateTo(1f, tween(NuvioMotion.tokens.durations.fast))
        leaving.value = null
    }
    val old = leaving.value
    val room = SYNOPSIS_HIGHLIGHT_INSET
    // Added together inside one layer, words that are in both texts stay at full strength.
    Box(if (old == null) modifier else modifier.fadedLayer(room, BlendMode.SrcOver, { leavingHeight[0] }) { 1f }) {
        if (old != null) {
            Text(
                text = old.text,
                style = NuvioTheme.textStyles.synopsis.copy(textDirection = old.text.contentTextDirection()),
                color = NuvioTheme.colors.TextPrimary,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val block = measurable.measure(constraints.copy(minHeight = 0))
                        leavingHeight[0] = block.height
                        layout(constraints.maxWidth, 0) { block.placeRelative(0, 0) }
                    }
                    .fadedLayer(0.dp, BlendMode.Plus) { 1f - shown.value }
                    .padding(end = if (old.cutShort) room * 2 else 0.dp)
            )
        }
        content(if (old == null) Modifier else Modifier.fadedLayer(room, BlendMode.Plus) { shown.value }) { cut ->
            last.cutShort = cut
        }
    }
}

@Composable
internal fun rememberHeroSourceRowHeight(): Dp {
    val density = LocalDensity.current
    val line = MaterialTheme.typography.labelMedium.lineHeight
    return with(density) { heroSourceRowHeight(maxOf(line.toDp(), (13.sp * 1.4f).toDp())) }
}

/** Adds [space] below the content; it is read while measuring only. */
private fun Modifier.spaceBelow(space: () -> Dp): Modifier = layout { measurable, constraints ->
    val content = measurable.measure(constraints)
    layout(content.width, content.height + space().roundToPx()) { content.placeRelative(0, 0) }
}

/** Height the hero has for its title and for the text under the buttons, without the facts and dates between them. */
@Composable
private fun rememberHeroSpace(captionReserve: Dp, datesLine: Boolean): Dp {
    val textLine = with(LocalDensity.current) { MaterialTheme.typography.labelLarge.lineHeight.toDp() }
    val facts = heroFactsHeight(textLine) + (if (datesLine) textLine else 0.dp) + NuvioTheme.spacing.md
    return rememberHeroMinimumHeight() - HERO_TOP_ROOM - facts - heroButtonsHeight(textLine) - captionReserve - NuvioTheme.spacing.lg * 2
}

/** [heroTitleSpace] for a title [titleHeight] high, for the page and for its placeholder. */
@Composable
internal fun rememberHeroTitleSpace(
    textHeight: Dp,
    titleHeight: Dp = HERO_LOGO_HEIGHT,
    usual: Dp = NuvioTheme.spacing.lg,
    captionReserve: Dp = 0.dp,
    datesLine: Boolean = false
): Dp = heroTitleSpace(NuvioTheme.spacing.xxl, usual, rememberHeroSpace(captionReserve, datesLine) - titleHeight - textHeight)

@Composable
private fun rememberHeroTitleHeight(title: String): Dp {
    val style = com.nuvio.tv.ui.components.titleStyle(MaterialTheme.typography.displayMedium)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val width = heroTextWidth()
    return remember(title, style, density, width) {
        val text = measurer.measure(title, style, TextOverflow.Ellipsis, maxLines = 2, constraints = heroTextConstraints(width))
        with(density) { text.size.height.toDp() }
    } + NuvioTheme.spacing.sm
}

/** Width of the title's text and of the synopsis, in pixels. */
@Composable
private fun heroTextWidth(): Int {
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
    val insets = detailStartInset + NuvioTheme.spacing.xxxl
    return with(LocalDensity.current) { ((window - insets.roundToPx()) * HERO_SYNOPSIS_WIDTH).roundToInt() }
}

private fun heroTextConstraints(width: Int) = androidx.compose.ui.unit.Constraints(maxWidth = width.coerceAtLeast(0))

/** What a title's text takes under the buttons: its [linesAt] a width and the height of the block [heightWith] them. */
private class HeroTextSizes(
    val cap: Int,
    val linesAt: (text: String, cut: Boolean) -> Int,
    val heightWith: (lines: Int, cut: Boolean, credit: Boolean) -> Dp
)

@Composable
private fun rememberHeroTextSizes(sourceLineEnabled: Boolean, ratingsExpected: Boolean): HeroTextSizes {
    val density = LocalDensity.current
    val typography = MaterialTheme.typography
    val gap = NuvioTheme.spacing.md
    val width = heroTextWidth()
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val cap = heroSynopsisLineCap(sourceLineEnabled)
    val primaryLine = with(density) { typography.labelLarge.lineHeight.toDp() }
    val smallLine = with(density) { typography.labelMedium.lineHeight.toDp() }
    val synopsisStyle = NuvioTheme.textStyles.synopsis
    val synopsisLine = with(density) { synopsisStyle.lineHeight.toDp() }
    val sourceRow = if (sourceLineEnabled) rememberHeroSourceRowHeight() else 0.dp
    val ratings = if (ratingsExpected) NuvioTheme.spacing.xl + HERO_RATINGS_GAP else 0.dp
    val cutInset = with(density) { (SYNOPSIS_HIGHLIGHT_INSET * 2).roundToPx() }
    return HeroTextSizes(
        cap = cap,
        linesAt = { text, cut ->
            if (text.isBlank()) 0 else measurer.measure(
                text = text,
                style = synopsisStyle.copy(textDirection = text.contentTextDirection()),
                maxLines = cap + 1,
                constraints = heroTextConstraints(if (cut) width - cutInset else width)
            ).lineCount
        },
        heightWith = { lines, cut, credit ->
            val synopsis = if (lines == 0) 0.dp else heroSynopsisHeight(synopsisLine * lines, cut, smallLine)
            heroTextReserve(sourceRow, synopsis, credit = if (credit) primaryLine + gap else 0.dp, ratings = ratings) + HERO_ROUNDING_ROOM
        }
    )
}

/** The page's move for a [description] that is longer than the text its plan was made for. */
@Composable
private fun rememberHeroLateRise(
    textPlan: HeroTextPlan,
    description: String,
    titleHeight: Dp,
    titleSpace: Dp,
    captionReserve: Dp,
    sourceLineEnabled: Boolean,
    creditShown: Boolean,
    ratingsExpected: Boolean,
    datesLine: Boolean
): HeroLateRise {
    val sizes = rememberHeroTextSizes(sourceLineEnabled, ratingsExpected)
    val room = rememberHeroSpace(captionReserve, datesLine) - titleHeight
    val density = LocalDensity.current
    val screen = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val below = with(density) { screen.height.toDp() } - rememberHeroMinimumHeight()
    return remember(textPlan, description, room, titleSpace, below, screen.width, density, creditShown, ratingsExpected, sourceLineEnabled) {
        val cut = sizes.linesAt(description, true) > textPlan.maxLines
        val lines = if (cut) textPlan.maxLines else sizes.linesAt(description, false)
        heroLateRise(sizes.heightWith(lines, cut, creditShown), textPlan.height, room, titleSpace, below)
    }
}

/**
 * The room under the buttons for this title, for the page and for its placeholder. [description] is null while no
 * text is known; a [textHeld] one may still be replaced by a longer text, so it gets the usual room at least.
 */
@Composable
internal fun rememberHeroTextPlan(
    opening: HeroOpening,
    description: String?,
    textHeld: Boolean,
    titleHeight: Dp = HERO_LOGO_HEIGHT,
    captionReserve: Dp = 0.dp,
    sourceLineEnabled: Boolean,
    ratingsExpected: Boolean,
    datesLine: Boolean = false
): HeroTextPlan {
    val sizes = rememberHeroTextSizes(sourceLineEnabled, ratingsExpected)
    val room = rememberHeroSpace(captionReserve, datesLine) - titleHeight
    return opening.planFor(listOf(sourceLineEnabled, ratingsExpected, LocalDensity.current, heroTextWidth()), room) {
        val fewest = if (description == null || textHeld) HERO_USUAL_SYNOPSIS_LINES else 0
        planHeroText(
            lines = maxOf(fewest, sizes.linesAt(description.orEmpty(), false)),
            linesBesideHighlight = maxOf(fewest, sizes.linesAt(description.orEmpty(), true)),
            cap = sizes.cap,
            room = room
        ) { lines, cut -> sizes.heightWith(lines, cut, true) }
    }
}

/** Which labels the hero Play button keeps room for, so it never grows while the page opens. */
internal enum class PlayLabelSlot { TITLE, EPISODE }

/** String ids whose longest form in the current language sizes the Play label. */
internal fun playLabelSlotStrings(slot: PlayLabelSlot): List<Pair<Int, Boolean>> = when (slot) {
    PlayLabelSlot.TITLE -> listOf(R.string.detail_btn_play to false, R.string.detail_btn_resume to false)
    PlayLabelSlot.EPISODE -> listOf(R.string.detail_btn_next_episode to true, R.string.detail_btn_play_episode to true)
}

@Composable
private fun playLabelSlotWidth(slot: PlayLabelSlot?): Dp? {
    if (slot == null) return null
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val style = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(slot, configuration, style, density) {
        val widest = playLabelSlotStrings(slot).maxOf { (id, numbered) ->
            val label = if (numbered) context.getString(id, 10, 10) else context.getString(id)
            measurer.measure(label, style, maxLines = 1).size.width
        }
        with(density) { widest.toDp() }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
internal fun PlayButton(
    text: String?,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongPress: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    restoreFocusToken: Int = 0,
    labelSlot: PlayLabelSlot? = null,
    onFocusRestored: () -> Unit = {}
) {
    val isV2 = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null
    val labelMinWidth = playLabelSlotWidth(labelSlot)
    // Obsidian's stone draws its own focused wash.
    val stone = isV2 && com.nuvio.tv.ui.v2.components.arcLook() == com.nuvio.tv.ui.v2.components.ArcLook.OBSIDIAN
    val v2Cinematic = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current?.visualStyle?.blursPage == true
    var longPressTriggered by remember { mutableStateOf(false) }
    val longPressKeyTracker = rememberLongPressKeyTracker()
    val playFallbackLabel = stringResource(R.string.hero_play)

    LaunchedEffect(restoreFocusToken) {
        if (restoreFocusToken > 0 && focusRequester != null) {
            focusRequester.requestFocusAfterFrames()
        }
    }
    val playPainter = rememberRawSvgPainter(rawIconRes = com.nuvio.tv.R.raw.ic_player_play)

    Button(
        enabled = enabled,
        onClick = {
            if (longPressTriggered) {
                longPressTriggered = false
            } else {
                onClick()
            }
        },
        modifier = modifier
            .nuvioControlSurface(RoundedCornerShape(if (isV2) DETAIL_PILL_RADIUS else NuvioTheme.spacing.xxl), stone = true)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged {
                if (it.hasFocus) com.nuvio.tv.core.performance.DetailEntryTrace.mark("controls_focus", once = true)
                if (it.isFocused) {
                    onFocusRestored()
                }
            }
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (native.action == AndroidKeyEvent.ACTION_DOWN && native.repeatCount == 0 && isSelectKey(native.keyCode)) {
                    longPressTriggered = false
                }
                if (enabled && onLongPress != null && native.action == AndroidKeyEvent.ACTION_DOWN) {
                    if (native.keyCode == AndroidKeyEvent.KEYCODE_MENU) {
                        longPressTriggered = true
                        if (native.repeatCount == 0) onLongPress()
                        return@onPreviewKeyEvent true
                    }
                }
                if (enabled && onLongPress != null &&
                    longPressKeyTracker.handle(native, ::isSelectKey) {
                        longPressTriggered = true
                        onLongPress()
                    }
                ) {
                    if (native.action == AndroidKeyEvent.ACTION_UP) {
                        longPressTriggered = false
                    }
                    return@onPreviewKeyEvent true
                }

                if (native.action == AndroidKeyEvent.ACTION_UP && longPressTriggered) {
                    if (isSelectOrMenuKey(native.keyCode)) {
                        longPressTriggered = false
                        return@onPreviewKeyEvent true
                    }
                }
                false
            }
            .focusProperties { up = FocusRequester.Cancel }
            .then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { Modifier.originalButtonRing(RoundedCornerShape(NuvioTheme.spacing.xxl), focusedScale = if (enabled) 1.1f else 1f) })
            .then(
                if (text == null) {
                    Modifier.semantics { this.contentDescription = playFallbackLabel }
                } else {
                    Modifier
                }
            ),
        scale = if (isV2) ButtonDefaults.scale(focusedScale = 1f) else ButtonDefaults.scale(),
        colors = ButtonDefaults.colors(
            containerColor = if (isV2) Color.Transparent else com.nuvio.tv.ui.v2.components.arcPrimaryFill(),
            focusedContainerColor = if (stone) Color.Transparent else if (isV2) {
                NuvioTheme.colors.Secondary.copy(alpha = if (v2Cinematic) .16f else .24f)
            } else {
                com.nuvio.tv.ui.v2.components.arcPrimaryFill()
            },
            contentColor = if (isV2) NuvioTheme.colors.TextPrimary else com.nuvio.tv.ui.v2.components.arcPrimaryContent(),
            focusedContentColor = if (isV2) NuvioTheme.colors.TextPrimary else com.nuvio.tv.ui.v2.components.arcPrimaryContent()
        ),
        shape = ButtonDefaults.shape(
            shape = RoundedCornerShape(if (isV2) DETAIL_PILL_RADIUS else NuvioTheme.spacing.xxl)
        ),
        border = if (isV2) ButtonDefaults.border() else ButtonDefaults.border(
            focusedBorder = if (com.nuvio.tv.ui.v2.components.ObsidianGlass.originalCutRing()) Border.None else Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = RoundedCornerShape(if (isV2) DETAIL_PILL_RADIUS else NuvioTheme.spacing.xxl)
            )
        ),
        contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.xl, vertical = 14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            modifier = Modifier.animateContentSize(
                animationSpec = tween(
                    durationMillis = NuvioMotion.tokens.durations.fast,
                    easing = NuvioMotion.tokens.easings.standard
                )
            )
        ) {
            Icon(
                painter = playPainter,
                contentDescription = null,
                modifier = Modifier.size(DETAIL_PILL_ICON)
            )
            AnimatedVisibility(
                visible = text != null || isV2,
                enter = fadeIn(animationSpec = tween(NuvioMotion.tokens.durations.fast)),
                exit = fadeOut(animationSpec = tween(NuvioMotion.tokens.durations.quick))
            ) {
                val label = text ?: stringResource(R.string.player_pill_play)
                if (labelMinWidth == null) {
                    Text(text = label, style = MaterialTheme.typography.labelLarge)
                } else {
                    Crossfade(
                        targetState = label,
                        animationSpec = tween(NuvioMotion.tokens.durations.quick),
                        modifier = Modifier.widthIn(min = labelMinWidth),
                        label = "playLabel"
                    ) { shown ->
                        Text(text = shown, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
private fun ScoutRateButton(
    rating: com.nuvio.tv.domain.model.ScoutRating?,
    label: String,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    iconOnly: Boolean = false
) {
    val secondary = NuvioTheme.colors.Secondary
    if (com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null) {
        val shape = if (iconOnly) CircleShape else RoundedCornerShape(12.dp)
        val accent = if (rating != null) Modifier.background(secondary.copy(alpha = .34f), shape) else Modifier
        if (iconOnly) {
            V2DetailGlassAction(
                label, onClick, onFocused, true, null,
                iconOnly = true,
                modifier = Modifier.focusRequester(focusRequester).then(accent)
            ) {
                com.nuvio.tv.ui.scout.ScoutRatingIcon(rating, DETAIL_ROUND_ICON)
            }
            return
        }
        com.nuvio.tv.ui.v2.components.NuvioActionPill(
            onClick = onClick,
            stationary = true,
            modifier = Modifier
                .focusRequester(focusRequester)
                .onFocusChanged { if (it.isFocused) onFocused() }
                .then(accent)
        ) {
            com.nuvio.tv.ui.scout.ScoutRatingIcon(rating, DETAIL_PILL_ICON)
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        return
    }
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .focusRequester(focusRequester)
            .size(NuvioTheme.spacing.xxxl)
            .nuvioControlSurface(CircleShape)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .focusProperties { up = FocusRequester.Cancel }
            .then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { Modifier.originalButtonRing(CircleShape) })
            .semantics { contentDescription = label },
        colors = originalActionColours(
            rest = if (rating != null) com.nuvio.tv.ui.v2.components.arcPrimaryFill() else null,
            restContent = if (rating != null) com.nuvio.tv.ui.v2.components.arcPrimaryContent() else NuvioTheme.colors.TextPrimary
        ),
        border = originalActionBorder(CircleShape, filled = rating != null),
        shape = IconButtonDefaults.shape(shape = CircleShape)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            com.nuvio.tv.ui.scout.ScoutRatingIcon(rating, 20.dp)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
private fun ActionIconButtonPainter(
    painter: Painter,
    contentDescription: String,
    onClick: () -> Unit,
    onFocused: () -> Unit = {},
    enabled: Boolean = true,
    iconOnly: Boolean = false
) {
    val isV2 = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null
    if (isV2) {
        V2DetailGlassAction(contentDescription, onClick, onFocused, enabled, null, iconOnly = iconOnly) {
            Icon(painter, null, Modifier.size(if (iconOnly) DETAIL_ROUND_ICON else DETAIL_PILL_ICON))
        }
        return
    }
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(NuvioTheme.spacing.xxxl)
            .nuvioControlSurface(CircleShape)
            .onFocusChanged { state ->
                if (state.isFocused) onFocused()
            }
            .focusProperties { up = FocusRequester.Cancel }
            .then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { Modifier.originalButtonRing(CircleShape, focusedScale = if (enabled) 1.1f else 1f) }),
        scale = if (isV2) IconButtonDefaults.scale(focusedScale = 1f) else IconButtonDefaults.scale(),
        colors = originalActionColours(),
        border = originalActionBorder(CircleShape),
        shape = IconButtonDefaults.shape(
            shape = CircleShape
        )
    ) {
        Icon(
            painter = painter,
            contentDescription = contentDescription,
            modifier = Modifier.size(22.dp)
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
private fun ActionIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    painter: Painter? = null,
    contentDescription: String,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)? = null,
    enabled: Boolean = true,
    selected: Boolean = false,
    // When true this icon button is a state toggle (watched/unwatched) and announces itself as
    // such; the library add/remove button is a plain action and leaves this off.
    toggleable: Boolean = false,
    selectedContainerColor: Color = NuvioTheme.colors.Success,
    selectedContentColor: Color = Color.Black,
    busy: Boolean = false,
    onFocused: () -> Unit = {},
    focusRequester: FocusRequester? = null,
    iconOnly: Boolean = false
) {
    val isV2 = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null
    if (isV2) {
        val iconSize = if (iconOnly) DETAIL_ROUND_ICON else DETAIL_PILL_ICON
        V2DetailGlassAction(
            contentDescription, onClick, onFocused, enabled, onLongPress, iconOnly = iconOnly,
            selectedFill = if (detailActionShowsOn(selected, iconOnly)) selectedContainerColor else null,
            selectedContent = selectedContentColor
        ) {
            when {
                busy -> LoadingIndicator(Modifier.size(iconSize), color = androidx.tv.material3.LocalContentColor.current)
                icon != null -> Icon(icon, null, Modifier.size(iconSize))
                painter != null -> Icon(painter, null, Modifier.size(iconSize))
            }
        }
        return
    }
    var longPressTriggered by remember { mutableStateOf(false) }
    val longPressKeyTracker = rememberLongPressKeyTracker()

    IconButton(
        onClick = {
            if (longPressTriggered) {
                longPressTriggered = false
            } else {
                onClick()
            }
        },
        enabled = enabled,
        modifier = Modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .size(NuvioTheme.spacing.xxxl)
            .nuvioControlSurface(CircleShape)
            .onFocusChanged { state ->
                if (state.isFocused) onFocused()
            }
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (native.action == AndroidKeyEvent.ACTION_DOWN && native.repeatCount == 0 && isSelectKey(native.keyCode)) {
                    longPressTriggered = false
                }
                if (onLongPress != null && native.action == AndroidKeyEvent.ACTION_DOWN) {
                    if (native.keyCode == AndroidKeyEvent.KEYCODE_MENU) {
                        longPressTriggered = true
                        if (native.repeatCount == 0) onLongPress()
                        return@onPreviewKeyEvent true
                    }
                }
                if (onLongPress != null &&
                    longPressKeyTracker.handle(native, ::isSelectKey) {
                        longPressTriggered = true
                        onLongPress()
                    }
                ) {
                    if (native.action == AndroidKeyEvent.ACTION_UP) {
                        longPressTriggered = false
                    }
                    return@onPreviewKeyEvent true
                }

                if (native.action == AndroidKeyEvent.ACTION_UP && longPressTriggered) {
                    if (isSelectOrMenuKey(native.keyCode)) {
                        longPressTriggered = false
                        return@onPreviewKeyEvent true
                    }
                }
                false
            }
            .focusProperties { up = FocusRequester.Cancel }
            .then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { Modifier.originalButtonRing(CircleShape, focusedScale = if (enabled) 1.1f else 1f) })
            .semantics {
                if (toggleable) {
                    role = Role.Checkbox
                    toggleableState = if (selected) ToggleableState.On else ToggleableState.Off
                }
            },
        scale = if (isV2) IconButtonDefaults.scale(focusedScale = 1f) else IconButtonDefaults.scale(),
        colors = if (isV2) IconButtonDefaults.colors(
            containerColor = if (selected) selectedContainerColor else Color.Transparent,
            focusedContainerColor = Color.Transparent,
            contentColor = if (selected) selectedContentColor else NuvioTheme.colors.TextPrimary,
            focusedContentColor = NuvioTheme.colors.TextPrimary
        ) else originalActionColours(
            rest = if (selected) selectedContainerColor else null,
            restContent = if (selected) selectedContentColor else NuvioTheme.colors.TextPrimary
        ),
        border = if (isV2) IconButtonDefaults.border() else originalActionBorder(CircleShape, filled = selected),
        shape = IconButtonDefaults.shape(
            shape = CircleShape
        )
    ) {
        when {
            busy -> LoadingIndicator(
                modifier = Modifier.size(22.dp),
                color = androidx.tv.material3.LocalContentColor.current
            )
            painter != null -> Icon(
                painter = painter,
                contentDescription = contentDescription,
                modifier = Modifier.size(22.dp)
            )
            icon != null -> Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(NuvioTheme.spacing.xl)
            )
        }
    }
}

/** The worded parts of the line of facts. */
internal data class HeroFactTexts(val date: String, val genres: String, val last: String)

private const val FACT_GAP = "  \u00B7  "
private const val MAX_HERO_GENRES = 3
/** Room the genres leave for the length, the age rating and two scores, and for a series' status, in text lines. */
private const val FACTS_AFTER_GENRES = 17.5f
private const val FACTS_STATUS = 6f
/** With less room than this at the end of the line, in text lines, country and language stay away. */
private const val FACTS_LEAST_END = 3f

/** The status of a title, or null when it goes without saying: a film that is out. */
internal fun heroStatusRes(status: String?, series: Boolean): Int? = when (status?.trim()?.lowercase()) {
    "ended" -> if (series) R.string.series_status_ended else R.string.movie_status_ended
    "continuing", "returning series" -> if (series) R.string.series_status_continuing else R.string.movie_status_continuing
    "current" -> if (series) R.string.series_status_current else R.string.movie_status_current
    "cancelled", "canceled" -> if (series) R.string.series_status_cancelled else R.string.movie_status_cancelled
    "planned" -> if (series) R.string.series_status_planned else R.string.movie_status_planned
    "rumored" -> if (series) R.string.series_status_rumored else R.string.movie_status_rumored
    "in production" -> if (series) R.string.series_status_in_production else R.string.movie_status_in_production
    "post production" -> if (series) R.string.series_status_post_production else R.string.movie_status_post_production
    else -> null
}

/** "en" as "English", in the interface's language; a name stays as the source wrote it. */
internal fun heroLanguageLabel(raw: String?, locale: Locale): String? {
    val said = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (!said.matches(Regex("[A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8})?"))) return said
    val name = Locale.forLanguageTag(said).getDisplayLanguage(locale)
    return if (name.isBlank() || name.equals(said, ignoreCase = true)) said.uppercase(Locale.ROOT) else name.replaceFirstChar { it.titlecase(locale) }
}

internal fun heroFactTexts(
    date: String?, genres: List<String>, country: String?, language: String?
): HeroFactTexts {
    fun line(vararg parts: String?) = parts.mapNotNull { it?.trim()?.ifEmpty { null } }.joinToString(FACT_GAP)
    return HeroFactTexts(
        date = line(date),
        genres = genres.take(MAX_HERO_GENRES).joinToString(", "),
        last = line(country, language)
    )
}

/** The day in [released], which add-ons write with a time and lists without one. */
internal fun heroReleaseDay(released: String?): java.time.LocalDate? = released?.trim()?.let { text ->
    runCatching { java.time.OffsetDateTime.parse(text).toLocalDate() }.getOrNull()
        ?: runCatching { java.time.LocalDate.parse(text) }.getOrNull()
}

/** Both dates where they fit; else the one at home when it is known, and the cinema's when it isn't. */
internal fun fittingDates(cinema: String?, home: String?, homeKnown: Boolean, fits: (String) -> Boolean): String {
    val both = listOfNotNull(cinema, home).joinToString(FACT_GAP)
    if (cinema == null || home == null || fits(both)) return both
    return if (homeKnown) home else cinema
}

/** "In cinemas 25 November · At home from 12 February 2027"; the year is written when it is not this one. */
@Composable
private fun heroDatesText(release: HeroRelease, released: String?): String {
    val context = LocalContext.current
    val style = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
    val insets = detailStartInset + NuvioTheme.spacing.xxxl
    val width = with(LocalDensity.current) { window - insets.roundToPx() }
    return remember(release.dates, release.datesRead, released, context, style, measurer, width) {
        val today = java.time.LocalDate.now()
        val locale = Locale.getDefault()
        fun written(date: java.time.LocalDate): String {
            val skeleton = if (date.year == today.year) "dMMMM" else "dMMMMy"
            return java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale)
                .format(java.util.Date(date.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()))
        }
        val dates = release.dates
        if (dates == null || dates.isEmpty) {
            val out = released?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
                ?.takeIf { release.datesRead && !it.isAfter(today) }
            return@remember when {
                out != null -> context.getString(R.string.calendar_out_on, written(out))
                dates != null -> context.getString(R.string.title_release_home_unknown)
                else -> ""
            }
        }
        val home = when (dates.homeRelease(today)) {
            FilmHomeRelease.OUT -> dates.home?.let { context.getString(R.string.title_release_home_since, written(it)) }
            FilmHomeRelease.COMING -> dates.home?.let { context.getString(R.string.title_release_home_from, written(it)) }
            FilmHomeRelease.NOT_KNOWN -> context.getString(R.string.title_release_home_unknown)
            null -> null
        }
        fittingDates(
            cinema = dates.cinema?.let { context.getString(R.string.title_release_cinema, written(it)) },
            home = home,
            homeKnown = dates.home != null
        ) { measurer.measure(it, style, maxLines = 1).size.width <= width }
    }
}

/**
 * Everything about the title in one line above the buttons. The date and the genres are known first and stand first;
 * what comes later goes after them. Country and language end in dots when the line is full.
 */
@Composable
private fun HeroFacts(
    meta: Meta,
    line: HeroFactLine,
    held: Boolean,
    beforeDetails: Boolean,
    hideImdbRating: Boolean,
    showFullReleaseDate: Boolean = true,
    tmdbRating: Float? = null
) {
    val context = LocalContext.current
    val runtimeText = remember(meta.runtime) { meta.runtime?.let { formatRuntime(it) } }
    val fullDate = remember(meta.released, meta.type, showFullReleaseDate) {
        meta.released?.takeIf { showFullReleaseDate && meta.type == ContentType.MOVIE }
            ?.let(::heroReleaseDay)
            ?.let { val locale = java.util.Locale.getDefault(); java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMMMy"), locale).format(java.util.Date(it.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())) }
    }
    val dateText = fullDate ?: formatYearRange(meta.releaseInfo) ?: meta.released?.take(4)?.takeIf { meta.type == ContentType.MOVIE }
    val series = meta.type == ContentType.SERIES || meta.type == ContentType.TV
    val status = heroStatusRes(meta.status, series)?.let { stringResource(it) }
    val texts = remember(dateText, meta.genres, meta.country, meta.language, context) {
        heroFactTexts(
            dateText, meta.genres.map { localizedGenreLabel(context, it) },
            meta.country?.takeIf { it.isNotBlank() }?.let(::normalizeCountryLabel), heroLanguageLabel(meta.language, Locale.getDefault())
        )
    }
    val date = line.words(HeroFactKind.DATE, texts.date, held)
    val genres = line.words(HeroFactKind.GENRES, texts.genres, held)
    val ageRating = meta.ageRating?.trim()?.takeIf { it.isNotEmpty() }
    // A score from TMDB has TMDB's place from the start, whether the list, the details or [tmdbRating] brought it.
    val scoredByTmdb = meta.scoreSource == ScoreSource.TMDB
    val imdb = meta.imdbRating.takeUnless { hideImdbRating || scoredByTmdb }
    val tmdb = if (hideImdbRating) tmdbRating else {
        line.tmdbScore(tmdbRating ?: meta.imdbRating?.takeIf { scoredByTmdb && it > 0f }, held)
    }
    val style = MaterialTheme.typography.labelLarge
    val facts = line.arrange(
        listOfNotNull(
            HeroFactKind.DATE.takeIf { date.isNotEmpty() },
            HeroFactKind.GENRES.takeIf { genres.isNotEmpty() },
            HeroFactKind.STATUS.takeIf { status != null },
            HeroFactKind.RUNTIME.takeIf { !runtimeText.isNullOrBlank() },
            HeroFactKind.AGE.takeIf { ageRating != null },
            HeroFactKind.IMDB.takeIf { imdb != null },
            HeroFactKind.TMDB.takeIf { tmdb != null },
            HeroFactKind.LAST.takeIf { texts.last.isNotEmpty() && !beforeDetails }
        ),
        held
    )
    Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm), verticalAlignment = Alignment.CenterVertically) {
        facts.forEachIndexed { index, fact ->
            key(fact) {
                val arriving = Modifier.arriving(line, fact)
                if (index > 0 && fact != HeroFactKind.LAST) MetaInfoDivider(arriving)
                when (fact) {
                    HeroFactKind.DATE -> HeroFact(date, style, arriving)
                    HeroFactKind.GENRES -> HeroFact(
                        genres, style,
                        arriving.leaveRoom(style.lineHeight, if (series) FACTS_AFTER_GENRES + FACTS_STATUS else FACTS_AFTER_GENRES)
                    )
                    HeroFactKind.STATUS -> HeroFact(status.orEmpty(), style, arriving)
                    HeroFactKind.RUNTIME -> HeroFact(runtimeText.orEmpty(), style, arriving)
                    HeroFactKind.AGE -> HeroMetaBadge(ageRating.orEmpty(), NuvioTheme.colors.TextPrimary, arriving)
                    HeroFactKind.IMDB -> Row(
                        modifier = arriving,
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
                    ) {
                        com.nuvio.tv.ui.components.ScoreSourceLabel(
                            source = meta.scoreSource,
                            logoModifier = Modifier.size(HERO_INFO_ROW),
                            textStyle = style,
                            textColor = NuvioTheme.colors.TextPrimary
                        )
                        HeroFact(remember(imdb, meta.scoreSource) { com.nuvio.tv.domain.model.scoreText(imdb ?: 0f, meta.scoreSource) }, style)
                    }
                    HeroFactKind.TMDB -> Row(
                        modifier = arriving,
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
                    ) {
                        AsyncImage(
                            model = remember(context) { ImageRequest.Builder(context).data(com.nuvio.tv.R.raw.mdblist_tmdb).build() },
                            contentDescription = null,
                            modifier = Modifier.size(NuvioTheme.spacing.xl),
                            contentScale = ContentScale.Fit
                        )
                        HeroFact(remember(tmdb) { com.nuvio.tv.domain.model.scoreText(tmdb ?: 0f, ScoreSource.TMDB) }, style)
                    }
                    HeroFactKind.LAST -> Row(
                        modifier = arriving.weight(1f, fill = false).goneBelow(style.lineHeight, FACTS_LEAST_END),
                        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (index > 0) MetaInfoDivider()
                        HeroFact(texts.last, style)
                    }
                }
            }
        }
    }
}

/** Fades in a [fact] that came late, once, where it stands. */
@Composable
private fun Modifier.arriving(line: HeroFactLine, fact: HeroFactKind): Modifier {
    val late = remember(line) { line.isLate(fact) }
    if (!late) return this
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        shown.animateTo(1f, tween(NuvioMotion.tokens.durations.fast))
        line.arrived(fact)
    }
    return graphicsLayer { alpha = shown.value }
}

/** Ends in dots early enough to leave [lines] times [line] beside it, whether that is filled yet or not. */
private fun Modifier.leaveRoom(line: TextUnit, lines: Float): Modifier = layout { measurable, constraints ->
    val content = measurable.measure(constraints.copy(minWidth = 0, maxWidth = (constraints.maxWidth - (line.toPx() * lines).roundToInt()).coerceAtLeast(0)))
    layout(content.width, content.height) { content.placeRelative(0, 0) }
}

/** Takes no place and is not drawn with less than [lines] times [line] to stand in. */
private fun Modifier.goneBelow(line: TextUnit, lines: Float): Modifier = layout { measurable, constraints ->
    val content = measurable.measure(constraints)
    if (constraints.maxWidth < line.toPx() * lines) layout(0, 0) {} else layout(content.width, content.height) { content.placeRelative(0, 0) }
}

@Composable
private fun HeroFact(text: String, style: TextStyle, modifier: Modifier = Modifier) =
    Text(text = text, modifier = modifier, style = style, color = NuvioTheme.colors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun HeroMetaBadge(
    text: String,
    contentColor: Color = NuvioTheme.colors.TextSecondary,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .border(
                border = BorderStroke(NuvioTheme.spacing.hairline, contentColor.copy(alpha = 0.55f)),
                shape = RoundedCornerShape(6.dp)
            )
            .padding(horizontal = NuvioTheme.spacing.sm, vertical = NuvioTheme.spacing.xxs),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            maxLines = 1
        )
    }
}

private fun normalizeCountryLabel(raw: String): String {
    val displayLocale = Locale.getDefault()
    return raw
        .split(",")
        .joinToString(", ") { part ->
            val code = part.trim()
            if (code.matches(Regex("[A-Za-z]{2}"))) {
                Locale("", code).getDisplayCountry(displayLocale).takeIf { it.isNotBlank() } ?: code
            } else {
                code
            }
        }
}

private fun isSelectKey(keyCode: Int): Boolean {
    return keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
        keyCode == AndroidKeyEvent.KEYCODE_ENTER ||
        keyCode == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER
}

private fun isSelectOrMenuKey(keyCode: Int): Boolean {
    return isSelectKey(keyCode) || keyCode == AndroidKeyEvent.KEYCODE_MENU
}


private fun formatYearRange(releaseInfo: String?): String? {
    if (releaseInfo.isNullOrBlank()) return null
    return releaseInfo.trim()
}

/**
 * Null when the runtime is zero or unparseable-as-positive.
 *
 * TMDB answers with runtime 0, not null, for a title whose length it does not know yet, so
 * every branch below could reach the end with a total of zero and render a literal "0m" in the
 * metadata row. The caller already drops a null.
 */
private fun formatRuntime(runtime: String): String? {
    val trimmed = runtime.trim()
    // Already in "Xh Ym" or "Xh" format
    if (trimmed.contains('h') || trimmed.contains('m')) {
        val hours = Regex("(\\d+)\\s*h").find(trimmed)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val mins = Regex("(\\d+)\\s*m").find(trimmed)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        formatRuntimeMinutes(hours * 60 + mins)?.let { return it }
    }
    // "H:MM" or "HH:MM" format
    if (trimmed.contains(':')) {
        val parts = trimmed.split(':')
        val hours = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val mins = parts.getOrNull(1)?.toIntOrNull() ?: 0
        formatRuntimeMinutes(hours * 60 + mins)?.let { return it }
    }
    // Plain number (minutes)
    val minutes = trimmed.filter { it.isDigit() }.toIntOrNull() ?: return runtime
    return formatRuntimeMinutes(minutes)
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MetaInfoDivider(modifier: Modifier = Modifier) {
    Text(
        text = "\u00B7",
        modifier = modifier,
        style = MaterialTheme.typography.labelLarge,
        color = NuvioTheme.colors.TextPrimary
    )
}


@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun V2DetailGlassAction(label: String, onClick: () -> Unit, onFocused: () -> Unit,
    enabled: Boolean, onLongPress: (() -> Unit)?, iconOnly: Boolean = false, description: String = label,
    modifier: Modifier = Modifier, selectedFill: Color? = null, selectedContent: Color = Color.Unspecified,
    icon: @Composable () -> Unit) {
    val tracker = rememberLongPressKeyTracker()
    var consumed by remember { mutableStateOf(false) }
    val latestClick by rememberUpdatedState(onClick)
    val latestLongPress by rememberUpdatedState(onLongPress)
    val press: () -> Unit = remember { { if (consumed) consumed = false else latestClick() } }
    val keys = Modifier.onPreviewKeyEvent { event ->
        val onLongPress = latestLongPress
        val native = event.nativeKeyEvent
        if (onLongPress != null && native.keyCode == AndroidKeyEvent.KEYCODE_MENU) {
            if (native.action == AndroidKeyEvent.ACTION_DOWN && native.repeatCount == 0) onLongPress()
            true
        } else if (onLongPress != null && tracker.handle(native, ::isSelectKey) { consumed = true; onLongPress() }) {
            if (native.action == AndroidKeyEvent.ACTION_UP) consumed = false
            true
        } else false
    }
    if (!iconOnly) {
        com.nuvio.tv.ui.v2.components.NuvioActionPill(
            onClick = press,
            modifier = modifier.onFocusChanged { if (it.isFocused) onFocused() }.then(keys),
            enabled = enabled,
            stationary = true
        ) {
            icon(); Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        return
    }
    val focus = remember { mutableStateOf(false) }
    Box(Modifier.size(NuvioTheme.spacing.xxxl)) {
        com.nuvio.tv.ui.v2.components.NuvioActionPill(
            onClick = press,
            modifier = modifier.fillMaxSize()
                .onFocusChanged {
                    focus.value = it.isFocused
                    if (it.isFocused) onFocused()
                }
                .then(keys)
                .semantics { contentDescription = description },
            enabled = enabled,
            stationary = true,
            containerColor = selectedFill,
            shape = CircleShape,
            contentPadding = PaddingValues(0.dp)
        ) {
            if (selectedFill != null) {
                androidx.compose.runtime.CompositionLocalProvider(androidx.tv.material3.LocalContentColor provides selectedContent) { icon() }
            } else {
                icon()
            }
        }
        DetailActionCaption(label, focus)
    }
}

/**
 * The name of the selected round button, drawn under it as plain text. It is measured without a width limit and
 * centred on the button, so a long name neither widens the button nor moves its neighbours.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DetailActionCaption(label: String, focus: State<Boolean>) {
    val text = detailActionCaption(label, iconOnly = true, focused = focus.value) ?: return
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = NuvioTheme.colors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .wrapContentSize(unbounded = true, align = Alignment.TopCenter)
            .offset(y = NuvioTheme.spacing.xxxl + DETAIL_CAPTION_GAP)
            .widthIn(max = DETAIL_CAPTION_MAX_WIDTH)
    )
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun V2RatingIconAction(rating: Double?, onClick: () -> Unit, onFocused: () -> Unit) {
    val label = rating?.let { stringResource(R.string.rating_rated, formatRating(it)) }
        ?: stringResource(R.string.rating_rate)
    val value = rating?.let { stringResource(R.string.rating_value, formatRating(it)) }
        ?: stringResource(R.string.rating_rate)
    V2DetailGlassAction(
        label, onClick, onFocused, true, null,
        iconOnly = true,
        description = "${stringResource(R.string.rating_your_rating)}, $value",
        modifier = Modifier.focusProperties { up = FocusRequester.Cancel },
        selectedFill = if (rating != null) NuvioTheme.colors.Secondary else null,
        selectedContent = NuvioTheme.colors.OnSecondary
    ) {
        Icon(
            imageVector = if (rating != null) Icons.Rounded.Star else Icons.Rounded.StarOutline,
            contentDescription = null,
            modifier = Modifier.size(DETAIL_ROUND_ICON)
        )
    }
}

/**
 * Nuvio Original's round detail button in the look: its plain body at rest ([rest] when it shows a state), the look's
 * focused fill (Pure Black's pale pill), and its text on that fill.
 */
@Composable
private fun originalActionColours(rest: Color? = null, restContent: Color = NuvioTheme.colors.TextPrimary) =
    IconButtonDefaults.colors(
        containerColor = rest ?: com.nuvio.tv.ui.v2.components.arcSurfaceColor(NuvioTheme.colors.BackgroundCard),
        focusedContainerColor = com.nuvio.tv.ui.v2.components.arcControlFocusFill(NuvioTheme.colors.Secondary),
        contentColor = restContent,
        focusedContentColor = com.nuvio.tv.ui.v2.components.arcControlFocusContent(NuvioTheme.colors.OnSecondary)
    )

/**
 * The edge of [originalActionColours]: Pure Black's fine line at rest and no ring on its pill (a [filled] button keeps
 * the ring, its rest is already pale), Obsidian's cut ring, and the focus ring in the other looks.
 */
@Composable
private fun originalActionBorder(shape: androidx.compose.ui.graphics.Shape, filled: Boolean = false) =
    IconButtonDefaults.border(
        border = if (com.nuvio.tv.ui.v2.components.arcLook() == com.nuvio.tv.ui.v2.components.ArcLook.PURE_BLACK && !filled) {
            Border(BorderStroke(1.dp, com.nuvio.tv.ui.v2.components.arcControlLine(Color.Transparent)), shape = shape)
        } else Border.None,
        focusedBorder = if (com.nuvio.tv.ui.v2.components.ObsidianGlass.originalCutRing() ||
            (com.nuvio.tv.ui.v2.components.arcShowsPill(true) && !filled)) Border.None
        else Border(border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape)
    )

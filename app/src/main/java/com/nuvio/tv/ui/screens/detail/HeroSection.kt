package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.ui.v2.components.nuvioControlSurface
import com.nuvio.tv.ui.components.SourceBadgeRow
import com.nuvio.tv.core.util.formatRuntimeMinutes
import com.nuvio.tv.ui.theme.NuvioMotion

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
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
import com.nuvio.tv.core.tracking.TrackingRatingState
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MDBListRatings
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.NextToWatch
import com.nuvio.tv.domain.model.isSeriesWithWatchableEpisodes
import com.nuvio.tv.domain.model.isWatchedAsOneItem
import com.nuvio.tv.ui.components.ImdbRatingSourceLabel
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.MDBListRatingsRow
import com.nuvio.tv.ui.components.SynopsisDescription
import com.nuvio.tv.ui.theme.NuvioTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.painter.Painter
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.nuvio.tv.ui.util.localizedGenreLabel
import com.nuvio.tv.ui.util.rememberLongPressKeyTracker
import com.nuvio.tv.ui.util.contentTextDirection
import com.nuvio.tv.ui.util.rememberRawSvgPainter
import java.util.Locale

private const val MAX_VISIBLE_HERO_GENRES = 6
private val ACTION_ROW_FOCUS_ROOM = 8.dp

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
    onOpenChanged: (Boolean) -> Unit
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
                onFocused = onFocused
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
fun HeroContentSection(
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
    sourceSignal: com.nuvio.tv.core.stream.SourcePrefetchSignal? = null,
    sourceLineEnabled: Boolean = false,
    heroLogoUrl: String? = null
) {
    val context = LocalContext.current
    val v2Hero = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null
    val isSeriesApi = remember(meta.apiType) {
        meta.apiType.equals("series", ignoreCase = true) || meta.apiType.equals("tv", ignoreCase = true)
    }
    val canToggleWatched = remember(meta.apiType, meta.videos) {
        meta.isWatchedAsOneItem() || meta.isSeriesWithWatchableEpisodes()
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
        logoUrl != null && !com.nuvio.tv.ui.components.titlesAsText() &&
            !(isTrailerPlaying && hideLogoDuringTrailer)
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

    // Animate logo properties for trailer mode
    val logoHeight by animateDpAsState(
        targetValue = if (isTrailerPlaying) 60.dp else 100.dp,
        animationSpec = tween(600),
        label = "logoHeight"
    )
    val logoBottomPadding by animateDpAsState(
        targetValue = if (isTrailerPlaying) NuvioTheme.spacing.xl else NuvioTheme.spacing.lg,
        animationSpec = tween(600),
        label = "logoPadding"
    )
    val logoMaxWidth by animateFloatAsState(
        targetValue = if (isTrailerPlaying) 0.25f else 0.4f,
        animationSpec = tween(600),
        label = "logoWidth"
    )
    // During a trailer the hero fills the screen so the logo sits at the bottom
    // on screens taller than the hero (lower-density TV boxes).
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val heroHeight by animateDpAsState(
        targetValue = if (isTrailerPlaying) maxOf(540.dp, screenHeight) else 540.dp,
        animationSpec = tween(600),
        label = "heroHeight"
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(heroHeight)
            .drawWithContent {
                drawContent()
                com.nuvio.tv.core.performance.DetailEntryTrace.mark("hero_draw", once = true)
            },
        verticalArrangement = Arrangement.Bottom
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (v2Hero) Modifier else Modifier.animateContentSize(
                    animationSpec = tween(600)
                ))
                .padding(start = detailStartInset, end = NuvioTheme.spacing.xxxl, bottom = NuvioTheme.spacing.lg),
            verticalArrangement = Arrangement.Bottom
        ) {
            // Logo/Title — always visible during trailer, animates size
            if (shouldShowLogo) {
                Box(
                    modifier = Modifier.height(logoHeight).fillMaxWidth(logoMaxWidth)
                        .padding(bottom = logoBottomPadding),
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
                        modifier = Modifier.fillMaxWidth(0.6f).padding(bottom = NuvioTheme.spacing.sm)
                    )
                }
            }

            // Everything below the logo fades out during trailer
            AnimatedVisibility(
                visible = isTrailerPlaying && !hideLogoDuringTrailer,
                enter = fadeIn(tween(600)),
                exit = fadeOut(tween(300))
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
                enter = fadeIn(tween(NuvioMotion.tokens.durations.overlay)),
                exit = fadeOut(tween(NuvioMotion.tokens.durations.overlay))
            ) {
                Column {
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
                        PlayButton(
                            text = if (isPlayEnabled) nextToWatch?.displayText else stringResource(R.string.playback_unavailable),
                            enabled = isPlayEnabled,
                            onClick = onPlayClick,
                            onLongPress = onPlayLongPress,
                            focusRequester = playButtonFocusRequester,
                            restoreFocusToken = restorePlayFocusToken,
                            onFocusRestored = {
                                onHeroActionFocused()
                                onPlayFocusRestored()
                            }
                        )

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
                            onFocused = onHeroActionFocused
                        )

                        if (canToggleWatched) {
                            ActionIconButton(
                                icon = if (isMovieWatched) {
                                    Icons.Default.Visibility
                                } else {
                                    Icons.Default.VisibilityOff
                                },
                                contentDescription = if (isMovieWatched) {
                                    stringResource(R.string.hero_mark_unwatched)
                                } else {
                                    stringResource(R.string.hero_mark_watched)
                                },
                                onClick = onToggleMovieWatched,
                                enabled = !isMovieWatchedPending,
                                selected = isMovieWatched,
                                toggleable = true,
                                selectedContainerColor = NuvioTheme.colors.Secondary,
                                selectedContentColor = NuvioTheme.colors.OnSecondary,
                                onFocused = onHeroActionFocused
                            )
                        }

                        if (ratingState.isAvailable) {
                            RatingActionButton(
                                rating = ratingState.rating,
                                onClick = onRateClick,
                                onFocused = onHeroActionFocused
                            )
                        }

                        if (trailerAvailable) {
                            ActionIconButtonPainter(
                                painter = trailerPainter,
                                contentDescription = stringResource(R.string.hero_play_trailer),
                                onClick = onTrailerClick,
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
                                    onOpenChanged = { rateOpen = it }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.lg))

                    if (!creditLine.isNullOrBlank()) {
                        Text(
                            text = creditLine,
                            style = MaterialTheme.typography.labelLarge.copy(
                                textDirection = creditLine.contentTextDirection()
                            ),
                            color = NuvioTheme.extendedColors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(0.6f)
                        )
                        Spacer(modifier = Modifier.height(NuvioTheme.spacing.md))
                    }

                    // MDBList ratings: don't reserve space - a title with no ratings stays
                    // null (indistinguishable from 'still loading'), so a reserved box would sit
                    // empty forever. Instead animate the row in when ratings actually arrive, so
                    // ratingless titles show nothing (no gap) and rated titles get a soft settle.
                    Column(modifier = if (v2Hero) Modifier else Modifier.animateContentSize()) {
                        if (mdbListRatings?.isEmpty() == false) {
                            MDBListRatingsRow(ratings = mdbListRatings, order = mdbListRatingOrder)
                            Spacer(modifier = Modifier.height(14.dp))
                        }
                    }

                    val sourceLineShown = sourceLineEnabled && sourceSignal != null
                    if (sourceLineEnabled) {
                        Column(modifier = Modifier.animateContentSize()) {
                            if (sourceSignal != null) {
                                Box(modifier = Modifier.heightIn(min = 24.dp)) {
                                    SourceBadgeRow(
                                        signal = sourceSignal,
                                        modifier = Modifier.fillMaxWidth(0.75f)
                                    )
                                }
                                Spacer(modifier = Modifier.height(14.dp))
                            }
                        }
                    }

                    meta.description?.let { description ->
                        SynopsisDescription(
                            description = description,
                            onShowFullDescription = onShowFullDescription,
                            upFocusRequester = playButtonFocusRequester,
                            onFocused = onHeroActionFocused,
                            onTruncationChanged = onTruncationChanged,
                            maxLines = if (sourceLineShown) 6 else 8,
                            modifier = Modifier
                                .fillMaxWidth(0.6f)
                                .padding(bottom = NuvioTheme.spacing.md)
                        )
                    }

                    MetaInfoRow(
                        meta = meta,
                        hideImdbRating = hideMetaInfoImdb,
                        showFullReleaseDate = showFullReleaseDate,
                        tmdbRating = tmdbRating
                    )
                }
            }
        }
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
    onFocusRestored: () -> Unit = {}
) {
    val isV2 = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null
    val v2Cinematic = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current?.visualStyle ==
        com.nuvio.tv.domain.model.VisualStyle.CINEMATIC_GLASS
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
            .nuvioControlSurface(RoundedCornerShape(if (isV2) 8.dp else NuvioTheme.spacing.xxl))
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
            .then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { Modifier.originalButtonRing(RoundedCornerShape(NuvioTheme.spacing.xxl)) })
            .then(
                if (text == null) {
                    Modifier.semantics { this.contentDescription = playFallbackLabel }
                } else {
                    Modifier
                }
            ),
        scale = if (isV2) ButtonDefaults.scale(focusedScale = 1f) else ButtonDefaults.scale(),
        colors = ButtonDefaults.colors(
            containerColor = if (isV2) Color.Transparent else NuvioTheme.colors.Secondary,
            focusedContainerColor = if (isV2) {
                NuvioTheme.colors.Secondary.copy(alpha = if (v2Cinematic) .16f else .24f)
            } else {
                NuvioTheme.colors.Secondary
            },
            contentColor = if (isV2) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.OnSecondary,
            focusedContentColor = if (isV2) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.OnSecondary
        ),
        shape = ButtonDefaults.shape(
            shape = RoundedCornerShape(if (isV2) 8.dp else NuvioTheme.spacing.xxl)
        ),
        border = if (isV2) ButtonDefaults.border() else ButtonDefaults.border(
            focusedBorder = if (com.nuvio.tv.ui.v2.components.ObsidianGlass.originalCutRing()) Border.None else Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = RoundedCornerShape(if (isV2) 8.dp else NuvioTheme.spacing.xxl)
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
                modifier = Modifier.size(18.dp)
            )
            AnimatedVisibility(
                visible = text != null || isV2,
                enter = fadeIn(animationSpec = tween(NuvioMotion.tokens.durations.fast)),
                exit = fadeOut(animationSpec = tween(NuvioMotion.tokens.durations.quick))
            ) {
                Text(
                    text = text ?: stringResource(R.string.player_pill_play),
                    style = MaterialTheme.typography.labelLarge
                )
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
    onFocused: () -> Unit
) {
    val secondary = NuvioTheme.colors.Secondary
    if (com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null) {
        val shape = RoundedCornerShape(12.dp)
        com.nuvio.tv.ui.v2.components.NuvioActionPill(
            onClick = onClick,
            stationary = true,
            modifier = Modifier
                .focusRequester(focusRequester)
                .onFocusChanged { if (it.isFocused) onFocused() }
                .then(if (rating != null) Modifier.background(secondary.copy(alpha = .34f), shape).border(1.dp, secondary, shape) else Modifier)
        ) {
            com.nuvio.tv.ui.scout.ScoutRatingIcon(rating, 17.dp)
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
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
        colors = IconButtonDefaults.colors(
            containerColor = if (rating != null) secondary else NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = secondary,
            contentColor = if (rating != null) NuvioTheme.colors.OnSecondary else NuvioTheme.colors.TextPrimary,
            focusedContentColor = NuvioTheme.colors.OnSecondary
        ),
        border = IconButtonDefaults.border(
            focusedBorder = if (com.nuvio.tv.ui.v2.components.ObsidianGlass.originalCutRing()) Border.None else Border(border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = CircleShape)
        ),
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
    enabled: Boolean = true
) {
    val isV2 = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null
    if (isV2) {
        V2DetailGlassAction(contentDescription, onClick, onFocused, enabled, null) {
            Icon(painter, null, Modifier.size(17.dp))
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
            .then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { Modifier.originalButtonRing(CircleShape) }),
        scale = if (isV2) IconButtonDefaults.scale(focusedScale = 1f) else IconButtonDefaults.scale(),
        colors = IconButtonDefaults.colors(
            containerColor = if (isV2) Color.Transparent else NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = if (isV2) Color.Transparent else NuvioTheme.colors.Secondary,
            contentColor = NuvioTheme.colors.TextPrimary,
            focusedContentColor = if (isV2) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.OnSecondary
        ),
        border = if (isV2) IconButtonDefaults.border() else IconButtonDefaults.border(
            focusedBorder = if (com.nuvio.tv.ui.v2.components.ObsidianGlass.originalCutRing()) Border.None else Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = CircleShape
            )
        ),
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
    selectedContainerColor: Color = Color(0xFF7CFF9B),
    selectedContentColor: Color = Color.Black,
    busy: Boolean = false,
    onFocused: () -> Unit = {},
    focusRequester: FocusRequester? = null
) {
    val isV2 = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null
    if (isV2) {
        V2DetailGlassAction(contentDescription, onClick, onFocused, enabled, onLongPress) {
            when {
                busy -> LoadingIndicator(Modifier.size(17.dp), color = androidx.tv.material3.LocalContentColor.current)
                icon != null -> Icon(icon, null, Modifier.size(17.dp))
                painter != null -> Icon(painter, null, Modifier.size(17.dp))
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
            .then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { Modifier.originalButtonRing(CircleShape) })
            .semantics {
                if (toggleable) {
                    role = Role.Checkbox
                    toggleableState = if (selected) ToggleableState.On else ToggleableState.Off
                }
            },
        scale = if (isV2) IconButtonDefaults.scale(focusedScale = 1f) else IconButtonDefaults.scale(),
        colors = IconButtonDefaults.colors(
            containerColor = if (selected) selectedContainerColor else if (isV2) Color.Transparent else NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = if (isV2) Color.Transparent else NuvioTheme.colors.Secondary,
            contentColor = if (selected) selectedContentColor else NuvioTheme.colors.TextPrimary,
            focusedContentColor = if (isV2) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.OnSecondary
        ),
        border = if (isV2) IconButtonDefaults.border() else IconButtonDefaults.border(
            focusedBorder = if (com.nuvio.tv.ui.v2.components.ObsidianGlass.originalCutRing()) Border.None else Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = CircleShape
            )
        ),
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

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MetaInfoRow(
    meta: Meta,
    hideImdbRating: Boolean,
    showFullReleaseDate: Boolean = true,
    tmdbRating: Float? = null
) {
    val context = LocalContext.current
    val genresText = remember(meta.genres) {
        meta.genres
            .take(MAX_VISIBLE_HERO_GENRES)
            .joinToString(" • ") { localizedGenreLabel(context, it) }
    }
    val runtimeText = remember(meta.runtime) { meta.runtime?.let { formatRuntime(it) } }
    val yearText = remember(meta.releaseInfo, meta.released, meta.type, showFullReleaseDate) {
        if (showFullReleaseDate && meta.type == ContentType.MOVIE) {
            meta.released
                ?.let { runCatching { java.time.OffsetDateTime.parse(it).toLocalDate() }.getOrNull() }
                ?.let { val locale = java.util.Locale.getDefault(); java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMMMy"), locale).format(java.util.Date(it.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())) }
                ?: formatYearRange(meta.releaseInfo)
        } else {
            formatYearRange(meta.releaseInfo)
        }
    }
    val imdbRating = if (hideImdbRating) null else meta.imdbRating
    val reserveImdbRatingHeight = meta.imdbRating != null
    val shouldShowImdbRating = imdbRating != null
    val shouldShowTmdbRating = tmdbRating != null
    val tmdbModel = remember(context) {
        ImageRequest.Builder(context)
            .data(com.nuvio.tv.R.raw.mdblist_tmdb)
            .build()
    }
    val ageRatingBadge = remember(meta.ageRating) {
        meta.ageRating?.trim()?.takeIf { it.isNotBlank() }
    }
    val isSeries = meta.type == ContentType.SERIES || meta.type == ContentType.TV
    val strStatusEnded = stringResource(if (isSeries) R.string.series_status_ended else R.string.movie_status_ended)
    val strStatusContinuing = stringResource(if (isSeries) R.string.series_status_continuing else R.string.movie_status_continuing)
    val strStatusCurrent = stringResource(if (isSeries) R.string.series_status_current else R.string.movie_status_current)
    val strStatusCancelled = stringResource(if (isSeries) R.string.series_status_cancelled else R.string.movie_status_cancelled)
    val strStatusReleased = stringResource(if (isSeries) R.string.series_status_released else R.string.movie_status_released)
    val strStatusPlanned = stringResource(if (isSeries) R.string.series_status_planned else R.string.movie_status_planned)
    val strStatusRumored = stringResource(if (isSeries) R.string.series_status_rumored else R.string.movie_status_rumored)
    val strStatusInProduction = stringResource(if (isSeries) R.string.series_status_in_production else R.string.movie_status_in_production)
    val strStatusPostProduction = stringResource(if (isSeries) R.string.series_status_post_production else R.string.movie_status_post_production)
    val statusBadge = remember(meta.status, isSeries) {
        when (meta.status?.trim()?.lowercase()) {
            "ended" -> strStatusEnded.uppercase()
            "continuing", "returning series" -> strStatusContinuing.uppercase()
            "current" -> strStatusCurrent.uppercase()
            "cancelled", "canceled" -> strStatusCancelled.uppercase()
            "released" -> strStatusReleased.uppercase()
            "planned" -> strStatusPlanned.uppercase()
            "rumored" -> strStatusRumored.uppercase()
            "in production" -> strStatusInProduction.uppercase()
            "post production" -> strStatusPostProduction.uppercase()
            else -> meta.status?.trim()?.takeIf { it.isNotBlank() }?.uppercase()
        }
    }
    Log.d("HeroBadge", "name=${meta.name} ageRating=${meta.ageRating} status=${meta.status} ageRatingBadge=$ageRatingBadge statusBadge=$statusBadge")
    val secondaryItems = remember(runtimeText, meta.country, meta.language) {
        buildList<String> {
            runtimeText?.takeIf { it.isNotBlank() }?.let { add(it) }
            meta.country?.trim()?.takeIf { it.isNotBlank() }?.let { add(normalizeCountryLabel(it)) }
            meta.language?.trim()?.takeIf { it.isNotBlank() }?.let { add(it.uppercase()) }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
        // Primary row: Genres, Release, Ratings
        Row(
            modifier = if (reserveImdbRatingHeight) Modifier.height(30.dp) else Modifier,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (meta.genres.isNotEmpty()) {
                Text(
                    text = genresText,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.labelLarge,
                    color = NuvioTheme.extendedColors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (yearText != null || shouldShowImdbRating || shouldShowTmdbRating) {
                    MetaInfoDivider()
                }
            }

            yearText?.let { year ->
                Text(
                    text = year,
                    style = MaterialTheme.typography.labelLarge,
                    color = NuvioTheme.extendedColors.textSecondary
                )
                if (shouldShowImdbRating || shouldShowTmdbRating) {
                    MetaInfoDivider()
                }
            }

            imdbRating?.let { rating ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
                ) {
                    ImdbRatingSourceLabel(
                        logoModifier = Modifier.size(30.dp),
                        textStyle = MaterialTheme.typography.labelLarge,
                        textColor = NuvioTheme.extendedColors.textSecondary
                    )
                    val ratingText = remember(rating) { String.format("%.1f", rating) }
                    Text(
                        text = ratingText,
                        style = MaterialTheme.typography.labelLarge,
                        color = NuvioTheme.extendedColors.textSecondary
                    )
                }
            }

            tmdbRating?.let { rating ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
                ) {
                    AsyncImage(
                        model = tmdbModel,
                        contentDescription = null,
                        modifier = Modifier.size(NuvioTheme.spacing.xl),
                        contentScale = ContentScale.Fit
                    )
                    val ratingText = remember(rating) { (rating * 10).toInt().toString() }
                    Text(
                        text = ratingText,
                        style = MaterialTheme.typography.labelLarge,
                        color = NuvioTheme.extendedColors.textSecondary
                    )
                }
            }
        }

        // Secondary row: Runtime, Age Rating, Status, Country, Language
        if (ageRatingBadge != null || statusBadge != null || secondaryItems.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (ageRatingBadge != null && statusBadge != null) {
                    CombinedMetaBadge(
                        leftText = ageRatingBadge,
                        leftColor = NuvioTheme.colors.TextSecondary,
                        rightText = statusBadge,
                        rightColor = NuvioTheme.colors.TextPrimary
                    )
                } else {
                    ageRatingBadge?.let { badge ->
                        HeroMetaBadge(text = badge)
                    }
                    statusBadge?.let { badge ->
                        HeroMetaBadge(
                            text = badge,
                            contentColor = NuvioTheme.colors.TextPrimary
                        )
                    }
                }
                if ((ageRatingBadge != null || statusBadge != null) && secondaryItems.isNotEmpty()) {
                    MetaInfoDivider()
                }
                secondaryItems.forEachIndexed { index, value ->
                    Text(
                        text = value,
                        style = MaterialTheme.typography.labelMedium,
                        color = NuvioTheme.colors.TextPrimary
                    )
                    if (index < secondaryItems.lastIndex) {
                        MetaInfoDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroMetaBadge(
    text: String,
    contentColor: Color = NuvioTheme.colors.TextSecondary
) {
    Box(
        modifier = Modifier
            .border(
                border = BorderStroke(NuvioTheme.spacing.hairline, contentColor.copy(alpha = 0.55f)),
                shape = RoundedCornerShape(6.dp)
            )
            .padding(horizontal = NuvioTheme.spacing.sm, vertical = NuvioTheme.spacing.xs),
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

@Composable
private fun CombinedMetaBadge(
    leftText: String,
    leftColor: Color = NuvioTheme.colors.TextSecondary,
    rightText: String,
    rightColor: Color = NuvioTheme.colors.TextPrimary
) {
    val dividerColor = leftColor.copy(alpha = 0.55f)
    Row(
        modifier = Modifier
            .border(
                border = BorderStroke(NuvioTheme.spacing.hairline, dividerColor),
                shape = RoundedCornerShape(6.dp)
            )
            .padding(horizontal = NuvioTheme.spacing.sm, vertical = NuvioTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
    ) {
        Text(
            text = leftText,
            style = MaterialTheme.typography.labelMedium,
            color = leftColor,
            maxLines = 1
        )
        Box(
            modifier = Modifier
                .width(NuvioTheme.spacing.hairline)
                .height(NuvioTheme.spacing.md)
                .background(dividerColor)
        )
        Text(
            text = rightText,
            style = MaterialTheme.typography.labelMedium,
            color = rightColor,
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
private fun MetaInfoDivider() {
    Text(
        text = "•",
        style = MaterialTheme.typography.labelLarge,
        color = NuvioTheme.extendedColors.textTertiary
    )
}


@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun V2DetailGlassAction(label: String, onClick: () -> Unit, onFocused: () -> Unit,
    enabled: Boolean, onLongPress: (() -> Unit)?, icon: @Composable () -> Unit) {
    val tracker = rememberLongPressKeyTracker()
    var consumed by remember { mutableStateOf(false) }
    com.nuvio.tv.ui.v2.components.NuvioActionPill(onClick = {
        if (consumed) consumed = false else onClick()
    }, modifier = Modifier.onFocusChanged { if (it.isFocused) onFocused() }
        .onPreviewKeyEvent { event ->
            val native = event.nativeKeyEvent
            if (onLongPress != null && native.keyCode == AndroidKeyEvent.KEYCODE_MENU) {
                if (native.action == AndroidKeyEvent.ACTION_DOWN && native.repeatCount == 0) onLongPress()
                true
            } else if (onLongPress != null && tracker.handle(native, ::isSelectKey) { consumed = true; onLongPress() }) {
                if (native.action == AndroidKeyEvent.ACTION_UP) consumed = false
                true
            } else false
        }, enabled = enabled, stationary = true) {
        icon(); Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

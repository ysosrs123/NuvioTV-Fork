package com.nuvio.tv.ui.components

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.nuvio.tv.ui.util.contentTextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.nuvio.tv.R
import androidx.tv.material3.Border
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import com.nuvio.tv.ui.v2.components.originalPressLight
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.core.image.homePosterAttempt
import com.nuvio.tv.core.poster.failedWithoutFallback
import com.nuvio.tv.core.poster.posterFallbackUrl
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.CardDepthSurface
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.light.movingWidth
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.components.nuvioV2Focus
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.CachePolicy
import coil3.request.crossfade
import com.nuvio.tv.ui.util.localizedGenreLabel
import com.nuvio.tv.ui.util.recompositionHighlighter
import com.nuvio.tv.domain.model.PLACEHOLDER_IMAGE_URL
import com.nuvio.tv.ui.util.rememberLongPressKeyTracker
import kotlinx.coroutines.delay

private const val BACKDROP_ASPECT_RATIO = 16f / 9f
private const val TRAILER_PREVIEW_REQUEST_FOCUS_DEBOUNCE_MS = 140L
private val YEAR_REGEX = Regex("""\b(19|20)\d{2}\b""")
private val YEAR_RANGE_REGEX = Regex("""^((19|20)\d{2})\s*[-–]\s*((19|20)\d{2})?$""")

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun ContentCard(
    item: MetaPreview,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    posterCardStyle: PosterCardStyle = PosterCardDefaults.Style,
    showLabels: Boolean = true,
    showImdbRatings: Boolean = true,
    placeholderShimmerOffsetState: State<Float>? = null,
    focusedPosterBackdropExpandEnabled: Boolean = false,
    focusedPosterBackdropExpandDelaySeconds: Int = 3,
    focusedPosterBackdropTrailerEnabled: Boolean = false,
    focusedPosterBackdropTrailerMuted: Boolean = true,
    descriptionAutoScrollEnabled: Boolean = false,
    trailerPreviewUrl: String? = null,
    trailerPreviewAudioUrl: String? = null,
    onRequestTrailerPreview: (MetaPreview) -> Unit = {},
    isWatched: Boolean = false,
    isInLibrary: Boolean? = null,
    onFocus: (MetaPreview) -> Unit = {},
    onBackdropExpandedChanged: ((Boolean) -> Unit)? = null,
    expandedDownFocusRequester: FocusRequester? = null,
    expandedUpFocusRequester: FocusRequester? = null,
    onLongPress: (() -> Unit)? = null,
    onClick: () -> Unit = {}
) {
    val isV2 = LocalV2Appearance.current != null
    val artworkAccent = if (isV2) com.nuvio.tv.ui.v2.appearance.LocalArtworkAccent.current else null
    // V2 focus is a layer transform. Expanded artwork belongs to the Home hero,
    // never a changing LazyRow item width.
    val backdropExpansionEnabled = focusedPosterBackdropExpandEnabled && !isV2
    val cardShape = remember(posterCardStyle.cornerRadius) { RoundedCornerShape(posterCardStyle.cornerRadius) }
    val cardDepthStyle = LocalCardDepthStyle.current
    val globalLandscape = LocalLandscapePosterMode.current
    val effectivePosterShape = if (globalLandscape) PosterShape.LANDSCAPE else item.posterShape
    val baseCardSize = contentCardBaseSize(effectivePosterShape, posterCardStyle)
    val baseCardWidth = baseCardSize.width
    val baseCardHeight = baseCardSize.height
    // Landscape cards are already 16:9 — expanded width equals base width (no size change).
    val expandedCardWidth = if (globalLandscape) baseCardWidth else baseCardHeight * BACKDROP_ASPECT_RATIO
    val effectiveExpandEnabled = backdropExpansionEnabled

    var isFocused by remember { mutableStateOf(false) }
    val cutRing = com.nuvio.tv.ui.v2.components.ObsidianGlass.originalCutRing()
    var longPressTriggered by remember { mutableStateOf(false) }
    val longPressKeyTracker = rememberLongPressKeyTracker()
    var interactionNonce by remember { mutableIntStateOf(0) }
    var isBackdropExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(backdropExpansionEnabled) {
        if (!backdropExpansionEnabled) isBackdropExpanded = false
    }
    var trailerFirstFrameRendered by remember(trailerPreviewUrl) { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current

    if (onBackdropExpandedChanged != null) {
        LaunchedEffect(isBackdropExpanded) {
            onBackdropExpandedChanged(isBackdropExpanded)
        }
    }
    // The card always tracks live focus so the title marquee can scroll while the card is focused,
    // even when the backdrop-expand / trailer features (which otherwise drive isFocused) are off.
    val needsFocusState = true
    val lastFocusedRef = remember { booleanArrayOf(false) }

    val isPlaceholderItem = item.poster == PLACEHOLDER_IMAGE_URL

    if (effectiveExpandEnabled && !isPlaceholderItem) {
        LaunchedEffect(
            focusedPosterBackdropExpandDelaySeconds,
            isFocused,
            interactionNonce,
            item.id
        ) {
            if (!isFocused) {
                isBackdropExpanded = false
                return@LaunchedEffect
            }

            val delaySeconds = focusedPosterBackdropExpandDelaySeconds.coerceAtLeast(0)

            isBackdropExpanded = false
            // Minimum debounce so rapid D-pad scrolling doesn't expand every card.
            val backdropDelayMs = if (delaySeconds == 0) 370L else delaySeconds * 1000L
            delay(backdropDelayMs)
            if (isFocused && effectiveExpandEnabled &&
                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            ) {
                isBackdropExpanded = true
            }
        }
    }

    if (focusedPosterBackdropTrailerEnabled) {
        // Trailer extraction is triggered by ModernHomeContent/ClassicHomeContent
        // based on actual user focus, not by individual cards becoming visible.
        // ContentCard only observes trailerPreviewUrl to start playback.
    }

    // Only pay the animation cost on the card that is actually focused/expanding.
    // Unfocused cards snap directly to baseCardWidth — no animation state overhead.
    val animatedCardWidth = when {
        !effectiveExpandEnabled -> null
        !isFocused && !isBackdropExpanded -> null
        else -> {
            val targetCardWidth = if (isBackdropExpanded) expandedCardWidth else baseCardWidth
            animateDpAsState(targetValue = targetCardWidth, label = "contentCardWidth")
        }
    }
    val metaTokensContext = LocalContext.current
    val metaTokens = if (isBackdropExpanded) {
        remember(metaTokensContext, item.type, item.rawType, item.genres, item.releaseInfo, item.imdbRating, item.seasonCount, showImdbRatings) {
            buildList {
                add(
                    item.apiType
                        .replaceFirstChar { ch -> ch.uppercase() }
                )
                item.genres.firstOrNull()?.let { add(localizedGenreLabel(metaTokensContext, it)) }
                if ((item.type == ContentType.SERIES || item.apiType.equals("series", ignoreCase = true)) &&
                    item.seasonCount != null
                ) {
                    add("${item.seasonCount} ${if (item.seasonCount == 1) "season" else "seasons"}")
                }
                item.releaseInfo
                    ?.let { info ->
                        val trimmed = info.trim()
                        val rangeMatch = YEAR_RANGE_REGEX.find(trimmed)
                        if (rangeMatch != null) {
                            val startYear = rangeMatch.groupValues[1]
                            val endYear = rangeMatch.groupValues[3]
                            if (endYear.isNotBlank()) "$startYear–$endYear" else startYear
                        } else {
                            YEAR_REGEX.find(trimmed)?.value
                        }
                    }
                    ?.let { add(it) }
                item.imdbRating
                    ?.takeIf { showImdbRatings }
                    ?.let { add(String.format(java.util.Locale.US, "%.1f", it)) }
            }
        }
    } else {
        emptyList()
    }

    Column(
        horizontalAlignment = Alignment.Start,
        modifier = modifier
            .then(if (animatedCardWidth != null) Modifier.movingWidth { animatedCardWidth.value } else Modifier.width(baseCardWidth))
            .recompositionHighlighter()
    ) {
        val context = LocalContext.current
        val density = LocalDensity.current
        // Keep decode size stable during width animation to avoid recreating requests/painters every frame.
        val maxRequestCardWidth = if (effectiveExpandEnabled && isBackdropExpanded) {
            maxOf(baseCardWidth, expandedCardWidth)
        } else {
            baseCardWidth
        }
        val requestWidthPx = remember(maxRequestCardWidth, density) {
            with(density) { maxRequestCardWidth.roundToPx() }.coerceAtLeast(1)
        }
        val requestHeightPx = remember(baseCardHeight, density) {
            with(density) { baseCardHeight.roundToPx() }.coerceAtLeast(1)
        }

        val alwaysBackdropWithLogo = LocalAlwaysBackdropWithLogo.current
        val effectiveLandscapePoster = if (globalLandscape && alwaysBackdropWithLogo) null else item.landscapePoster

        val useLandscapeAsExpanded = effectiveExpandEnabled && isBackdropExpanded &&
            !alwaysBackdropWithLogo &&
            !item.landscapePoster.isNullOrBlank()

        val imageUrl = if (globalLandscape) {
            effectiveLandscapePoster ?: item.background ?: item.poster
        } else if (useLandscapeAsExpanded) {
            item.landscapePoster
        } else if (effectiveExpandEnabled && isBackdropExpanded) {
            item.backdropUrl ?: item.poster
        } else {
            item.poster
        }
        val showsLandscapeArtwork = globalLandscape || (effectiveExpandEnabled && isBackdropExpanded)
        var landscapePosterFailed by remember(imageUrl) { mutableStateOf(false) }
        var failedWithoutFallback by remember(imageUrl) { mutableStateOf(false) }
        val lateFallbackUrl = if (failedWithoutFallback) {
            item.posterFallbackUrl(imageUrl, landscapeCard = showsLandscapeArtwork)
        } else {
            null
        }
        var posterAttempt by remember(imageUrl, lateFallbackUrl) { mutableIntStateOf(0) }
        var posterRetryPending by remember(imageUrl, lateFallbackUrl) { mutableStateOf(false) }
        var posterFailed by remember(imageUrl, lateFallbackUrl) { mutableStateOf(false) }
        if (posterRetryPending) {
            LaunchedEffect(imageUrl, posterAttempt) {
                delay(com.nuvio.tv.core.image.HOME_POSTER_RETRY_DELAY_MS)
                posterAttempt++
                posterRetryPending = false
            }
        }
        val portraitArtwork = rememberPortraitArtworkState(imageUrl)
        val canFitPortraitArtwork = effectivePosterShape == PosterShape.LANDSCAPE || showsLandscapeArtwork
        val fitPortraitArtwork = canFitPortraitArtwork && portraitArtwork.isPortrait
        val revalidationKey = com.nuvio.tv.core.image.rememberImageRevalidationKey(imageUrl)
        val imageModel = remember(
            imageUrl, requestWidthPx, requestHeightPx, revalidationKey, showsLandscapeArtwork, lateFallbackUrl, posterAttempt
        ) {
            val builder = ImageRequest.Builder(context)
                .data(imageUrl)
                .homePosterAttempt(posterAttempt)
                .crossfade(true)
                .memoryCacheKey("${imageUrl}_${requestWidthPx}x${requestHeightPx}_v$revalidationKey")
                .size(width = requestWidthPx, height = requestHeightPx)
            if (revalidationKey > 0) {
                builder.placeholderMemoryCacheKey("${imageUrl}_${requestWidthPx}x${requestHeightPx}_v${revalidationKey - 1}")
            }
            val fallbackUrl = item.posterFallbackUrl(imageUrl, landscapeCard = showsLandscapeArtwork)
            if (fallbackUrl != null) {
                builder.memoryCacheKeyExtras(
                    mapOf(com.nuvio.tv.core.image.CustomPosterFallbackInterceptor.FALLBACK_URL_KEY to fallbackUrl)
                )
            }
            builder.build()
        }
        val logoModel = if (globalLandscape || isBackdropExpanded) {
            val logoRequestHeightPx = remember(density) {
                with(density) { NuvioTheme.spacing.xxxl.roundToPx() }
            }
            remember(item.logo, requestWidthPx, logoRequestHeightPx) {
                item.logo?.let { logoUrl ->
                    ImageRequest.Builder(context)
                        .data(logoUrl)
                        .crossfade(false)
                        .memoryCacheKey("${logoUrl}_${requestWidthPx}x${logoRequestHeightPx}")
                        .size(width = requestWidthPx, height = logoRequestHeightPx)
                        .build()
                }
            }
        } else {
            null
        }
        var logoLoadFailed by remember(item.logo) { mutableStateOf(false) }
        val showExpandedLogo = !item.logo.isNullOrBlank() && !logoLoadFailed

        val bgCardColor = NuvioTheme.colors.BackgroundCard
        val backgroundPainter = remember(bgCardColor) { androidx.compose.ui.graphics.painter.ColorPainter(bgCardColor) }

        Card(
            onClick = {
                if (longPressTriggered) {
                    longPressTriggered = false
                } else {
                    onClick()
                }
            },
            modifier = Modifier.originalPressLight(cardShape)
                .fillMaxWidth()
                .nuvioV2Focus(isFocused, cardShape, stationary = true)
                .onFocusChanged { state ->
                    val focusedNow = state.isFocused
                    if (needsFocusState) {
                        if (focusedNow != isFocused) {
                            isFocused = focusedNow
                            if (focusedNow) {
                                interactionNonce++
                                onFocus(item)
                            } else {
                                isBackdropExpanded = false
                            }
                        }
                    } else {
                        if (focusedNow != lastFocusedRef[0]) {
                            lastFocusedRef[0] = focusedNow
                            if (focusedNow) onFocus(item)
                        }
                    }
                }
                .onPreviewKeyEvent { keyEvent ->
                    val native = keyEvent.nativeKeyEvent
                    if (native.action == AndroidKeyEvent.ACTION_DOWN) {
                        if (effectiveExpandEnabled && isFocused && shouldResetBackdropTimer(native)) {
                            interactionNonce++
                        }
                        if (onLongPress != null) {
                            if (native.keyCode == AndroidKeyEvent.KEYCODE_MENU) {
                                longPressTriggered = true
                                onLongPress()
                                return@onPreviewKeyEvent true
                            }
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
                    if (native.action == AndroidKeyEvent.ACTION_UP &&
                        longPressTriggered &&
                        (isSelectKey(native.keyCode) || native.keyCode == AndroidKeyEvent.KEYCODE_MENU)
                    ) {
                        longPressTriggered = false
                        return@onPreviewKeyEvent true
                    }
                    false
                }
                .then(
                    if (isBackdropExpanded && (expandedDownFocusRequester != null || expandedUpFocusRequester != null)) {
                        Modifier.focusProperties {
                            if (expandedDownFocusRequester != null) down = expandedDownFocusRequester
                            if (expandedUpFocusRequester != null) up = expandedUpFocusRequester
                        }
                    } else Modifier
                )
                .then(
                    if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier
                ),
            shape = CardDefaults.shape(shape = cardShape),
            colors = CardDefaults.colors(
                containerColor = Color.Transparent,
                focusedContainerColor = Color.Transparent
            ),
            border = CardDefaults.border(
                focusedBorder = if (isV2 || cutRing) Border.None else Border(
                    border = NuvioTheme.focusRing.border(posterCardStyle.focusedBorderWidth),
                    shape = cardShape
                )
            ),
            scale = CardDefaults.scale(focusedScale = if (isV2) 1f else posterCardStyle.focusedScale,
                pressedScale = com.nuvio.tv.ui.v2.components.arcPressedScale(posterCardStyle.focusedScale))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(baseCardHeight)
                    .clip(cardShape)
                    .then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { Modifier.originalCardRing(cardShape, { isFocused }, cutRing) })
                    .nuvioCardDepth(
                        shape = cardShape,
                        surface = CardDepthSurface.POSTERS,
                        style = cardDepthStyle
                    )
            ) {
                val isPlaceholderItem = imageUrl == PLACEHOLDER_IMAGE_URL
                if (isPlaceholderItem) {
                    val effectivePlaceholderShimmerOffsetState =
                        placeholderShimmerOffsetState ?: rememberPlaceholderShimmerOffsetState(
                            label = "classicPlaceholderShimmer"
                        )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .semantics { this.contentDescription = item.name }
                            .placeholderCardShimmer(
                                shimmerOffsetState = effectivePlaceholderShimmerOffsetState,
                                backgroundColor = NuvioTheme.colors.BackgroundCard
                            )
                    )
                } else if (!imageUrl.isNullOrBlank() && !posterFailed) {
                    val watchedDim = watchedPosterDim(isWatched, isFocused)
                    AsyncImage(
                        model = imageModel,
                        onSuccess = {
                            artworkAccent?.imageLoaded(imageUrl)
                            landscapePosterFailed = it.result.request.data != imageUrl
                            if (canFitPortraitArtwork) {
                                portraitArtwork.onLoaded(it.result.image.width, it.result.image.height)
                            }
                        },
                        onError = {
                            landscapePosterFailed = true
                            if (it.result.failedWithoutFallback(imageUrl)) failedWithoutFallback = true
                            portraitArtwork.onFailed()
                            if (com.nuvio.tv.core.image.homePosterRetryAfterError(posterAttempt)) {
                                posterRetryPending = true
                            } else {
                                posterFailed = true
                            }
                        },
                        contentDescription = item.name,
                        modifier = Modifier.fillMaxSize().portraitArtworkBackdrop(fitPortraitArtwork).watchedPosterFade(watchedDim),
                        placeholder = backgroundPainter,
                        error = backgroundPainter,
                        fallback = backgroundPainter,
                        contentScale = ContentScale.Crop,
                        colorFilter = portraitArtworkBackdropFilter(fitPortraitArtwork) ?: watchedPosterFilter(watchedDim.value)
                    )
                    if (fitPortraitArtwork) FittedPortraitArtwork(
                        imageModel,
                        contentDescription = null,
                        modifier = Modifier.watchedPosterFade(watchedDim),
                        colorFilter = watchedPosterFilter(watchedDim.value)
                    )
                } else {
                    MonochromePosterPlaceholder(contentDescription = item.name)
                }

                val shouldPlayTrailerPreview = isBackdropExpanded &&
                    focusedPosterBackdropTrailerEnabled &&
                    isFocused &&
                    trailerPreviewUrl != null

                if (focusedPosterBackdropTrailerEnabled) {
                    LaunchedEffect(shouldPlayTrailerPreview) {
                        if (!shouldPlayTrailerPreview) {
                            trailerFirstFrameRendered = false
                        }
                    }
                }

                // Only allocate animation state when trailer is actually playing.
                val trailerCoverAlpha = if (shouldPlayTrailerPreview) {
                    animateFloatAsState(
                        targetValue = if (!trailerFirstFrameRendered) 1f else 0f,
                        animationSpec = tween(durationMillis = 250),
                        label = "trailerCoverAlpha"
                    )
                } else {
                    null
                }

                if (shouldPlayTrailerPreview) {
                    // Black plate under FIT-mode video so non-16:9 trailers letterbox
                    // to black instead of revealing the expanded backdrop (#2852).
                    // The backdrop cover above still hides load-in; it fades out after
                    // the first frame, leaving black + trailer only.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                    )
                    TrailerPlayer(
                        trailerUrl = trailerPreviewUrl,
                        trailerAudioUrl = trailerPreviewAudioUrl,
                        isPlaying = true,
                        onEnded = {
                            trailerFirstFrameRendered = false
                            isBackdropExpanded = false
                        },
                        onFirstFrameRendered = {
                            trailerFirstFrameRendered = true
                        },
                        modifier = Modifier.fillMaxSize(),
                        muted = focusedPosterBackdropTrailerMuted
                    )
                }

                if (shouldPlayTrailerPreview && !imageUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = imageModel,
                        onSuccess = { artworkAccent?.imageLoaded(imageUrl) },
                        contentDescription = null,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = trailerCoverAlpha?.value ?: 0f }
                            .portraitArtworkBackdrop(fitPortraitArtwork),
                        contentScale = ContentScale.Crop,
                        colorFilter = portraitArtworkBackdropFilter(fitPortraitArtwork)
                    )
                    if (fitPortraitArtwork) {
                        FittedPortraitArtwork(
                            imageModel,
                            contentDescription = null,
                            modifier = Modifier.graphicsLayer { alpha = trailerCoverAlpha?.value ?: 0f }
                        )
                    }
                }

                val showsLandscapePoster = !landscapePosterFailed &&
                    if (globalLandscape) !effectiveLandscapePoster.isNullOrBlank() else useLandscapeAsExpanded
                val showTitleOverlay = cardTitleOverlayVisible(
                    artworkCarriesTitle = fitPortraitArtwork || showsLandscapePoster,
                    trailerShowing = shouldPlayTrailerPreview && trailerFirstFrameRendered,
                    logoOverTrailer = LocalLogoOverCardTrailer.current
                )

                if (isBackdropExpanded && !globalLandscape && showTitleOverlay) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(96.dp)
                            .graphicsLayer {
                                compositingStrategy = CompositingStrategy.Offscreen
                            }
                            .drawWithCache {
                                val gradient = Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.Black.copy(alpha = 0.76f)
                                    ),
                                    startY = 0f,
                                    endY = size.height
                                )
                                onDrawBehind { drawRect(gradient) }
                            }
                    )

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = NuvioTheme.spacing.md, end = NuvioTheme.spacing.md, bottom = NuvioTheme.spacing.md)
                            .fillMaxWidth(0.75f)
                    ) {
                        if (showExpandedLogo) {
                            AsyncImage(
                                model = logoModel,
                                contentDescription = item.name,
                                onError = { logoLoadFailed = true },
                                modifier = Modifier
                                    .height(NuvioTheme.spacing.xxxl)
                                    .fillMaxWidth(),
                                contentScale = ContentScale.Fit,
                                alignment = Alignment.CenterStart
                            )
                        } else {
                            FocusMarqueeText(
                                text = item.name,
                                focused = isFocused,
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                // Landscape overlay — rendered AFTER trailer so it stays on top.
                val showLandscapeOverlay = globalLandscape && showTitleOverlay
                val showLandscapeLogoOverlay = showLandscapeOverlay &&
                    !item.logo.isNullOrBlank() && !logoLoadFailed
                if (showLandscapeLogoOverlay && logoModel != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(1.5f)
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .drawWithCache {
                                val gradient = Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to Color.Transparent,
                                        0.58f to Color.Transparent,
                                        1.0f to Color.Black.copy(alpha = 0.75f)
                                    )
                                )
                                onDrawBehind { drawRect(gradient) }
                            }
                    )
                    AsyncImage(
                        model = logoModel,
                        contentDescription = item.name,
                        onError = { logoLoadFailed = true },
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth(0.62f)
                            .height(baseCardHeight * 0.34f)
                            .padding(start = 10.dp, end = 10.dp, bottom = NuvioTheme.spacing.sm)
                            .zIndex(1.6f),
                        contentScale = ContentScale.Fit,
                        alignment = Alignment.CenterStart
                    )
                } else if (showLandscapeOverlay && !showLandscapeLogoOverlay) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(1.5f)
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .drawWithCache {
                                val gradient = Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to Color.Transparent,
                                        0.58f to Color.Transparent,
                                        1.0f to Color.Black.copy(alpha = 0.75f)
                                    )
                                )
                                onDrawBehind { drawRect(gradient) }
                            }
                    )
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth(0.62f)
                            .padding(start = 10.dp, end = 10.dp, bottom = NuvioTheme.spacing.md)
                            .zIndex(1.6f)
                    )
                }

                if (isWatched && LocalDimWatchedPosters.current) {
                    WatchedPosterVeil(
                        focused = isFocused,
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(1.9f)
                    )
                }
                PosterCornerMarker(
                    isWatched = isWatched,
                    itemId = item.id,
                    itemType = item.apiType,
                    isInLibrary = isInLibrary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = NuvioTheme.spacing.sm, top = NuvioTheme.spacing.sm)
                        .zIndex(2f)
                )
            }
        }

        // When backdrop expand is enabled, both the labels state and the
        // expanded state share a single Column with a fixed minimum height
        // so the row never shifts vertically during the expand transition.
        if (showLabels) {
            Box(modifier = Modifier.fillMaxWidth().clipToBounds().graphicsLayer {}) {
            Column(
                modifier = Modifier
                    .then(if (isBackdropExpanded && !globalLandscape) Modifier.requiredWidth(expandedCardWidth) else Modifier.fillMaxWidth())
                    .padding(top = NuvioTheme.spacing.sm)
                    .then(
                        if (focusedPosterBackdropExpandEnabled) {
                            Modifier.defaultMinSize(minHeight = 60.dp)
                        } else Modifier
                    )
            ) {
                // Landscape cards don't change width on expand, so crossfade between
                // the normal label and the expanded description instead of relying on
                // the width animation to reveal content.
                if (!effectiveExpandEnabled) {
                    ContentCardCollapsedLabels(
                        name = item.name,
                        releaseInfo = item.releaseInfo,
                        focused = isFocused,
                        reserveExpandSpace = false
                    )
                } else {
                androidx.compose.animation.Crossfade(
                    targetState = isBackdropExpanded,
                    animationSpec = tween(durationMillis = if (globalLandscape) 250 else 0),
                    label = "expandedLabelCrossfade"
                ) { expanded ->
                if (expanded) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                    val ageRating = item.ageRating?.trim()?.takeIf { it.isNotBlank() }
                    Row(
                        modifier = Modifier.fillMaxWidth(),

                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (metaTokens.isNotEmpty()) {
                            Text(
                                text = metaTokens.joinToString("  •  "),
                                style = MaterialTheme.typography.labelMedium,
                                color = NuvioTheme.extendedColors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                        if (ageRating != null) {
                            if (metaTokens.isNotEmpty()) {
                                Text(
                                    text = "  •  ",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NuvioTheme.extendedColors.textSecondary
                                )
                            }
                            Box(
                                modifier = Modifier

                                    .border(
                                        border = BorderStroke(
                                            NuvioTheme.spacing.hairline,
                                            NuvioTheme.extendedColors.textSecondary.copy(alpha = 0.55f)
                                        ),
                                        shape = RoundedCornerShape(4.dp)
                                    )
                                    .padding(horizontal = NuvioTheme.spacing.sm, vertical = 2.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = ageRating,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = NuvioTheme.extendedColors.textSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    item.description?.takeIf { it.isNotBlank() }?.let { description ->
                        Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
                        AutoScrollingText(
                            text = description,
                            style = MaterialTheme.typography.bodySmall.copy(
                                textDirection = description.contentTextDirection()
                            ),
                            color = NuvioTheme.colors.TextPrimary,
                            maxLines = 2,
                            autoScrollEnabled = descriptionAutoScrollEnabled
                        )
                    }
                    } // Column (expanded)
                } else {
                    ContentCardCollapsedLabels(
                        name = item.name,
                        releaseInfo = item.releaseInfo,
                        focused = isFocused,
                        reserveExpandSpace = true
                    )
                }
                } // Crossfade
                }
            }
            } // Box clipToBounds
        }
        if (!showLabels && focusedPosterBackdropExpandEnabled) {
            Spacer(modifier = Modifier.height(9.dp))
        }
    }
}

internal fun contentCardBaseSize(shape: PosterShape, style: PosterCardStyle): androidx.compose.ui.unit.DpSize =
    when (shape) {
        PosterShape.POSTER -> androidx.compose.ui.unit.DpSize(style.width, style.height)
        PosterShape.LANDSCAPE -> androidx.compose.ui.unit.DpSize(style.height, style.height / PosterShape.LANDSCAPE.aspectRatio())
        PosterShape.SQUARE -> androidx.compose.ui.unit.DpSize(170.dp, 170.dp)
    }

/** A loading card in a row that is still fetching: a shimmer slot that never takes focus. */
internal fun isUnfocusablePlaceholderCard(index: Int, item: MetaPreview): Boolean =
    index > 0 && item.id.startsWith("__placeholder_") && item.poster == PLACEHOLDER_IMAGE_URL

/**
 * Draws what [ContentCard] draws for an unfocused placeholder, without the focus, press, artwork and
 * trailer state a card that can never be focused does not use. A row of these composes in a fraction
 * of the time, which is what a search pays on every letter while its rows load.
 */
@Composable
internal fun PlaceholderContentCard(
    item: MetaPreview,
    modifier: Modifier = Modifier,
    posterCardStyle: PosterCardStyle = PosterCardDefaults.Style,
    showLabels: Boolean = true,
    placeholderShimmerOffsetState: State<Float>? = null,
    focusedPosterBackdropExpandEnabled: Boolean = false
) {
    val isV2 = LocalV2Appearance.current != null
    val cardShape = remember(posterCardStyle.cornerRadius) { RoundedCornerShape(posterCardStyle.cornerRadius) }
    val globalLandscape = LocalLandscapePosterMode.current
    val size = contentCardBaseSize(if (globalLandscape) PosterShape.LANDSCAPE else item.posterShape, posterCardStyle)
    val effectiveExpandEnabled = focusedPosterBackdropExpandEnabled && !isV2
    Column(horizontalAlignment = Alignment.Start, modifier = modifier.width(size.width)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(size.height)
                .clip(cardShape)
                .nuvioCardDepth(
                    shape = cardShape,
                    surface = CardDepthSurface.POSTERS,
                    style = LocalCardDepthStyle.current
                )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { this.contentDescription = item.name }
                    .placeholderCardShimmer(
                        shimmerOffsetState = placeholderShimmerOffsetState
                            ?: rememberPlaceholderShimmerOffsetState(label = "classicPlaceholderShimmer"),
                        backgroundColor = NuvioTheme.colors.BackgroundCard
                    )
            )
        }
        if (showLabels) {
            Box(modifier = Modifier.fillMaxWidth().clipToBounds().graphicsLayer {}) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = NuvioTheme.spacing.sm)
                        .then(
                            if (focusedPosterBackdropExpandEnabled) {
                                Modifier.defaultMinSize(minHeight = 60.dp)
                            } else Modifier
                        )
                ) {
                    ContentCardCollapsedLabels(
                        name = item.name,
                        releaseInfo = item.releaseInfo,
                        focused = false,
                        reserveExpandSpace = effectiveExpandEnabled
                    )
                }
            }
        }
        if (!showLabels && focusedPosterBackdropExpandEnabled) {
            Spacer(modifier = Modifier.height(9.dp))
        }
    }
}

@Composable
private fun ContentCardCollapsedLabels(
    name: String,
    releaseInfo: String?,
    focused: Boolean,
    reserveExpandSpace: Boolean
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        FocusMarqueeText(
            text = name,
            focused = focused,
            style = MaterialTheme.typography.titleMedium,
            color = NuvioTheme.colors.TextPrimary,
        )
        releaseInfo?.let { info ->
            Spacer(modifier = Modifier.height(2.dp))
            FocusMarqueeText(
                text = info,
                focused = focused,
                style = MaterialTheme.typography.labelMedium,
                color = NuvioTheme.extendedColors.textSecondary,
            )
        }
        if (reserveExpandSpace) {
            Spacer(modifier = Modifier.height(15.dp))
        }
    }
}

/**
 * Keys that should collapse an expanded poster so navigation can re-arm expand.
 *
 * Select keys (Center / Enter) are intentionally excluded: holding them opens the
 * action menu. Resetting the expand timer on those keys collapsed and re-expanded
 * the card while the menu was opening (#2574).
 */
private fun shouldResetBackdropTimer(nativeEvent: AndroidKeyEvent): Boolean {
    val key = nativeEvent.keyCode
    return when (key) {
        AndroidKeyEvent.KEYCODE_DPAD_UP,
        AndroidKeyEvent.KEYCODE_DPAD_DOWN,
        AndroidKeyEvent.KEYCODE_DPAD_LEFT,
        AndroidKeyEvent.KEYCODE_DPAD_RIGHT,
        AndroidKeyEvent.KEYCODE_BACK -> true
        else -> false
    }
}

private fun isSelectKey(keyCode: Int): Boolean {
    return keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
        keyCode == AndroidKeyEvent.KEYCODE_ENTER ||
        keyCode == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER
}

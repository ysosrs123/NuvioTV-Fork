package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.ScoreSource
import com.nuvio.tv.domain.model.scoreText
import com.nuvio.tv.data.mediaserver.ServerCatalog
import com.nuvio.tv.domain.model.isPlaceholder

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.theme.NuvioSpacing
import com.nuvio.tv.ui.theme.NuvioTextStyleTokens
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.CollectionFolder
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.stableItemKey
import com.nuvio.tv.domain.model.stableKey
import com.nuvio.tv.ui.util.localizeEpisodeTitle
import com.nuvio.tv.ui.util.localizedContentType
import com.nuvio.tv.ui.util.computeAirDateBadgeText
import com.nuvio.tv.ui.util.formatHeroRuntime
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.core.poster.isPosterUrl
import com.nuvio.tv.core.poster.posterFallbackUrl
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.formatContinueWatchingProgressLabel
import com.nuvio.tv.ui.util.StableList
import com.nuvio.tv.ui.util.StableMap
import com.nuvio.tv.ui.util.StableSet
import com.nuvio.tv.ui.util.asStable
import com.nuvio.tv.ui.util.contentTextDirection

internal val YEAR_REGEX = Regex("""\b(19|20)\d{2}\b""")
internal const val MODERN_HERO_TEXT_WIDTH_FRACTION = 0.42f
internal const val MODERN_HERO_MEDIA_WIDTH_FRACTION = 0.72f
internal const val MODERN_TRAILER_OVERSCAN_ZOOM = 1.0f
internal const val MODERN_HERO_FOCUS_DEBOUNCE_MS = 300L
internal const val MODERN_HERO_QUICK_KEYS_GAP_MS = 450L
internal const val MODERN_HERO_QUICK_KEYS_SETTLE_MS = 550L

/** While keys follow each other quickly the hero waits longer, so its rebuild does not land on the next press. */
internal fun heroSettleDelayMs(gapSinceLastMoveMs: Long): Long =
    if (gapSinceLastMoveMs in 0 until MODERN_HERO_QUICK_KEYS_GAP_MS) MODERN_HERO_QUICK_KEYS_SETTLE_MS
    else MODERN_HERO_FOCUS_DEBOUNCE_MS
internal val MODERN_ROW_HEADER_FOCUS_INSET = 40.dp
internal val MODERN_ROW_TITLE_BOTTOM = 14.dp
internal val MODERN_ROW_TITLE_END = 52.dp
internal fun modernRowTitleStart(isV2: Boolean): Dp = if (isV2) 24.dp else 52.dp

/** The row title's text style. The glide to a row off screen measures its title with it, so both must use this one. */
internal fun modernRowTitleStyle(styles: NuvioTextStyleTokens, title: String): TextStyle =
    styles.homeRowTitle.copy(fontWeight = FontWeight.SemiBold, textDirection = title.contentTextDirection())
private val MODERN_ROW_CARD_BOTTOM_ROOM = 8.dp
private const val MODERN_ROWS_VIEWPORT_MAX_FRACTION = 0.6f

/** Rows keep their share of the screen, but grow into the hero when the tallest card would not fit below the header. */
internal fun modernRowsViewportHeight(screenHeight: Dp, fraction: Float, tallestCardHeight: Dp): Dp {
    val base = screenHeight * fraction
    val needed = MODERN_ROW_HEADER_FOCUS_INSET + tallestCardHeight + MODERN_ROW_CARD_BOTTOM_ROOM
    return maxOf(base, minOf(needed, screenHeight * MODERN_ROWS_VIEWPORT_MAX_FRACTION))
}
/** Height the hero text block may take: the space above the rows, less a thin margin at the screen edge. */
internal fun modernHeroTextMaxHeight(screenHeight: Dp, rowsViewportHeight: Dp): Dp =
    (screenHeight - rowsViewportHeight - NuvioSpacing.tokens.lg - NuvioSpacing.tokens.xs).coerceAtLeast(0.dp)

internal val HERO_LOGO_HEIGHT = 100.dp
private val HERO_LOGO_MIN_HEIGHT = 60.dp
private const val HERO_LINES_WANTED = 3

/**
 * Height of the hero text under the logo: the facts, the badges and ratings, the description, and the time left or Scout's
 * reason when there is one. A single line of text is 15 dp high, as its line height is trimmed at both ends.
 */
internal fun modernHeroTextUnderLogo(portrait: Boolean, lines: Int, reason: Boolean): Dp {
    val gap = if (portrait) 8.dp * 0.92f else 8.dp
    val line = if (portrait) 18.dp else 20.dp
    val lastLine = if (portrait) 16.dp else 17.dp
    val rows = 15.dp + 24.dp + line * (lines - 1) + lastLine + gap * 3
    return if (reason) rows + 15.dp + gap else rows
}

/**
 * Height kept for the logo. On a screen too short for three lines of description under it, the logo's slot gives up the
 * difference, the same for every title so logos don't change size along a row.
 */
internal fun modernHeroLogoHeight(textMaxHeight: Dp, portrait: Boolean): Dp =
    (textMaxHeight - modernHeroTextUnderLogo(portrait, HERO_LINES_WANTED, reason = true)).coerceIn(HERO_LOGO_MIN_HEIGHT, HERO_LOGO_HEIGHT)

internal const val MODERN_CONTINUE_WATCHING_ROW_KEY = "continue_watching"
internal const val MODERN_UPCOMING_ROW_KEY = "upcoming_section"
internal const val MODERN_LANDSCAPE_LOGO_SHADE_START = 0.58f
internal val MODERN_LANDSCAPE_LOGO_SHADE_END = Color.Black.copy(alpha = 0.75f)
internal val MODERN_LANDSCAPE_LOGO_GRADIENT = Brush.verticalGradient(
    colorStops = arrayOf(
        0.0f to Color.Transparent,
        MODERN_LANDSCAPE_LOGO_SHADE_START to Color.Transparent,
        1.0f to MODERN_LANDSCAPE_LOGO_SHADE_END
    )
)

/** The same shade drawn only over the card's lower part, where it is not fully transparent. */
internal fun modernLandscapeLogoShadeTop(height: Float): Float = height * MODERN_LANDSCAPE_LOGO_SHADE_START

@Immutable
data class HeroPreview(
    val title: String,
    val logo: String?,
    val description: String?,
    val contentTypeText: String?,
    val isSeries: Boolean = false,
    val yearText: String?,
    val runtimeText: String? = null,
    val secondaryHighlightText: String? = null,
    val imdbText: String?,
    val ageRatingText: String? = null,
    val statusText: String? = null,
    val countryText: String? = null,
    val languageText: String? = null,
    val genres: StableList<String>,
    val poster: String?,
    val backdrop: String?,
    val imageUrl: String?,
    val mdbListRatings: com.nuvio.tv.domain.model.MDBListRatings? = null,
    val mdbListRatingOrder: List<String> = com.nuvio.tv.domain.model.MDBListSettings.DEFAULT_RATING_ORDER,
    /** Snapshot of the backdrop URL captured before TMDB enrichment.
     *  Survives cache rebuilds so landscape cards keep their original art
     *  even after navigation away and back. */
    val frozenBackdropUrl: String? = null,
    /** Same idea for the logo URL. */
    val frozenLogoUrl: String? = null,
    /** Several shows' logos in a row, for a hero that stands for more than one title. */
    val logos: StableList<String> = emptyList<String>().asStable(),
    /** Whose score [imdbText] is, for the mark in front of it. */
    val scoreSource: ScoreSource = ScoreSource.IMDB
)

@Immutable
sealed class ModernPayload {
    data class ContinueWatching(val item: ContinueWatchingItem) : ModernPayload()
    data class Catalog(
        val focusKey: String,
        val itemId: String,
        val itemType: String,
        val addonBaseUrl: String,
        val trailerTitle: String,
        val trailerReleaseInfo: String?,
        val trailerApiType: String
    ) : ModernPayload()
    data class CollectionFolder(
        val focusKey: String,
        val collectionId: String,
        val collectionTitle: String,
        val folderId: String,
        val posterShape: PosterShape,
        val focusGlowEnabled: Boolean,
        val focusGifEnabled: Boolean,
        val focusGifUrl: String?,
        val heroBackdropUrl: String?,
        val heroVideoUrl: String?,
        val titleLogoUrl: String?,
        val coverEmoji: String? = null,
        val scoutMix: com.nuvio.tv.domain.model.ScoutMixTile? = null
    ) : ModernPayload()
}

@Immutable
internal data class FocusedCatalogSelection(
    val focusKey: String,
    val payload: ModernPayload
)

@Immutable
data class ModernCarouselItem(
    val key: String,
    val title: String,
    val subtitle: String?,
    val imageUrl: String?,
    val heroPreview: HeroPreview,
    val payload: ModernPayload,
    val metaPreview: MetaPreview? = null,
    val cornerLabel: String? = null,
    val progressFraction: Float? = null
)

@Immutable
data class HeroCarouselRow(
    val key: String,
    val title: String,
    val globalRowIndex: Int,
    val items: StableList<ModernCarouselItem>,
    val catalogId: String? = null,
    val addonId: String? = null,
    val apiType: String? = null,
    val supportsSkip: Boolean = false,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val seeAll: Boolean = false
)

@Immutable
data class CarouselRowLookups(
    val rowIndexByKey: StableMap<String, Int>,
    val rowByKey: StableMap<String, HeroCarouselRow>,
    val rowKeyByGlobalRowIndex: StableMap<Int, String>,
    val firstHeroPreviewByRow: StableMap<String, HeroPreview>,
    val fallbackBackdropByRow: StableMap<String, String>,
    val activeRowKeys: StableSet<String>,
    val activeItemKeysByRow: StableMap<String, Set<String>>,
    val itemIdentitiesByRow: StableMap<String, StableList<String>>,
    val activeCatalogItemIds: StableSet<String>
)

@Immutable
data class ModernHomePresentationState(
    val rows: StableList<HeroCarouselRow> = StableList(),
    val lookups: CarouselRowLookups = CarouselRowLookups(
        rowIndexByKey = StableMap(),
        rowByKey = StableMap(),
        rowKeyByGlobalRowIndex = StableMap(),
        firstHeroPreviewByRow = StableMap(),
        fallbackBackdropByRow = StableMap(),
        activeRowKeys = StableSet(),
        activeItemKeysByRow = StableMap(),
        itemIdentitiesByRow = StableMap(),
        activeCatalogItemIds = StableSet()
    )
)

@Immutable
internal data class ModernHeroSceneState(
    val artwork: HeroArtworkSelection,
    val heroBackdrop: String?,
    val preview: HeroPreview?,
    val enrichmentActive: Boolean,
    val shouldPlayTrailer: Boolean,
    val trailerFirstFrameRendered: Boolean,
    val trailerUrl: String?,
    val trailerAudioUrl: String?,
    val trailerPlaybackKey: String?,
    val trailerMuted: Boolean,
    val fullScreenBackdrop: Boolean,
    val featheredTrailer: Boolean = false,
    val preparedImage: coil3.Image? = null,
    val preparedLogo: coil3.Image? = null,
    /** The title has a logo that is still loading: its slot stays empty instead of showing text first. */
    val logoPending: Boolean = false,
    /** The picture for this title is still being prepared, so the previous one stays up until it arrives. */
    val artPending: Boolean = false
)

internal data class ModernCatalogRowBuildCacheEntry(
    val source: CatalogRow,
    val useLandscapePosters: Boolean,
    val showCatalogTypeSuffix: Boolean,
    val showImdbRatings: Boolean,
    val localeTag: String,
    val mappedRow: HeroCarouselRow
)

internal data class ModernCollectionRowBuildCacheEntry(
    val source: Collection,
    val mappedRow: HeroCarouselRow
)
@Stable
class ModernCarouselRowBuildCache {
    var continueWatchingItems: List<ContinueWatchingItem> = emptyList()
    var continueWatchingTitle: String = ""
    var continueWatchingAirsDateTemplate: String = ""
    var continueWatchingUpcomingLabel: String = ""
    var continueWatchingUseLandscapePosters: Boolean = false
    var continueWatchingShowImdbRatings: Boolean = true
    var continueWatchingRow: HeroCarouselRow? = null
    var upcomingItems: List<ContinueWatchingItem> = emptyList()
    var upcomingTitle: String = ""
    var upcomingUseLandscapePosters: Boolean = false
    var upcomingShowImdbRatings: Boolean = true
    var upcomingRow: HeroCarouselRow? = null
    var comingUpItems: List<ContinueWatchingItem> = emptyList()
    var comingUpTitle: String = ""
    var comingUpUseLandscapePosters: Boolean = false
    var comingUpRow: HeroCarouselRow? = null
    internal val catalogRows = java.util.concurrent.ConcurrentHashMap<String, ModernCatalogRowBuildCacheEntry>()
    internal val collectionRows = java.util.concurrent.ConcurrentHashMap<String, ModernCollectionRowBuildCacheEntry>()
    // per-item cache: rowKey -> (itemId -> cached carousel item + source MetaPreview)
    internal val catalogItemCache = java.util.concurrent.ConcurrentHashMap<String, MutableMap<String, CachedCarouselItem>>()
}

internal data class CachedCarouselItem(
    val source: MetaPreview,
    val useLandscapePosters: Boolean,
    val showFullReleaseDate: Boolean,
    val showImdbRatings: Boolean,
    val carouselItem: ModernCarouselItem
)

@Immutable
internal data class ModernCatalogCardMetrics(
    val width: androidx.compose.ui.unit.Dp,
    val height: androidx.compose.ui.unit.Dp
)

internal fun ModernCarouselItem.catalogCardMetrics(
    useLandscapePosters: Boolean,
    portraitCardWidth: androidx.compose.ui.unit.Dp,
    portraitCardHeight: androidx.compose.ui.unit.Dp,
    landscapeCardWidth: androidx.compose.ui.unit.Dp,
    landscapeCardHeight: androidx.compose.ui.unit.Dp
): ModernCatalogCardMetrics {
    // Collection folders define their own tile shape — never override with
    // the global landscape-posters toggle.
    if (useLandscapePosters && payload !is ModernPayload.CollectionFolder) {
        return ModernCatalogCardMetrics(
            width = landscapeCardWidth,
            height = landscapeCardHeight
        )
    }

    val posterShape = when (payload) {
        is ModernPayload.Catalog -> metaPreview?.posterShape ?: PosterShape.POSTER
        is ModernPayload.CollectionFolder -> payload.posterShape
        is ModernPayload.ContinueWatching -> PosterShape.POSTER
    }

    return when (posterShape) {
        PosterShape.LANDSCAPE -> ModernCatalogCardMetrics(
            width = landscapeCardWidth,
            height = landscapeCardHeight
        )

        PosterShape.SQUARE -> ModernCatalogCardMetrics(
            width = portraitCardHeight,
            height = portraitCardHeight
        )

        PosterShape.POSTER -> ModernCatalogCardMetrics(
            width = portraitCardWidth,
            height = portraitCardHeight
        )
    }
}

internal fun ModernCarouselItem.catalogCardRequestMetrics(
    useLandscapePosters: Boolean,
    portraitCardWidth: androidx.compose.ui.unit.Dp,
    portraitCardHeight: androidx.compose.ui.unit.Dp,
    landscapeCardWidth: androidx.compose.ui.unit.Dp,
    landscapeCardHeight: androidx.compose.ui.unit.Dp,
    expandEnabled: Boolean = false
): ModernCatalogCardMetrics {
    val base = catalogCardMetrics(
        useLandscapePosters = useLandscapePosters,
        portraitCardWidth = portraitCardWidth,
        portraitCardHeight = portraitCardHeight,
        landscapeCardWidth = landscapeCardWidth,
        landscapeCardHeight = landscapeCardHeight
    )
    if (!expandEnabled) return base

    val expandedWidth = if (useLandscapePosters && payload !is ModernPayload.CollectionFolder) {
        base.width
    } else {
        base.height * (16f / 9f)
    }
    return base.copy(width = maxOf(base.width, expandedWidth))
}


internal fun buildContinueWatchingItem(
    item: ContinueWatchingItem,
    useLandscapePosters: Boolean,
    showImdbRatings: Boolean,
    detailImdbRatingsVisibility: com.nuvio.tv.domain.model.DetailImdbRatingsVisibility =
        com.nuvio.tv.domain.model.DetailImdbRatingsVisibility.SHOW_ALL,
    airsDateTemplate: String,
    upcomingLabel: String,
    context: android.content.Context
): ModernCarouselItem {
    val secondaryHighlightText = when (item) {
        is ContinueWatchingItem.InProgress -> {
            val progress = item.progress
            formatContinueWatchingProgressLabel(
                progress = progress,
                resumeLabel = context.getString(R.string.cw_resume),
                percentWatchedLabel = context.getString(R.string.cw_percent_watched),
                hoursMinLeftLabel = context.getString(R.string.cw_hours_min_left),
                minLeftLabel = context.getString(R.string.cw_min_left)
            )
        }
        is ContinueWatchingItem.NextUp -> {
            if (item.info.badgeLabel != null) {
                item.info.badgeLabel
            } else if (item.info.isReleaseAlert) {
                if (item.info.isNewSeasonRelease) {
                    context.getString(R.string.cw_new_season)
                } else {
                    context.getString(R.string.cw_new_episode)
                }
            } else if (!item.info.hasAired) {
                computeAirDateBadgeText(context, item.info.released, item.info.airDateLabel)
                    ?: context.getString(R.string.cw_upcoming)
            } else {
                context.getString(R.string.cw_next_up)
            }
        }
    }.let { label -> if ((item as? ContinueWatchingItem.NextUp)?.info?.badgeLabel != null) label else label.uppercase() }

    val heroPreview = when (item) {
        is ContinueWatchingItem.InProgress -> {
            val isSeries = isSeriesType(item.progress.contentType)
            val s = item.progress.season
            val e = item.progress.episode
            val episodeCode = if (s != null && e != null) {
                context.getString(R.string.season_episode_format, s, e)
            } else {
                null
            }
            val episodeTitle = item.progress.episodeTitle?.takeIf { it.isNotBlank() }?.localizeEpisodeTitle(context)
            val episodeLabel = when {
                isSeries && episodeCode != null && episodeTitle != null -> "$episodeCode · $episodeTitle"
                isSeries && episodeCode != null -> episodeCode
                isSeries && episodeTitle != null -> episodeTitle
                else -> localizedContentType(context, item.progress.contentType)
            }
            HeroPreview(
                title = item.progress.name,
                logo = item.progress.logo,
                description = item.episodeDescription?.takeIf { it.isNotBlank() },
                contentTypeText = episodeLabel,
                isSeries = isSeries,
                yearText = extractYearOrRange(item.releaseInfo),
                secondaryHighlightText = secondaryHighlightText,
                imdbText = item.episodeImdbRating
                    ?.takeIf { !isSeries || detailImdbRatingsVisibility.showEpisodeRating(isWatched = item.progress.isCompleted()) }
                    ?.let { scoreText(it, item.scoreSource) },
                scoreSource = item.scoreSource,
                genres = item.genres.asStable(),
                poster = item.progress.poster,
                backdrop = item.progress.backdrop,
                imageUrl = if (useLandscapePosters) {
                    item.customLandscapePoster ?: item.progress.backdrop ?: item.progress.poster
                } else {
                    item.progress.poster ?: item.progress.backdrop
                },
                mdbListRatings = item.mdbListRatings
            )
        }
        is ContinueWatchingItem.NextUp -> {
            val film = item.info.contentType.equals("movie", ignoreCase = true)
            val coded = item.info.showsEpisodeCode
            val episodeCode = context.getString(
                R.string.season_episode_format,
                item.info.season,
                item.info.episode
            )
            val episodeTitle = item.info.episodeTitle?.takeIf { it.isNotBlank() }?.localizeEpisodeTitle(context)
            val episodeLabel = when {
                film -> episodeTitle ?: localizedContentType(context, item.info.contentType)
                !coded -> episodeTitle.orEmpty()
                episodeTitle != null -> "$episodeCode · $episodeTitle"
                else -> episodeCode
            }
            HeroPreview(
                title = item.info.name,
                logo = item.info.logo,
                description = item.info.episodeDescription?.takeIf { it.isNotBlank() },
                contentTypeText = episodeLabel,
                isSeries = !film,
                yearText = extractYearOrRange(item.info.releaseInfo),
                secondaryHighlightText = secondaryHighlightText,
                imdbText = item.info.imdbRating
                    ?.takeIf { detailImdbRatingsVisibility.showEpisodeRating(isWatched = false) }
                    ?.let { String.format("%.1f", it) },
                genres = item.info.genres.asStable(),
                poster = item.info.poster,
                backdrop = item.info.backdrop,
                imageUrl = if (useLandscapePosters) {
                    item.customLandscapePoster ?: firstNonBlank(item.info.backdrop, item.info.poster, item.info.thumbnail)
                } else {
                    firstNonBlank(item.info.poster, item.info.backdrop, item.info.thumbnail)
                },
                mdbListRatings = item.info.mdbListRatings
            )
        }
    }

    val imageUrl = when (item) {
        is ContinueWatchingItem.InProgress -> if (useLandscapePosters) {
            item.customLandscapePoster ?: if (isSeriesType(item.progress.contentType)) {
                firstNonBlank(item.episodeThumbnail, item.progress.poster, item.progress.backdrop)
            } else {
                firstNonBlank(item.progress.backdrop, item.progress.poster)
            }
        } else {
            if (isSeriesType(item.progress.contentType)) {
                firstNonBlank(heroPreview.poster, item.progress.poster, item.progress.backdrop)
            } else {
                firstNonBlank(item.progress.poster, item.progress.backdrop)
            }
        }
        is ContinueWatchingItem.NextUp -> if (useLandscapePosters) {
            item.customLandscapePoster ?: if (item.info.hasAired) {
                firstNonBlank(item.info.thumbnail, item.info.poster, item.info.backdrop)
            } else {
                firstNonBlank(item.info.backdrop, item.info.poster, item.info.thumbnail)
            }
        } else {
            firstNonBlank(item.info.poster, item.info.backdrop, item.info.thumbnail)
        }
    }

    return ModernCarouselItem(
        key = continueWatchingItemKey(item),
        cornerLabel = secondaryHighlightText,
        progressFraction = (item as? ContinueWatchingItem.InProgress)?.progress?.progressPercentage,
        title = when (item) {
            is ContinueWatchingItem.InProgress -> item.progress.name
            is ContinueWatchingItem.NextUp -> item.info.name
        },
        subtitle = when (item) {
            is ContinueWatchingItem.InProgress -> {
                val ps = item.progress.season
                val pe = item.progress.episode
                if (ps != null && pe != null) {
                    context.getString(R.string.season_episode_format, ps, pe)
                } else {
                    item.progress.episodeTitle
                }
            }
            is ContinueWatchingItem.NextUp -> {
                val code = context.getString(
                    R.string.season_episode_format,
                    item.info.season,
                    item.info.episode
                )
                if (item.info.badgeLabel != null) {
                    if (item.info.showsEpisodeCode) code else item.info.episodeTitle
                } else if (item.info.hasAired) {
                    code
                } else {
                    item.info.airDateLabel?.let { "$code • ${airsDateTemplate.format(it)}" } ?: "$code • $upcomingLabel"
                }
            }
        },
        imageUrl = imageUrl,
        heroPreview = heroPreview.copy(imageUrl = imageUrl ?: heroPreview.imageUrl),
        payload = ModernPayload.ContinueWatching(item)
    )
}

internal fun buildCatalogItem(
    item: MetaPreview,
    row: CatalogRow,
    useLandscapePosters: Boolean,
    occurrence: Int,
    strTypeMovie: String = "",
    strTypeSeries: String = "",
    showFullReleaseDate: Boolean = true,
    showImdbRatings: Boolean = true,
    previousCachedItem: ModernCarouselItem? = null
): ModernCarouselItem {
    // Carry forward the frozen URLs from the previous cache entry so that
    // TMDB enrichment never changes the image shown on landscape cards,
    // even after the composable remember-state is lost (e.g. navigation).
    val carriedBackdrop = previousCachedItem?.heroPreview?.frozenBackdropUrl
    val carriedLogo = previousCachedItem?.heroPreview?.frozenLogoUrl

    val currentBackdrop = (item.background ?: item.landscapePoster)?.takeUnless { item.isStandInBackdrop(it) }
    val currentLogo = item.logo

    // First non-blank value wins and is never replaced, except a poster standing in for the backdrop.
    val frozenBackdrop = carriedBackdrop?.takeIf { it.isNotBlank() && !item.isStandInBackdrop(it) }
        ?: currentBackdrop
    val frozenLogo = carriedLogo?.takeIf { it.isNotBlank() }
        ?: currentLogo

    val heroPreview = HeroPreview(
        title = item.name,
        logo = item.logo,
        description = item.description,
        contentTypeText = when (item.apiType.lowercase()) {
            "movie" -> strTypeMovie.ifBlank { item.apiType.replaceFirstChar { ch -> ch.uppercase() } }
            "series" -> strTypeSeries.ifBlank { item.apiType.replaceFirstChar { ch -> ch.uppercase() } }
            else -> item.apiType.replaceFirstChar { ch -> ch.uppercase() }
        },
        isSeries = isSeriesType(item.apiType),
        yearText = extractYearText(item.type, item.releaseInfo, item.released, showFullReleaseDate),
        runtimeText = formatHeroRuntime(item.runtime),
        secondaryHighlightText = item.scoutReason,
        imdbText = item.imdbRating
            ?.let { scoreText(it, item.scoreSource) },
        scoreSource = item.scoreSource,
        ageRatingText = item.ageRating,
        statusText = item.status,
        countryText = item.country,
        languageText = item.language?.uppercase(),
        genres = item.genres.take(3).asStable(),
        poster = item.poster,
        backdrop = item.backdropUrl,
        imageUrl = if (useLandscapePosters) {
            item.landscapePoster ?: item.backdropUrl ?: item.poster
        } else {
            item.poster ?: item.backdropUrl
        },
        mdbListRatings = item.mdbListRatings,
        mdbListRatingOrder = item.mdbListRatingOrder,
        frozenBackdropUrl = frozenBackdrop,
        frozenLogoUrl = frozenLogo
    )

    return ModernCarouselItem(
        key = row.stableItemKey(item, occurrence),
        title = item.name,
        subtitle = item.releaseInfo,
        imageUrl = if (useLandscapePosters) {
            item.landscapePoster ?: item.backdropUrl ?: item.poster
        } else {
            item.poster ?: item.backdropUrl
        },
        heroPreview = heroPreview,
        payload = ModernPayload.Catalog(
            focusKey = "${row.key()}::${item.id}",
            itemId = item.id,
            itemType = item.apiType,
            addonBaseUrl = row.addonBaseUrl,
            trailerTitle = item.name,
            trailerReleaseInfo = item.releaseInfo,
            trailerApiType = item.apiType
        ),
        metaPreview = item
    )
}

internal fun buildCollectionFolderItem(
    collection: Collection,
    folder: CollectionFolder,
    occurrence: Int = 0
): ModernCarouselItem {
    val title = if (!folder.coverEmoji.isNullOrBlank()) {
        "${folder.coverEmoji}  ${folder.title}"
    } else {
        folder.title
    }
    // Cover image takes priority over emoji. Emoji is only used as fallback
    // when no cover image is available.
    // GIF URL is only used as an animated overlay on focus (when focusGifEnabled is true).
    // Don't use it as a static poster — it would still animate via Coil's GIF decoder.
    val imageUrl = firstNonBlank(folder.coverImageUrl, collection.backdropImageUrl)
    val heroBackdrop = firstNonBlank(folder.heroBackdropUrl, folder.coverImageUrl, collection.backdropImageUrl)
    val mix = folder.scoutMix

    return ModernCarouselItem(
        key = "collection_${collection.id}_${folder.id}_$occurrence",
        title = if (folder.hideTitle) "" else folder.title,
        subtitle = if (folder.hideTitle) null else collection.title,
        imageUrl = imageUrl,
        heroPreview = HeroPreview(
            title = if (folder.hideTitle) "" else title,
            logo = folder.titleLogoUrl,
            description = mix?.about?.takeIf(String::isNotBlank),
            contentTypeText = mix?.kind,
            yearText = null,
            runtimeText = mix?.shows,
            imdbText = null,
            genres = listOfNotNull(mix?.genre).asStable(),
            poster = imageUrl,
            backdrop = heroBackdrop,
            imageUrl = imageUrl,
            logos = mix?.logos.orEmpty().asStable()
        ),
        payload = ModernPayload.CollectionFolder(
            focusKey = "collection_${collection.id}::${folder.id}",
            collectionId = collection.id,
            collectionTitle = collection.title,
            folderId = folder.id,
            posterShape = folder.tileShape,
            focusGlowEnabled = collection.focusGlowEnabled,
            focusGifEnabled = folder.focusGifEnabled,
            focusGifUrl = folder.focusGifUrl,
            heroBackdropUrl = folder.heroBackdropUrl,
            heroVideoUrl = folder.heroVideoUrl,
            titleLogoUrl = folder.titleLogoUrl,
            coverEmoji = folder.coverEmoji,
            scoutMix = mix
        )
    )
}

// One key per show, like the shuffle key: when its card moves to another episode it stays the
// same row item, so focus stays on it instead of passing to the next card.
/** One key per show, so a card that moves on to the next episode keeps its place and focus. */
internal fun continueWatchingItemKey(item: ContinueWatchingItem): String {
    item.shuffleFocusKey?.let { return it }
    val id = item.contentId().ifBlank { "untitled_${item.contentType()}_${item.title()}" }
    return "cw_$id"
}

private fun ContinueWatchingItem.title(): String = when (this) {
    is ContinueWatchingItem.InProgress -> progress.name
    is ContinueWatchingItem.NextUp -> info.name
}

/** Two entries with one key would crash the row: every list the home rows get passes through here. */
internal fun distinctContinueWatchingItems(items: List<ContinueWatchingItem>): List<ContinueWatchingItem> =
    items.distinctBy(::continueWatchingItemKey)

internal fun catalogRowKey(row: CatalogRow): String {
    return row.stableKey()
}

internal fun catalogRowTitle(
    row: CatalogRow,
    showCatalogTypeSuffix: Boolean,
    strTypeMovie: String = "",
    strTypeSeries: String = ""
): String {
    val catalogName = row.catalogName.replaceFirstChar { it.uppercase() }
    if (!showCatalogTypeSuffix || ServerCatalog.isServerAddonId(row.addonId)) return catalogName
    val typeLabel = when (row.apiType.lowercase()) {
        "movie" -> strTypeMovie.ifBlank { row.apiType.replaceFirstChar { it.uppercase() } }
        "series" -> strTypeSeries.ifBlank { row.apiType.replaceFirstChar { it.uppercase() } }
        else -> row.apiType.replaceFirstChar { it.uppercase() }
    }
    return "$catalogName - $typeLabel"
}

internal fun CatalogRow.key(): String {
    return stableKey()
}

internal fun isSeriesType(type: String?): Boolean {
    return type.equals("series", ignoreCase = true) || type.equals("tv", ignoreCase = true)
}

internal fun firstNonBlank(vararg candidates: String?): String? {
    return candidates.firstOrNull { !it.isNullOrBlank() }?.trim()
}

internal fun extractYear(releaseInfo: String?): String? {
    if (releaseInfo.isNullOrBlank()) return null
    return YEAR_REGEX.find(releaseInfo)?.value
}

internal fun extractYearOrRange(releaseInfo: String?): String? {
    if (releaseInfo.isNullOrBlank()) return null
    return releaseInfo.trim()
}

@Volatile
private var cachedDateFormatLocale: java.util.Locale? = null
@Volatile
private var cachedDateFormatPattern: String? = null
private const val FORMATTED_RELEASE_DATE_CACHE_SIZE = 256
private val formattedReleaseDateCache = object : LinkedHashMap<String, String>(
    FORMATTED_RELEASE_DATE_CACHE_SIZE,
    0.75f,
    true
) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
        return size > FORMATTED_RELEASE_DATE_CACHE_SIZE
    }
}

internal fun extractYearText(type: ContentType, releaseInfo: String?, released: String?, showFullDate: Boolean = true): String? {
    if (showFullDate && type == ContentType.MOVIE) {
        val rawReleased = released?.takeIf { it.isNotBlank() }
        if (rawReleased != null) {
            val locale = java.util.Locale.getDefault()
            val zoneId = java.time.ZoneId.systemDefault()
            val cacheKey = "$rawReleased|${locale.toLanguageTag()}|${zoneId.id}"
            synchronized(formattedReleaseDateCache) {
                formattedReleaseDateCache[cacheKey]
            }?.let { return it }

            // Try OffsetDateTime first when an ISO time component is present
            // (addon format: "2024-03-15T00:00:00.000Z"), otherwise parse as
            // LocalDate (TMDB collection format: "2024-03-15"). (#2516)
            val parsedDate = if (rawReleased.contains('T')) {
                runCatching { java.time.OffsetDateTime.parse(rawReleased).toLocalDate() }.getOrNull()
                    ?: runCatching { java.time.LocalDate.parse(rawReleased) }.getOrNull()
            } else {
                runCatching { java.time.LocalDate.parse(rawReleased) }.getOrNull()
            }
            val full = parsedDate?.let { date ->
                val pattern = if (locale == cachedDateFormatLocale && cachedDateFormatPattern != null) {
                    cachedDateFormatPattern!!
                } else {
                    (android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMMMy")
                        ?.takeIf { it.isNotBlank() }
                        ?: "d MMMM yyyy").also { p ->
                        cachedDateFormatPattern = p
                        cachedDateFormatLocale = locale
                    }
                }
                // Use SimpleDateFormat (not DateTimeFormatter) to match the Details
                // page formatting. DateTimeFormatter.ofPattern interprets MMMM as
                // the standalone month form in some locales (e.g. Polish "czerwiec"
                // instead of the genitive "czerwca" used in full dates), while
                // SimpleDateFormat uses the inflected form expected in date context.
                java.text.SimpleDateFormat(pattern, locale)
                    .format(java.util.Date(date.atStartOfDay(zoneId).toInstant().toEpochMilli()))
                    .also { formatted ->
                        synchronized(formattedReleaseDateCache) {
                            formattedReleaseDateCache[cacheKey] = formatted
                        }
                    }
            }
            if (full != null) return full
        }
    }
    return extractYearOrRange(releaseInfo)
}

internal fun ContinueWatchingItem.contentId(): String {
    return when (this) {
        is ContinueWatchingItem.InProgress -> progress.contentId
        is ContinueWatchingItem.NextUp -> info.contentId
    }
}

internal fun ContinueWatchingItem.contentType(): String {
    return when (this) {
        is ContinueWatchingItem.InProgress -> progress.contentType
        is ContinueWatchingItem.NextUp -> info.contentType
    }
}

internal fun ContinueWatchingItem.season(): Int? {
    return when (this) {
        is ContinueWatchingItem.InProgress -> progress.season
        is ContinueWatchingItem.NextUp -> info.seedSeason
    }
}

internal fun ContinueWatchingItem.episode(): Int? {
    return when (this) {
        is ContinueWatchingItem.InProgress -> progress.episode
        is ContinueWatchingItem.NextUp -> info.seedEpisode
    }
}

internal fun ModernCarouselItem.isAddonLandscapeCard(): Boolean =
    payload is ModernPayload.Catalog && metaPreview?.posterShape == PosterShape.LANDSCAPE

/** Global landscape posters; a card the add-on marks landscape keeps its own picture unless its switch is on. */
internal fun ModernCarouselItem.usesLandscapeCardTreatment(
    useLandscapePosters: Boolean,
    addonLandscapeBackdropLogo: Boolean
): Boolean = if (isAddonLandscapeCard()) addonLandscapeBackdropLogo else useLandscapePosters

/** Collapsed-card artwork shared by rendering and all poster warmers. */
internal fun ModernCarouselItem.collapsedArtworkUrl(
    landscape: Boolean,
    backdrop: String? = heroPreview.frozenBackdropUrl?.takeUnless { it.isPlaceholder() }
        ?: heroPreview.backdrop?.takeUnless { it.isPlaceholder() },
    alwaysShowLandscapeClearlogo: Boolean = false
): String? = when {
    landscape && payload !is ModernPayload.CollectionFolder ->
        landscapePosterUrl(alwaysShowLandscapeClearlogo) ?: backdrop ?: heroPreview.poster
    payload is ModernPayload.CollectionFolder && !payload.coverEmoji.isNullOrBlank() -> imageUrl
    else -> addonWidePosterUrl() ?: imageUrl ?: heroPreview.poster ?: heroPreview.backdrop
}

private fun ModernCarouselItem.addonWidePosterUrl(): String? =
    metaPreview?.poster?.takeIf { isAddonLandscapeCard() && it.isNotBlank() }

internal fun ModernCarouselItem.landscapePosterUrl(alwaysShowLandscapeClearlogo: Boolean): String? {
    val preview = metaPreview ?: return null
    if (alwaysShowLandscapeClearlogo) return null
    return preview.landscapePoster?.takeUnless { it.isBlank() }
}

/** A poster, or a landscape poster that is not the item's own background, standing in for backdrop art. */
private fun MetaPreview.isStandInBackdrop(url: String?): Boolean =
    isPosterUrl(url) || (!url.isNullOrBlank() && url == landscapePoster && url != background)

/**
 * Backdrop a row card keeps showing. Landscape cards hold on to their first backdrop,
 * but a poster standing in for it gives way once to real backdrop art.
 */
internal fun ModernCarouselItem.cardBackdropUrl(
    current: String?,
    enrichedBackdrop: String?,
    landscape: Boolean
): String? {
    fun replaceable(url: String?) =
        url.isNullOrBlank() || url.isPlaceholder() || metaPreview?.isStandInBackdrop(url) == true

    var backdrop = current
    if (replaceable(backdrop)) {
        val known = heroPreview.frozenBackdropUrl?.takeUnless { it.isBlank() || it.isPlaceholder() }
            ?: heroPreview.backdrop?.takeUnless { it.isBlank() || it.isPlaceholder() }
        if (known != null && (backdrop.isNullOrBlank() || backdrop.isPlaceholder() || !replaceable(known))) {
            backdrop = known
        }
    }
    if (!enrichedBackdrop.isNullOrBlank() && enrichedBackdrop != backdrop &&
        (!landscape || (replaceable(backdrop) && !replaceable(enrichedBackdrop)))
    ) {
        backdrop = enrichedBackdrop
    }
    return backdrop
}

/** Memory-cache extras of the card request, so warmed posters hit the same cache entry. */
internal fun ModernCarouselItem.customPosterCacheExtras(
    url: String,
    landscape: Boolean
): Map<String, String> {
    val fallbackUrl = metaPreview?.posterFallbackUrl(url, landscapeCard = landscape)
    return if (fallbackUrl == null) emptyMap()
    else mapOf(com.nuvio.tv.core.image.CustomPosterFallbackInterceptor.FALLBACK_URL_KEY to fallbackUrl)
}

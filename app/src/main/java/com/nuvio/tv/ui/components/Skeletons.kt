package com.nuvio.tv.ui.components

import androidx.compose.ui.graphics.compositeOver
import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import com.nuvio.tv.ui.v2.appearance.LiquidTint
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.SurfaceKind
import com.nuvio.tv.ui.v2.components.arcGlassTint
import com.nuvio.tv.ui.v2.components.arcLook
import com.nuvio.tv.ui.v2.components.arcSurface

@Composable
fun StreamsSkeletonList(
    modifier: Modifier = Modifier,
    showAddonLogo: Boolean = true,
    itemCount: Int = 6,
    /** The text room of a tidy source card; null draws the shape of a card with the add-on's own text. */
    textHeight: Dp? = null
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(NuvioTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
        contentPadding = if (textHeight != null) PaddingValues(horizontal = NuvioTheme.spacing.sm, vertical = NuvioTheme.spacing.md) else PaddingValues(vertical = NuvioTheme.spacing.sm)
    ) {
        items(itemCount) {
            if (textHeight != null) SourceCardSkeleton(textHeight, showAddonLogo, rememberShimmerFill()) else StreamCardSkeleton(showAddonLogo = showAddonLogo, shimmerBrush = rememberShimmerFill())
        }
    }
}

@Composable
private fun SourceCardSkeleton(textHeight: Dp, showAddon: Boolean, shimmerBrush: ShimmerFill) {
    val shape = RoundedCornerShape(if (com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null) 18.dp else NuvioTheme.radii.md)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .arcSurface(SurfaceKind.PLAIN, shape, NuvioTheme.colors.BackgroundElevated)
            .padding(horizontal = NuvioTheme.spacing.lg, vertical = NuvioTheme.spacing.md)
            .height(textHeight),
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
    ) {
        Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceEvenly) {
            SkeletonBar(width = 180.dp, height = NuvioTheme.spacing.lg, brush = shimmerBrush, cornerRadius = NuvioTheme.spacing.sm)
            SkeletonBar(width = 140.dp, height = NuvioTheme.spacing.md, brush = shimmerBrush, cornerRadius = 6.dp)
            SkeletonBar(width = 260.dp, height = NuvioTheme.spacing.md, brush = shimmerBrush, cornerRadius = 6.dp)
        }
        if (showAddon) Column(modifier = Modifier.fillMaxHeight(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm, Alignment.CenterVertically)) {
            SkeletonBar(width = 56.dp, height = NuvioTheme.spacing.lg, brush = shimmerBrush, cornerRadius = NuvioTheme.spacing.sm)
            SkeletonBar(width = 72.dp, height = NuvioTheme.spacing.md, brush = shimmerBrush, cornerRadius = 6.dp)
        }
    }
}

@Composable
fun StreamCardSkeleton(
    modifier: Modifier = Modifier,
    showAddonLogo: Boolean = true,
    shimmerBrush: ShimmerFill = rememberShimmerFill()
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(NuvioTheme.radii.xl))
            .arcSurface(SurfaceKind.PLAIN, RoundedCornerShape(NuvioTheme.radii.xl), NuvioTheme.colors.BackgroundElevated)
            .padding(NuvioTheme.spacing.lg)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
            ) {
                SkeletonBar(width = 180.dp, height = NuvioTheme.spacing.lg, brush = shimmerBrush, cornerRadius = 10.dp)
                SkeletonBar(width = 140.dp, height = NuvioTheme.spacing.md, brush = shimmerBrush, cornerRadius = 10.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                    SkeletonBar(width = 64.dp, height = NuvioTheme.spacing.lg, brush = shimmerBrush, cornerRadius = 10.dp)
                    SkeletonBar(width = 52.dp, height = NuvioTheme.spacing.lg, brush = shimmerBrush, cornerRadius = 10.dp)
                }
            }

            if (showAddonLogo) {
                Column(
                    horizontalAlignment = Alignment.End
                ) {
                    Box(
                        modifier = Modifier
                            .size(NuvioTheme.spacing.xxl)
                            .clip(RoundedCornerShape(NuvioTheme.radii.sm))
                            .shimmerFill(shimmerBrush)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SkeletonBar(width = 64.dp, height = 10.dp, brush = shimmerBrush, cornerRadius = NuvioTheme.spacing.sm)
                }
            }
        }
    }
}

@Composable
internal fun MetaDetailsSkeleton(
    backdropAware: Boolean = false,
    sourceLineEnabled: Boolean = false,
    ratingsExpected: Boolean = false,
    description: String? = null,
    textHeld: Boolean = false,
    opening: com.nuvio.tv.ui.screens.detail.HeroOpening = remember { com.nuvio.tv.ui.screens.detail.HeroOpening() }
) {
    val shimmerBrush = rememberShimmerFill(backdropAware = backdropAware)
    val episodeCardColor = if (backdropAware) {
        NuvioTheme.colors.BackgroundCard.copy(alpha = 0.40f)
    } else {
        NuvioTheme.colors.BackgroundCard
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (backdropAware) Color.Transparent else NuvioTheme.colors.Background)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize()
        ) {
            item {
                MetaHeroSkeleton(
                    shimmerBrush = shimmerBrush,
                    sourceLineEnabled = sourceLineEnabled,
                    ratingsExpected = ratingsExpected,
                    description = description,
                    textHeld = textHeld,
                    opening = opening
                )
            }

            item {
                SeasonTabsSkeleton(shimmerBrush = shimmerBrush)
            }

            item {
                EpisodesRowSkeleton(
                    shimmerBrush = shimmerBrush,
                    cardColor = episodeCardColor
                )
            }

            item {
                CastSectionSkeleton(shimmerBrush = shimmerBrush)
            }

            item {
                CompanyLogosSkeleton(titleWidth = 140.dp, shimmerBrush = shimmerBrush)
            }

            item {
                CompanyLogosSkeleton(titleWidth = 110.dp, shimmerBrush = shimmerBrush)
            }
        }
    }
}

/**
 * Stands in for the details hero until the title arrives, with the logo, buttons and text at the
 * places the real hero puts them, so nothing moves when it is replaced.
 */
@Composable
private fun MetaHeroSkeleton(
    shimmerBrush: ShimmerFill,
    sourceLineEnabled: Boolean,
    ratingsExpected: Boolean,
    description: String?,
    textHeld: Boolean,
    opening: com.nuvio.tv.ui.screens.detail.HeroOpening
) {
    val v2 = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null
    val density = androidx.compose.ui.platform.LocalDensity.current
    val typography = androidx.tv.material3.MaterialTheme.typography
    val gap = NuvioTheme.spacing.md
    val factsLine = with(density) { typography.labelLarge.lineHeight.toDp() }
    val synopsisLine = with(density) { NuvioTheme.textStyles.synopsis.lineHeight.toDp() }
    val sourceRow = if (sourceLineEnabled) com.nuvio.tv.ui.screens.detail.rememberHeroSourceRowHeight() else 0.dp
    val textPlan = com.nuvio.tv.ui.screens.detail.rememberHeroTextPlan(
        opening = opening,
        description = description,
        textHeld = textHeld,
        sourceLineEnabled = sourceLineEnabled,
        ratingsExpected = ratingsExpected
    )
    val buttonHeight = NuvioTheme.spacing.xxxl
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = com.nuvio.tv.ui.screens.detail.rememberHeroMinimumHeight()),
        verticalArrangement = Arrangement.Bottom
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (v2) 24.dp else NuvioTheme.spacing.xxxl,
                    end = NuvioTheme.spacing.xxxl,
                    bottom = NuvioTheme.spacing.lg
                ),
            verticalArrangement = Arrangement.Bottom
        ) {
            Box(modifier = Modifier.height(100.dp).fillMaxWidth(0.4f).padding(bottom = NuvioTheme.spacing.lg)) {
                SkeletonBar(width = 0.8f, height = 100.dp - NuvioTheme.spacing.lg, brush = shimmerBrush, cornerRadius = NuvioTheme.spacing.md)
            }
            Spacer(modifier = Modifier.height(com.nuvio.tv.ui.screens.detail.rememberHeroTitleSpace(textPlan.height)))

            Box(modifier = Modifier.height(com.nuvio.tv.ui.screens.detail.heroFactsHeight(factsLine)), contentAlignment = Alignment.CenterStart) {
                SkeletonBar(width = 0.5f, height = factsLine * 0.7f, brush = shimmerBrush, cornerRadius = 10.dp)
            }
            Spacer(modifier = Modifier.height(gap))

            Row(
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (v2) {
                    SkeletonBar(width = 148.dp, height = buttonHeight, brush = shimmerBrush, cornerRadius = 12.dp)
                    repeat(3) {
                        SkeletonBar(width = 120.dp, height = buttonHeight, brush = shimmerBrush, cornerRadius = 12.dp)
                    }
                } else {
                    SkeletonPill(width = 148.dp, height = buttonHeight, brush = shimmerBrush)
                    repeat(3) {
                        Box(
                            modifier = Modifier
                                .size(buttonHeight)
                                .clip(CircleShape)
                                .shimmerFill(shimmerBrush)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(NuvioTheme.spacing.lg))

            Column(modifier = Modifier.height(textPlan.height)) {
                Spacer(modifier = Modifier.height(sourceRow + synopsisLine * 0.15f))
                repeat(textPlan.lines) { line ->
                    SkeletonBar(
                        width = if (line == textPlan.lines - 1) 0.45f else 0.6f,
                        height = synopsisLine * 0.7f,
                        brush = shimmerBrush,
                        cornerRadius = 10.dp
                    )
                    Spacer(modifier = Modifier.height(synopsisLine * 0.3f))
                }
            }
        }
    }
}

@Composable
private fun SeasonTabsSkeleton(shimmerBrush: ShimmerFill) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.xxxl, vertical = NuvioTheme.spacing.xl),
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        items(5) {
            SkeletonPill(width = 96.dp, height = 36.dp, brush = shimmerBrush)
        }
    }
}

@Composable
private fun EpisodesRowSkeleton(
    shimmerBrush: ShimmerFill,
    cardColor: Color
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.xxxl, vertical = NuvioTheme.spacing.lg),
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
    ) {
        items(5) {
            Column(
                modifier = Modifier
                    .width(280.dp)
                    .clip(RoundedCornerShape(NuvioTheme.radii.md))
                    .background(cardColor)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(158.dp)
                        .clip(RoundedCornerShape(topStart = NuvioTheme.spacing.md, topEnd = NuvioTheme.spacing.md))
                        .shimmerFill(shimmerBrush)
                )
                Column(modifier = Modifier.padding(NuvioTheme.spacing.md)) {
                    SkeletonBar(width = 160.dp, height = 14.dp, brush = shimmerBrush, cornerRadius = 10.dp)
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))
                    SkeletonBar(width = 120.dp, height = NuvioTheme.spacing.md, brush = shimmerBrush, cornerRadius = 10.dp)
                }
            }
        }
    }
}

@Composable
private fun CastSectionSkeleton(shimmerBrush: ShimmerFill) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 20.dp, bottom = NuvioTheme.spacing.sm)
    ) {
        Box(modifier = Modifier.padding(horizontal = NuvioTheme.spacing.xxxl)) {
            SkeletonBar(width = 120.dp, height = 20.dp, brush = shimmerBrush, cornerRadius = 10.dp)
        }

        Spacer(modifier = Modifier.height(NuvioTheme.spacing.md))

        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.xxxl, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
        ) {
            items(7) {
                Column(
                    modifier = Modifier.width(120.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .shimmerFill(shimmerBrush)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    SkeletonBar(width = 90.dp, height = NuvioTheme.spacing.md, brush = shimmerBrush, cornerRadius = 10.dp)
                    Spacer(modifier = Modifier.height(6.dp))
                    SkeletonBar(width = 70.dp, height = 10.dp, brush = shimmerBrush, cornerRadius = 10.dp)
                }
            }
        }
    }
}

@Composable
private fun CompanyLogosSkeleton(
    titleWidth: Dp,
    shimmerBrush: ShimmerFill
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 20.dp, bottom = NuvioTheme.spacing.sm)
    ) {
        Box(modifier = Modifier.padding(horizontal = NuvioTheme.spacing.xxxl)) {
            SkeletonBar(width = titleWidth, height = 20.dp, brush = shimmerBrush, cornerRadius = 10.dp)
        }

        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.xxxl, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            items(6) {
                Box(
                    modifier = Modifier
                        .width(140.dp)
                        .height(NuvioTheme.spacing.huge)
                        .clip(RoundedCornerShape(NuvioTheme.radii.md))
                        .shimmerFill(shimmerBrush)
                )
            }
        }
    }
}

@Composable
fun SkeletonBar(
    width: Dp,
    height: Dp,
    brush: ShimmerFill,
    cornerRadius: Dp = NuvioTheme.spacing.sm
) {
    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(cornerRadius))
            .shimmerFill(brush)
    )
}

@Composable
fun SkeletonBar(
    width: Float,
    height: Dp,
    brush: ShimmerFill,
    cornerRadius: Dp = NuvioTheme.spacing.sm
) {
    Box(
        modifier = Modifier
            .fillMaxWidth(width)
            .height(height)
            .clip(RoundedCornerShape(cornerRadius))
            .shimmerFill(brush)
    )
}

@Composable
fun SkeletonPill(
    width: Dp,
    height: Dp,
    brush: ShimmerFill
) {
    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(NuvioTheme.spacing.xxl))
            .shimmerFill(brush)
    )
}

@Composable
fun rememberShimmerFill(backdropAware: Boolean = false): ShimmerFill {
    val look = arcLook()
    val plain = look == ArcLook.STANDARD || look == ArcLook.FROSTED_GLASS
    val shimmerColors = if (look == ArcLook.LIQUID_GLASS && !backdropAware) {
        val glass = LiquidTint.playerSmoke(arcGlassTint() ?: LiquidTint.NeutralSmoke, SHIMMER_GLASS_ALPHA)
        val lit = NuvioTheme.colors.TextPrimary.copy(alpha = 0.14f).compositeOver(glass)
        listOf(glass, lit, glass)
    } else if (backdropAware || !plain) {
        listOf(
            NuvioTheme.colors.TextPrimary.copy(alpha = 0.08f),
            NuvioTheme.colors.TextPrimary.copy(alpha = 0.20f),
            NuvioTheme.colors.TextPrimary.copy(alpha = 0.08f)
        )
    } else {
        listOf(
            NuvioTheme.colors.SurfaceVariant.copy(alpha = 0.30f),
            NuvioTheme.colors.SurfaceVariant.copy(alpha = 0.60f),
            NuvioTheme.colors.SurfaceVariant.copy(alpha = 0.30f)
        )
    }
    val transition = rememberInfiniteTransition(label = "shimmer")
    val translate = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1000f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing)
        ),
        label = "shimmer_translate"
    )

    return remember(shimmerColors, translate) { ShimmerFill(shimmerColors, translate) }
}

private const val SHIMMER_GLASS_ALPHA = .60f

/** One moving gradient shared by a skeleton; it is read while drawing, so the animation never recomposes. */
@Stable
class ShimmerFill internal constructor(private val colors: List<Color>, private val translate: State<Float>) {
    private var builtAt = Float.NaN
    private var built: Brush? = null

    internal fun brush(): Brush {
        val t = translate.value
        built?.takeIf { t == builtAt }?.let { return it }
        return Brush.linearGradient(colors, start = Offset(t - 1000f, 0f), end = Offset(t, 0f)).also {
            built = it
            builtAt = t
        }
    }
}

fun Modifier.shimmerFill(fill: ShimmerFill): Modifier = drawBehind { drawRect(fill.brush()) }

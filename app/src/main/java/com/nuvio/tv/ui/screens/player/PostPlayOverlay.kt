@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.ui.util.towardEnd
import com.nuvio.tv.ui.util.isRtlLayout
import com.nuvio.tv.ui.theme.NuvioMotion

import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.smallText

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusRequester.Companion.Cancel
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.ui.util.localizeEpisodeTitle
import androidx.tv.material3.Border
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transformations
import com.nuvio.tv.R
import com.nuvio.tv.ui.util.BlurTransformation

@Composable
fun PostPlayOverlay(
    mode: PostPlayMode?,
    controlsVisible: Boolean,
    blurUnwatchedEpisodes: Boolean,
    nextEpisodeFocusRequester: FocusRequester,
    progressBarFocusRequester: FocusRequester?,
    leftFocusRequester: FocusRequester?,
    onPlayNext: () -> Unit,
    onContinueStillWatching: () -> Unit,
    onDismissStillWatching: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isAutoPlay = mode is PostPlayMode.AutoPlay
    val isAutoPlayPlayable = (mode as? PostPlayMode.AutoPlay)?.nextEpisode?.hasAired == true

    var placedFocused by remember(isAutoPlay, controlsVisible) { mutableStateOf(false) }
    var cardFocused by remember { mutableStateOf(false) }

    val slideRtl = isRtlLayout()
    val transition = updateTransition(targetState = mode, label = "PostPlayMode")

    transition.AnimatedVisibility(
        visible = { it != null },
        enter = slideInHorizontally(animationSpec = tween(260), initialOffsetX = { (it / 2).towardEnd(slideRtl) }) +
            fadeIn(animationSpec = tween(220)),
        exit = slideOutHorizontally(animationSpec = tween(200), targetOffsetX = { (it / 2).towardEnd(slideRtl) }) +
            fadeOut(animationSpec = tween(160)),
        modifier = modifier,
    ) {
        val onCardClick: () -> Unit = when {
            isAutoPlay && isAutoPlayPlayable -> onPlayNext
            mode is PostPlayMode.StillWatching -> onContinueStillWatching
            else -> ({})
        }
        Card(
            onClick = onCardClick,
            shape = CardDefaults.shape(shape = RoundedCornerShape(14.dp)),
            colors = CardDefaults.colors(
                containerColor = com.nuvio.tv.ui.v2.components.arcSurfaceColor(Color(0xE3191919)),
                focusedContainerColor = com.nuvio.tv.ui.v2.components.arcSurfaceColor(Color(0xE3191919)),
            ),
            border = CardDefaults.border(
                border = Border(
                    border = BorderStroke(NuvioTheme.spacing.hairline, com.nuvio.tv.ui.v2.components.arcControlLine(Color.White.copy(alpha = 0.16f))),
                    shape = RoundedCornerShape(14.dp),
                ),
                focusedBorder = Border(
                    border = BorderStroke(NuvioTheme.spacing.xxs, com.nuvio.tv.ui.v2.components.arcRingUnlessCut(Color.White)),
                    shape = RoundedCornerShape(14.dp),
                ),
            ),
            scale = CardDefaults.scale(focusedScale = 1f),
            modifier = Modifier
                .width(420.dp)
                .focusRequester(nextEpisodeFocusRequester)
                .onFocusChanged { cardFocused = it.isFocused }
                .then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { Modifier.originalCutRing(RoundedCornerShape(14.dp), { cardFocused }, originalCutRing()) })
                .onPlaced {
                    if (isAutoPlay && !controlsVisible && !placedFocused) {
                        placedFocused = true
                        runCatching { nextEpisodeFocusRequester.requestFocus() }
                    }
                }
                .then(
                    if (progressBarFocusRequester != null || leftFocusRequester != null) {
                        Modifier.focusProperties {
                            progressBarFocusRequester?.let { down = it }
                            leftFocusRequester?.let { left = it }
                        }
                    } else {
                        Modifier
                    }
                ),
        ) {
            transition.AnimatedContent(
                transitionSpec = {
                    fadeIn(animationSpec = tween(NuvioMotion.tokens.durations.fast)) togetherWith
                        fadeOut(animationSpec = tween(120))
                },
                contentKey = { it?.let { current -> current::class } },
            ) { current ->
                when (current) {
                    is PostPlayMode.AutoPlay -> AutoPlayBody(
                        mode = current,
                        blurUnwatchedEpisodes = blurUnwatchedEpisodes,
                    )
                    is PostPlayMode.StillWatching -> StillWatchingBody(
                        mode = current,
                        blurUnwatchedEpisodes = blurUnwatchedEpisodes,
                        onContinue = onContinueStillWatching,
                        onDismiss = onDismissStillWatching,
                    )
                    null -> Unit
                }
            }
        }
    }
}

@Composable
private fun AutoPlayBody(
    mode: PostPlayMode.AutoPlay,
    blurUnwatchedEpisodes: Boolean,
) {
    val nextEpisode = mode.nextEpisode
    val isPlayable = nextEpisode.hasAired
    Row(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NextEpisodeThumbnail(
            thumbnail = nextEpisode.thumbnail,
            contentDescription = stringResource(R.string.cd_next_episode_thumbnail),
            blurred = blurUnwatchedEpisodes,
        )

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(
                text = nextEpisode.mixName?.let { stringResource(R.string.scout_mixes_next_in, it) }
                    ?: stringResource(R.string.next_episode_label),
                color = Color.White.copy(alpha = 0.8f),
                fontSize = smallText(11.sp),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxs))
            Text(
                text = nextEpisodeDisplayLabel(nextEpisode),
                color = Color.White,
                fontSize = smallText(14.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.SemiBold,
            )
            val statusText = when {
                nextEpisode.mixName != null -> mode.countdownSec?.let {
                    pluralStringResource(R.plurals.scout_mixes_starts_in, it, it)
                }
                !isPlayable && !nextEpisode.unairedMessage.isNullOrBlank() -> nextEpisode.unairedMessage
                else -> when (val line = mode.statusLine) {
                    PostPlayMode.AutoPlayStatusLine.Finding -> stringResource(R.string.next_episode_finding_source)
                    is PostPlayMode.AutoPlayStatusLine.PlayingInFinding ->
                        stringResource(R.string.next_episode_playing_in_finding, line.seconds)
                    PostPlayMode.AutoPlayStatusLine.GettingReady -> stringResource(R.string.next_episode_getting_ready)
                    is PostPlayMode.AutoPlayStatusLine.PlayingVia ->
                        null
                    PostPlayMode.AutoPlayStatusLine.None -> null
                }
            }
            if (statusText != null) {
                Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxs))
                NextEpisodeStatusLine(text = statusText)
            }
            val via = mode.statusLine as? PostPlayMode.AutoPlayStatusLine.PlayingVia
            if (via != null && nextEpisode.mixName == null && (isPlayable || nextEpisode.unairedMessage.isNullOrBlank())) {
                Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxs))
                PlayingViaLine(via)
            }
        }

        Row(
            modifier = Modifier
                .padding(start = NuvioTheme.spacing.sm)
                .clip(CircleShape)
                .border(
                    BorderStroke(NuvioTheme.spacing.hairline, com.nuvio.tv.ui.v2.components.arcControlLine(Color.White.copy(alpha = 0.2f))),
                    CircleShape,
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                tint = if (isPlayable) Color.White else Color.White.copy(alpha = 0.65f),
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = if (isPlayable) {
                    stringResource(R.string.next_episode_play)
                } else {
                    stringResource(R.string.next_episode_unaired)
                },
                color = if (isPlayable) Color.White else Color.White.copy(alpha = 0.72f),
                fontSize = smallText(12.sp),
                modifier = Modifier.padding(start = 3.dp),
            )
        }
    }
}

@Composable
private fun StillWatchingBody(
    mode: PostPlayMode.StillWatching,
    blurUnwatchedEpisodes: Boolean,
    onContinue: () -> Unit,
    onDismiss: () -> Unit,
) {
    val continueFocusRequester = remember { FocusRequester() }
    val exitFocusRequester = remember { FocusRequester() }
    var continueFocused by remember { mutableStateOf(false) }

    val nextEpisode = mode.nextEpisode
    Row(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (nextEpisode.thumbnail != null) {
            NextEpisodeThumbnail(
                thumbnail = nextEpisode.thumbnail,
                contentDescription = stringResource(R.string.cd_next_episode_thumbnail),
                blurred = blurUnwatchedEpisodes,
            )
            Spacer(modifier = Modifier.width(10.dp))
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = stringResource(R.string.still_watching_title),
                color = Color.White.copy(alpha = 0.8f),
                fontSize = smallText(11.sp),
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxs))
            Text(
                text = nextEpisodeDisplayLabel(nextEpisode),
                color = Color.White,
                fontSize = smallText(14.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.SemiBold,
            )
            if (mode.countdownSec != null) {
                Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxs))
                NextEpisodeStatusLine(
                    text = stringResource(R.string.still_watching_countdown, mode.countdownSec),
                )
            }
        }
        val isRtl = isRtlLayout()
        Row(
            modifier = Modifier.padding(start = NuvioTheme.spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PostPlayPillButton(
                icon = Icons.Default.PlayArrow,
                iconTint = Color.White,
                label = stringResource(R.string.still_watching_continue),
                textColor = Color.White,
                onClick = onContinue,
                focusRequester = continueFocusRequester,
                modifier = Modifier
                    .onPlaced {
                        if (!continueFocused) {
                            continueFocused = true
                            runCatching { continueFocusRequester.requestFocus() }
                        }
                    }
                    .focusProperties {
                        if (isRtl) left = exitFocusRequester else right = exitFocusRequester
                        if (isRtl) right = Cancel else left = Cancel
                    },
            )
            PostPlayPillButton(
                icon = Icons.Default.Close,
                iconTint = Color.White.copy(alpha = 0.65f),
                label = stringResource(R.string.still_watching_exit),
                textColor = Color.White.copy(alpha = 0.72f),
                onClick = onDismiss,
                focusRequester = exitFocusRequester,
                modifier = Modifier.focusProperties {
                    if (isRtl) right = continueFocusRequester else left = continueFocusRequester
                    if (isRtl) left = Cancel else right = Cancel
                },
            )
        }
    }
}

@Composable
private fun PostPlayPillButton(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    textColor: Color,
    onClick: () -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    Card(
        onClick = onClick,
        shape = CardDefaults.shape(shape = CircleShape),
        colors = CardDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = com.nuvio.tv.ui.v2.components.arcControlFocusFill(Color.White.copy(alpha = 0.15f)),
        ),
        border = CardDefaults.border(
            border = Border(
                border = BorderStroke(NuvioTheme.spacing.hairline, com.nuvio.tv.ui.v2.components.arcControlLine(Color.White.copy(alpha = 0.2f))),
                shape = CircleShape,
            ),
            focusedBorder = Border(
                border = BorderStroke(NuvioTheme.spacing.xxs, com.nuvio.tv.ui.v2.components.arcOwnRing(Color.White)),
                shape = CircleShape,
            ),
        ),
        scale = CardDefaults.scale(focusedScale = 1f),
        modifier = modifier
            .focusRequester(focusRequester)
            .onFocusChanged { focused = it.isFocused }
            .then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { Modifier.originalCutRing(CircleShape, { focused }, originalCutRing()) }),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (focused) com.nuvio.tv.ui.v2.components.arcControlFocusContent(iconTint) else iconTint,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                color = if (focused) com.nuvio.tv.ui.v2.components.arcControlFocusContent(textColor) else textColor,
                fontSize = smallText(12.sp),
                modifier = Modifier.padding(start = 3.dp),
            )
        }
    }
}

@Composable
private fun NextEpisodeThumbnail(
    thumbnail: String?,
    contentDescription: String?,
    blurred: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val imageRequest = remember(context, thumbnail, blurred) {
        ImageRequest.Builder(context)
            .data(thumbnail)
            .crossfade(true)
            .apply {
                if (blurred) transformations(BlurTransformation())
            }
            .build()
    }
    Box(
        modifier = modifier
            .size(width = 112.dp, height = 64.dp)
            .clip(RoundedCornerShape(9.dp)),
    ) {
        AsyncImage(
            model = imageRequest,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.32f)),
                    ),
                ),
        )
    }
}

/** A long name is shortened, never the seconds after it. Where the words leave the name no room, it is left out. */
@Composable
private fun PlayingViaLine(line: PostPlayMode.AutoPlayStatusLine.PlayingVia) {
    val style = LocalTextStyle.current.copy(fontSize = smallText(11.sp))
    val measurer = rememberTextMeasurer()
    val longest = stringResource(R.string.next_episode_playing_via, "", NextEpisodeCountdown.SECONDS)
    BoxWithConstraints {
        val leftForName = with(LocalDensity.current) { NAME_LEAST_WIDTH.roundToPx() }
        val nameFits = remember(longest, style, constraints.maxWidth) {
            measurer.measure(longest, style, maxLines = 1).size.width + leftForName <= constraints.maxWidth
        }
        if (nameFits) {
            val sentence = stringResource(R.string.next_episode_playing_via, NextEpisodeCountdown.NAME, line.seconds)
            val (before, after) = remember(sentence) { NextEpisodeCountdown.aroundName(sentence) }
            Row {
                if (before.isNotEmpty()) NextEpisodeStatusLine(text = before, modifier = Modifier.alignByBaseline())
                NextEpisodeStatusLine(text = line.sourceName, modifier = Modifier.weight(1f, fill = false).alignByBaseline())
                if (after.isNotEmpty()) NextEpisodeStatusLine(text = after, modifier = Modifier.alignByBaseline())
            }
        } else {
            NextEpisodeStatusLine(text = pluralStringResource(R.plurals.scout_mixes_starts_in, line.seconds, line.seconds))
        }
    }
}

private val NAME_LEAST_WIDTH = 40.dp

@Composable
private fun NextEpisodeStatusLine(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = Color.White.copy(alpha = 0.78f),
        fontSize = smallText(11.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
private fun nextEpisodeDisplayLabel(nextEpisode: NextEpisodeInfo): String {
    if (nextEpisode.isOtherType) return nextEpisode.title
    val context = LocalContext.current
    val code = stringResource(
        R.string.season_episode_format,
        nextEpisode.season,
        nextEpisode.episode,
    )
    val localizedTitle = nextEpisode.title.localizeEpisodeTitle(context)
    return listOfNotNull(nextEpisode.showName, code, localizedTitle).joinToString(" • ")
}

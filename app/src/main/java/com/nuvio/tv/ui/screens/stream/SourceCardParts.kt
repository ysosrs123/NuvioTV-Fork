package com.nuvio.tv.ui.screens.stream

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nuvio.tv.R
import com.nuvio.tv.core.debrid.StreamTextSizeParser
import com.nuvio.tv.core.streamrules.Reason
import com.nuvio.tv.core.streamrules.ReasonKind
import com.nuvio.tv.core.streams.StreamBadgePlacement
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.components.EmojiHeavyText
import com.nuvio.tv.ui.components.StreamBadgeChips
import com.nuvio.tv.ui.components.fileSizeBadgeNumber
import com.nuvio.tv.ui.streamchoice.ReasonText
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.contentTextDirection
import com.nuvio.tv.ui.util.isRtlLayout
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private val BADGE_ROW = 20.dp
private val ADDON_WIDTH = 200.dp
private const val LINES_BESIDE_LOGO = 3
private val TICK = 20.dp
private const val DETAILS_SETTLE_MS = 120L

/** No line loses its outer space, so three lines are as high as their styles say. */
private val WHOLE_LINES = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

/** The room the three lines of a source card take, the same on every card. A taller script runs into the card's padding. */
@Composable
internal fun sourceCardTextHeight(): Dp {
    val first = NuvioTheme.textStyles.cardTitle.lineHeight
    val other = NuvioTheme.textStyles.metadata.lineHeight
    return with(LocalDensity.current) { first.toDp() + other.toDp() * 2 }
}

/**
 * A source in three lines, the same facts in the same place on every card: picture and sound, kind and languages, file
 * name. A warning, why a source is hidden, or the other title its file names takes the third line. Nothing here depends
 * on the highlight but the badges.
 */
@Composable
internal fun SourceCardBody(
    stream: Stream,
    info: StreamRowInfo?,
    focused: Boolean,
    partyLabel: String?,
    showSize: Boolean,
    showAddon: Boolean,
    addonLogo: ImageRequest?,
    badgePlacement: StreamBadgePlacement,
    badgeRow: Boolean,
    animateBadges: Boolean,
    formatWarning: Boolean,
    largeFile: LargeFileKind?,
    /** The heading above says "may buffer" already: the sign is enough, and the file name stays. */
    speedInHeading: Boolean
) {
    val res = LocalContext.current.resources
    val card = info?.card
    val sizeText = sourceSize(stream, card, showSize)
    // Each line has its own partner at the end, so a long name only shortens its own line.
    val size: (@Composable () -> Unit)? = if (sizeText != null) { { SizeText(sizeText) } } else null
    val addon: (@Composable () -> Unit)? = if (showAddon) { { AddonName(stream, addonLogo) } } else null
    val badges: @Composable () -> Unit = {
        Box(Modifier.height(BADGE_ROW), contentAlignment = Alignment.CenterStart) {
            if (stream.badges.isNotEmpty()) StreamBadgeChips(badges = stream.badges, animate = animateBadges, focused = focused)
        }
    }
    val signOnly = speedInHeading && !formatWarning && largeFile == null && info?.warnsOfSpeed == true
    val warnings = sourceWarnings(info, formatWarning, largeFile)
    val anotherTitle = info?.ofAnotherTitle == true
    val unseen = if (signOnly || anotherTitle) warnings else warnings.drop(1)
    val said = remember(info, unseen, res) { (unseen + listOfNotNull(info?.let { whyText(res, HighlightedSource(stream, it)) }, info?.let { alsoText(res, it) })).joinToString(". ") }
    Row(
        // The block on the left never has the highlight, so the card itself speaks what only stands there.
        modifier = Modifier.fillMaxWidth().then(if (said.isEmpty()) Modifier else Modifier.semantics { stateDescription = said })
            .padding(horizontal = NuvioTheme.spacing.lg, vertical = NuvioTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            if (badgeRow && badgePlacement == StreamBadgePlacement.TOP) badges()
            Column(modifier = Modifier.fillMaxWidth().height(sourceCardTextHeight()).wrapContentHeight(unbounded = true)) {
                val warning = if (anotherTitle) null else warnings.firstOrNull()
                val plugin = stream.pluginSourceName?.takeIf { it.isNotBlank() && it != stream.addonName }
                val why = remember(info, res) { info?.let { ReasonText.line(res, it.ownReasons) }?.ifBlank { null }?.upperFirst(res) }
                if (card != null) {
                    val text = remember(card, res) { SourceCardText.of(res, card) }
                    val name = card.fileName ?: remember(stream) { oneLine(stream.getDisplayNameOrNull().orEmpty()) }
                    val kind = remember(text, partyLabel, stream) {
                        listOfNotNull(partyLabel, text.kind.ifEmpty { null }, plugin).joinToString(" · ")
                    }
                    CardLine(text.facts.ifEmpty { name }, NuvioTheme.textStyles.cardTitle, NuvioTheme.colors.TextPrimary, end = size)
                    // A source that says little has fewer lines, in the middle of the card, and no gap between them.
                    if (kind.isNotEmpty() || showAddon) CardLine(kind, NuvioTheme.textStyles.metadata, NuvioTheme.extendedColors.textSecondary, end = addon)
                    val more = name.takeIf { it != text.facts }
                    if (signOnly && more != null) WarningLine(why?.takeIf { anotherTitle } ?: more, maxLines = 1, color = NuvioTheme.extendedColors.textSecondary)
                    else if (warning != null) WarningLine(warning, maxLines = 1)
                    else (why ?: more)?.let { CardLine(it, NuvioTheme.textStyles.metadata, NuvioTheme.extendedColors.textSecondary) }
                } else {
                    val unknown = stringResource(R.string.stream_unknown)
                    val name = remember(stream, unknown) { oneLine(stream.getDisplayNameOrNull() ?: unknown).ifEmpty { unknown } }
                    val words = remember(stream, partyLabel) {
                        val said = stream.getDisplayDescription()?.takeIf { it.trim() != stream.getDisplayNameOrNull()?.trim() }
                        listOfNotNull(partyLabel, plugin, said?.let(::oneLine)?.ifEmpty { null }).joinToString(" · ")
                    }
                    val last = warning != null || why != null
                    CardLine(name, NuvioTheme.textStyles.cardTitle, NuvioTheme.colors.TextPrimary, end = size)
                    Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)) {
                        EmojiHeavyText(
                            text = words,
                            style = NuvioTheme.textStyles.metadata.copy(textDirection = words.contentTextDirection(), textAlign = startAlign(), lineHeightStyle = WHOLE_LINES),
                            color = NuvioTheme.extendedColors.textSecondary,
                            maxLines = if (last) 1 else 2,
                            modifier = Modifier.weight(1f)
                        )
                        addon?.invoke()
                    }
                    if (warning != null) WarningLine(warning, maxLines = 1)
                    else if (why != null) CardLine(why, NuvioTheme.textStyles.metadata, NuvioTheme.extendedColors.textSecondary)
                }
            }
            if (badgeRow && badgePlacement == StreamBadgePlacement.BOTTOM) badges()
        }
        ReadyTick(card?.ready == true)
    }
}

/**
 * A source that keeps the add-on's own text, beside tidy cards: the size in the same place as on them, the logo beside
 * the first lines, and the whole width for the rest, where the file name often is. Why it was picked is said on the left.
 */
@Composable
internal fun OwnSourceCardBody(
    stream: Stream,
    info: StreamRowInfo?,
    focused: Boolean,
    partyLabel: String?,
    showSize: Boolean,
    showAddon: Boolean,
    addonLogo: ImageRequest?,
    badgePlacement: StreamBadgePlacement,
    badgeRow: Boolean,
    animateBadges: Boolean,
    formatWarning: Boolean,
    largeFile: LargeFileKind?
) {
    val res = LocalContext.current.resources
    val unknown = stringResource(R.string.stream_unknown)
    val name = remember(stream, unknown) { stream.getDisplayNameOrNull() ?: unknown }
    val words = remember(stream, name) { stream.getDisplayDescription()?.takeIf { it.isNotBlank() && it != name } }
    val (beside, below) = remember(words, showAddon) { textAround(words.orEmpty(), if (showAddon) LINES_BESIDE_LOGO else Int.MAX_VALUE) }
    val warnings = sourceWarnings(info, formatWarning, largeFile)
    val why = remember(info, res) { info?.let { ReasonText.line(res, it.ownReasons) }?.ifBlank { null } }
    val said = remember(info, res) { listOfNotNull(info?.let { whyText(res, HighlightedSource(stream, it)) }, info?.let { alsoText(res, it) }).joinToString(". ") }
    val sizeText = sourceSize(stream, info?.card, showSize)
    val size: (@Composable () -> Unit)? = if (sizeText != null) { { SizeText(sizeText) } } else null
    val badges: @Composable () -> Unit = {
        Box(Modifier.height(BADGE_ROW), contentAlignment = Alignment.CenterStart) {
            if (stream.badges.isNotEmpty()) StreamBadgeChips(badges = stream.badges, animate = animateBadges, focused = focused)
        }
    }
    val text: @Composable (String, Modifier) -> Unit = { part, modifier ->
        EmojiHeavyText(
            text = part,
            style = NuvioTheme.textStyles.metadata.copy(textDirection = words.orEmpty().contentTextDirection(), textAlign = startAlign()),
            color = NuvioTheme.extendedColors.textSecondary,
            modifier = modifier
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().then(if (said.isEmpty()) Modifier else Modifier.semantics { stateDescription = said })
            .padding(horizontal = NuvioTheme.spacing.lg, vertical = NuvioTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            if (badgeRow && badgePlacement == StreamBadgePlacement.TOP) badges()
            Column(Modifier.fillMaxWidth()) {
                if (partyLabel != null) CardLine(partyLabel, NuvioTheme.textStyles.metadata, NuvioTheme.extendedColors.textSecondary)
                CardLine(name, NuvioTheme.textStyles.cardTitle, NuvioTheme.colors.TextPrimary, maxLines = Int.MAX_VALUE, end = size)
                stream.pluginSourceName?.takeIf { it.isNotBlank() && it != stream.addonName }?.let {
                    CardLine(it, NuvioTheme.textStyles.metadata, NuvioTheme.extendedColors.textSecondary)
                }
                if (beside.isNotEmpty() || showAddon) Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)) {
                    if (beside.isNotEmpty()) text(beside, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                    if (showAddon) AddonBlock(stream, addonLogo)
                }
                if (below != null) text(below, Modifier.fillMaxWidth())
                warnings.forEach { WarningLine(it) }
                if (why != null) CardLine(why, NuvioTheme.textStyles.metadata, NuvioTheme.extendedColors.textSecondary, maxLines = Int.MAX_VALUE)
            }
            if (badgeRow && badgePlacement == StreamBadgePlacement.BOTTOM) badges()
        }
        // The place of the tick on the other cards, so every size ends at one edge.
        Spacer(Modifier.size(TICK))
    }
}

@Composable
private fun sourceSize(stream: Stream, card: SourceCard?, showSize: Boolean): String? {
    val res = LocalContext.current.resources
    return remember(stream, card, showSize, res) {
        (card?.sizeBytes ?: stream.behaviorHints?.videoSize)?.takeIf { showSize && it > 0 }?.let { bytes ->
            val (number, inGb) = fileSizeBadgeNumber(bytes, StreamTextSizeParser.writesDecimalSize(stream, bytes))
            res.getString(if (inGb) R.string.unit_size_gb else R.string.unit_size_mb).format(number)
        }
    }
}

@Composable
private fun SizeText(size: String) {
    Text(
        text = size,
        style = NuvioTheme.textStyles.cardTitle.copy(fontFeatureSettings = "tnum", lineHeightStyle = WHOLE_LINES),
        color = NuvioTheme.colors.TextPrimary,
        maxLines = 1
    )
}

@Composable
private fun AddonName(stream: Stream, logo: ImageRequest?) {
    // Never higher than its line: the card counts on the height of three lines.
    val line = with(LocalDensity.current) { NuvioTheme.textStyles.metadata.lineHeight.toDp() }
    Row(
        modifier = Modifier.widthIn(max = ADDON_WIDTH),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
    ) {
        if (logo != null) AsyncImage(model = logo, contentDescription = null, modifier = Modifier.size(minOf(NuvioTheme.spacing.lg, line)), contentScale = ContentScale.Fit)
        AddonText(stream.addonName)
    }
}

@Composable
private fun AddonBlock(stream: Stream, logo: ImageRequest?) {
    Column(modifier = Modifier.widthIn(max = ADDON_WIDTH), horizontalAlignment = Alignment.End) {
        if (logo != null) AsyncImage(model = logo, contentDescription = null, modifier = Modifier.size(NuvioTheme.spacing.xxl), contentScale = ContentScale.Fit)
        AddonText(stream.addonName)
    }
}

@Composable
private fun AddonText(name: String) {
    Text(
        text = name,
        style = NuvioTheme.textStyles.metadata.copy(textDirection = name.contentTextDirection(), lineHeightStyle = WHOLE_LINES),
        color = NuvioTheme.extendedColors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

/** The tick of a source that is ready to play; its place stays free on every other card. */
@Composable
private fun ReadyTick(ready: Boolean) {
    Box(Modifier.size(TICK)) {
        if (ready) Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = stringResource(R.string.stream_list_key_ready),
            tint = NuvioTheme.extendedColors.textSecondary,
            modifier = Modifier.size(TICK)
        )
    }
}

@Composable
private fun startAlign(): TextAlign = if (isRtlLayout()) TextAlign.Right else TextAlign.Left

@Composable
private fun CardLine(text: String, style: TextStyle, color: Color, maxLines: Int = 1, end: (@Composable () -> Unit)? = null) {
    Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)) {
        Text(
            text = text,
            style = style.copy(textDirection = text.contentTextDirection(), textAlign = startAlign(), lineHeightStyle = WHOLE_LINES),
            color = color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        end?.invoke()
    }
}

@Composable
internal fun WarningLine(text: String, maxLines: Int = Int.MAX_VALUE, color: Color = NuvioTheme.colors.Warning) {
    Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)) {
        Icon(
            imageVector = Icons.Default.Warning,
            contentDescription = null,
            modifier = Modifier.padding(top = 2.dp).size(14.dp),
            tint = NuvioTheme.colors.Warning
        )
        Text(
            text = text,
            style = NuvioTheme.textStyles.metadata.copy(lineHeightStyle = WHOLE_LINES),
            color = color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** The most serious first: the card has room for that one, the block on the left names them all. */
@Composable
private fun sourceWarnings(info: StreamRowInfo?, formatWarning: Boolean, largeFile: LargeFileKind?): List<String> = listOfNotNull(
    if (formatWarning) stringResource(R.string.format_check_stream_warning) else null,
    if (largeFile != null) stringResource(R.string.stream_large_file_short) else null,
    if (info?.warnsOfSpeed == true) mayBufferText() else null
)

@Composable
internal fun mayBufferText(): String {
    val res = LocalContext.current.resources
    return remember(res) { ReasonText.reason(res, Reason(ReasonKind.MAY_BUFFER)).orEmpty().upperFirst(res) }
}

/** Why it was picked, without what the button or the card says already. */
internal fun whyText(res: Resources, source: HighlightedSource): String? = ReasonText.line(res, source.reasons()).ifBlank { null }
    ?.let { if (source.onPlayButton) { if (source.beginsWithName) it else it.upperFirst(res) } else "${ReasonText.whyLabel(res)} · $it" }

private fun alsoText(res: Resources, info: StreamRowInfo): String? =
    if (info.alsoOn > 0) res.getQuantityString(R.plurals.stream_list_also_on, info.alsoOn, info.alsoOn).upperFirst(res) else null

private fun String.upperFirst(res: Resources): String = replaceFirstChar { it.titlecase(res.configuration.locales[0]) }

/**
 * The add-on's own words for the highlighted source, in a fixed place beside the list, with why it was picked at the
 * bottom. Only this block reads [highlighted], and it waits for the highlight to rest, so a held key changes nothing here.
 */
@Composable
internal fun SourceDetails(highlighted: State<HighlightedSource?>, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(highlighted.value) }
    LaunchedEffect(highlighted) {
        snapshotFlow { highlighted.value }.collectLatest { next ->
            if (next != null && shown != null) delay(DETAILS_SETTLE_MS)
            shown = next
        }
    }
    val source = shown ?: return
    val res = LocalContext.current.resources
    val words = remember(source.stream) { addonText(source.stream) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
        Spacer(Modifier.fillMaxWidth().height(NuvioTheme.spacing.hairline).background(NuvioTheme.colors.Border))
        Text(
            text = stringResource(R.string.stream_reason_source_priority, source.stream.addonName).upperFirst(res),
            style = NuvioTheme.textStyles.metadata.copy(fontWeight = FontWeight.SemiBold),
            color = NuvioTheme.colors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val style = NuvioTheme.textStyles.metadata.copy(textDirection = words.contentTextDirection(), textAlign = startAlign())
            val line = with(LocalDensity.current) { style.lineHeight.toDp() }
            // Whole lines only, and rows of flags come from here most of all.
            EmojiHeavyText(
                text = words,
                style = style,
                color = NuvioTheme.extendedColors.textSecondary,
                maxLines = (maxHeight / line).toInt().coerceAtLeast(1),
                modifier = Modifier.fillMaxWidth()
            )
        }
        when (source.largeFile) {
            LargeFileKind.Uhd -> WarningLine(stringResource(R.string.stream_large_file_uhd))
            LargeFileKind.Other -> WarningLine(stringResource(R.string.stream_large_file_other))
            null -> Unit
        }
        val short = stringResource(R.string.stream_large_file_short)
        sourceWarnings(source.info, source.formatWarning, source.largeFile).filter { it != short }.forEach { WarningLine(it) }
        val info = source.info ?: return@Column
        val why = remember(source, res) { whyText(res, source) }
        if (why != null) Text(
            text = why,
            style = NuvioTheme.textStyles.metadata,
            color = NuvioTheme.extendedColors.textSecondary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        val also = remember(info, res) { alsoText(res, info) }
        if (also != null) Text(
            text = also,
            style = NuvioTheme.textStyles.metadata,
            color = NuvioTheme.extendedColors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

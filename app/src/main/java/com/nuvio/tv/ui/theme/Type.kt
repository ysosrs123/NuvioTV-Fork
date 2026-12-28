package com.nuvio.tv.ui.theme

import androidx.compose.ui.text.font.FontStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Typography
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.AppFont
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance

/** One file holds every weight. [Font] alone names the weight but doesn't set it, and then each one is drawn the same. */
@OptIn(ExperimentalTextApi::class)
private fun variableFont(file: Int, weight: FontWeight, style: FontStyle = FontStyle.Normal): Font =
    Font(file, weight, style, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

val DMSansFamily = FontFamily(
    variableFont(R.font.dm_sans_variable, FontWeight.Normal),
    variableFont(R.font.dm_sans_variable, FontWeight.Medium),
    variableFont(R.font.dm_sans_variable, FontWeight.SemiBold),
    variableFont(R.font.dm_sans_variable, FontWeight.Bold)
)

val InterFamily = FontFamily(
    variableFont(R.font.inter_variable, FontWeight.Normal),
    variableFont(R.font.inter_variable, FontWeight.Medium),
    variableFont(R.font.inter_variable, FontWeight.SemiBold),
    variableFont(R.font.inter_variable, FontWeight.Bold)
)

val OpenSansFamily = FontFamily(
    variableFont(R.font.opensans_variable, FontWeight.Normal),
    variableFont(R.font.opensans_variable, FontWeight.Medium),
    variableFont(R.font.opensans_variable, FontWeight.SemiBold),
    variableFont(R.font.opensans_variable, FontWeight.Bold)
)

val AtkinsonHyperlegibleNextFamily = FontFamily(
    variableFont(R.font.atkinson_hyperlegible_next_variable, FontWeight.Normal),
    variableFont(R.font.atkinson_hyperlegible_next_variable, FontWeight.Medium),
    variableFont(R.font.atkinson_hyperlegible_next_variable, FontWeight.SemiBold),
    variableFont(R.font.atkinson_hyperlegible_next_variable, FontWeight.Bold),
    variableFont(R.font.atkinson_hyperlegible_next_italic, FontWeight.Normal, FontStyle.Italic),
    variableFont(R.font.atkinson_hyperlegible_next_italic, FontWeight.Medium, FontStyle.Italic),
    variableFont(R.font.atkinson_hyperlegible_next_italic, FontWeight.SemiBold, FontStyle.Italic),
    variableFont(R.font.atkinson_hyperlegible_next_italic, FontWeight.Bold, FontStyle.Italic)
)

val SourceSans3Family = FontFamily(
    variableFont(R.font.source_sans3_variable, FontWeight.Normal),
    variableFont(R.font.source_sans3_variable, FontWeight.Medium),
    variableFont(R.font.source_sans3_variable, FontWeight.SemiBold),
    variableFont(R.font.source_sans3_variable, FontWeight.Bold),
    variableFont(R.font.source_sans3_italic, FontWeight.Normal, FontStyle.Italic),
    variableFont(R.font.source_sans3_italic, FontWeight.Medium, FontStyle.Italic),
    variableFont(R.font.source_sans3_italic, FontWeight.SemiBold, FontStyle.Italic),
    variableFont(R.font.source_sans3_italic, FontWeight.Bold, FontStyle.Italic)
)

fun getFontFamily(appFont: AppFont): FontFamily = when (appFont) {
    AppFont.INTER -> InterFamily
    AppFont.DM_SANS -> DMSansFamily
    AppFont.OPEN_SANS -> OpenSansFamily
    AppFont.ATKINSON_HYPERLEGIBLE_NEXT -> AtkinsonHyperlegibleNextFamily
    AppFont.SOURCE_SANS_3 -> SourceSans3Family
}

@Immutable
data class NuvioTextStyleTokens(
    val display: TextStyle,
    val displayCompact: TextStyle,
    val headline: TextStyle,
    val sectionTitle: TextStyle,
    val cardTitle: TextStyle,
    val body: TextStyle,
    /** The story text on Home and the details page, sized so that its number of lines still fits. */
    val synopsis: TextStyle,
    val bodyCompact: TextStyle,
    val settingName: TextStyle,
    val rowTitle: TextStyle,
    val homeRowTitle: TextStyle,
    val metadata: TextStyle,
    val badge: TextStyle,
    val button: TextStyle,
    val tab: TextStyle,
    val nav: TextStyle,
    val playerControl: TextStyle
)

@OptIn(ExperimentalTvMaterial3Api::class)
fun buildNuvioTypography(fontFamily: FontFamily): Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 48.sp,
        lineHeight = 56.sp,
        letterSpacing = (-0.5).sp
    ),
    displayMedium = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 36.sp,
        lineHeight = 44.sp,
        letterSpacing = 0.sp
    ),
    displaySmall = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 36.sp,
        lineHeight = 44.sp,
        letterSpacing = 0.sp
    ),
    headlineLarge = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        letterSpacing = 0.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = 0.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = 0.sp
    ),
    titleLarge = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 20.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp
    ),
    titleMedium = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.15.sp
    ),
    titleSmall = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.25.sp
    ),
    bodySmall = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp
    ),
    labelLarge = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp
    ),
    labelSmall = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.5.sp
    )
)

private fun arcStyle(style: TextStyle, size: Int, line: Int, weight: FontWeight? = style.fontWeight): TextStyle =
    style.copy(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = 0.008.em)

/** A small size given by hand in a part both interfaces share: Nuvio Original's own, and its step in Arc. */
@Composable
@ReadOnlyComposable
fun smallText(size: TextUnit): TextUnit = when {
    LocalV2Appearance.current == null -> size
    LocalSmallerArcText.current -> if (size.value < 11f) 11.sp else size
    else -> arcSmallText(size)
}

/** The viewer chose Arc's smaller text. */
internal val LocalSmallerArcText = staticCompositionLocalOf { false }

internal fun arcSmallText(size: TextUnit): TextUnit = when {
    size.value < 12f -> 13.sp
    size.value < 14f -> 14.sp
    size.value < 16f -> 16.sp
    else -> size
}

/** Arc draws on a larger canvas than Nuvio Original, so the same number would come out a quarter smaller on the TV. */
@OptIn(ExperimentalTvMaterial3Api::class)
fun buildArcTypography(fontFamily: FontFamily): Typography = buildNuvioTypography(fontFamily).let {
    it.copy(
        displayMedium = arcStyle(it.displayMedium, 38, 46, FontWeight.SemiBold),
        headlineLarge = arcStyle(it.headlineLarge, 28, 36),
        headlineMedium = arcStyle(it.headlineMedium, 28, 36),
        headlineSmall = arcStyle(it.headlineSmall, 22, 29, FontWeight.SemiBold),
        titleLarge = arcStyle(it.titleLarge, 20, 26),
        titleMedium = arcStyle(it.titleMedium, 18, 25),
        titleSmall = arcStyle(it.titleSmall, 16, 22),
        bodyLarge = arcStyle(it.bodyLarge, 16, 22),
        bodyMedium = arcStyle(it.bodyMedium, 16, 22),
        bodySmall = arcStyle(it.bodySmall, 14, 19),
        labelLarge = arcStyle(it.labelLarge, 16, 22),
        labelMedium = arcStyle(it.labelMedium, 14, 19),
        labelSmall = arcStyle(it.labelSmall, 13, 17, FontWeight.SemiBold)
    )
}

/** Arc's smaller text: the sizes it had before they grew, never above its normal ones, with its own weights and spacing. */
@OptIn(ExperimentalTvMaterial3Api::class)
fun buildSmallerArcTypography(fontFamily: FontFamily): Typography = buildArcTypography(fontFamily).let {
    it.copy(
        displayMedium = arcStyle(it.displayMedium, 36, 44),
        headlineMedium = arcStyle(it.headlineMedium, 24, 32),
        titleMedium = arcStyle(it.titleMedium, 16, 24),
        titleSmall = arcStyle(it.titleSmall, 14, 20),
        bodyMedium = arcStyle(it.bodyMedium, 14, 20),
        bodySmall = arcStyle(it.bodySmall, 12, 16),
        labelLarge = arcStyle(it.labelLarge, 14, 20),
        labelMedium = arcStyle(it.labelMedium, 12, 16),
        labelSmall = arcStyle(it.labelSmall, 11, 15)
    )
}

@OptIn(ExperimentalTvMaterial3Api::class)
val NuvioTypography = buildNuvioTypography(InterFamily)

@OptIn(ExperimentalTvMaterial3Api::class)
fun buildNuvioTextStyles(typography: Typography, arc: Boolean, smaller: Boolean = false): NuvioTextStyleTokens = NuvioTextStyleTokens(
    display = typography.displayMedium,
    displayCompact = typography.displayMedium,
    headline = typography.headlineMedium,
    sectionTitle = if (arc && !smaller) typography.titleLarge else typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    cardTitle = typography.titleMedium,
    body = typography.bodyMedium,
    synopsis = if (arc && !smaller) arcStyle(typography.bodyMedium, 15, 21) else typography.bodyMedium,
    bodyCompact = typography.bodyMedium,
    settingName = if (arc) typography.titleMedium else typography.bodyLarge,
    rowTitle = if (arc) typography.titleLarge else typography.headlineMedium,
    homeRowTitle = if (arc && !smaller) typography.titleLarge else typography.titleMedium,
    metadata = typography.bodySmall,
    badge = if (arc) typography.labelSmall else typography.labelSmall.copy(
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.5.sp,
        letterSpacing = 0.8.sp
    ),
    button = if (arc) typography.labelLarge else typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    tab = if (arc) typography.titleSmall else typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    nav = typography.titleMedium,
    playerControl = typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
)

@OptIn(ExperimentalTvMaterial3Api::class)
val NuvioTextStyles = buildNuvioTextStyles(NuvioTypography, arc = false)

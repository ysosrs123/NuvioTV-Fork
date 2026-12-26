package com.nuvio.tv.ui.theme

import androidx.compose.ui.text.font.FontStyle
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Typography
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.AppFont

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
    val bodyCompact: TextStyle,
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

@OptIn(ExperimentalTvMaterial3Api::class)
val NuvioTypography = buildNuvioTypography(InterFamily)

@OptIn(ExperimentalTvMaterial3Api::class)
fun buildNuvioTextStyles(typography: Typography): NuvioTextStyleTokens = NuvioTextStyleTokens(
    display = typography.displayLarge,
    displayCompact = typography.displayMedium,
    headline = typography.headlineLarge,
    sectionTitle = typography.headlineMedium,
    cardTitle = typography.titleMedium,
    body = typography.bodyLarge,
    bodyCompact = typography.bodyMedium,
    metadata = typography.labelMedium,
    badge = typography.labelSmall.copy(
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp
    ),
    button = typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    tab = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    nav = typography.titleMedium,
    playerControl = typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
)

@OptIn(ExperimentalTvMaterial3Api::class)
val NuvioTextStyles = buildNuvioTextStyles(NuvioTypography)

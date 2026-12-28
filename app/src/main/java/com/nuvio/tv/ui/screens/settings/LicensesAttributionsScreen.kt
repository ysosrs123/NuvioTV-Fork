@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.RawRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.nuvio.tv.R
import com.nuvio.tv.core.cloud.PremiumizeCloudLibraryPosterUrl
import com.nuvio.tv.core.cloud.TorboxCloudLibraryPosterUrl
import com.nuvio.tv.core.cloud.cloudLibraryDisplayArtworkUrl
import com.nuvio.tv.ui.components.TVDB_NAME
import com.nuvio.tv.ui.components.TVDB_URL
import com.nuvio.tv.ui.components.WebLinkDialog
import com.nuvio.tv.ui.components.tvdbCreditShown
import com.nuvio.tv.ui.screens.player.speechsubs.SpeechRelease
import com.nuvio.tv.ui.util.rememberRawSvgPainter

private const val NuvioRepositoryUrl = "https://github.com/ysosrs123/NuvioTV-Fork"
private const val TmdbUrl = "https://www.themoviedb.org"
private const val TraktUrl = "https://trakt.tv"
private const val TvMazeUrl = "https://www.tvmaze.com"
private const val JustWatchUrl = "https://www.justwatch.com"
private const val JUSTWATCH_NAME = "JustWatch"
private const val SimklUrl = "https://simkl.com"
private const val PremiumizeUrl = "https://www.premiumize.me"
private const val TorboxUrl = "https://torbox.app"
private const val MdbListUrl = "https://mdblist.com"
private const val WeTrakrUrl = "https://wetrakr.com"
private const val IntroDbUrl = "https://introdb.app/"
private const val ImdbDatasetsUrl = "https://developer.imdb.com/non-commercial-datasets/"
private const val JellyfinUrl = "https://jellyfin.org"
private const val SeaDexUrl = "https://seadex.moe"
private const val TrashGuidesUrl = "https://github.com/TRaSH-Guides/Guides"
private const val ApacheLicenseUrl = "https://www.apache.org/licenses/LICENSE-2.0"
private const val SherpaOnnxUrl = "https://github.com/k2-fsa/sherpa-onnx"
private const val ParakeetUrl = "https://huggingface.co/nvidia/parakeet-tdt-0.6b-v2"
private const val HazeLicenseUrl = "https://github.com/chrisbanes/haze/blob/1.7.2/LICENSE"
private const val LibMpvAndroidUrl = "https://github.com/jarnedemeulemeester/libmpv-android"
private const val CertificateIssuersUrl = "https://curl.se/docs/caextract.html"
private const val LibDoviUrl = "https://github.com/quietvoid/dovi_tool"
private const val FfmpegUrl = "https://ffmpeg.org/legal.html"
private const val Dav1dUrl = "https://code.videolan.org/videolan/dav1d"
private const val KodiUrl = "https://github.com/xbmc/xbmc"

private sealed interface LicenseLogo {
    data class Drawable(@param:DrawableRes val resId: Int) : LicenseLogo
    data class Raw(@param:RawRes val resId: Int) : LicenseLogo
    data class Url(val url: String) : LicenseLogo
}

private data class LicenseAttributionItem(
    val title: String,
    val body: String,
    val url: String,
    val logo: LicenseLogo? = null
)

@Composable
fun LicensesAttributionsScreen(
    onBackPress: () -> Unit
) {
    BackHandler { onBackPress() }

    val firstFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { firstFocusRequester.requestFocus() }
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = NuvioTheme.spacing.xxxl, vertical = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(36.dp)
    ) {
        LicensesAttributionsBrandPanel(
            modifier = Modifier
                .weight(0.42f)
                .fillMaxHeight()
        )

        LicensesAttributionsDetailsPanel(
            firstFocusRequester = firstFocusRequester,
            modifier = Modifier
                .weight(0.58f)
                .fillMaxHeight()
        )
    }
}

@Composable
private fun LicensesAttributionsBrandPanel(
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(R.string.licenses_attributions_title),
            style = MaterialTheme.typography.headlineLarge,
            color = NuvioTheme.colors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(NuvioTheme.spacing.md))
        Text(
            text = stringResource(R.string.licenses_attributions_subtitle),
            style = MaterialTheme.typography.bodyLarge,
            color = NuvioTheme.colors.TextSecondary
        )
    }
}

@Composable
private fun LicensesAttributionsDetailsPanel(
    firstFocusRequester: FocusRequester,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .border(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
            .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
            .padding(20.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
            ) {
                AttributionSection(
                    title = stringResource(R.string.licenses_attributions_section_app)
                ) {
                    AttributionDetailRow(
                        item = appLicenseItem(),
                        modifier = Modifier.focusRequester(firstFocusRequester)
                    )
                    AttributionDetailRow(item = sourcesNoticeItem())
                }

                AttributionSection(
                    title = stringResource(R.string.licenses_attributions_section_data)
                ) {
                    dataAttributionItems().forEach { item ->
                        AttributionDetailRow(item = item)
                    }
                }

                AttributionSection(
                    title = stringResource(R.string.licenses_attributions_section_playback)
                ) {
                    playbackLicenseItems().forEach { item ->
                        AttributionDetailRow(item = item)
                    }
                }

                AttributionSection(
                    title = stringResource(R.string.licenses_attributions_section_ui)
                ) {
                    AttributionDetailRow(
                        item = LicenseAttributionItem(
                            title = stringResource(R.string.licenses_attributions_haze_title),
                            body = stringResource(R.string.licenses_attributions_haze_body),
                            url = HazeLicenseUrl
                        )
                    )
                    AttributionDetailRow(
                        item = LicenseAttributionItem(
                            title = stringResource(R.string.licenses_attributions_avatars_title),
                            body = stringResource(R.string.licenses_attributions_avatars_body),
                            url = "https://www.dicebear.com/licenses/"
                        )
                    )
                    AttributionDetailRow(
                        item = LicenseAttributionItem(
                            title = stringResource(R.string.licenses_attributions_subtitle_fonts_title),
                            body = stringResource(R.string.licenses_attributions_subtitle_fonts_body),
                            url = "https://openfontlicense.org"
                        )
                    )
                    AttributionDetailRow(
                        item = LicenseAttributionItem(
                            title = stringResource(R.string.licenses_attributions_droid_fallback_title),
                            body = stringResource(R.string.licenses_attributions_droid_fallback_body),
                            url = "https://www.apache.org/licenses/LICENSE-2.0"
                        )
                    )
                }
            }
            SettingsVerticalScrollIndicators(state = scrollState)
        }
    }
}

@Composable
private fun AttributionSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = NuvioTheme.colors.TextSecondary,
            fontWeight = FontWeight.Bold
        )
        content()
    }
}

@Composable
private fun AttributionDetailRow(
    item: LicenseAttributionItem,
    modifier: Modifier = Modifier
) {
    var linkShown by remember { mutableStateOf(false) }
    if (linkShown) WebLinkDialog(title = item.title, url = item.url, onDismiss = { linkShown = false })

    Card(
        onClick = { linkShown = true },
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp),
        colors = CardDefaults.colors(
            containerColor = NuvioTheme.colors.Background,
            focusedContainerColor = NuvioTheme.colors.Background
        ),
        border = CardDefaults.border(
            focusedBorder = Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = RoundedCornerShape(SettingsSecondaryCardRadius)
            )
        ),
        shape = CardDefaults.shape(RoundedCornerShape(SettingsSecondaryCardRadius)),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.Top
        ) {
            item.logo?.let { logo ->
                AttributionLogo(logo = logo)
                Spacer(modifier = Modifier.width(14.dp))
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = NuvioTheme.colors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.body,
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary
                )
                Text(
                    text = item.url,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
            Icon(
                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                contentDescription = null,
                tint = NuvioTheme.colors.TextTertiary,
                modifier = Modifier
                    .padding(top = NuvioTheme.spacing.xxs)
                    .size(18.dp)
            )
        }
    }
}

@Composable
private fun AttributionLogo(
    logo: LicenseLogo
) {
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(RoundedCornerShape(NuvioTheme.radii.md))
            .background(Color(0xFF24272E)),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = when (logo) {
                is LicenseLogo.Drawable -> painterResource(id = logo.resId)
                is LicenseLogo.Raw -> rememberRawSvgPainter(rawIconRes = logo.resId, targetSize = NuvioTheme.spacing.xxxl)
                is LicenseLogo.Url -> rememberUrlSvgPainter(url = logo.url)
            },
            contentDescription = null,
            modifier = Modifier.size(38.dp),
            contentScale = ContentScale.Fit
        )
    }
}

@Composable
private fun rememberUrlSvgPainter(url: String): Painter {
    val context = LocalContext.current
    val density = LocalDensity.current
    val sizePx = with(density) { NuvioTheme.spacing.xxxl.roundToPx() }
    val request = remember(url, context, sizePx) {
        ImageRequest.Builder(context)
            .data(url)
            .size(sizePx)
            .crossfade(false)
            .build()
    }
    return rememberAsyncImagePainter(model = request)
}

@Composable
private fun appLicenseItem() = LicenseAttributionItem(
    title = stringResource(R.string.licenses_attributions_nuvio_title),
    body = stringResource(R.string.licenses_attributions_nuvio_body),
    url = NuvioRepositoryUrl
)

@Composable
private fun sourcesNoticeItem() = LicenseAttributionItem(
    title = stringResource(R.string.licenses_attributions_sources_title),
    body = stringResource(R.string.licenses_attributions_sources_body),
    url = "$NuvioRepositoryUrl#disclaimer"
)

@Composable
private fun dataAttributionItems() = listOfNotNull(
    if (com.nuvio.tv.domain.model.ScoutFeature.available) LicenseAttributionItem(
        title = stringResource(R.string.scout_licence_icon_title),
        body = stringResource(R.string.scout_licence_icon_body),
        url = ApacheLicenseUrl
    ) else null,
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_tmdb_title),
        body = stringResource(R.string.licenses_attributions_tmdb_body),
        url = TmdbUrl,
        logo = LicenseLogo.Drawable(R.drawable.rating_tmdb)
    ),
    LicenseAttributionItem(
        title = JUSTWATCH_NAME,
        body = stringResource(R.string.licenses_attributions_justwatch_body),
        url = JustWatchUrl
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_trakt_title),
        body = stringResource(R.string.licenses_attributions_trakt_body) + "\n" + stringResource(R.string.licenses_attributions_trakt_notice),
        url = TraktUrl,
        logo = LicenseLogo.Raw(R.raw.trakt_tv_favicon)
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_tvmaze_title),
        body = stringResource(R.string.calendar_credit),
        url = TvMazeUrl
    ),
    if (tvdbCreditShown) {
        LicenseAttributionItem(
            title = TVDB_NAME,
            body = stringResource(R.string.tvdb_metadata_credit, TVDB_NAME),
            url = TVDB_URL,
            logo = LicenseLogo.Drawable(R.drawable.tvdb_logo)
        )
    } else {
        null
    },
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_simkl_title),
        body = stringResource(R.string.licenses_attributions_simkl_body),
        url = SimklUrl,
        logo = LicenseLogo.Raw(R.raw.simkl_tv_glyph)
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_premiumize_title),
        body = stringResource(R.string.licenses_attributions_premiumize_body),
        url = PremiumizeUrl,
        logo = LicenseLogo.Url(PremiumizeCloudLibraryPosterUrl)
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_torbox_title),
        body = stringResource(R.string.licenses_attributions_torbox_body),
        url = TorboxUrl,
        logo = cloudLibraryDisplayArtworkUrl(TorboxCloudLibraryPosterUrl)?.let(LicenseLogo::Url)
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_mdblist_title),
        body = stringResource(R.string.licenses_attributions_mdblist_body),
        url = MdbListUrl,
        logo = LicenseLogo.Raw(R.raw.mdblist_logo)
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.wetrakr_name),
        body = stringResource(R.string.licenses_attributions_wetrakr_body),
        url = WeTrakrUrl,
        logo = LicenseLogo.Raw(R.raw.wetrakr_icon)
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_introdb_title),
        body = stringResource(R.string.licenses_attributions_introdb_body),
        url = IntroDbUrl,
        logo = LicenseLogo.Drawable(R.drawable.introdb_favicon)
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_imdb_title),
        body = stringResource(R.string.licenses_attributions_imdb_body),
        url = ImdbDatasetsUrl
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_media_servers_title),
        body = stringResource(R.string.licenses_attributions_media_servers_body),
        url = JellyfinUrl
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_trash_title),
        body = stringResource(R.string.licenses_attributions_trash_body),
        url = TrashGuidesUrl
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_seadex_title),
        body = stringResource(R.string.licenses_attributions_seadex_body),
        url = SeaDexUrl
    )
)

@Composable
private fun playbackLicenseItems() = listOfNotNull(
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_exoplayer_title),
        body = stringResource(R.string.licenses_attributions_exoplayer_body),
        url = ApacheLicenseUrl
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_libmpv_title),
        body = stringResource(R.string.licenses_attributions_libmpv_body),
        url = LibMpvAndroidUrl
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_issuers_title),
        body = stringResource(R.string.licenses_attributions_issuers_body),
        url = CertificateIssuersUrl
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_libdovi_title),
        body = stringResource(R.string.licenses_attributions_libdovi_body),
        url = LibDoviUrl
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_ffmpeg_title),
        body = stringResource(R.string.licenses_attributions_ffmpeg_body),
        url = FfmpegUrl
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_dav1d_title),
        body = stringResource(R.string.licenses_attributions_dav1d_body) + "\n\n" +
            stringResource(R.string.licenses_attributions_dav1d_notice),
        url = Dav1dUrl
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_cpu_features_title),
        body = stringResource(R.string.licenses_attributions_cpu_features_body) + "\n\n" +
            stringResource(R.string.licenses_attributions_cpu_features_notice),
        url = ApacheLicenseUrl
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_kodi_title),
        body = stringResource(R.string.licenses_attributions_kodi_body),
        url = KodiUrl
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_audio_sync_title),
        body = stringResource(R.string.licenses_attributions_audio_sync_body),
        url = SherpaOnnxUrl
    ),
    LicenseAttributionItem(
        title = stringResource(R.string.licenses_attributions_speech_subs_title),
        body = stringResource(R.string.licenses_attributions_speech_subs_body),
        url = ParakeetUrl
    ).takeIf { SpeechRelease.available }
)

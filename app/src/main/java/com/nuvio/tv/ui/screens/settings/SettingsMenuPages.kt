package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * The menu entry a page belongs to. Pages of the menu are their own entry; the others open from a row on their
 * entry's page and Back returns to that row. Essential keeps the menu it had.
 */
internal fun SettingsCategory.menuEntry(section: IntegrationSettingsSection?, isEssentialMode: Boolean): SettingsCategory =
    if (isEssentialMode) this else when (this) {
        SettingsCategory.MY_ACCOUNT, SettingsCategory.PROFILES, SettingsCategory.BACKUP -> SettingsCategory.ACCOUNT
        SettingsCategory.SOURCE_CHOICE, SettingsCategory.TORRENTS, SettingsCategory.SOURCE_CARDS -> SettingsCategory.CONTENT_DISCOVERY
        SettingsCategory.INTEGRATION -> when (section) {
            IntegrationSettingsSection.Tmdb, IntegrationSettingsSection.MdbList -> SettingsCategory.TRACKING
            IntegrationSettingsSection.AnimeSkip -> SettingsCategory.PLAYBACK
            else -> SettingsCategory.CONTENT_DISCOVERY
        }
        SettingsCategory.ADVANCED, SettingsCategory.REPORT, SettingsCategory.ABOUT -> SettingsCategory.HELP
        else -> this
    }

/** The page a search result is on. The search list names the pages by what they hold, which is older than this menu. */
internal fun SettingsSearchEntry.page(isEssentialMode: Boolean): SettingsCategory = when {
    isEssentialMode -> category
    qualityRules -> SettingsCategory.SOURCE_CHOICE
    category == SettingsCategory.ACCOUNT -> SettingsCategory.MY_ACCOUNT
    playback == PlaybackSection.STREAM_SELECTION -> SettingsCategory.SOURCE_CHOICE
    playback == PlaybackSection.P2P -> SettingsCategory.TORRENTS
    playback == PlaybackSection.AUDIO -> SettingsCategory.SOUND
    playback == PlaybackSection.SUBTITLES -> SettingsCategory.SUBTITLES
    playback == PlaybackSection.VIDEO -> SettingsCategory.PICTURE
    layout == LayoutSection.STREAMS -> SettingsCategory.SOURCE_CARDS
    title == R.string.addon_reorder_title || title == R.string.collections_card_title -> SettingsCategory.LAYOUT
    title == R.string.party_title -> SettingsCategory.PLAYBACK
    title == R.string.mdblist_title -> SettingsCategory.INTEGRATION
    category == SettingsCategory.INTEGRATION && integration == null -> when {
        title == R.string.debrid_title || title == R.string.usenet_title -> SettingsCategory.CONTENT_DISCOVERY
        literalTitle == "Anime-Skip" -> SettingsCategory.PLAYBACK
        else -> SettingsCategory.TRACKING
    }
    else -> category
}

/** The page inside Integrations a result opens. MDBList's own name stands on the tracker's row too, so its ratings open their page. */
internal fun SettingsSearchEntry.pageSection(isEssentialMode: Boolean): IntegrationSettingsSection? =
    integration ?: IntegrationSettingsSection.MdbList.takeIf { !isEssentialMode && title == R.string.mdblist_title }

/** The row a result lights up. MDBList's name is not a row on its ratings page, so that result lights up the first one. */
internal fun SettingsSearchEntry.rowTitle(isEssentialMode: Boolean): Int =
    if (!isEssentialMode && title == R.string.mdblist_title) R.string.mdblist_enable_title else title

/** Which way a page slides in: along the menu, and into or out of a page that opens from a row. */
internal fun slidesForward(from: SettingsCategory, to: SettingsCategory, order: List<SettingsCategory>, entry: (SettingsCategory) -> SettingsCategory): Boolean {
    val a = order.indexOf(entry(from))
    val b = order.indexOf(entry(to))
    return if (a == b) to != entry(to) else b > a
}

/** A row that leaves Settings; the highlight returns to it. */
internal enum class LeavingRow { COLLECTIONS, WATCH_PARTY }

internal val PLAYBACK_PAGE = listOf(
    PlaybackSection.PLAYER, PlaybackSection.UP_NEXT, PlaybackSection.SKIP_SEGMENTS, PlaybackSection.PLAYER_INTERFACE,
    PlaybackSection.REMOTE_BUTTONS, PlaybackSection.BUFFER_NETWORK
)

internal val SOUND_PAGE = listOf(PlaybackSection.AUDIO)
internal val SUBTITLES_PAGE = listOf(PlaybackSection.SUBTITLES)
internal val PICTURE_PAGE = listOf(PlaybackSection.VIDEO)
internal val TORRENTS_PAGE = listOf(PlaybackSection.P2P)
internal val SOURCE_CHOICE_PAGE = listOf(PlaybackSection.STREAM_SELECTION)
internal val SOURCE_CARDS_PAGE = listOf(LayoutSection.STREAMS)
internal val HOME_PAGE = LayoutSection.entries - LayoutSection.STREAMS

/** The page and the section last opened from a row, so Back can return to that row. */
internal data class OpenedPage(val category: SettingsCategory, val section: IntegrationSettingsSection? = null)

/** A row that opens a page. [opens] is null for one that leaves Settings. */
internal data class SettingsLink(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val opens: OpenedPage? = null,
    val value: String? = null,
    val onClick: () -> Unit
)

@Composable
internal fun SettingsLinkRows(links: List<SettingsLink>, entry: FocusRequester?, entryLink: SettingsLink?) {
    links.forEach { link ->
        SettingsActionRow(
            title = link.title,
            subtitle = link.subtitle,
            value = link.value,
            leadingIcon = link.icon,
            onClick = link.onClick,
            modifier = if (entry != null && link == entryLink) Modifier.focusRequester(entry) else Modifier
        )
    }
}

/** A menu entry whose page is a short list of ways on. The highlight lands on the row it came back from, or the first. */
@Composable
internal fun SettingsLinksPage(
    title: String,
    subtitle: String,
    groups: List<Pair<String?, List<SettingsLink>>>,
    initialFocusRequester: FocusRequester?,
    returnTo: OpenedPage?,
    note: String? = null
) {
    val links = groups.flatMap { it.second }
    val entry = links.firstOrNull { returnTo != null && it.opens == returnTo } ?: links.firstOrNull()
    val scroll = rememberScrollState()
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            SettingsDetailHeader(title = title, subtitle = subtitle)
            groups.filter { it.second.isNotEmpty() }.forEach { (name, rows) ->
                SettingsGroupCard(modifier = Modifier.fillMaxWidth(), title = name) {
                    SettingsLinkRows(rows, initialFocusRequester, entry)
                }
            }
            if (note != null) SettingsNote(text = note)
        }
        SettingsVerticalScrollIndicators(state = scroll)
    }
}

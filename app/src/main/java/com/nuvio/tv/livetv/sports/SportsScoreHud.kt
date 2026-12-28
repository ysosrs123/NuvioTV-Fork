package com.nuvio.tv.livetv.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.EntryPointAccessors

internal class SportsHudScores(val games: List<SportsEvent>, val hideScores: Boolean) {
    fun indexOf(id: String?) = games.indexOfFirst { it.id == id }.coerceAtLeast(0)
}

internal fun sportsHudScores(
    picked: SportsEvent?, matched: SportsEvent?, listings: List<SportsEvent>,
    follows: SportsFollows, settings: SportsSettings, now: Long
): SportsHudScores? {
    val exact = picked?.let { choice ->
        val fixture = choice.espnId?.let { id -> listings.firstOrNull { it.espnId == id && it.source != EventSource.GUIDE } }
        val latest = fixture ?: listings.firstOrNull { it.id == choice.id }
        val ev = if (latest?.source == EventSource.GUIDE && latest.sides.isEmpty() && choice.sides.isNotEmpty()) choice else latest ?: choice
        when {
            ev.source == EventSource.GUIDE -> SportsEventListings.guideAiring(ev, now)
            now >= endEstimate(ev) && (latest == null || latest.state == GameState.POST) -> null
            else -> SportsEventListings.currentStatus(ev, now)
        }
    }
    val primary = exact ?: matched?.let {
        if (it.source == EventSource.GUIDE) SportsEventListings.guideAiring(it, now)
        else SportsEventListings.currentStatus(it, now)
    } ?: return null
    val sport = SportsCatalog.league(primary.leagueId)?.sport
    val mine = followsForPage(follows)
    val others = listings.asSequence().filter { it.id != primary.id && it.source != EventSource.GUIDE &&
        it.leagueId !in settings.hiddenLeagues && (it.state == GameState.LIVE || it.isPausedOngoingCricket(now)) }
        .distinctBy { it.id }.mapNotNull { SportsEventListings.currentStatus(it, now) }
        .filter { it.state == GameState.LIVE || it.isPausedOngoingCricket(now) }
        .map { ev ->
            val sameSport = sport != null && SportsCatalog.league(ev.leagueId)?.sport == sport
            val priority = (if (sameSport) 0 else 2) + (if (mine(ev)) 0 else 1)
            priority to ev
        }.sortedWith(compareBy<Pair<Int, SportsEvent>> { it.first }.thenByDescending { it.second.startMs }.thenBy { it.second.id })
        .map { it.second }.toList()
    return SportsHudScores(listOf(primary) + others, settings.hideScores)
}

@Composable
internal fun rememberSportsHudScores(channelKey: String, picked: SportsEvent?, now: Long): SportsHudScores? {
    val context = LocalContext.current
    val repo = remember(context) {
        runCatching { EntryPointAccessors.fromApplication(context.applicationContext, SportsEntryPoint::class.java).sportsRepository() }.getOrNull()
    } ?: return null
    val settings by repo.settings.collectAsStateWithLifecycle()
    if (!settings.showInSidebar || !settings.scoreOnInfoBar) return null
    val matched by SportsLive.cardByChannel.collectAsStateWithLifecycle()
    val current = matched[channelKey]
    if (picked == null && current == null) return null
    val listings by repo.events.collectAsStateWithLifecycle()
    val follows by repo.follows.collectAsStateWithLifecycle()
    return remember(picked, current, listings, follows, settings, now) {
        sportsHudScores(picked, current, listings, follows, settings, now)
    }
}

/** The player keeps remote focus on its root and highlights one HUD control at a time. */
internal class SportsScoreHudFocus {
    var gameId by mutableStateOf<String?>(null)
        private set

    fun clear() { gameId = null }

    fun enter(scores: SportsHudScores?): Boolean {
        if (scores == null || scores.games.size < 2) return false
        gameId = scores.games.first().id
        return true
    }

    fun handle(event: KeyEvent, scores: SportsHudScores?): Boolean {
        val selected = gameId ?: return false
        if (scores == null || scores.games.size < 2) { clear(); return false }
        val remoteKey = event.key
        when (remoteKey) {
            Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown,
            Key.Back, Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> Unit
            else -> return false
        }
        if (event.type == KeyEventType.KeyDown) {
            when (remoteKey) {
                Key.DirectionDown, Key.Back -> clear()
                Key.DirectionLeft, Key.DirectionRight -> {
                    val step = if (remoteKey == Key.DirectionRight) 1 else -1
                    val next = (scores.indexOf(selected) + step).coerceIn(scores.games.indices)
                    gameId = scores.games[next].id
                }
                else -> Unit
            }
        }
        return true
    }
}

@Composable
internal fun SportsScoreHud(scores: SportsHudScores, focus: SportsScoreHudFocus, use24h: Boolean, modifier: Modifier = Modifier) {
    val focused = focus.gameId != null
    val index = scores.indexOf(focus.gameId)
    val ev = scores.games[index]
    val league = SportsCatalog.league(ev.leagueId)
    val sides = ev.ordered(league?.sport ?: Sport.OTHER)
    val status = when {
        ev.awaitingUpdate -> "Updating…"
        ev.source == EventSource.GUIDE && ev.state == GameState.LIVE -> ev.liveLabel
        !scores.hideScores && ev.state == GameState.LIVE && !ev.status.isNullOrBlank() -> ev.status
        else -> cornerStatus(ev, use24h, scores.hideScores)
    }
    Column(modifier.width(270.dp).sportsFrame(focused, accent = NuvioTheme.colors.Secondary, radius = 9.dp,
        background = Color(0xF1141720))) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LiveText(status, modifier = Modifier.weight(1f), maxLines = 1, size = 10.sp, weight = FontWeight.Bold)
            if (scores.games.size > 1) {
                LiveText(if (focused) "‹  ${index + 1} / ${scores.games.size}  ›" else "↑ Scores",
                    size = 10.sp, weight = FontWeight.SemiBold, color = Color(0xFFD2DAEA))
            }
        }
        key(ev.id) {
            if (sides.size == 2) {
                for (side in sides) {
                    TeamBand(side, ev.hasScore && !scores.hideScores, dim = false, followed = false,
                        modifier = Modifier.height(33.dp), logo = 18.dp, name = 12.sp, score = 17.sp, extra = null)
                }
            } else {
                val look = eventLook(ev, league)
                LiveText(look.headline, modifier = Modifier.fillMaxWidth().background(bandColor(look.color))
                    .padding(horizontal = 9.dp, vertical = 8.dp), color = look.text, maxLines = 2,
                    size = 13.sp, weight = FontWeight.Bold)
            }
        }
    }
}

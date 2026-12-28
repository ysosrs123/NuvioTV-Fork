package com.nuvio.tv.livetv.sports

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.delay

@EntryPoint
@InstallIn(SingletonComponent::class)
interface SportsEntryPoint {
    fun sportsRepository(): SportsRepository
    fun sportsPlayback(): com.nuvio.tv.livetv.player.LiveTvPlaybackController
    fun sportsLivePrefs(): com.nuvio.tv.livetv.data.LiveTvPreferences
}

/** Opens Live TV full screen on whatever it's now playing (or about to replay). */
fun openLiveTvFullscreen(navController: NavController) {
    navController.navigate(Screen.LiveTv.route) {
        popUpTo(navController.graph.startDestinationId) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
    com.nuvio.tv.livetv.ui.LiveTvFullscreen.request()
}

private const val REMINDER_INTERVAL_MS = 15_000L

internal fun firstSportsReminderWait(hostOpenedAt: Long, now: Long): Long =
    (REMINDER_INTERVAL_MS - (now - hostOpenedAt)).coerceIn(0L, REMINDER_INTERVAL_MS)

/**
 * Sports, wherever you are in the app: starts the background updates, "starting soon"
 * reminders for your teams and the games you picked, and scoring alerts in the corner.
 */
@Composable
fun SportsHost(navController: NavController) {
    val hostOpenedAt = remember { android.os.SystemClock.elapsedRealtime() }
    val startup = com.nuvio.tv.ui.components.LocalStartupLoadingState.current
    val destination by navController.currentBackStackEntryAsState()
    val route = destination?.destination?.route
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(route, startup?.complete) {
        if (startup == null || startup.complete || (route != null && route != Screen.Home.route)) {
            androidx.compose.runtime.withFrameNanos { }
            settled = true
        }
    }
    if (!settled) return
    val context = LocalContext.current
    val entry = remember {
        runCatching { EntryPointAccessors.fromApplication(context.applicationContext, SportsEntryPoint::class.java) }.getOrNull()
    } ?: return
    val repo = remember { entry.sportsRepository() }
    LaunchedEffect(Unit) { repo.start() }
    // Only update while the app is in front (TV boxes keep apps alive in the background for days).
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_START -> repo.setForeground(true)
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> repo.setForeground(false)
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val settings by repo.settings.collectAsState()
    if (!settings.showInSidebar) return

    // ---- reminders
    var due by remember { mutableStateOf<Pair<SportsEvent, String>?>(null) }
    // Switch automatically: the game and channel to switch to, and the countdown showing.
    var armed by remember { mutableStateOf<Pair<SportsEvent, ChannelMatch>?>(null) }
    var countdown by remember { mutableStateOf<Pair<SportsEvent, ChannelMatch>?>(null) }
    fun switchNow(ev: SportsEvent, m: ChannelMatch) {
        armed = null; countdown = null; due = null
        repo.dropReminder(ev.id)
        entry.sportsPlayback().play(m.channel)
        openLiveTvFullscreen(navController)
    }
    // A minute before the start: ten seconds' warning (Cancel stops it), then the switch.
    LaunchedEffect(armed) {
        val (ev, m) = armed ?: return@LaunchedEffect
        val at = maxOf(ev.startMs - 60_000L, System.currentTimeMillis() + 10_000L)
        delay((at - 10_000L - System.currentTimeMillis()).coerceAtLeast(0L))
        if (armed?.first?.id != ev.id) return@LaunchedEffect
        due = null
        countdown = ev to m
    }
    val shown = remember { HashSet<String>() }
    LaunchedEffect(Unit) {
        var firstCheck = true
        while (true) {
            val wait = if (firstCheck) firstSportsReminderWait(hostOpenedAt, android.os.SystemClock.elapsedRealtime())
                else REMINDER_INTERVAL_MS
            delay(wait)
            firstCheck = false
            if (due != null) continue
            val s = repo.settings.value
            val f = repo.follows.value
            val now = System.currentTimeMillis()
            val lead = s.remindMinutes.coerceAtLeast(0) * 60_000L
            val events = repo.events.value
            val alreadyShown = shown.toSet()
            val next = kotlinx.coroutines.withContext(com.nuvio.tv.livetv.data.BackgroundWork.quiet) {
                nextSportsReminder(events, f, s, alreadyShown, now, lead)
            }
            if (next != null) {
                shown += next.id
                // Switches by itself (this game's choice, or the setting) to a channel we're sure of.
                val best = repo.bestChannel(next.id)?.takeIf { it.sure }
                if (best != null && repo.switchesFor(next)) armed = next to best
                val mins = ((next.startMs - now) / 60_000L).toInt()
                due = next to when {
                    mins <= 0 -> "Starting now"
                    mins == 1 -> "Starting in a minute"
                    else -> "Starting in $mins minutes"
                }
            }
            runCatching {
                if (f.reminders.any { it.startMs < now - 3 * 60 * 60_000L }) {
                    repo.updateFollows { it.copy(reminders = it.reminders.filter { r -> r.startMs >= now - 3 * 60 * 60_000L }) }
                }
            }
        }
    }
    countdown?.let { (ev, m) ->
        SwitchCountdown(
            ev = ev, match = m,
            onSwitch = { switchNow(ev, m) },
            onCancel = { armed = null; countdown = null; repo.dropReminder(ev.id) }
        )
    }
    due?.let { (ev, heading) ->
        val switching = armed?.takeIf { it.first.id == ev.id }
        ReminderDialog(
            ev = ev,
            heading = heading,
            best = repo.bestChannel(ev.id),
            switchingTo = switching?.second,
            switchAt = switching?.let { maxOf(ev.startMs - 60_000L, System.currentTimeMillis() + 10_000L) },
            onDontSwitch = { armed = null },
            onWatch = { m -> switchNow(ev, m) },
            onOpen = {
                due = null
                armed = null
                repo.dropReminder(ev.id)
                SportsLaunch.openEvent(ev.id)
                navController.navigate(Screen.Sports.route) {
                    popUpTo(navController.graph.startDestinationId) { saveState = true }
                    launchSingleTop = true
                }
            },
            onDismiss = {
                due = null
                // Still switching (closing the message doesn't cancel that): keep the reminder until then.
                if (armed?.first?.id != ev.id) repo.dropReminder(ev.id)
            }
        )
    }

    // ---- scoring alerts (never take the highlight: just a card in the corner for a few seconds)
    val alert by SportsLive.alerts.collectAsState()
    LaunchedEffect(alert) {
        val a = alert ?: return@LaunchedEffect
        delay(7_000)
        if (SportsLive.alerts.value == a) SportsLive.alerts.value = null
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
        AnimatedVisibility(
            visible = alert != null && !settings.hideScores,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut()
        ) {
            alert?.let { ScoringAlertCard(it) }
        }
    }
}

@Composable
private fun ReminderDialog(
    ev: SportsEvent,
    heading: String,
    best: ChannelMatch?,
    switchingTo: ChannelMatch? = null,
    switchAt: Long? = null,
    onDontSwitch: () -> Unit = {},
    onWatch: (ChannelMatch) -> Unit,
    onOpen: () -> Unit,
    onDismiss: () -> Unit
) {
    val first = remember(ev.id) { FocusRequester() }
    LaunchedEffect(ev.id) { delay(120_000); onDismiss() }
    val use24h = android.text.format.DateFormat.is24HourFormat(LocalContext.current)
    SportsDialog(onDismiss = onDismiss, width = 480.dp, header = { GameHeaderBands(ev, hideScores = true) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SportsBadge(heading.uppercase(), NuvioTheme.colors.Secondary, NuvioTheme.colors.OnSecondary)
            Spacer(Modifier.width(8.dp))
            LiveText(
                listOfNotNull(SportsCatalog.league(ev.leagueId)?.name, best?.channel?.name ?: ev.broadcasts.firstOrNull()).joinToString(" · "),
                color = SportsLook.Dim, size = 12.sp
            )
        }
        if (switchingTo != null && switchAt != null) {
            Spacer(Modifier.height(6.dp))
            LiveText(
                "Switches to ${switchingTo.channel.name} by itself at ${com.nuvio.tv.livetv.ui.formatClock(switchAt, use24h)}.",
                color = Color.White, size = 13.sp
            )
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (best != null) SportsMenuRow("Watch on ${best.channel.name}" + if (switchingTo != null) " now" else "", Modifier.focusRequester(first)) { onWatch(best) }
            if (switchingTo != null) SportsMenuRow("Don't switch to it") { onDontSwitch(); onDismiss() }
            SportsMenuRow("Open in Sports", if (best == null) Modifier.focusRequester(first) else Modifier) { onOpen() }
            SportsMenuRow(if (switchingTo != null) "Close (it still switches)" else "Dismiss") { onDismiss() }
        }
    }
    LaunchedEffect(ev.id) { delay(80); runCatching { first.requestFocus() } }
}

/** Ten seconds before switching to the game: Switch now, or Cancel. */
@Composable
private fun SwitchCountdown(ev: SportsEvent, match: ChannelMatch, onSwitch: () -> Unit, onCancel: () -> Unit) {
    var left by remember(ev.id) { mutableStateOf(10) }
    val first = remember(ev.id) { FocusRequester() }
    LaunchedEffect(ev.id) {
        while (left > 0) { delay(1_000); left-- }
        onSwitch()
    }
    SportsDialog(onDismiss = onCancel, width = 480.dp, header = { GameHeaderBands(ev, hideScores = true) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SportsBadge("SWITCHING IN $left", NuvioTheme.colors.Secondary, NuvioTheme.colors.OnSecondary)
            Spacer(Modifier.width(8.dp))
            LiveText(match.channel.name, color = SportsLook.Dim, size = 12.sp)
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SportsMenuRow("Switch now", Modifier.focusRequester(first)) { onSwitch() }
            SportsMenuRow("Cancel") { onCancel() }
        }
    }
    LaunchedEffect(ev.id) { delay(80); runCatching { first.requestFocus() } }
}

/** "Bears score!": the game's two bands with the new score, in the corner for a few seconds. */
@Composable
private fun ScoringAlertCard(a: SportsAlert) {
    val ev = a.event
    val sides = ev.ordered(a.league.sport)
    Column(
        Modifier
            .padding(top = 28.dp, end = 32.dp)
            .width(300.dp)
            .sportsFrame(focused = false, playing = true, accent = SportsLook.Flash)
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            SportsBadge("${a.team.name.uppercase()} SCORE!", SportsLook.Flash, SportsLook.Ink)
            Spacer(Modifier.weight(1f))
            ev.status?.let { LiveText(it, color = Color.White, size = 11.sp, weight = FontWeight.Black) }
        }
        if (sides.size == 2) {
            val lead = sides.maxByOrNull { it.score?.toDoubleOrNull() ?: 0.0 }
            val tied = sides[0].score == sides[1].score
            sides.forEach { s ->
                TeamBand(s, showScore = true, dim = !tied && s != lead, followed = false, modifier = Modifier.height(40.dp), logo = 28.dp, name = 13.sp, score = 20.sp)
            }
        }
    }
}

/**
 * The score on Live TV's info bar, when the channel is showing a game we're sure about:
 * "CHI 24 – 17 DET · 3rd · 4:12". Nothing when Sports is off or scores are hidden.
 */
@Composable
fun SportsScoreTag(channelKey: String?) {
    if (channelKey == null) return
    val context = LocalContext.current
    val repo = remember {
        runCatching { EntryPointAccessors.fromApplication(context.applicationContext, SportsEntryPoint::class.java).sportsRepository() }.getOrNull()
    } ?: return
    val settings by repo.settings.collectAsState()
    val scores by SportsLive.byChannel.collectAsState()
    if (!settings.showInSidebar || !settings.scoreOnInfoBar || settings.hideScores) return
    val ev = scores[channelKey] ?: return
    val league = SportsCatalog.league(ev.leagueId) ?: return
    val sides = ev.ordered(league.sport)
    if (sides.size != 2) return
    Spacer(Modifier.width(6.dp))
    Row(
        Modifier.clip(RoundedCornerShape(6.dp)).background(SportsLook.Card).border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(6.dp)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        sides.forEachIndexed { i, s ->
            Row(
                Modifier.background(teamBandColor(s.team)).padding(horizontal = 6.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val ink = s.team.bigBashKit()?.ink ?: Color.White
                LiveText(s.team.abbr.ifBlank { s.team.name }, color = ink, size = 10.sp, weight = FontWeight.Black)
                Spacer(Modifier.width(4.dp))
                ScoreLabel(s.score.orEmpty(), dim = false, size = 11.sp, ink = ink)
            }
            if (i == 0) Box(Modifier.width(1.dp).height(14.dp).background(SportsLook.Divider))
        }
        ev.status?.let { LiveText(it, color = Color.White, size = 10.sp, weight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp)) }
    }
}

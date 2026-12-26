package com.nuvio.tv.ui.screens.calendar

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.components.GlassRole
import com.nuvio.tv.ui.v2.components.NuvioGlassSurface
import com.nuvio.tv.ui.v2.components.nuvioGlass
import com.nuvio.tv.ui.v2.components.nuvioV2Focus
import java.time.LocalDate
import java.time.YearMonth
import com.nuvio.tv.ui.v2.components.arcSurface
import com.nuvio.tv.ui.v2.components.SurfaceKind
import com.nuvio.tv.ui.v2.components.ObsidianGlass
import com.nuvio.tv.ui.v2.components.arcOriginalFocusContent

private const val CALENDAR_WEEKS_A_FRAME = 2

@Composable
internal fun CalendarMonthView(
    viewModel: CalendarViewModel,
    uiState: CalendarUiState,
    formats: CalendarFormats,
    performance: Boolean,
    onOpen: (CalendarRow) -> Unit,
    onOptions: (CalendarRow) -> Unit,
    tabsRequester: FocusRequester
) {
    val today = uiState.today ?: return
    val monthState by viewModel.month.collectAsState()
    val month = monthState.month(today)
    val focusedDay = monthState.focusedDay(today)
    val gridRequester = remember { FocusRequester() }
    val dayListRequester = remember { FocusRequester() }
    val monthArrowRequester = remember { FocusRequester() }
    var gridFocused by remember { mutableStateOf(false) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val grid = remember(month, formats.firstDayOfWeek) { calendarMonthGrid(month, formats.firstDayOfWeek) }
    val weekdays = remember(formats) { grid.take(7).map { formats.weekday(it.dayOfWeek) } }
    val dayRows = uiState.days[focusedDay].orEmpty()
    val weeks = remember(grid) { grid.chunked(7) }
    // 42 days of pictures in one frame hold up the turn, so the days and numbers come first and the pictures right behind.
    val pictured = remember(month) { List(weeks.size) { mutableStateOf(false) } }
    LaunchedEffect(pictured) {
        withFrameNanos { }
        pictured.chunked(CALENDAR_WEEKS_A_FRAME).forEach { next ->
            withFrameNanos { }
            next.forEach { it.value = true }
        }
    }
    // A month turn changes every day number; measured once, they are drawn from this cache instead of laid out again.
    val numbers = rememberTextMeasurer(cacheSize = 96)

    LaunchedEffect(Unit) { gridRequester.requestFocusAfterFrames() }
    LaunchedEffect(focusedDay, dayRows.firstOrNull()) {
        val first = dayRows.firstOrNull()
        if (first == null) viewModel.clearFocus() else viewModel.onRowFocused(first, fromList = false)
    }

    // Back anywhere in the month goes straight up to Week / List / Month; Back there leaves the Calendar as usual.
    Row(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            if (event.nativeKeyEvent.keyCode != AndroidKeyEvent.KEYCODE_BACK) return@onPreviewKeyEvent false
            if (event.nativeKeyEvent.action == AndroidKeyEvent.ACTION_UP) runCatching { tabsRequester.requestFocus() }
            true
        }
    ) {
        Column(Modifier.weight(0.62f).fillMaxHeight().padding(bottom = NuvioTheme.spacing.xxl)) {
            CalendarMonthHeading(
                month = month,
                weekdays = weekdays,
                formats = formats,
                performance = performance,
                onShift = { by -> viewModel.focusDay(viewModel.month.value.focusedDay(today).plusMonths(by)) },
                arrowRequester = monthArrowRequester,
                tabsRequester = tabsRequester,
                gridRequester = gridRequester
            )
            Spacer(Modifier.height(NuvioTheme.spacing.xs))
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .focusRequester(gridRequester)
                    .onFocusChanged { gridFocused = it.isFocused }
                    .onPreviewKeyEvent { event ->
                        val native = event.nativeKeyEvent
                        val key = when (native.keyCode) {
                            AndroidKeyEvent.KEYCODE_DPAD_LEFT -> if (rtl) CalendarMonthKey.RIGHT else CalendarMonthKey.LEFT
                            AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> if (rtl) CalendarMonthKey.LEFT else CalendarMonthKey.RIGHT
                            AndroidKeyEvent.KEYCODE_DPAD_UP -> CalendarMonthKey.UP
                            AndroidKeyEvent.KEYCODE_DPAD_DOWN -> CalendarMonthKey.DOWN
                            else -> null
                        }
                        val select = native.keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
                            native.keyCode == AndroidKeyEvent.KEYCODE_ENTER || native.keyCode == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER
                        when {
                            select -> {
                                if (native.action == AndroidKeyEvent.ACTION_UP) {
                                    viewModel.openDayInWeek(focusedDay, calendarWeekStart(focusedDay, formats.firstDayOfWeek))
                                }
                                true
                            }
                            key == null || native.action != AndroidKeyEvent.ACTION_DOWN -> false
                            else -> when (val move = calendarMonthMove(focusedDay, month, formats.firstDayOfWeek, key, native.repeatCount > 0)) {
                                is CalendarMonthMove.To -> {
                                    viewModel.focusDay(move.date)
                                    true
                                }
                                CalendarMonthMove.Stay -> true
                                is CalendarMonthMove.Leave -> when (move.key) {
                                    CalendarMonthKey.RIGHT -> {
                                        if (dayRows.isNotEmpty()) runCatching { dayListRequester.requestFocus() }
                                        true
                                    }
                                    CalendarMonthKey.UP -> {
                                        runCatching { monthArrowRequester.requestFocus() }
                                        true
                                    }
                                    else -> false
                                }
                            }
                        }
                    }
                    .focusable()
            ) {
                weeks.forEachIndexed { index, week ->
                    CalendarMonthWeek(
                        week = week,
                        month = month,
                        today = today,
                        chosen = focusedDay.takeIf { it in week },
                        gridFocused = gridFocused && focusedDay in week,
                        days = uiState.days,
                        pictured = pictured[index],
                        performance = performance,
                        numbers = numbers,
                        modifier = Modifier.fillMaxWidth().weight(1f)
                    )
                }
            }
        }
        Spacer(Modifier.width(NuvioTheme.spacing.xl))
        CalendarDayPanel(
            date = focusedDay,
            today = today,
            rows = dayRows,
            formats = formats,
            performance = performance,
            firstRequester = dayListRequester,
            modifier = Modifier.weight(0.38f).fillMaxHeight().padding(bottom = NuvioTheme.spacing.xxl),
            onFocused = { viewModel.onRowFocused(it, fromList = false) },
            onOpen = onOpen,
            onOptions = onOptions
        )
    }
}

/** The arrows, the month and the weekdays: they only change with the month, not with the chosen day. */
@Composable
private fun CalendarMonthHeading(
    month: YearMonth,
    weekdays: List<String>,
    formats: CalendarFormats,
    performance: Boolean,
    onShift: (Long) -> Unit,
    arrowRequester: FocusRequester,
    tabsRequester: FocusRequester,
    gridRequester: FocusRequester
) {
    Column {
        // Up from the grid's top week lands on the month arrows, up again on Week / List / Month.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
            modifier = Modifier.focusRestorer()
        ) {
            CalendarRoundButton(
                icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                description = formats.month(month.minusMonths(1)),
                performance = performance,
                onClick = { onShift(-1) },
                modifier = Modifier
                    .focusRequester(arrowRequester)
                    .focusProperties {
                        up = tabsRequester
                        down = gridRequester
                    }
            )
            Text(
                text = formats.month(month),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = NuvioTheme.colors.TextPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = 150.dp)
            )
            CalendarRoundButton(
                icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                description = formats.month(month.plusMonths(1)),
                performance = performance,
                onClick = { onShift(1) },
                modifier = Modifier.focusProperties {
                    up = tabsRequester
                    down = gridRequester
                }
            )
        }
        Spacer(Modifier.height(NuvioTheme.spacing.sm))
        Row(Modifier.fillMaxWidth()) {
            weekdays.forEach { name ->
                Text(
                    text = name,
                    style = MaterialTheme.typography.labelMedium,
                    color = NuvioTheme.colors.TextTertiary,
                    modifier = Modifier.weight(1f).padding(start = NuvioTheme.spacing.sm),
                    maxLines = 1
                )
            }
        }
    }
}

/** One week of the month; only the weeks the chosen day leaves and enters are rebuilt. */
@Composable
private fun CalendarMonthWeek(
    week: List<LocalDate>,
    month: YearMonth,
    today: LocalDate,
    chosen: LocalDate?,
    gridFocused: Boolean,
    days: Map<LocalDate, List<CalendarRow>>,
    pictured: State<Boolean>,
    performance: Boolean,
    numbers: TextMeasurer,
    modifier: Modifier
) {
    Row(modifier) {
        week.forEach { date ->
            val rows = days[date]
            CalendarMonthCell(
                date = date,
                inMonth = YearMonth.from(date) == month,
                today = date == today,
                focused = gridFocused && date == chosen,
                selected = date == chosen,
                mosaic = remember(rows) { calendarMosaic(rows) },
                pictured = pictured,
                performance = performance,
                numbers = numbers,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }
    }
}

@Composable
private fun CalendarMonthCell(
    date: LocalDate,
    inMonth: Boolean,
    today: Boolean,
    focused: Boolean,
    selected: Boolean,
    mosaic: CalendarMosaic,
    pictured: State<Boolean>,
    performance: Boolean,
    numbers: TextMeasurer,
    modifier: Modifier
) {
    val v2 = LocalV2Appearance.current != null
    val shape = RoundedCornerShape(NuvioTheme.radii.sm)
    val cutRing = ObsidianGlass.originalCutRing()
    Box(modifier.padding(NuvioTheme.spacing.xxs)) {
        Box(
            Modifier
                .fillMaxSize()
                .nuvioV2Focus(focused, shape, stationary = true)
                .then(
                    when {
                        v2 && focused -> Modifier.nuvioGlass(GlassRole.CONTROL, focused = true, shape = shape)
                        focused && !cutRing -> Modifier.border(NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape)
                        else -> Modifier
                    }
                )
                .then(with(ObsidianGlass) { Modifier.originalCutRing(shape, { focused }, cutRing) })
                .clip(shape)
                .then(
                    when {
                        selected && !focused -> Modifier.background(NuvioTheme.colors.FocusBackground.copy(alpha = .5f))
                        inMonth -> Modifier.arcSurface(SurfaceKind.PLAIN, shape, NuvioTheme.colors.BackgroundCard.copy(alpha = .35f))
                        else -> Modifier
                    }
                )
        ) {
            if (mosaic.layout != CalendarMosaicLayout.NONE) {
                CalendarMosaicArt(mosaic, pictured, performance, Modifier.fillMaxSize().alpha(if (inMonth) 1f else 0.45f))
            }
            val number = date.dayOfMonth.toString()
            val numberStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = if (today) FontWeight.Bold else FontWeight.SemiBold)
            val numberColor = when {
                today -> NuvioTheme.colors.OnSecondary
                inMonth -> NuvioTheme.colors.TextPrimary
                else -> NuvioTheme.colors.TextDisabled
            }
            Box(
                Modifier
                    .padding(NuvioTheme.spacing.xxs)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            today -> NuvioTheme.colors.Secondary
                            mosaic.layout != CalendarMosaicLayout.NONE -> Color.Black.copy(alpha = 0.55f)
                            else -> Color.Transparent
                        }
                    )
                    .semantics { text = AnnotatedString(number) }
                    .drawWithCache {
                        val layout = numbers.measure(number, numberStyle, softWrap = false, maxLines = 1)
                        val topLeft = Offset((size.width - layout.size.width) / 2f, (size.height - layout.size.height) / 2f)
                        onDrawBehind { drawText(layout, color = numberColor, topLeft = topLeft) }
                    }
            )
        }
    }
}

/** One title fills the day, two share it side by side, three or four make a 2 x 2 grid with "+N" for the rest. */
@Composable
private fun CalendarMosaicArt(mosaic: CalendarMosaic, pictured: State<Boolean>, performance: Boolean, modifier: Modifier) {
    if (!pictured.value) return
    val more = if (performance) mosaic.more + mosaic.tiles.size - 1 else mosaic.more
    val layout = if (performance) CalendarMosaicLayout.FULL else mosaic.layout
    Box(modifier) {
        when (layout) {
            CalendarMosaicLayout.FULL -> CalendarMosaicTile(mosaic.tiles.first(), 18.dp, Modifier.fillMaxSize())
            CalendarMosaicLayout.SPLIT -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                mosaic.tiles.forEach { CalendarMosaicTile(it, 11.dp, Modifier.weight(1f).fillMaxHeight()) }
            }
            else -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                listOf(0, 2).forEach { start ->
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        for (index in start until start + 2) {
                            val tile = mosaic.tiles.getOrNull(index)
                            val cell = Modifier.weight(1f).fillMaxHeight()
                            when {
                                tile != null -> CalendarMosaicTile(tile, 9.dp, cell)
                                index == 3 && mosaic.more > 0 -> CalendarMoreTile(mosaic.more, cell)
                                else -> Spacer(cell)
                            }
                        }
                    }
                }
            }
        }
        if (performance && more > 0) {
            Text(
                text = stringResource(R.string.calendar_month_more, more),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(NuvioTheme.spacing.xxs)
                    .clip(RoundedCornerShape(NuvioTheme.radii.sm))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = NuvioTheme.spacing.xs)
            )
        }
    }
}

@Composable
private fun CalendarMosaicTile(row: CalendarRow, logoHeight: Dp, modifier: Modifier) {
    Box(modifier) {
        CalendarArtImage(url = row.backdrop, fallback = row.poster, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(calendarArtScrim()))
        if (!row.logo.isNullOrBlank() || logoHeight >= 18.dp) {
            CalendarLogo(
                logo = row.logo,
                name = row.name,
                height = logoHeight,
                maxWidth = 160.dp,
                textStyle = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 3.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun CalendarMoreTile(more: Int, modifier: Modifier) {
    Box(modifier.arcSurface(SurfaceKind.PLAIN, RectangleShape, NuvioTheme.colors.BackgroundElevated), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.calendar_month_more, more),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = NuvioTheme.colors.TextPrimary
        )
    }
}

@Composable
private fun CalendarDayPanel(
    date: LocalDate,
    today: LocalDate,
    rows: List<CalendarRow>,
    formats: CalendarFormats,
    performance: Boolean,
    firstRequester: FocusRequester,
    modifier: Modifier,
    onFocused: (CalendarRow) -> Unit,
    onOpen: (CalendarRow) -> Unit,
    onOptions: (CalendarRow) -> Unit
) {
    val v2 = LocalV2Appearance.current != null
    val shape = RoundedCornerShape(if (v2) NuvioTheme.radii.xxl else NuvioTheme.radii.md)
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize().padding(NuvioTheme.spacing.md)) {
            val day = formats.longDate(date)
            Text(
                text = if (date == today) stringResource(R.string.calendar_line_join, stringResource(R.string.calendar_section_today), day) else day,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (date == today) NuvioTheme.colors.Secondary else NuvioTheme.colors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = NuvioTheme.spacing.xs)
            )
            val summary = calendarDaySummary(rows)
            val counts = listOfNotNull(
                summary.episodes.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.calendar_month_episodes, it, it) },
                summary.films.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.calendar_month_films, it, it) }
            )
            Text(
                text = calendarJoinedNames(counts).ifEmpty { stringResource(R.string.calendar_month_day_empty) },
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextSecondary,
                modifier = Modifier.padding(start = NuvioTheme.spacing.xs, bottom = NuvioTheme.spacing.sm)
            )
            LazyColumn(
                contentPadding = PaddingValues(NuvioTheme.spacing.xs),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
            ) {
                itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
                    CalendarDayPanelItem(
                        row = row,
                        big = index == 0,
                        formats = formats,
                        performance = performance,
                        focusRequester = if (index == 0) firstRequester else null,
                        onFocused = onFocused,
                        onOpen = onOpen,
                        onOptions = onOptions
                    )
                }
            }
        }
    }
    if (v2) NuvioGlassSurface(GlassRole.PANEL, modifier, shape = shape, stoneCard = true) { content() }
    else Box(modifier.arcSurface(SurfaceKind.PANEL, shape, NuvioTheme.colors.BackgroundCard).clip(shape)) { content() }
}

/** The day's first title as a large picture, the rest as a small picture with name, episode, time and network. */
@Composable
private fun CalendarDayPanelItem(
    row: CalendarRow,
    big: Boolean,
    formats: CalendarFormats,
    performance: Boolean,
    focusRequester: FocusRequester?,
    onFocused: (CalendarRow) -> Unit,
    onOpen: (CalendarRow) -> Unit,
    onOptions: (CalendarRow) -> Unit
) {
    val v2 = LocalV2Appearance.current != null
    val shape = RoundedCornerShape(if (v2) NuvioTheme.radii.lg else NuvioTheme.radii.md)
    val press = remember { CalendarPress() }
    val code = if (row.kind == CalendarRowKind.EPISODE && row.season != null && row.episode != null) {
        stringResource(R.string.calendar_episode_code, row.season, row.episode)
    } else null
    val cardModifier = Modifier
        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
        .calendarOptionsKeys(press) { onOptions(row) }
    val details = listOfNotNull(calendarTimeText(row, formats), row.network)
    if (big) {
        Column {
            CalendarFocusCard(
                onClick = { press.click { onOpen(row) } },
                shape = shape,
                performance = performance,
                focusedScale = 1.02f,
                modifier = cardModifier.fillMaxWidth().aspectRatio(16f / 9f),
                onFocus = { if (it) onFocused(row) }
            ) {
                CalendarArtTile(row, code, row.time, showLabel = true, logoHeight = 30.dp, modifier = Modifier.fillMaxSize().clip(shape), formats = formats)
            }
            Spacer(Modifier.height(NuvioTheme.spacing.xs))
            Text(
                text = calendarRowLine(row),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = NuvioTheme.colors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (details.isNotEmpty()) {
                Text(
                    text = details.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary,
                    maxLines = 1
                )
            }
        }
        return
    }
    CalendarFocusCard(
        onClick = { press.click { onOpen(row) } },
        shape = shape,
        performance = performance,
        focusedScale = 1.02f,
        control = true,
        modifier = cardModifier.fillMaxWidth(),
        onFocus = { if (it) onFocused(row) }
    ) { focused ->
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (v2 && focused) Modifier.nuvioGlass(GlassRole.CONTROL, focused = true, shape = shape) else Modifier)
                .then(if (!v2 && focused) Modifier.calendarFocusFill(shape) else Modifier)
                .padding(NuvioTheme.spacing.xxs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(100.dp, 56.dp).clip(RoundedCornerShape(NuvioTheme.radii.sm))) {
                CalendarArtImage(url = row.backdrop, fallback = row.poster, modifier = Modifier.fillMaxSize())
                if (!row.logo.isNullOrBlank()) {
                    Box(Modifier.fillMaxSize().background(calendarArtScrim()))
                    CalendarLogo(
                        logo = row.logo,
                        name = row.name,
                        height = 16.dp,
                        maxWidth = 80.dp,
                        textStyle = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                    )
                }
            }
            Spacer(Modifier.width(NuvioTheme.spacing.sm))
            Column(Modifier.weight(1f).alpha(if (row.dimmed) 0.6f else 1f)) {
                Text(
                    text = row.name ?: stringResource(R.string.calendar_unknown_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = arcOriginalFocusContent(focused, NuvioTheme.colors.TextPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = (listOfNotNull(code ?: calendarRowLine(row).takeIf { it.isNotEmpty() }) + details).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = arcOriginalFocusContent(focused, NuvioTheme.colors.TextSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

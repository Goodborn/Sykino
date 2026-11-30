// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Calendar (the default) or list: kept while the app runs, so the history opens the way it was left. */
private object HistoryLook { var calendar by mutableStateOf(true) }

/** What the history shows: everything, films only or episodes only. */
private enum class HistoryKind(val label: String, val types: String) {
    All("All", "Movie,Episode"), Films("Films", "Movie"), Episodes("Episodes", "Episode")
}

/**
 * Everything this profile watched, the latest first, under a heading for each day ("Today", "Yesterday", then dates).
 * Search finds a film, an episode or a show by name; All / Films / Episodes narrows it down. A film opens its page,
 * an episode its show's.
 */
@Composable
fun HistoryScreen(api: Jellyfin, onOpen: (Item) -> Unit, onBack: () -> Unit) {
    LocalPlatform.current.BackHandler(true, onBack)
    var kind by remember { mutableStateOf(HistoryKind.All) }
    var query by remember { mutableStateOf("") }
    val items = remember { mutableStateListOf<Item>() }
    var total by remember { mutableIntStateOf(-1) }
    var loading by remember { mutableStateOf(false) }
    // a page the server couldn't be asked for: said once, and tried again when scrolled to
    var failed by remember { mutableStateOf(false) }
    // bumped on every fresh list: a page still on its way for the one before is dropped
    var generation by remember { mutableIntStateOf(0) }
    val searching = query.isNotBlank()
    var calendar by HistoryLook::calendar
    var month by remember { mutableStateOf(YearMonth.now()) }
    var picked by remember { mutableStateOf<LocalDate?>(null) }
    val zone = ZoneId.systemDefault()

    suspend fun more() {
        if (loading || searching || (total >= 0 && items.size >= total)) return
        loading = true
        val gen = generation
        val got = try { api.watchedPage(kind.types, items.size) } catch (e: kotlinx.coroutines.CancellationException) { loading = false; throw e }
        if (gen != generation) return
        if (got == null) failed = true
        else {
            failed = false
            val seen = items.map { it.id }.toHashSet()
            items += got.first.filter { seen.add(it.id) }
            total = if (got.first.isEmpty()) items.size else got.second
        }
        loading = false
    }

    // a new kind or search: the list fresh (a search waits for a pause in the typing)
    LaunchedEffect(kind, query) {
        generation++
        val gen = generation
        items.clear(); total = -1; loading = false; failed = false
        if (!searching) { more(); return@LaunchedEffect }
        delay(350)
        loading = true
        val found = api.watchedSearch(kind.types, query)
        if (gen != generation) return@LaunchedEffect
        if (found == null) failed = true else { items += found; total = found.size }
        loading = false
    }

    val list = rememberLazyListState()
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged().filter { it >= list.layoutInfo.totalItemsCount - 12 }.collect { if (!HistoryLook.calendar) more() }
    }
    // the calendar: everything back to the month shown is loaded (the list comes newest first, so it's pages until
    // one reaches past the month's first day, or the things marked watched without a date, or the end)
    val allLoaded = total >= 0 && items.size >= total || items.lastOrNull()?.lastPlayed == 0L
    val oldest = items.lastOrNull { it.lastPlayed > 0 }?.lastPlayed
    val monthStart = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val monthLoading = calendar && !searching && !allLoaded && (oldest == null || oldest >= monthStart)
    LaunchedEffect(monthLoading, items.size, loading, failed) {
        if (!monthLoading || loading) return@LaunchedEffect
        // the server out of reach: tried again shortly, instead of the month staying half-filled
        if (failed) { delay(3000); failed = false; return@LaunchedEffect }
        more()
    }
    val byDay = remember(items.toList()) {
        items.filter { it.lastPlayed > 0 }.groupBy { Instant.ofEpochMilli(it.lastPlayed).atZone(zone).toLocalDate() }
    }
    // the day shown under the calendar: the latest one in the month with something, until another is picked
    LaunchedEffect(month, byDay, calendar) {
        if (picked?.let { YearMonth.from(it) == month && byDay.containsKey(it) } != true)
            picked = byDay.keys.filter { YearMonth.from(it) == month }.maxOrNull()
    }
    val start = rememberStartFocus()
    val locale = java.util.Locale.forLanguageTag(Words.language.code)

    BoxWithConstraints(Modifier.fillMaxSize().jbPage().safeDrawingPadding()) {
        val compact = maxWidth < 600.dp
        val side = if (compact) 14.dp else 24.dp
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = side, end = side, top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                JbButton(null, onBack, icon = JbIcons.back, round = true, description = "Back")
                HomeNextToBack()
                Spacer(Modifier.width(10.dp))
                Text("Watch history", fontSize = if (compact) 24.sp else 28.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (!searching && total > 0) Text(if (total == 1) "1 watched" else "$total watched",
                    fontSize = 14.sp, color = Jb.textDim)
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().widthIn(max = 860.dp).align(Alignment.CenterHorizontally),
                state = list, flingBehavior = rememberGlide(),
                contentPadding = PaddingValues(start = side, end = side, top = 8.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "controls") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                        JbField(query, { query = it }, "Search what you watched", Modifier.fillMaxWidth().startFocus(start),
                            imeAction = androidx.compose.ui.text.input.ImeAction.Search)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            KindPicker(kind) { kind = it }
                            Spacer(Modifier.weight(1f))
                            ViewSwitch(calendar) { calendar = it }
                        }
                    }
                }
                if (!loading && total == 0) item(key = "none") {
                    Text(when {
                        searching -> "Nothing you watched matches."
                        kind == HistoryKind.Films -> "No films watched yet."
                        kind == HistoryKind.Episodes -> "No episodes watched yet."
                        else -> "Nothing watched yet. What you finish shows up here."
                    }, color = Jb.textDim, fontSize = 15.sp, modifier = Modifier.padding(vertical = 16.dp))
                }
                if (calendar) {
                    item(key = "month") {
                        MonthCalendar(api, month, byDay, picked, monthLoading, canBack = !(allLoaded && (oldest == null ||
                            YearMonth.from(Instant.ofEpochMilli(oldest).atZone(zone)) >= month)), compact, locale,
                            onMonth = { month = it }, onPick = { picked = it })
                    }
                    val day = picked
                    val those = day?.let { byDay[it] }.orEmpty()
                    if (day != null && those.isNotEmpty()) {
                        item(key = "picked-$day", contentType = "day") { DayHeading(dayLabel(day, locale)) }
                        items(those, key = { "c-" + it.id }, contentType = { "item" }) { HistoryRow(api, it, compact, locale, zone, onOpen) }
                    } else if (!monthLoading && total != 0) item(key = "empty-month") {
                        Text("Nothing watched this month.", color = Jb.textDim, fontSize = 15.sp, modifier = Modifier.padding(vertical = 12.dp))
                    }
                    if (failed && !loading) item(key = "failed") {
                        Text("Couldn't reach the server. Trying again…", color = Jb.textDim, fontSize = 14.sp, modifier = Modifier.padding(vertical = 12.dp))
                    }
                    return@LazyColumn
                }
                // a heading for each day, then that day's films and episodes
                var lastDay: LocalDate? = null
                var undated = false
                for (it in items.toList()) {
                    val day = it.lastPlayed.takeIf { t -> t > 0 }?.let { t -> Instant.ofEpochMilli(t).atZone(zone).toLocalDate() }
                    if (day != null && day != lastDay) {
                        lastDay = day
                        item(key = "day-$day", contentType = "day") { DayHeading(dayLabel(day, locale)) }
                    } else if (day == null && !undated) {
                        undated = true
                        item(key = "undated", contentType = "day") { DayHeading(Words.tr("Marked watched")) }
                    }
                    item(key = it.id, contentType = "item") { HistoryRow(api, it, compact, locale, zone, onOpen) }
                }
                if (loading) item(key = "loading") { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { LogoLoader(40.dp) } }
                if (failed && !loading) item(key = "failed") {
                    Text("Couldn't reach the server. Scroll down to try again.", color = Jb.textDim, fontSize = 14.sp, modifier = Modifier.padding(vertical = 12.dp))
                }
            }
        }
    }
}

/** "Today", "Yesterday", the weekday for the last week, then the date (with its year once it's not this year). */
private fun dayLabel(day: LocalDate, locale: java.util.Locale): String {
    val today = LocalDate.now()
    return when {
        day == today -> Words.tr("Today")
        day == today.minusDays(1) -> Words.tr("Yesterday")
        day.isAfter(today.minusDays(7)) -> day.format(DateTimeFormatter.ofPattern("EEEE", locale))
        day.year == today.year -> day.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale))
        else -> day.format(DateTimeFormatter.ofPattern("d MMMM yyyy", locale))
    }.replaceFirstChar { it.titlecase(locale) }
}

@Composable
private fun DayHeading(label: String) {
    androidx.compose.material3.Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Jb.accent,
        modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
}

/** All / Films / Episodes, as one pill. */
@Composable
private fun KindPicker(kind: HistoryKind, onPick: (HistoryKind) -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.34f))
        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50)).padding(3.dp)) {
        HistoryKind.entries.forEach { k ->
            val source = remember { MutableInteractionSource() }
            val focused by source.collectIsHighlightedAsState()
            val on = k == kind
            Text(k.label, fontSize = 14.sp, maxLines = 1,
                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                color = if (focused || on) Jb.onAccent else Color.White.copy(alpha = 0.94f),
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (focused) Jb.focus else if (on) Jb.accent else Color.Transparent)
                    .hoverable(source).clickable(interactionSource = source, indication = null) { onPick(k) }
                    .padding(horizontal = 16.dp, vertical = 7.dp))
        }
    }
}

/** One film or episode: its picture, its name (an episode's show, season and number) and when it was watched. */
@Composable
private fun HistoryRow(api: Jellyfin, item: Item, compact: Boolean, locale: java.util.Locale, zone: ZoneId, onOpen: (Item) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    val open = if (item.isEpisode && item.seriesId != null) item.copy(id = item.seriesId, type = "Series") else item
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pictureW = if (compact) 112.dp else 150.dp
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .background(if (focused) Jb.focus.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.03f))
        .hoverable(source).clickable(interactionSource = source, indication = null) { onOpen(open) }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(pictureW, pictureW * 9 / 16).clip(RoundedCornerShape(8.dp)).background(Jb.surface)) {
            api.wideImage(item, with(density) { (pictureW * 1.5f).roundToPx() })?.let {
                AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            androidx.compose.material3.Text(item.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Jb.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = if (item.isEpisode) listOfNotNull(item.parentIndexNumber?.let { s -> item.indexNumber?.let { "S$s:E$it" } }, item.name).joinToString(" · ")
                else item.year?.toString().orEmpty()
            if (line.isNotEmpty()) androidx.compose.material3.Text(line, fontSize = 13.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.lastPlayed > 0) androidx.compose.material3.Text(
                Instant.ofEpochMilli(item.lastPlayed).atZone(zone).toLocalTime().format(DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT).withLocale(locale)),
                fontSize = 12.sp, color = Jb.textFaint, maxLines = 1)
        }
        Chevron()
    }
}

/** List or calendar, as two round buttons. */
@Composable
private fun ViewSwitch(calendar: Boolean, onPick: (Boolean) -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.34f))
        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50)).padding(3.dp)) {
        JbButton(null, { onPick(false) }, icon = JbIcons.list, round = true, iconSize = 18.dp, description = "List",
            tint = if (!calendar) Jb.accent else Jb.textFaint, modifier = Modifier.size(38.dp))
        JbButton(null, { onPick(true) }, icon = JbIcons.calendar, round = true, iconSize = 18.dp, description = "Calendar",
            tint = if (calendar) Jb.accent else Jb.textFaint, modifier = Modifier.size(38.dp))
    }
}

/**
 * A month of watching: a box for each day with the poster of what was watched there (+2 when there was more), the
 * month's name between Previous and Next, and the weekdays as the device's language starts the week. A day with
 * something opens its films and episodes under the calendar; today has a ring.
 */
@Composable
private fun MonthCalendar(api: Jellyfin, month: YearMonth, byDay: Map<LocalDate, List<Item>>, picked: LocalDate?, loading: Boolean,
                          canBack: Boolean, compact: Boolean, locale: java.util.Locale, onMonth: (YearMonth) -> Unit, onPick: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    val firstDay = java.time.temporal.WeekFields.of(locale).firstDayOfWeek
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            JbButton(null, { onMonth(month.minusMonths(1)) }, icon = JbIcons.back, round = true, enabled = canBack, description = "Previous month")
            androidx.compose.material3.Text(month.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale)).replaceFirstChar { it.titlecase(locale) },
                fontSize = if (compact) 18.sp else 20.sp, fontWeight = FontWeight.SemiBold, color = Jb.text,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f))
            JbButton(null, { onMonth(month.plusMonths(1)) }, icon = JbIcons.back, round = true, enabled = month < YearMonth.now(),
                description = "Next month", modifier = Modifier.graphicsLayer { rotationZ = 180f })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in 0 until 7) androidx.compose.material3.Text(firstDay.plus(i.toLong()).getDisplayName(
                if (compact) java.time.format.TextStyle.NARROW else java.time.format.TextStyle.SHORT, locale),
                fontSize = 12.sp, color = Jb.textFaint, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f))
        }
        val lead = (month.atDay(1).dayOfWeek.value - firstDay.value + 7) % 7
        val weeks = (lead + month.lengthOfMonth() + 6) / 7
        for (w in 0 until weeks) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (d in 0 until 7) {
                val n = w * 7 + d - lead + 1
                val date = if (n in 1..month.lengthOfMonth()) month.atDay(n) else null
                Box(Modifier.weight(1f).aspectRatio(2f / 3f)) {
                    if (date != null) DayCell(api, date, byDay[date].orEmpty(), date == today, date == picked, date.isAfter(today)) { onPick(date) }
                }
            }
        }
        if (loading) Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) { LogoLoader(32.dp) }
    }
}

/** One day: its number over the poster of what was watched (a plain box when nothing was), and how many more. */
@Composable
private fun DayCell(api: Jellyfin, date: LocalDate, watched: List<Item>, today: Boolean, picked: Boolean, ahead: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    val shape = RoundedCornerShape(8.dp)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val edge = when { focused -> Jb.focus; picked -> Jb.accent; today -> Jb.textDim; else -> Color.Transparent }
    Box(Modifier.fillMaxSize().clip(shape).background(Color.White.copy(alpha = if (ahead) 0.015f else 0.04f))
        .then(if (watched.isNotEmpty()) Modifier.hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick) else Modifier)
        .border(if (picked || focused) 2.dp else 1.dp, edge, shape)) {
        watched.firstOrNull()?.let { first ->
            api.poster(first, with(density) { 160.dp.roundToPx() })?.let {
                AsyncImage(it, first.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            // a shade at the top so the day's number reads on any poster
            Box(Modifier.fillMaxWidth().aspectRatio(2f).background(androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent))))
        }
        androidx.compose.material3.Text(date.dayOfMonth.toString(), fontSize = 12.sp,
            fontWeight = if (today || watched.isNotEmpty()) FontWeight.Bold else FontWeight.Normal,
            color = when { watched.isNotEmpty() -> Color.White; ahead -> Jb.textFaint.copy(alpha = 0.5f); else -> Jb.textFaint },
            modifier = Modifier.padding(start = 5.dp, top = 3.dp))
        if (watched.size > 1) androidx.compose.material3.Text("+${watched.size - 1}", fontSize = 11.sp, fontWeight = FontWeight.Bold,
            color = Jb.onAccent, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                .clip(RoundedCornerShape(50)).background(Jb.accent).padding(horizontal = 5.dp, vertical = 1.dp))
    }
}

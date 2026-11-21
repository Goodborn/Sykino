// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Board
import app.sykino.client.data.Service
import app.sykino.client.data.Upcoming
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

private val here = Color(0xFF8FD2B0)
private val filmTint = Color(0xFFE8C27E)
private val showTint = Color(0xFF8FB5E6)

/**
 * Coming up as a month: a calendar of the days, each with the posters of what comes out that day (episodes and
 * films), the day picked listed in full under it. Arrows (or a swipe) go to other months; Today comes back.
 */
@Composable
internal fun ComingCalendar(board: Board, compact: Boolean) {
    val today = remember { LocalDate.now() }
    var month by remember { mutableStateOf(YearMonth.from(today)) }
    var picked by remember { mutableStateOf(today) }
    // the weeks shown start on the person's own first day of the week
    val firstDay = remember { WeekFields.of(Locale.getDefault()).firstDayOfWeek }
    val gridStart = remember(month) {
        val first = month.atDay(1)
        first.minusDays(((first.dayOfWeek.value - firstDay.value + 7) % 7).toLong())
    }
    val weeks = remember(month, gridStart) {
        val end = month.atEndOfMonth()
        ((java.time.temporal.ChronoUnit.DAYS.between(gridStart, end) / 7) + 1).toInt()
    }
    // each month's list once (kept while the page is open); again every few minutes for the one shown
    val loaded = remember { mutableStateMapOf<YearMonth, List<Upcoming>>() }
    val pageTop = LocalPageTop.current
    LaunchedEffect(month) {
        while (true) {
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            runCatching { board.upcoming(gridStart, weeks * 7L - 1) }.getOrNull()?.let { loaded[month] = it }
            delay(5 * 60_000)
        }
    }
    val list = loaded[month]
    val byDay = remember(list) { list.orEmpty().groupBy { it.date.atZone(ZoneId.systemDefault()).toLocalDate() } }
    fun go(by: Long) {
        month = month.plusMonths(by)
        picked = if (month == YearMonth.from(today)) today else month.atDay(1)
    }
    // a new month's first look picks its first day with something on it
    LaunchedEffect(list) {
        if (list != null && YearMonth.from(picked) == month && byDay[picked].isNullOrEmpty() && picked != today)
            byDay.keys.filter { YearMonth.from(it) == month }.minOrNull()?.let { picked = it }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // the month, with its arrows and the way back to today
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + month.year,
                fontSize = if (compact) 17.sp else 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (list == null) { Spinner(18.dp); Spacer(Modifier.width(10.dp)) }
            if (month != YearMonth.from(today)) { GlassButton("Today", null, { month = YearMonth.from(today); picked = today }, small = true); Spacer(Modifier.width(8.dp)) }
            MonthArrow("‹", "Month before") { go(-1) }
            Spacer(Modifier.width(6.dp))
            MonthArrow("›", "Next month") { go(1) }
        }
        val shape = RoundedCornerShape(14.dp)
        Column(Modifier.fillMaxWidth().clip(shape).background(Jb.surface.copy(alpha = 0.6f)).border(1.dp, Jb.cardBorder, shape)
            .pointerInput(month) {
                var moved = 0f
                detectHorizontalDragGestures(onDragStart = { moved = 0f }, onDragEnd = {
                    if (moved < -80f) go(1) else if (moved > 80f) go(-1)
                }) { _, d -> moved += d }
            }.padding(if (compact) 4.dp else 6.dp)) {
            // the days' names
            Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp)) {
                (0 until 7).forEach { i ->
                    val d = firstDay.plus(i.toLong())
                    Text(d.getDisplayName(if (compact) TextStyle.NARROW else TextStyle.SHORT, Locale.ENGLISH).uppercase(), fontSize = 10.sp, letterSpacing = 0.6.sp,
                        color = if (d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY) Jb.textFaint else Jb.textDim,
                        textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val cellW = maxWidth / 7
                // a phone's cells are small squares with dots; wider screens get room for posters
                val cellH = if (compact) cellW.coerceIn(38.dp, 48.dp) else (cellW * 0.68f).coerceIn(56.dp, 96.dp)
                Column {
                    (0 until weeks).forEach { w ->
                        Row(Modifier.fillMaxWidth()) {
                            (0 until 7).forEach { i ->
                                val day = gridStart.plusDays(w * 7L + i)
                                DayCell(day, byDay[day].orEmpty(), inMonth = YearMonth.from(day) == month, isToday = day == today,
                                    isPicked = day == picked, compact = compact, modifier = Modifier.weight(1f).height(cellH)) {
                                    picked = day
                                    if (YearMonth.from(day) != month) month = YearMonth.from(day)
                                }
                            }
                        }
                    }
                }
            }
        }
        // the day picked, in full
        val items = byDay[picked].orEmpty()
        Eyebrow(if (picked == today) "Today · " + DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH).format(picked)
            else DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH).format(picked), Modifier.padding(top = 2.dp))
        if (list != null && items.isEmpty()) Text("Nothing comes out this day.", fontSize = 13.5.sp, color = Jb.textFaint)
        else if (items.isNotEmpty()) GroupCard {
            items.forEachIndexed { i, u ->
                if (i > 0) RowLine()
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(30.dp, 45.dp).clip(RoundedCornerShape(6.dp)).background(Jb.surface), contentAlignment = Alignment.Center) {
                        Image(if (u.service == Service.Radarr) JbIcons.film else JbIcons.tv, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
                        u.poster?.let { RowImage(it, Modifier.fillMaxSize()) }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(u.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val time = if (u.service == Service.Sonarr) DateTimeFormatter.ofPattern("HH:mm").format(u.date.atZone(ZoneId.systemDefault())) else null
                        listOfNotNull(u.detail, time).joinToString(" · ").ifBlank { null }?.let {
                            Text(it, fontSize = 12.5.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (u.has) StatusChip("Here", here)
                    else if (picked < today) StatusChip("Not here yet", Color(0xFFE6B36B))
                }
            }
        }
        // a small key to the colours
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Key(showTint, "Episode"); Key(filmTint, "Film"); Key(here, "On your server")
        }
    }
}

@Composable
private fun Key(color: Color, label: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
    Spacer(Modifier.width(6.dp))
    Text(label, fontSize = 12.sp, color = Jb.textFaint)
}

@Composable
private fun MonthArrow(sign: String, description: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit = source.collectIsHighlightedAsState().value || source.collectIsHoveredAsState().value
    Box(Modifier.size(30.dp).clip(CircleShape).background(Color.White.copy(alpha = if (lit) 0.16f else 0.07f))
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .semanticsLabel(description), contentAlignment = Alignment.Center) {
        Text(sign, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Jb.text)
    }
}

private fun Modifier.semanticsLabel(label: String) = this.semantics { contentDescription = label }

/** One day: its number, and what comes out (posters on wider screens, coloured dots on a phone). */
@Composable
private fun DayCell(day: LocalDate, items: List<Upcoming>, inMonth: Boolean, isToday: Boolean, isPicked: Boolean, compact: Boolean,
                    modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit = source.collectIsHighlightedAsState().value || source.collectIsHoveredAsState().value
    val shape = RoundedCornerShape(if (compact) 7.dp else 8.dp)
    Box(modifier.padding(1.5.dp).clip(shape)
        .background(when { isPicked -> Jb.accent.copy(alpha = 0.18f); lit -> Color.White.copy(alpha = 0.08f); items.isNotEmpty() && inMonth -> Color.White.copy(alpha = 0.035f); else -> Color.Transparent })
        .border(if (isPicked || isToday) 1.dp else 0.dp, if (isPicked) Jb.accent else if (isToday) Jb.accent.copy(alpha = 0.5f) else Color.Transparent, shape)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .padding(if (compact) 2.dp else 4.dp)) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = if (compact) Alignment.CenterHorizontally else Alignment.Start) {
            Text(day.dayOfMonth.toString(), fontSize = if (compact) 12.sp else 12.5.sp, lineHeight = 14.sp,
                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
                color = when { isToday -> Jb.accent; !inMonth -> Jb.textFaint.copy(alpha = 0.5f); else -> Jb.text })
            if (items.isEmpty()) return@Column
            val faded = if (inMonth) 1f else 0.4f
            if (compact) {
                Spacer(Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    items.take(3).forEach { u ->
                        Box(Modifier.size(5.dp).clip(CircleShape).background(
                            (if (u.has) here else if (u.service == Service.Radarr) filmTint else showTint).copy(alpha = faded)))
                    }
                }
                if (items.size > 3) Text("+${items.size - 3}", fontSize = 9.sp, color = Jb.textFaint)
            } else {
                Spacer(Modifier.height(3.dp))
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    // as many posters side by side as fit, the rest counted
                    val posterH = maxHeight
                    val posterW = posterH * (2f / 3f)
                    val fit = ((maxWidth + 3.dp) / (posterW + 3.dp)).toInt().coerceAtLeast(1)
                    val shown = items.take(if (items.size > fit) (fit - 1).coerceAtLeast(1) else fit)
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        shown.forEach { u -> MiniPoster(u, posterW, posterH, faded) }
                        if (items.size > shown.size) Box(Modifier.size(posterW, posterH).clip(RoundedCornerShape(4.dp))
                            .background(Color.White.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                            Text("+${items.size - shown.size}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Jb.textDim)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniPoster(u: Upcoming, w: Dp, h: Dp, alpha: Float) {
    val tint = if (u.has) here else if (u.service == Service.Radarr) filmTint else showTint
    Box(Modifier.size(w, h).clip(RoundedCornerShape(4.dp)).background(Jb.surfaceHi)
        .border(1.5.dp, tint.copy(alpha = 0.85f * alpha), RoundedCornerShape(4.dp))) {
        if (u.poster != null) RowImage(u.poster, Modifier.fillMaxSize().then(if (alpha < 1f) Modifier.graphicsAlpha(alpha) else Modifier))
        else Text(u.title, fontSize = 8.sp, lineHeight = 9.sp, color = Jb.textDim, maxLines = 4, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(2.dp))
    }
}

private fun Modifier.graphicsAlpha(a: Float) = this.graphicsLayer { alpha = a }

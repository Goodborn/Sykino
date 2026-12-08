// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import kotlinx.datetime.isoDayNumber
import app.sykino.sys.time.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.relocation.bringIntoViewRequester
import kotlinx.coroutines.launch
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlin.math.ceil
import kotlin.math.roundToInt

private val calm = CubicBezierEasing(0.2f, 0.8f, 0.25f, 1f)

/** How the graph groups the films: by week, month or year. */
internal enum class Span(val label: String, val now: String, val before: String) {
    Week("Week", "this week", "last week"), Month("Month", "this month", "last month"), Year("Year", "this year", "last year")
}

/** One point on the graph: its short label under the axis, its long name in the bubble, and its films. */
internal class Bucket(val label: String, val long: String, val count: Int)

/**
 * The films counted by [span], oldest first and ending with the one [today] is in: the last 12 weeks,
 * the last 12 months, or every year since the first film (at least 5, at most 12).
 */
internal fun buckets(days: List<LocalDate>, span: Span, today: LocalDate): List<Bucket> {
    fun month(m: kotlinx.datetime.Month) = m.getDisplayName(app.sykino.sys.NameStyle.Short, "en")
    return when (span) {
        Span.Week -> {
            val monday = today.minusDays((today.dayOfWeek.isoDayNumber - 1).toLong())
            (11 downTo 0).map { i ->
                val s = monday.minusWeeks(i.toLong())
                val e = s.plusDays(6)
                Bucket("${s.dayOfMonth} ${month(s.month)}", "Week of ${s.dayOfMonth} ${month(s.month)}", days.count { !it.isBefore(s) && !it.isAfter(e) })
            }
        }
        Span.Month -> {
            val now = YearMonth.from(today)
            (11 downTo 0).map { i ->
                val m = now.minusMonths(i.toLong())
                Bucket(month(m.month), "${m.month.getDisplayName(app.sykino.sys.NameStyle.Full, "en")} ${m.year}", days.count { YearMonth.from(it) == m })
            }
        }
        Span.Year -> {
            val first = (days.minOfOrNull { it.year } ?: today.year).coerceAtMost(today.year - 4).coerceAtLeast(today.year - 11)
            (first..today.year).map { y -> Bucket("$y", "$y", days.count { it.year == y }) }
        }
    }
}

/** A round number just over [v], for the top of the graph. */
private fun niceTop(v: Float): Float = when {
    v <= 4f -> 4f
    v <= 10f -> (ceil(v / 2f) * 2f)
    else -> ceil(v / 5f) * 5f
}

/** [old] stretched to [n] points, so switching week / month / year morphs one curve into the next. */
private fun resample(old: List<Float>, n: Int): List<Float> = when {
    n == 0 -> emptyList()
    old.isEmpty() -> List(n) { 0f }
    old.size == n -> old
    n == 1 -> listOf(old.last())
    else -> List(n) { i ->
        val x = i.toFloat() * (old.size - 1) / (n - 1)
        val lo = x.toInt().coerceAtMost(old.size - 1); val hi = (lo + 1).coerceAtMost(old.size - 1)
        old[lo] + (old[hi] - old[lo]) * (x - lo)
    }
}

/**
 * "Films over time": a soft curve of the films watched each week, month or year, in their colours.
 * It draws itself in from the left, morphs when the span changes, a spark runs along it now and then,
 * and pointing at (or tapping) a point shows its films; the latest one is picked to begin with.
 */
@Composable
internal fun WatchGraph(days: List<LocalDate>, a: Color, b: Color, modifier: Modifier = Modifier) {
    val perf = LocalPerformance.current
    var span by remember { mutableStateOf(Span.Month) }
    val today = remember { LocalDate.now() }
    val bars = remember(days, span) { buckets(days, span, today) }
    val target = remember(bars) { bars.map { it.count.toFloat() } }

    // the curve morphs from what was showing into the new one
    val morph = remember { Animatable(1f) }
    var from by remember { mutableStateOf(emptyList<Float>()) }
    var shownTarget by remember { mutableStateOf(emptyList<Float>()) }
    LaunchedEffect(target) {
        val now = shownTarget.indices.map { i -> (from.getOrNull(i) ?: 0f) + (shownTarget[i] - (from.getOrNull(i) ?: 0f)) * morph.value }
        from = resample(now, target.size)
        shownTarget = target
        morph.snapTo(if (perf) 1f else 0f)
        morph.animateTo(1f, tween(950, easing = calm))
    }
    // the first time, it draws itself in from the left
    val reveal = remember { Animatable(if (perf) 1f else 0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(1500, delayMillis = 250, easing = calm)) }

    var picked by remember(bars) { mutableIntStateOf(bars.lastIndex) }
    val glide by animateFloatAsState(picked.toFloat(), tween(260, easing = calm), label = "pick")

    val pulse by endless(0f, 1f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), still = 0.5f, label = "pulse")
    // a spark runs along the curve, then rests a while
    val spark by endless(0f, 1f, infiniteRepeatable(keyframes { durationMillis = 7000; 0f at 0; 1f at 2600 using LinearEasing; 1f at 7000 }), label = "spark")
    // both hold still while the page leaves, so the graph isn't painted again underneath the next page
    val leaving = LocalPageLeaving.current

    // room for every label and the bubble: with too small a cache they were all measured again on every frame
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val shape = RoundedCornerShape(22.dp)
    // the remote on Week / Month / Year brings the whole graph into view, not just the buttons
    val bring = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Column(modifier.fillMaxWidth().bringIntoViewRequester(bring).clip(shape).background(Color.White.copy(alpha = 0.04f))
        .border(1.dp, Brush.linearGradient(listOf(a.copy(alpha = 0.45f), Color.White.copy(alpha = 0.05f), b.copy(alpha = 0.35f))), shape)
        .padding(horizontal = 18.dp, vertical = 16.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stack = maxWidth < 460.dp
            val headline: @Composable () -> Unit = { Headline(bars, span, a, b) }
            val choices: @Composable () -> Unit = {
                Row(Modifier.onFocusChanged { if (it.hasFocus) scope.launch { kotlinx.coroutines.delay(60); bring.bringIntoView() } },
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) { Span.entries.forEach { s -> SpanPill(s.label, s == span, a, b) { span = s } } }
            }
            if (stack) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { choices(); headline() }
            else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { headline() }
                choices()
            }
        }
        val ink = Jb.textFaint
        val deep = Jb.bgDeep
        Canvas(Modifier.fillMaxWidth().height(190.dp).padding(top = 10.dp)
            .pointerInput(bars.size) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        val x = e.changes.firstOrNull()?.position?.x ?: continue
                        val pad = 12.dp.toPx()
                        val step = if (bars.size > 1) (size.width - pad * 2) / (bars.size - 1) else 1f
                        when (e.type) {
                            PointerEventType.Exit -> picked = bars.lastIndex
                            PointerEventType.Move, PointerEventType.Press -> picked = ((x - pad) / step).roundToInt().coerceIn(0, bars.lastIndex)
                        }
                    }
                }
            }) {
            val n = shownTarget.size
            if (n == 0) return@Canvas
            val values = List(n) { i -> (from.getOrNull(i) ?: 0f) + (shownTarget[i] - (from.getOrNull(i) ?: 0f)) * morph.value }
            val top = niceTop(maxOf(values.maxOrNull() ?: 0f, shownTarget.maxOrNull() ?: 0f))
            val pad = 12.dp.toPx()
            val labelH = 22.dp.toPx()
            val bubbleH = 40.dp.toPx()
            val y0 = size.height - labelH
            val y1 = bubbleH
            val step = if (n > 1) (size.width - pad * 2) / (n - 1) else 0f
            fun px(i: Float) = pad + step * i
            fun py(v: Float) = y0 - (y0 - y1) * (v / top)
            val pts = List(n) { Offset(px(it.toFloat()), py(values[it])) }

            // faint dashed lines across, the top one with its number
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 6.dp.toPx()))
            for (k in 0..2) {
                val y = y0 - (y0 - y1) * k / 2f
                drawLine(Color.White.copy(alpha = if (k == 0) 0.10f else 0.05f), Offset(pad, y), Offset(size.width - pad, y), 1.dp.toPx(), pathEffect = if (k == 0) null else dash)
            }
            drawText(measurer, "${top.toInt()}", Offset(size.width - pad - 14.dp.toPx(), y1 - 16.dp.toPx()), TextStyle(fontSize = 10.sp, color = ink))

            // the smooth curve through the points (never dipping below nothing)
            val line = Path().apply {
                moveTo(pts[0].x, pts[0].y)
                for (i in 0 until n - 1) {
                    val p0 = pts[(i - 1).coerceAtLeast(0)]; val p1 = pts[i]; val p2 = pts[i + 1]; val p3 = pts[(i + 2).coerceAtMost(n - 1)]
                    val c1 = Offset(p1.x + (p2.x - p0.x) / 6f, (p1.y + (p2.y - p0.y) / 6f).coerceIn(y1, y0))
                    val c2 = Offset(p2.x - (p3.x - p1.x) / 6f, (p2.y - (p3.y - p1.y) / 6f).coerceIn(y1, y0))
                    cubicTo(c1.x, c1.y, c2.x, c2.y, p2.x, p2.y)
                }
            }
            val area = Path().apply { addPath(line); lineTo(pts.last().x, y0); lineTo(pts[0].x, y0); close() }
            clipRect(right = pad + (size.width - pad) * reveal.value) {
                drawPath(area, Brush.verticalGradient(listOf(a.copy(alpha = 0.34f), b.copy(alpha = 0.10f), Color.Transparent), startY = y1, endY = y0))
                // a soft glow under the line, then the line
                drawPath(line, Brush.horizontalGradient(listOf(a.copy(alpha = 0.22f), b.copy(alpha = 0.22f))), style = Stroke(10.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(line, Brush.horizontalGradient(listOf(a, b)), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                // the spark running along it
                if (!perf && !leaving && spark in 0.01f..0.99f) {
                    val m = PathMeasure().apply { setPath(line, false) }
                    for (k in 0..6) {
                        val at = (spark - k * 0.012f).coerceIn(0f, 1f)
                        val p = m.getPosition(m.length * at)
                        drawCircle(Color.White.copy(alpha = 0.55f * (1f - k / 7f)), (3.2f - k * 0.35f).dp.toPx(), p)
                    }
                }
                // a dot on every point; the busiest one a touch bigger
                val peak = values.indices.maxByOrNull { values[it] } ?: -1
                pts.forEachIndexed { i, p ->
                    val c = lerp(a, b, if (n > 1) i / (n - 1f) else 0f)
                    val r = if (i == peak && values[i] > 0f) 4.5.dp.toPx() else 3.dp.toPx()
                    drawCircle(deep, r + 1.5.dp.toPx(), p)
                    drawCircle(c, r, p, style = Stroke(2.dp.toPx()))
                }
            }

            // the labels under the axis: as many as fit
            val style = TextStyle(fontSize = 10.5.sp, color = ink)
            val widest = bars.maxOfOrNull { measurer.measure(it.label, style).size.width } ?: 0
            val every = if (n > 1) ceil((widest + 10.dp.toPx()) / step).toInt().coerceAtLeast(1) else 1
            bars.forEachIndexed { i, bk ->
                if ((n - 1 - i) % every != 0) return@forEachIndexed
                val t = measurer.measure(bk.label, if (i == picked) style.copy(color = Color.White, fontWeight = FontWeight.SemiBold) else style)
                val x = (px(i.toFloat()) - t.size.width / 2f).coerceIn(0f, size.width - t.size.width)
                drawText(t, topLeft = Offset(x, y0 + 7.dp.toPx()))
            }

            // the picked point: a guide down, a breathing halo, and a bubble with its films
            if (reveal.value > 0.95f) {
                val gi = glide.coerceIn(0f, n - 1f)
                val lo = gi.toInt().coerceAtMost(n - 1); val hi = (lo + 1).coerceAtMost(n - 1)
                val p = Offset(px(gi), pts[lo].y + (pts[hi].y - pts[lo].y) * (gi - lo))
                val c = lerp(a, b, if (n > 1) gi / (n - 1f) else 0f)
                drawLine(Brush.verticalGradient(listOf(c.copy(alpha = 0.0f), c.copy(alpha = 0.5f)), startY = y1, endY = y0), Offset(p.x, y1), Offset(p.x, y0), 1.5.dp.toPx())
                val beat = if (leaving) 0.5f else pulse
                drawCircle(Brush.radialGradient(listOf(c.copy(alpha = 0.45f), Color.Transparent), p, (14f + 6f * beat).dp.toPx()), (14f + 6f * beat).dp.toPx(), p)
                drawCircle(Color.White, 5.dp.toPx(), p)
                drawCircle(c, 5.dp.toPx(), p, style = Stroke(2.5.dp.toPx()))

                val bk = bars.getOrNull(picked) ?: return@Canvas
                val big = measurer.measure("${bk.count} ${if (bk.count == 1) "film" else "films"}", TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White))
                val small = measurer.measure(bk.long, TextStyle(fontSize = 10.sp, color = Color.White.copy(alpha = 0.7f)))
                val w = maxOf(big.size.width, small.size.width) + 20.dp.toPx()
                val h = big.size.height + small.size.height + 10.dp.toPx()
                val bx = (p.x - w / 2f).coerceIn(0f, size.width - w)
                val by = (p.y - h - 14.dp.toPx()).coerceAtLeast(0f)
                drawRoundRect(Brush.linearGradient(listOf(lerp(c, deep, 0.55f), lerp(c, deep, 0.75f)), Offset(bx, by), Offset(bx + w, by + h)),
                    Offset(bx, by), Size(w, h), CornerRadius(10.dp.toPx()))
                drawRoundRect(c.copy(alpha = 0.6f), Offset(bx, by), Size(w, h), CornerRadius(10.dp.toPx()), style = Stroke(1.dp.toPx()))
                drawText(big, topLeft = Offset(bx + 10.dp.toPx(), by + 5.dp.toPx()))
                drawText(small, topLeft = Offset(bx + 10.dp.toPx(), by + 5.dp.toPx() + big.size.height))
            }
        }
        // a line about the whole span
        val total = bars.sumOf { it.count }
        val best = bars.withIndex().maxByOrNull { it.value.count }?.takeIf { it.value.count > 0 }?.value
        Text(
            if (total == 0) "Films you watch will chart here."
            else "$total ${if (total == 1) "film" else "films"} " + (if (span == Span.Year) "since ${bars.first().label}" else "in the last ${bars.size} ${span.label.lowercase()}s") +
                (best?.let { " · busiest: ${it.long} (${it.count})" } ?: ""),
            fontSize = 12.sp, color = Jb.textFaint, modifier = Modifier.padding(top = 6.dp))
    }
}

/** This week / month / year's films, counting to their number, and how that compares with the one before. */
@Composable
private fun Headline(bars: List<Bucket>, span: Span, a: Color, b: Color) {
    val now = bars.lastOrNull()?.count ?: 0
    val before = bars.getOrNull(bars.size - 2)?.count ?: 0
    val perf = LocalPerformance.current
    val shown = remember { Animatable(if (perf) now.toFloat() else 0f) }
    LaunchedEffect(now) { shown.animateTo(now.toFloat(), tween(900, easing = calm)) }
    Row(verticalAlignment = Alignment.Bottom) {
        Text("${shown.value.roundToInt()}", fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp,
            style = TextStyle(brush = Brush.linearGradient(listOf(Color.White, a, b))))
        Text(" ${if (now == 1) "film" else "films"} ${span.now}", fontSize = 14.sp, color = Jb.textDim, modifier = Modifier.padding(bottom = 7.dp, start = 2.dp))
    }
    val diff = now - before
    val (text, c) = when {
        diff > 0 -> "▲ $diff more than ${span.before}" to Color(0xFF34D399)
        diff < 0 -> "▼ ${-diff} fewer than ${span.before}" to Color(0xFFF59E8B)
        now == 0 -> "Nothing yet ${span.now}" to Jb.textFaint
        else -> "Same as ${span.before}" to Jb.textFaint
    }
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c)
}

/** Week / Month / Year: lit in their colours when it's the one showing; the remote can pick it too. */
@Composable
private fun SpanPill(label: String, on: Boolean, a: Color, b: Color, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val shape = RoundedCornerShape(50)
    val k by animateFloatAsState(if (on) 1f else 0f, tween(320, easing = calm), label = "pill")
    Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        color = lerp(if (lit) Jb.text else Jb.textDim, Color(0xFF0B0B12), k),
        modifier = Modifier.clip(shape)
            .background(if (lit) Jb.focus.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.05f))
            .background(Brush.horizontalGradient(listOf(a.copy(alpha = k), b.copy(alpha = k))))
            .border(1.dp, Color.White.copy(alpha = 0.08f * (1f - k)), shape).tvRing(lit, shape)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp))
}

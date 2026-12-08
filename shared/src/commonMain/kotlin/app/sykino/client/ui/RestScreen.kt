// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import kotlinx.datetime.toInstant
import app.sykino.sys.time.*
import app.sykino.sys.JavaRandom
import app.sykino.sys.fmt
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Hours
import app.sykino.client.data.Jellyfin
import app.sykino.client.LocalPlatform
import app.sykino.client.keepsFocus
import kotlinx.datetime.LocalDateTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

private val soft = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private val night = Color(0xFF07080F)
private val dusk = Color(0xFF12122A)
private val moonLight = Color(0xFFF4EEFF)

/** A star: where (0..1 of the screen), how big, and its own twinkle. */
private class Star(val x: Float, val y: Float, val r: Float, val phase: Float, val speed: Float)

/**
 * This profile can't watch right now (paused, or outside its watching hours): a quiet night sky
 * over everything instead of empty shelves. Slow light drifts behind a floating moon, stars
 * twinkle, and it says when watching opens again; it lifts by itself when it does. An app update
 * still shows (bottom right): updates come from the update service, not the Jellyfin sign-in, so
 * a profile outside its hours can still install one.
 */
@Composable
fun RestScreen(rest: Jellyfin.Rest, api: Jellyfin? = null, updates: UpdateState? = null, onSwitchProfile: () -> Unit) {
    // nothing behind it can be reached: Back does nothing while signed in
    BackHandler { if (!rest.signedIn) onSwitchProfile() }
    // the glows drift and the stars twinkle (held still with Beautify off). It can stay up for hours
    // on a TV, and all of it moves slowly: about 30 steps a second look the same as every frame, for half the
    // work (an eighth on a fast PC screen)
    val perf = LocalPerformance.current
    val time by produceState(0f, perf) {
        if (perf) return@produceState
        val start = withFrameMillis { it }
        while (true) { withFrameMillis { value = (it - start) / 1000f }; delay(28) }
    }
    val stars = remember {
        val rnd = JavaRandom(7)
        List(90) { Star(rnd.nextFloat(), rnd.nextFloat() * 0.8f, 0.6f + rnd.nextFloat() * 1.4f, rnd.nextFloat() * 6.28f, 0.4f + rnd.nextFloat() * 1.1f) }
    }
    // things arrive one after another, rising softly
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(1800, easing = LinearEasing)) }
    fun Modifier.arrive(atMs: Int) = graphicsLayer {
        // fades without a layer of its own, so the moon's glow isn't cut to its box
        compositingStrategy = CompositingStrategy.ModulateAlpha
        val f = soft.transform(((appear.value * 1800 - atMs) / 900f).coerceIn(0f, 1f))
        alpha = f
        translationY = (1 - f) * 18.dp.toPx()
    }
    val now by produceState(LocalDateTime.now()) { while (true) { delay(20_000); value = LocalDateTime.now() } }

    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }   // nothing behind is tappable
            .keepsFocus()   // nor can the remote wander onto the shelves behind
            .background(Brush.verticalGradient(listOf(night, dusk, night)))
            .drawBehind {
                val t = time
                // slow light: three soft glows drifting on their own paths
                fun glow(c: Color, cx: Float, cy: Float, r: Float, a: Float) =
                    drawCircle(Brush.radialGradient(listOf(c.copy(alpha = a), Color.Transparent), Offset(cx, cy), r), r, Offset(cx, cy))
                val w = size.width; val h = size.height; val m = size.maxDimension
                glow(Jb.lens, w * (0.25f + 0.08f * sin(t * 0.09f)), h * (0.30f + 0.06f * cos(t * 0.07f)), m * 0.55f, 0.20f)
                glow(rose, w * (0.78f + 0.07f * cos(t * 0.06f)), h * (0.70f + 0.07f * sin(t * 0.08f)), m * 0.50f, 0.13f)
                glow(lavender, w * (0.55f + 0.10f * sin(t * 0.05f + 1f)), h * (0.15f + 0.05f * sin(t * 0.11f)), m * 0.40f, 0.12f)
                // stars, each twinkling at its own pace, fading out around the words in the middle
                for (s in stars) {
                    val dx = (s.x - 0.5f) / 0.30f; val dy = (s.y - 0.5f) / 0.30f
                    val clear = ((dx * dx + dy * dy) - 0.6f).coerceIn(0f, 1f)
                    val a = (0.25f + 0.55f * (0.5f + 0.5f * sin(t * s.speed + s.phase))) * clear
                    if (a > 0.01f) drawCircle(Color.White.copy(alpha = a), s.r * density, Offset(s.x * w, s.y * h))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // the week of watching hours: beside the message on a wide screen (TV, PC), below it on a phone
        val showWeek = !rest.paused && !rest.hours.anyTime
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(28.dp), contentAlignment = Alignment.Center) {
            val wide = maxWidth > maxHeight && maxWidth >= 720.dp
            @Composable fun message(weekBelow: Boolean) = Column(Modifier.widthIn(max = if (weekBelow || !wide) 540.dp else 420.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // the moon: floating gently, its halo breathing
                Box(Modifier.size(150.dp).arrive(0).graphicsLayer { translationY = sin(time * 2 * PI.toFloat() / 7f) * 7.dp.toPx() }
                    .drawWithCache {
                        // the crescent is cut once, not on every frame of the halo's breathing
                        val c = Offset(size.width / 2, size.height / 2)
                        val r = size.minDimension * 0.30f
                        val disc = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }
                        val bite = Path().apply { addOval(androidx.compose.ui.geometry.Rect(Offset(c.x + r * 0.55f, c.y - r * 0.30f), r * 0.92f)) }
                        val crescent = Path().apply { op(disc, bite, PathOperation.Difference) }
                        val light = Brush.linearGradient(listOf(moonLight, Color(0xFFCFC2F5)), Offset(c.x - r, c.y - r), Offset(c.x + r, c.y + r))
                        onDrawBehind {
                            val breathe = 0.5f + 0.5f * sin(time * 2 * PI.toFloat() / 5f)
                            drawCircle(Brush.radialGradient(listOf(lavender.copy(alpha = 0.30f + 0.12f * breathe), Color.Transparent), c, r * 2.6f), r * 2.6f, c)
                            drawPath(crescent, light)
                        }
                    })
                val first = rest.name.substringBefore(' ')
                val (title, line) = when {
                    rest.dayDone && rest.opens != null -> "That's all for today, $first" to "You've watched all your time for today. You can watch again ${openText(rest.opens, now)} 🙂"
                    rest.paused -> "Taking a little break" to "Your Administrator has paused watching on this profile for now. It'll be back as soon as they switch it on again 🙂"
                    rest.opens != null -> "Time for a break, $first" to "You can watch movies and shows again ${openText(rest.opens, now)} 🙂"
                // outside the watching hours, which this device hasn't learned yet (they show from the next time it can watch)
                rest.hoursUnknown -> "Time for a break, $first" to "It's outside your watching hours right now. Your Administrator can tell you when you can watch again 🙂"
                    else -> "No watching time right now" to "There's no watching time left this week. Your Administrator can change that 🙂"
                }
                Text(title, fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp, lineHeight = 40.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 18.dp).arrive(200))
                Text(line, fontSize = 17.sp, color = Jb.textDim, lineHeight = 24.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 12.dp).arrive(380))
                rest.opens?.takeIf { !rest.paused }?.let { opens ->
                    val left = opens.toInstant(kotlinx.datetime.TimeZone.UTC) - now.toInstant(kotlinx.datetime.TimeZone.UTC)
                    if (!left.isNegative() && left.inWholeHours < 24) Text("Opens in ${leftText(left)}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        color = Jb.text, modifier = Modifier.padding(top = 22.dp).arrive(540).clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.07f)).padding(horizontal = 16.dp, vertical = 8.dp))
                }
                // the week at a glance below, when it isn't beside
                if (weekBelow) WeekCard(rest.hours, now, Modifier.padding(top = 24.dp).arrive(620))
                val focus = rememberStartFocus()
                GlassButton(if (rest.signedIn) "Switch profile" else "Back to profiles", JbIcons.user, onSwitchProfile,
                    Modifier.padding(top = 30.dp).arrive(700).startFocus(focus))
            }
            // an app update, installable from here too: under the week on a wide screen, last otherwise
            val canUpdate = api != null && updates != null && LocalPlatform.current.canUpdate
            @Composable fun update(modifier: Modifier) { if (canUpdate) UpdateBanner(api!!, updates!!, modifier, compact = true) }
            val hasUpdate = canUpdate && updates!!.available != null && !updates.dismissed
            if (wide && (showWeek || hasUpdate)) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(64.dp)) {
                message(weekBelow = false)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (showWeek) WeekCard(rest.hours, now, Modifier.arrive(620))
                    update(Modifier.padding(top = if (showWeek) 20.dp else 0.dp))
                }
            }
            // scrolls on a short screen, so the button is always reachable
            // (as tall as the screen at least, so the moon's glow isn't cut at the edge)
            else Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                message(weekBelow = showWeek)
                update(Modifier.padding(top = 24.dp))
            }
        }
    }
}

/** Their watching hours: a line for each day they can watch ("Saturday  8:00AM - 9:00PM"), today's lit. */
@Composable
private fun WeekCard(hours: Hours, now: LocalDateTime, modifier: Modifier) {
    val shape = RoundedCornerShape(18.dp)
    Column(modifier.widthIn(min = 300.dp, max = 400.dp).clip(shape).background(Color(0xFF15152A).copy(alpha = 0.92f))
        .border(1.dp, Color.White.copy(alpha = 0.08f), shape).padding(horizontal = 20.dp, vertical = 14.dp)) {
        Text("WATCHING HOURS", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp, color = Jb.textFaint,
            modifier = Modifier.padding(bottom = 6.dp))
        for (d in kotlinx.datetime.DayOfWeek.entries) {
            val w = hours.days[d] ?: continue
            val today = now.dayOfWeek == d
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(if (today) lavender else Color.Transparent))
                Text(d.getDisplayName(app.sykino.sys.NameStyle.Full, app.sykino.sys.deviceLanguage()), fontSize = 15.sp,
                    fontWeight = if (today) FontWeight.SemiBold else FontWeight.Normal, color = if (today) Jb.text else Jb.textDim,
                    modifier = Modifier.padding(start = 10.dp, end = 16.dp).weight(1f))
                Text(if (w.first == 0 && w.second == 0) "All day" else "${fullClock(w.first)} - ${fullClock(w.second)}", fontSize = 15.sp,
                    fontWeight = if (today) FontWeight.SemiBold else FontWeight.Normal, color = if (today) Jb.text else Jb.textDim)
            }
        }
    }
}

/** 20:00 -> "8:00PM", 0 -> "12:00AM". */
private fun fullClock(min: Int): String {
    val m = ((min % 1440) + 1440) % 1440
    val h = m / 60 % 12
    return "${if (h == 0) 12 else h}:%02d%s".fmt(m % 60, if (m < 720) "AM" else "PM")
}

/** "at 7pm", "tomorrow at 4pm", "on Saturday at 9am". */
private fun openText(t: LocalDateTime, now: LocalDateTime): String {
    val clock = clockText(t.hour * 60 + t.minute)
    // tonight at midnight, not "tomorrow at midnight"
    if (t.toLocalDate() == now.toLocalDate().plusDays(1) && t.hour == 0 && t.minute == 0) return "at midnight"
    return when (t.toLocalDate()) {
        now.toLocalDate() -> "at $clock"
        now.toLocalDate().plusDays(1) -> "tomorrow at $clock"
        else -> "on " + t.dayOfWeek.getDisplayName(app.sykino.sys.NameStyle.Full, app.sykino.sys.deviceLanguage()) + " at $clock"
    }
}

/** "2 h 15 min", "40 min", "less than a minute". */
private fun leftText(d: kotlin.time.Duration): String {
    val m = d.inWholeMinutes + 1
    return when {
        m <= 1 -> "less than a minute"
        m < 60 -> "$m min"
        m % 60 == 0L -> "${m / 60} h"
        else -> "${m / 60} h ${m % 60} min"
    }
}

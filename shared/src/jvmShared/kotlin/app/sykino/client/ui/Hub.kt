// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import app.sykino.client.tapToClose
import app.sykino.client.swallowsTaps
import app.sykino.client.keepsFocus
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Server admin's frame, in User settings' look: the head, the rail of pages beside the open one, and a phone's strip.

/** One of Server admin's pages: its name, a line about it, its icon and its number in the rail. */
internal class AdminPart(val name: String, val about: String, val icon: ImageVector, val count: String?)

internal val cream = Color(0xFFF6E4BD)

/** Back, then Server admin and which server, as Settings' head. */
@Composable
internal fun AdminHead(line: String, onBack: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    RoundButton(JbIcons.back, "Back", size = 38.dp, onClick = onBack)
    HomeNextToBack()
    Spacer(Modifier.width(12.dp))
    Column {
        Text("Server admin", fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp, maxLines = 1)
        Text(line, fontSize = 12.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The pages in a glass rail under their groups' names, as Settings' rail: the open one cream, each with its
 * number at the end. The remote opens a page by landing on it, and comes back into the rail on the open one.
 */
@Suppress("DEPRECATION")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun AdminRail(parts: List<AdminPart>, groups: List<Pair<String, List<Int>>>, open: Int, modifier: Modifier, onOpen: (Int) -> Unit) {
    val tv = LocalIsTv.current
    val focus = remember(parts.size) { List(parts.size) { FocusRequester() } }
    val start = rememberStartFocus(tv)
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.clip(shape).background(Color(0xD8101014)).border(1.dp, hairline2, shape)
        .focusProperties { enter = { focus[open] } }.focusGroup()
        .verticalScroll(rememberScrollState()).padding(8.dp)) {
        groups.forEachIndexed { g, (name, pages) ->
            Text(Words.tr(name).uppercase(), fontSize = 11.sp, color = Jb.textFaint, fontWeight = FontWeight.SemiBold, letterSpacing = 1.3.sp,
                maxLines = 1, modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = if (g == 0) 6.dp else 14.dp, bottom = 5.dp))
            pages.forEach { i ->
                val on = i == open
                val t = parts[i]
                val fill by animateColorAsState(if (on) cream else cream.copy(alpha = 0f), tween(200), label = "fill")
                Hit({ onOpen(i) }, RoundedCornerShape(12.dp),
                    Modifier.fillMaxWidth().height(40.dp).then(if (on) Modifier.startFocus(start) else Modifier).focusRequester(focus[i])
                        .drawBehind { drawRoundRect(fill, cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx())) },
                    onFocus = if (tv) ({ onOpen(i) }) else null) { lit ->
                    val ink by animateColorAsState(if (on) Jb.onAccent else if (lit) Jb.text else Jb.textDim, tween(200), label = "ink")
                    Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Image(t.icon, t.name, Modifier.size(18.dp), colorFilter = ColorFilter.tint(ink))
                        Spacer(Modifier.width(11.dp))
                        Text(t.name, fontSize = 13.5.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = ink,
                            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        t.count?.let {
                            Spacer(Modifier.width(8.dp))
                            Text(it, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (on) Jb.onAccent.copy(alpha = 0.7f) else Jb.textFaint,
                                maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

/* ------------------------------------------------------------------ a phone's calm list (User settings and Server admin) */

/** A phone page's head: Back on its own line, then the page's name large and a line under it. */
@Composable
internal fun CalmHead(title: String, line: String, onBack: () -> Unit, end: @Composable () -> Unit = {}) =
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundButton(JbIcons.back, "Back", size = 44.dp, onClick = onBack)
            HomeNextToBack(44.dp)
            Spacer(Modifier.weight(1f))
            end()
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontSize = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, fontSize = 14.sp, color = Jb.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }

/** A few rows that belong together: their name in small capitals over one rounded card, the rows split by hairlines. */
@Composable
internal fun CalmSection(name: String, content: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(Words.tr(name).uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, color = calmLabel,
        maxLines = 1, modifier = Modifier.padding(start = 14.dp))
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(Jb.surface).border(1.dp, hairline, shape), content = content)
}

/** The hairline between two [CalmRow]s, from the name onwards. */
@Composable
internal fun CalmLine() = Box(Modifier.padding(start = 64.dp).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))

/**
 * One row: its icon on a soft cream square, its name, and at the end what it's set to ([value]), a switch ([on]),
 * or both missing. [opens]: a › after it, as it opens something. The whole row is one target.
 */
@Composable
internal fun CalmRow(icon: ImageVector, name: String, value: String? = null, on: Boolean? = null, opens: Boolean = false,
                     warn: Boolean = false, line: String? = null, onClick: () -> Unit) =
    Hit(onClick, RoundedCornerShape(0.dp), Modifier.fillMaxWidth()) { lit ->
        Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).background(if (lit) Color.White.copy(alpha = 0.03f) else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            val tint = if (warn) Jb.gold else cream
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
                Image(icon, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(tint))
            }
            Spacer(Modifier.width(14.dp))
            if (line == null) Text(name, fontSize = 15.5.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            else Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, fontSize = 15.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(line, fontSize = 13.sp, color = calmLabel, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp)
            }
            if (value != null) {
                Spacer(Modifier.width(10.dp))
                Text(value, fontSize = 14.sp, color = Jb.textDim, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 150.dp))
            }
            if (on != null) { Spacer(Modifier.width(10.dp)); RailSwitch(on) }
            if (opens) { Spacer(Modifier.width(8.dp)); Chevron() }
        }
    }

/** A search box at the top of a calm list. */
@Composable
internal fun CalmSearch(value: String, onChange: (String) -> Unit, hint: String) {
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth().height(48.dp).clip(shape).background(Jb.surface).border(1.dp, hairline, shape).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Image(JbIcons.search, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(calmLabel))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(hint, fontSize = 15.sp, color = calmLabel, maxLines = 1)
            androidx.compose.foundation.text.BasicTextField(value, onChange, singleLine = true, modifier = Modifier.fillMaxWidth(),
                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = Jb.font, color = Jb.text, fontSize = 15.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(cream))
        }
        if (value.isNotEmpty()) RoundButton(JbIcons.close, "Clear", size = 30.dp) { onChange("") }
    }
}

/**
 * A sheet up from the bottom over a phone page: the page behind dims, and a tap on it, Back or the bar at the top
 * closes it. Draw it at the screen's root, never inside a page that scrolls.
 */
@Composable
internal fun CalmSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onDismiss)
    val appear = remember { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(Unit) { appear.animateTo(1f, tween(280, easing = FastOutSlowInEasing)) }
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = appear.value }.background(Color.Black.copy(alpha = 0.6f))
        .tapToClose(onDismiss), contentAlignment = Alignment.BottomCenter) {
        val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
        Column(Modifier.fillMaxWidth().heightIn(max = maxHeight * 0.92f)
            .graphicsLayer { translationY = (1f - appear.value) * 60.dp.toPx() }
            .clip(shape).background(sheetFill).border(1.dp, hairline2, shape).swallowsTaps().keepsFocus()
            .navigationBarsPadding().padding(horizontal = 18.dp).padding(bottom = 18.dp)) {
            Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.width(40.dp).height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f)))
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), content = content)
        }
    }
}

/** The small grey of section names and hints: dim enough to step back, still easy to read on the dark. */
internal val calmLabel = Color(0xFF9E9CA6)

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

private val cream = Color(0xFFF6E4BD)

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

/** A phone's pages: a strip of tiles under their groups' names, as Settings' strip; the open one cream with a bar under it. */
@Composable
internal fun AdminStrip(parts: List<AdminPart>, groups: List<Pair<String, List<Int>>>, open: Int, onOpen: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(end = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        groups.forEach { (name, pages) ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(Words.tr(name).uppercase(), fontSize = 10.5.sp, color = Jb.textFaint, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp,
                    maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pages.forEach { i ->
                        val on = i == open
                        val t = parts[i]
                        val fill by animateColorAsState(if (on) cream else glass, tween(200), label = "fill")
                        val shape = RoundedCornerShape(14.dp)
                        Column(Modifier.width(84.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Hit({ onOpen(i) }, shape, Modifier.fillMaxWidth().height(74.dp)
                                .drawBehind { drawRoundRect(fill, cornerRadius = androidx.compose.ui.geometry.CornerRadius(14.dp.toPx())) }
                                .border(1.dp, if (on) Color.Transparent else hairline, shape)) { lit ->
                                val ink by animateColorAsState(if (on) Jb.onAccent else if (lit) Jb.text else Jb.textDim, tween(200), label = "ink")
                                Column(Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)) {
                                    Image(t.icon, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(ink))
                                    Text(t.name, fontSize = 11.5.sp, lineHeight = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = ink,
                                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            val bar by animateFloatAsState(if (on) 1f else 0f, tween(220, easing = FastOutSlowInEasing), label = "bar")
                            Box(Modifier.padding(top = 5.dp).width(28.dp).height(3.dp).graphicsLayer { alpha = bar; scaleX = bar }
                                .clip(CircleShape).background(cream))
                        }
                    }
                }
            }
        }
    }
}

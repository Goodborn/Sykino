// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform

/** The last few searches on this device, newest first. */
object RecentSearches {
    private const val KEY = "recent"
    private const val KEEP = 3

    fun read(prefs: app.sykino.client.Prefs): List<String> =
        prefs.getString(KEY, null).orEmpty().split('\n').map { it.trim() }.filter { it.isNotEmpty() }.take(KEEP)

    fun add(prefs: app.sykino.client.Prefs, words: String): List<String> {
        val w = words.trim()
        if (w.length < 2) return read(prefs)
        val next = (listOf(w) + read(prefs).filterNot { it.equals(w, ignoreCase = true) }).take(KEEP)
        prefs.putString(KEY, next.joinToString("\n"))
        return next
    }

    fun remove(prefs: app.sykino.client.Prefs, words: String): List<String> {
        val next = read(prefs).filterNot { it == words }
        prefs.putString(KEY, next.joinToString("\n"))
        return next
    }
}

/** Search's background: the soft colours of the film last on Home's banner, on near-black. */
@Composable
fun SearchAmbient(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Color(0xFF050505))) {
        val img = remember(Ambient.last) { Ambient.image(Ambient.last) }
        if (img != null) androidx.compose.foundation.Canvas(Modifier.fillMaxSize()
            .then(if (DrawSpeed.slow) Modifier else Modifier.blur(40.dp))) {
            drawImage(img, dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()),
                alpha = 0.55f, filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
        }
    }
}


/**
 * Search's heading and field: a big line of words, and under it a round glass field with a magnifier that grows a
 * touch and lights its edge while typing in it.
 */
@Composable
fun SearchHero(query: String, onQuery: (String) -> Unit, hint: String, compact: Boolean, fieldModifier: Modifier, onDone: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = if (compact) 4.dp else 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Find your next favourite", fontSize = if (compact) 26.sp else 36.sp, fontWeight = FontWeight.Bold, color = Color.White,
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(if (compact) 16.dp else 24.dp))
        val source = remember { MutableInteractionSource() }
        val on by source.collectIsHighlightedAsState()
        val grow by animateFloatAsState(if (on) 1.02f else 1f, tween(300), label = "grow")
        val bg by animateColorAsState(Color.White.copy(alpha = if (on) 0.10f else 0.05f), tween(300), label = "bg")
        val edge by animateColorAsState(Color.White.copy(alpha = if (on) 0.20f else 0.10f), tween(300), label = "edge")
        val shape = RoundedCornerShape(50)
        BasicTextField(
            value = query, onValueChange = onQuery, singleLine = true, interactionSource = source,
            textStyle = TextStyle(fontFamily = Jb.font, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium),
            cursorBrush = SolidColor(Jb.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false, showKeyboardOnFocus = !LocalIsTv.current),
            keyboardActions = KeyboardActions(onAny = { onDone() }),
            modifier = fieldModifier.widthIn(max = 576.dp).fillMaxWidth(),
            decorationBox = { inner ->
                Row(Modifier.fillMaxWidth().height(50.dp).graphicsLayer { scaleX = grow; scaleY = grow }
                    .shadow(if (on) 24.dp else 16.dp, shape, ambientColor = if (on) Color.White.copy(alpha = 0.1f) else Color.Black,
                        spotColor = if (on) Color.White.copy(alpha = 0.1f) else Color.Black)
                    .clip(shape).background(bg).border(1.dp, edge, shape).padding(start = 18.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Image(JbIcons.search, null, Modifier.size(19.dp), colorFilter = ColorFilter.tint(Color.White.copy(alpha = 0.6f)))
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text(hint, color = Color.White.copy(alpha = 0.3f), fontSize = 16.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        inner()
                    }
                    if (query.isNotEmpty()) Box(Modifier.size(32.dp).clip(CircleShape).clickable { onQuery("") }
                        .semantics { contentDescription = "Clear" }, contentAlignment = Alignment.Center) {
                        Image(JbIcons.close, null, Modifier.size(15.dp), colorFilter = ColorFilter.tint(Color.White.copy(alpha = 0.7f)))
                    }
                }
            },
        )
    }
}

/** Under an empty field: the last few searches, each one tap from running again (× forgets it). */
@Composable
fun RecentSearchList(recent: List<String>, onPick: (String) -> Unit, onForget: (String) -> Unit) {
    if (recent.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(top = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Recent searches", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.6f))
        Spacer(Modifier.height(12.dp))
        Column(Modifier.widthIn(max = 576.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            recent.forEach { w ->
                val source = remember { MutableInteractionSource() }
                val lit = source.collectIsHighlightedAsState().value || source.collectIsHoveredAsState().value
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = if (lit) 0.09f else 0.04f))
                    .hoverable(source).clickable(interactionSource = source, indication = null) { onPick(w) }
                    .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(JbIcons.history, null, Modifier.size(17.dp), colorFilter = ColorFilter.tint(Color.White.copy(alpha = 0.5f)))
                    Spacer(Modifier.width(12.dp))
                    Text(w, fontSize = 15.sp, color = Color.White.copy(alpha = 0.9f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Box(Modifier.size(32.dp).clip(CircleShape).clickable { onForget(w) }.semantics { contentDescription = "Forget" },
                        contentAlignment = Alignment.Center) {
                        Image(JbIcons.close, null, Modifier.size(13.dp), colorFilter = ColorFilter.tint(Color.White.copy(alpha = 0.5f)))
                    }
                }
            }
        }
    }
}

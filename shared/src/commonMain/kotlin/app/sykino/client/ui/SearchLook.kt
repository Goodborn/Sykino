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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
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

/** The page is one of the tabs, which share one background drawn under them all (see App): it draws none of its own. */
val LocalSharedAmbient = androidx.compose.runtime.staticCompositionLocalOf { false }

/** A list page's background: its own, unless it's a tab lying on the one the tabs share. */
@Composable
fun PageAmbient() { if (!LocalSharedAmbient.current) SearchAmbient() }

/** Search's background: the soft colours of the film last on Home's banner, on near-black. */
@Composable
fun SearchAmbient(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Color(0xFF050505))) {
        val img = remember(Ambient.last) { Ambient.image(Ambient.last) }
        if (img != null) androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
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
fun SearchHero(query: String, onQuery: (String) -> Unit, hint: String, compact: Boolean, fieldModifier: Modifier,
               filtersOpen: Boolean = false, onFilters: (() -> Unit)? = null, onDone: () -> Unit) {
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
        Row(Modifier.widthIn(max = 576.dp + 60.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = query, onValueChange = onQuery, singleLine = true, interactionSource = source,
            textStyle = TextStyle(fontFamily = Jb.font, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium),
            cursorBrush = SolidColor(Jb.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false, showKeyboardOnFocus = !LocalIsTv.current),
            keyboardActions = KeyboardActions(onAny = { onDone() }),
            modifier = fieldModifier.weight(1f),
            decorationBox = { inner ->
                Row(Modifier.fillMaxWidth().height(50.dp).graphicsLayer { scaleX = grow; scaleY = grow }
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
        // the filters (genre, year, quality…) open and close here, whether or not anything is typed
        if (onFilters != null) {
            Spacer(Modifier.width(10.dp))
            val fs = remember { MutableInteractionSource() }
            val lit = fs.collectIsHighlightedAsState().value || fs.collectIsHoveredAsState().value
            Box(Modifier.size(50.dp).clip(CircleShape)
                .background(when { filtersOpen -> Jb.accent; lit -> Color.White.copy(alpha = 0.14f); else -> Color.White.copy(alpha = 0.05f) })
                .border(1.dp, if (filtersOpen) Jb.accent else Color.White.copy(alpha = 0.10f), CircleShape)
                .hoverable(fs).clickable(interactionSource = fs, indication = null, onClick = onFilters)
                .semantics { contentDescription = "Filters" }, contentAlignment = Alignment.Center) {
                Image(JbIcons.filter, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(if (filtersOpen) Jb.onAccent else Color.White.copy(alpha = 0.8f)))
            }
        }
        }
    }
}

/**
 * The soft top and bottom edges of a list page: the page's own colours ([SearchAmbient]) laid again over the screen's
 * top (behind the bar) and bottom (behind the gesture bar), fading out with an eased curve, so tiles scrolling there
 * melt into the colours instead of meeting a dark band or a hard line. Drawn once; it never moves.
 */
@Composable
fun AmbientEdges() {
    val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding() +
        58.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f, 1.3f)
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    SearchAmbient(Modifier
        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val h = size.height
            fun ease(x: Float) = x * x * x * (x * (x * 6f - 15f) + 10f)
            val solidTo = (top.toPx() * 0.7f / h).coerceIn(0f, 0.3f)
            val topTo = ((top + 56.dp).toPx() / h).coerceIn(solidTo + 0.01f, 0.4f)
            val botFrom = (1f - (bottom + 44.dp).toPx() / h).coerceIn(0.6f, 0.99f)
            val n = 10
            val stops = buildList {
                add(0f to Color.Black)
                for (i in 0..n) { val x = i / n.toFloat(); add(solidTo + (topTo - solidTo) * x to Color.Black.copy(alpha = ease(1f - x))) }
                for (i in 0..n) { val x = i / n.toFloat(); add(botFrom + (1f - botFrom) * x to Color.Black.copy(alpha = ease(x) * 0.9f)) }
            }.toTypedArray()
            drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(*stops), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
        })
}

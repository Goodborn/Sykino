// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later
// Copied from Sykino Office (office/src/commonMain) by its tools/sync-to-sykino.sh: change it there, not here.

package app.sykino.office

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One film or show on the library shelf: its name, year, whether it's a show, and its poster's address if any. */
class ShelfItem(val title: String, val year: Int?, val tv: Boolean, val poster: String? = null, val id: String = title)

/**
 * The library shelf, opened from the office: every film and show as a DVD case standing on wooden shelves, sliding
 * in one after another, leaning out under the pointer or a finger. Films and Shows each have their own shelves.
 * [poster]: the host's way to show a poster (none: a case in a colour of its own with the name on it); [onOpen]: a case
 * tapped (null: nothing happens); [onClose]: the ✕.
 */
@Composable
fun LibraryShelf(items: List<ShelfItem>, poster: @Composable (ShelfItem) -> Painter? = { null }, onOpen: ((ShelfItem) -> Unit)? = null,
                 onClose: () -> Unit, modifier: Modifier = Modifier) {
    var shows by remember { mutableStateOf(false) }
    val list = items.filter { it.tv == shows }
    val font = OfficeStyle.font
    fun style(size: Float, colour: Color, bold: Boolean = false) =
        TextStyle(color = colour, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, fontFamily = font)
    Box(modifier.background(Brush.verticalGradient(listOf(Color(0xFF15110E), Color(0xFF0B0907))))) {
        Column(Modifier.fillMaxSize().padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    BasicText(OfficeHost.tr("Library"), style = style(24f, Color(0xFFF2EEE6), true))
                    BasicText("${items.count { !it.tv }} " + OfficeHost.tr("films") + " · ${items.count { it.tv }} " + OfficeHost.tr("shows"), style = style(13f, Color(0xFFA89C8C)))
                }
                for ((label, tv) in listOf(OfficeHost.tr("Films") to false, OfficeHost.tr("Shows") to true)) {
                    val on = shows == tv
                    BasicText(label, style = style(14f, if (on) Color(0xFF17151C) else Color(0xFFE8E2D8), true),
                        modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(50)).background(if (on) Color(0xFFE8C27E) else Color(0x22FFFFFF))
                            .clickable { shows = tv }.padding(horizontal = 14.dp, vertical = 7.dp))
                }
                BasicText("✕", style = style(18f, Color(0xFFE8E2D8)), modifier = Modifier.padding(start = 12.dp).clip(RoundedCornerShape(50)).clickable(onClick = onClose).padding(8.dp))
            }
            Spacer(Modifier.height(14.dp))
            if (list.isEmpty()) BasicText(OfficeHost.tr(if (shows) "No shows on the shelf yet" else "No films on the shelf yet"), style = style(14f, Color(0xFFA89C8C)))
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val per = (maxWidth / 118.dp).toInt().coerceIn(3, 10)
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    list.chunked(per).forEachIndexed { row, cases ->
                        Column {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                                cases.forEachIndexed { i, it -> Case(it, row * per + i, poster(it), onOpen, Modifier.weight(1f), ::style) }
                                repeat(per - cases.size) { Spacer(Modifier.weight(1f)) }
                            }
                            // the plank they stand on
                            Canvas(Modifier.fillMaxWidth().height(16.dp)) {
                                drawRect(Brush.verticalGradient(listOf(Color(0xFF8A6A48), Color(0xFF5A4630))), Offset(0f, 0f), androidx.compose.ui.geometry.Size(size.width, size.height * 0.6f))
                                drawRect(Color(0xFF2A1F15), Offset(0f, size.height * 0.6f), androidx.compose.ui.geometry.Size(size.width, size.height * 0.4f))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One DVD case: slides up into place in its turn, leans out and lifts under the pointer, its name below. */
@Composable
private fun Case(item: ShelfItem, index: Int, painter: Painter?, onOpen: ((ShelfItem) -> Unit)?, modifier: Modifier, style: (Float, Color, Boolean) -> TextStyle) {
    val enter = remember(item.id) { Animatable(0f) }
    LaunchedEffect(item.id) { kotlinx.coroutines.delay((index % 30) * 28L); enter.animateTo(1f, tween(380)) }
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val lean by animateFloatAsState(if (hovered || pressed) 1f else 0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
    val hue = SHELF_COLOURS[(item.title.hashCode() and 0x7fffffff) % SHELF_COLOURS.size]
    Column(modifier.graphicsLayer {
        alpha = enter.value
        translationY = (1f - enter.value) * 40f - lean * 14f
        rotationX = -lean * 8f
        rotationY = lean * 4f
        cameraDistance = 12f * density
    }) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.7f).shadow((4 + lean * 10).dp, RoundedCornerShape(4.dp)).clip(RoundedCornerShape(4.dp))
            .background(Brush.linearGradient(listOf(hue, Color(0xFF14121A))))
            .hoverable(source).clickable(source, null, enabled = onOpen != null) { onOpen?.invoke(item) }) {
            if (painter != null) Image(painter, item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else BasicText(item.title, style = style(13f, Color(0xFFF2EEE6), true), maxLines = 4, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Center).padding(10.dp))
            // the case's spine and a shine across its plastic
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.45f), 0.06f to Color.Transparent, 0.07f to Color.White.copy(alpha = 0.12f), 0.12f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.10f + lean * 0.08f), Color.Transparent), Offset.Zero, Offset(200f, 260f))))
        }
        BasicText(item.title, style = style(12f, Color(0xFFE8E2D8), true), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
        item.year?.let { BasicText("$it", style = style(11f, Color(0xFF8E8478), false)) }
    }
}

private val SHELF_COLOURS = listOf(Color(0xFF3D5BD9), Color(0xFFB23A48), Color(0xFF2E7D5B), Color(0xFFB8862F), Color(0xFF6A4FB3), Color(0xFF2F8FAE), Color(0xFFD06A3A))

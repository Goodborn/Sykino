// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.hoverable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import coil3.compose.LocalPlatformContext
import app.sykino.client.LocalPlatform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Franchise
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.launch

/** Every film series with two or more films here. */
/** The franchises loaded and where the page was scrolled, kept while it's in the back stack. */
class FranchisesMemory {
    var list by mutableStateOf<List<Franchise>?>(null)
    val grid = androidx.compose.foundation.lazy.grid.LazyGridState()
}

@Composable
fun FranchisesScreen(
    api: Jellyfin,
    onSection: (Section) -> Unit,
    onOpen: (Franchise) -> Unit,
    onSettings: () -> Unit,
    onSwitchProfile: () -> Unit,
    memory: FranchisesMemory = remember { FranchisesMemory() },
) {
    BackHandler { onSection(Section.Home) }
    var list by memory::list
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(Unit) {
        // (asked again until the server answers: "none found" is only said when that's what it says)
        while (list == null) { list = api.franchisesOrNull(); if (list == null) kotlinx.coroutines.delay(4000) }
    }
    // (a tab has no fill of its own: it lies on the colours the tabs share, see App)
    BoxWithConstraints(Modifier.fillMaxSize().then(if (LocalSharedAmbient.current) Modifier else Modifier.background(Jb.bg))) {
        // the soft colours of the film last on Home's banner, as on Movies, Series and Search
        PageAmbient()
        val haze = if (LocalIsTv.current || DrawSpeed.slow) null else dev.chrisbanes.haze.rememberHazeState()
        val compact = maxWidth < 600.dp
        val gutter = pageGutter(maxWidth, compact)
        val cell = if (compact) 150.dp else 220.dp
        val page = remember { androidx.compose.ui.focus.FocusRequester() }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(cell),
            state = memory.grid,
            flingBehavior = rememberGlide(),
            contentPadding = PaddingValues(start = gutter, end = gutter, top = barSpace(compact), bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 16.dp else 24.dp),
            modifier = Modifier.fillMaxSize().tvPage(page).then(if (haze != null) Modifier.hazeSource(haze) else Modifier),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (list?.isEmpty() == true) Text("No film series found yet.", color = Jb.textDim, modifier = Modifier.padding(top = 10.dp))
                }
            }
            if (list == null) item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) { LogoLoader(48.dp) }
            }
            items(list.orEmpty(), key = { it.key }, contentType = { "item" }) { f -> FranchiseTile(api, f, cell) { onOpen(f) } }
        }
        AmbientEdges()
        NavBar(Section.Franchises, { 0f }, compact, gutter, onSection, onSettings, onSwitchProfile, page,
            reachable = { memory.grid.firstVisibleItemIndex == 0 }, haze = haze,
            // the logo: the film series looked up fresh (what's shown stays until the new list is in)
            onLogo = { api.franchisesOrNull()?.let { list = it } },
            // Franchises pressed again: back to the top
            onTop = { scope.launch { runCatching { memory.grid.animateScrollToItem(0) } } })
    }
}

/** Wide tile: the series' backdrop, its name and how many films. As wide as its place (a grid cell, or [width] in a row). */
@Composable
internal fun FranchiseTile(api: Jellyfin, f: Franchise, width: Dp, tall: Boolean = false, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, tween(380), label = "s")
    val density = LocalDensity.current
    val px = with(density) { (width * 1.3f).roundToPx() }
    val picture = if (tall) f.films.firstNotNullOfOrNull { api.poster(it, px) } ?: f.films.firstNotNullOfOrNull { api.backdrop(it, px) }
        else f.films.firstNotNullOfOrNull { api.backdrop(it, px) }
    Box(
        Modifier.fillMaxWidth().aspectRatio(if (tall) 2f / 3f else 16f / 10f).graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(12.dp)).background(Jb.surface)
            .focusRing(focused, RoundedCornerShape(12.dp), 3.dp)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick),
    ) {
        picture?.let {
            RowImage(it, Modifier.fillMaxSize())
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.85f))))
        Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
            Text(f.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${f.films.size} films", color = Jb.textDim, fontSize = 13.sp)
        }
    }
}

/** One series: its films in release order. */
@Composable
fun FranchisePage(api: Jellyfin, f: Franchise, onOpen: (Item) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    // the remote starts on the first film (without it, it stayed on the page underneath and the arrows moved nothing here)
    val first = rememberStartFocus()
    BoxWithConstraints(Modifier.fillMaxSize().background(Jb.bg)) {
        val compact = maxWidth < 600.dp
        val gutter = pageGutter(maxWidth, compact)
        val cell = if (compact) 104.dp else 160.dp
        val density = LocalDensity.current
        val px = with(density) { maxWidth.roundToPx() }.coerceAtMost(1920)
        Box(Modifier.fillMaxWidth().height(maxHeight * 0.6f).paintOnce()) {
            f.films.firstNotNullOfOrNull { api.backdrop(it, px) }?.let {
                RowImage(it, Modifier.fillMaxSize(), alignment = Alignment.TopCenter)
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Jb.bg.copy(alpha = 0.4f), 0.5f to Jb.bg.copy(alpha = 0.55f), 1f to Jb.bg)))
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(cell),
            flingBehavior = rememberGlide(),
            contentPadding = PaddingValues(start = gutter, end = gutter, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 18.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 14.dp else 22.dp),
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        JbButton(null, onBack, icon = JbIcons.back, round = true, description = "Back")
                        HomeNextToBack()
                    }
                    Spacer(Modifier.height(if (compact) 60.dp else 120.dp))
                    Text(f.name, fontSize = if (compact) 30.sp else 42.sp, fontWeight = FontWeight.Bold)
                    val years = f.films.mapNotNull { it.year }
                    Text(listOfNotNull("${f.films.size} films", years.minOrNull()?.let { a -> "$a–${years.max()}" }).joinToString("  ·  "),
                        color = Jb.textDim, fontSize = 15.sp)
                }
            }
            itemsIndexed(f.films, key = { _, it -> it.id }, contentType = { _, _ -> "item" }) { i, film ->
                Box(if (i == 0) Modifier.startFocus(first) else Modifier) { PosterTile(api, film, cell) { onOpen(film) } }
            }
        }
    }
}

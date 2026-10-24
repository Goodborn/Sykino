// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil3.compose.LocalPlatformContext
import app.sykino.client.LocalPlatform
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Person
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade

/** An actor (or director, writer): photo, born, biography, and what of theirs is on the server. */
@Composable
fun PersonScreen(api: Jellyfin, person: Person, showTitles: Boolean, onOpen: (Item) -> Unit, onBack: () -> Unit,
                 /** Their picture from elsewhere (TMDB), for someone the server doesn't know: none of their films are here. */
                 photo: String? = null) {
    BackHandler(onBack = onBack)
    var info by remember(person.id) { mutableStateOf<Item?>(null) }
    var films by remember(person.id) { mutableStateOf<List<Item>?>(null) }
    var more by remember(person.id) { mutableStateOf(false) }
    // Down from More goes to the first film, not whichever poster happens to sit under it
    val firstFilm = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(person.id) {
        // no one on the server by that name: nothing to look up, nothing of theirs here
        if (person.id.isBlank()) { films = emptyList(); return@LaunchedEffect }
        info = api.item(person.id)
        films = api.filmography(person.id)
    }

    BoxWithConstraints(Modifier.fillMaxSize().jbPage()) {
        val compact = maxWidth < 600.dp
        val gutter = pageGutter(maxWidth, compact)
        LazyVerticalGrid(
            columns = GridCells.Adaptive(if (compact) 104.dp else 150.dp),
            flingBehavior = rememberGlide(),
            contentPadding = PaddingValues(start = gutter, end = gutter, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 18.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 14.dp else 22.dp),
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    // the same back arrow as a film's page, in the same spot
                    PageBack(onBack, inset = WindowInsets.safeDrawing.asPaddingValues()
                        .calculateStartPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) + gutter)
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Box(
                            Modifier.width(if (compact) 120.dp else 180.dp).aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(10.dp)).background(Jb.surface),
                        ) {
                            (api.personImage(person, 500) ?: photo)?.let {
                                AsyncImage(ImageRequest.Builder(LocalPlatformContext.current).data(it).crossfade(300).build(), null,
                                    Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                            Text(person.name, fontSize = if (compact) 26.sp else 36.sp, fontWeight = FontWeight.Bold, lineHeight = 40.sp)
                            info?.releaseDate?.let { Text("Born $it", color = Jb.textDim, fontSize = 15.sp) }
                            info?.productionLocations?.firstOrNull()?.let { Text(it, color = Jb.textFaint, fontSize = 14.sp) }
                            info?.overview?.let {
                                // a click or tap on the biography opens and closes it as More and Less do; the remote keeps to More
                                Text(it, color = Jb.textDim, fontSize = 14.sp, lineHeight = 21.sp,
                                    maxLines = if (more) Int.MAX_VALUE else 6, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.pointerInput(Unit) { detectTapGestures { more = !more } })
                                Text(if (more) "Less" else "More", color = Jb.accent, fontSize = 14.sp,
                                    modifier = Modifier.clip(RoundedCornerShape(50))
                                        .then(if (films.isNullOrEmpty()) Modifier else Modifier.focusProperties { down = firstFilm })
                                        .clickableQuiet { more = !more }.padding(vertical = 4.dp))
                            }
                        }
                    }
                    Text(
                        when (val f = films) { null -> "On your server"; else -> if (f.isEmpty()) "Nothing with ${person.name} on your server yet." else "On your server" },
                        fontSize = if (compact) 17.sp else 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            if (films == null) item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { LogoLoader(48.dp) }
            }
            itemsIndexed(films.orEmpty(), key = { _, it -> it.id }) { i, film ->
                Box(if (i == 0) Modifier.focusRequester(firstFilm) else Modifier) {
                    PosterTile(api, film, if (compact) 104.dp else 150.dp, showTitles) { onOpen(film) }
                }
            }
        }
    }
}

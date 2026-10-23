// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Findable
import app.sykino.client.data.Requests
import app.sykino.client.data.Wanted
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The signed-in person's way to ask for films (null before anyone signs in). */
val LocalRequests = staticCompositionLocalOf<Requests?> { null }

/** A film's or show's place in the asking: what its little label says, and in which colour. */
internal fun Wanted.label(): Pair<String, Color>? = when (this) {
    Wanted.None -> null
    Wanted.Asked -> "Asked for" to Color(0xFFE8C27E)
    Wanted.Coming -> "On its way" to Color(0xFF8FB5E6)
    Wanted.Some -> "Partly here" to Color(0xFF8FD2B0)
    Wanted.Here -> "On your server" to Color(0xFF8FD2B0)
    Wanted.Blocked -> "Can't be found" to bad
}

/**
 * Under a search: films and shows that match but aren't on the server, from Seerr, each one tile to ask for it.
 * Shows nothing at all when there's no Seerr, the feature is off for this person, or nothing matches.
 */
@Composable
internal fun AskRow(query: String, compact: Boolean, cell: Dp) {
    val requests = LocalRequests.current ?: return
    if (!app.sykino.client.LocalFeatures.current.requests) return
    var found by remember { mutableStateOf<List<Findable>>(emptyList()) }
    var open by remember { mutableStateOf<Findable?>(null) }
    LaunchedEffect(query) {
        found = emptyList()
        if (query.isBlank()) return@LaunchedEffect
        delay(500)
        val seerr = requests.seerr() ?: return@LaunchedEffect
        found = runCatching { seerr.search(query.trim(), java.util.Locale.getDefault().language) }.getOrDefault(emptyList())
            .filter { it.wanted != Wanted.Here }.take(20)
    }
    if (requests.state == Requests.State.NeedsPassword && query.isNotBlank()) { PasswordOnce(requests); return }
    if (found.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
        Text("Not on your server yet", fontSize = if (compact) 16.sp else 18.sp, fontWeight = FontWeight.SemiBold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp), modifier = Modifier.tvRow()) {
            itemsIndexed(found, key = { _, f -> "${f.tv}/${f.tmdbId}" }) { i, f ->
                Box(Modifier.width(cell).rowEdges(i, found.size)) { AskTile(f, cell) { open = f } }
            }
        }
    }
    Leaving(open) { f -> AskSheet(f, requests, onDone = { updated -> found = found.map { if (it.tmdbId == updated.tmdbId && it.tv == updated.tv) updated else it } },
        onDismiss = { open = null }) }
}

/** A film or show to ask for: its poster, name and year, and how far it is when someone already asked. */
@Composable
internal fun AskTile(f: Findable, width: Dp, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Hit(onClick, shape, Modifier.width(width).aspectRatio(2f / 3f).background(Color.White.copy(alpha = 0.06f))) { lit ->
            if (f.poster != null) coil3.compose.AsyncImage(f.poster, f.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Text(f.title, fontSize = 14.sp, color = Jb.textDim, modifier = Modifier.align(Alignment.Center).padding(10.dp))
            if (lit) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.08f)))
            f.wanted.label()?.let { (text, color) ->
                StatusChip(text, color, Modifier.align(Alignment.BottomStart).padding(6.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50)))
            }
        }
        Text(f.title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(width))
        Text(listOfNotNull(f.year, if (f.tv) "Series" else "Film").joinToString(" · "), fontSize = 12.sp, color = Jb.textFaint, maxLines = 1)
    }
}

/**
 * One film or show up close: its picture, its story, and "Ask for it" (a show asks for its first season, or every
 * season). Says what happens next: on its way, or waiting for the owner's yes.
 */
@Composable
internal fun AskSheet(f: Findable, requests: Requests, onDone: (Findable) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val platform = app.sykino.client.LocalPlatform.current
    var allSeasons by remember { mutableStateOf(false) }
    // the seasons to ask for (first one to start with), listed once Seerr says how many there are
    var seasons by remember { mutableStateOf<List<Int>>(emptyList()) }
    var picked by remember { mutableStateOf(setOf(1)) }
    LaunchedEffect(f.tmdbId) { if (f.tv) seasons = requests.seerr()?.seasonNumbers(f.tmdbId).orEmpty() }
    var more by remember { mutableStateOf<app.sykino.client.data.More?>(null) }
    LaunchedEffect(f.tmdbId) { more = requests.seerr()?.more(f.tmdbId, f.tv) }
    var story by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    // Seerr's idea of it can be stale (the film was deleted from the disk): checked against the server once
    var wanted by remember { mutableStateOf(f.wanted) }
    LaunchedEffect(f.tmdbId) {
        if (requests.clearIfStale(f)) { wanted = Wanted.None; onDone(f.copy(wanted = Wanted.None)) }
    }
    val can = wanted == Wanted.None
    ConfirmDialog(
        text = listOfNotNull(f.title, f.year?.let { "($it)" }).joinToString(" "),
        confirm = when { busy -> "Asking…"; said != null || !can -> "Close"; else -> "Ask for it" },
        image = f.backdrop ?: f.poster,
        onDismiss = onDismiss,
        onConfirm = {
            if (busy) return@ConfirmDialog
            if (said != null || !can) { onDismiss(); return@ConfirmDialog }
            busy = true
            scope.launch {
                val seerr = requests.seerr()
                val state = if (seerr == null) null else runCatching { seerr.request(f.tmdbId, f.tv, if (f.tv && !allSeasons) picked.sorted().ifEmpty { listOf(1) } else emptyList()) }
                busy = false
                said = when {
                    state == null -> "Can't reach the requests server right now."
                    state.isFailure -> state.exceptionOrNull()?.message ?: "That didn't work."
                    state.getOrNull() == 1 && !requests.autoApproved -> "Asked. It comes as soon as the server's owner says yes."
                    else -> "On its way. It shows up in Sykino by itself when it's here."
                }
                // now there is something to be told about: a phone asks to show notifications (once) and starts looking
                if (state?.isSuccess == true) platform.readyAlertsChanged(true)
                if (state?.isSuccess == true) onDone(f.copy(wanted = if (state.getOrNull() == 1 && !requests.autoApproved) Wanted.Asked else Wanted.Coming))
            }
        },
        extra = {
            wanted.label()?.let { (text, color) -> StatusChip(text, color) }
            // the facts first; the story is a line that opens when pressed
            val m = more
            val facts = listOfNotNull(
                m?.runtime?.let { if (it >= 60) "${it / 60} h ${it % 60} min" else "$it min" },
                m?.rating?.let { "★ %.1f".format(it) },
                m?.genres?.take(3)?.joinToString(", ")?.ifBlank { null },
            ).joinToString(" · ")
            if (facts.isNotEmpty()) Text(facts, fontSize = 13.sp, color = Jb.textDim)
            val get = when {
                m == null -> null
                m.size > 0 -> listOfNotNull(m.quality, app.sykino.client.ui.formatBytes(m.size)).joinToString(" · ")
                else -> null
            }
            if (wanted != Wanted.Here && wanted != Wanted.Some)
                Text(get?.let { "Download: $it" } ?: "Quality and size show here once the download starts", fontSize = 13.sp, color = Jb.text)
            if (f.tv && m != null && m.seasons.isNotEmpty())
                Text(m.seasons.joinToString("  ·  ") { (n, e) -> "S$n: $e ep" }, fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp)
            if (f.overview.isNotBlank()) Text(f.overview, fontSize = 14.sp, color = Jb.textDim, lineHeight = 20.sp,
                maxLines = if (story) 12 else 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { story = !story }.padding(vertical = 2.dp))
            if (f.tv && can && said == null) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RailPill("Every season", allSeasons) { allSeasons = !allSeasons }
                // a season each, any number of them
                (seasons.ifEmpty { listOf(1) }).forEach { n ->
                    RailPill("Season $n", !allSeasons && n in picked) {
                        allSeasons = false
                        picked = if (n in picked && picked.size > 1) picked - n else picked + n
                    }
                }
            }
            said?.let { Text(it, fontSize = 14.sp, color = Jb.text, modifier = Modifier.padding(top = 4.dp)) }
        },
    )
}

/** The kept Seerr session ran out (or there never was one): the person's password, once, to ask for films again. */
@Composable
private fun PasswordOnce(requests: Requests) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    GroupCard(Modifier.padding(top = 6.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Ask for films that aren't here yet", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(problem ?: "Type your password once, and Sykino remembers it for asking.", fontSize = 13.sp, color = if (problem != null) bad else Jb.textDim)
            Row(verticalAlignment = Alignment.CenterVertically) {
                JbField(password, { password = it }, "Your password", Modifier.weight(1f), password = true)
                Spacer(Modifier.width(10.dp))
                JbButton("Go on", {
                    if (busy || password.isEmpty()) return@JbButton
                    busy = true
                    scope.launch { problem = requests.signIn(password); busy = false }
                }, primary = true, busy = busy)
            }
        }
    }
    Spacer(Modifier.height(4.dp))
}

/** Which Server admin page opens next (once), for links that go straight to one (the requests pill). */
internal object AdminStart { var tab: Int? = null }

/**
 * For admins on Home: "2 requests waiting", while some wait for a yes. Looked at once a minute while the app
 * shows; a tap opens Server admin on Automation.
 */
@Composable
internal fun RequestsPill(modifier: Modifier = Modifier) {
    val api = LocalApi.current ?: return
    if (!api.session.isAdmin) return
    val requests = LocalRequests.current ?: return
    val open = LocalOpenAdmin.current
    var waiting by remember { mutableStateOf(0) }
    LaunchedEffect(requests) {
        while (true) {
            app.sykino.client.AppVisibility.awaitVisible()
            val seerr = requests.seerr()
            waiting = if (seerr == null || !requests.approves) 0 else runCatching { seerr.requests("pending").size }.getOrDefault(waiting)
            delay(60_000)
        }
    }
    androidx.compose.animation.AnimatedVisibility(waiting > 0, modifier,
        enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(500)),
        exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(400))) {
        Hit({ AdminStart.tab = 5; open() }, RoundedCornerShape(50),
            Modifier.background(Color(0xCC0E0E11), RoundedCornerShape(50))) { lit ->
            Row(Modifier.padding(start = 14.dp, end = 16.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(Color(0xFFE8C27E), RoundedCornerShape(50)))
                Spacer(Modifier.width(10.dp))
                Text(if (waiting == 1) "1 request waiting" else "$waiting requests waiting", fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = if (lit) Jb.text else Jb.textDim)
            }
        }
    }
}

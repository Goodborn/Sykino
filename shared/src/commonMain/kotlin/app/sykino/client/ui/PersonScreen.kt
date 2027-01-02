// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import kotlinx.datetime.monthsUntil
import kotlinx.datetime.periodUntil
import app.sykino.sys.time.*
import app.sykino.sys.fmt
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Findable
import app.sykino.client.data.Followed
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Person
import app.sykino.client.data.Star
import app.sykino.client.data.Wanted
import app.sykino.client.data.following
import app.sykino.client.data.setFollowing
import kotlinx.coroutines.launch

/** One film or show of theirs: on the server ([item]), or only known to TMDB ([find]), or both. */
private data class Work(val item: Item?, val find: Findable?, val part: String?, val jobs: List<String>) {
    val title get() = item?.name ?: find?.title.orEmpty()
    val tv get() = item?.type == "Series" || (item == null && find?.tv == true)
    val year get() = item?.year ?: find?.year?.toIntOrNull()
    val rating get() = item?.communityRating?.takeIf { it > 0 } ?: find?.rating
    val date get() = item?.premiereDate?.take(10) ?: find?.date?.take(10) ?: year?.let { "$it-01-01" }
    val here get() = item != null
    val key get() = item?.id ?: ((if (find?.tv == true) "tv" else "film") + find?.tmdbId)
}

private enum class Shelf { Here, All }
private enum class Kind(val label: String) { Both("All"), Films("Films"), Shows("Shows") }
private enum class SeenFilter(val label: String) { Any("All"), Yes("Seen"), No("Not seen") }
private enum class Order(val label: String) { Newest("Newest"), Oldest("Oldest"), Best("Top rated"), Name("A to Z") }

/** Jobs that make a film theirs as much as a part in it does. */
private val MAKERS = setOf("Director", "Creator", "Screenplay", "Writer", "Producer", "Executive Producer")

private val glassFill = Color.White.copy(alpha = 0.045f)
private val glassEdge = Color.White.copy(alpha = 0.08f)

/**
 * An actor (or director, writer): who they are, in a few small pills (age, where from, working since), Follow, a short
 * biography, their latest and next film, and everything they're in: what's on the server, and with Seerr everything
 * else too, which opens its page to ask for it. Follow tells them when something new with this person comes onto the
 * server or comes out ([app.sykino.client.data.EpisodeCheck]).
 */
@Composable
fun PersonScreen(api: Jellyfin, person: Person, showTitles: Boolean, onOpen: (Item) -> Unit, onBack: () -> Unit,
                 /** Their picture from elsewhere (TMDB), for someone the server doesn't know: none of their films are here. */
                 photo: String? = null,
                 /** A film or show of theirs not on the server: its page, to ask for it. */
                 onWanted: (Findable) -> Unit = {}) {
    BackHandler(onBack = onBack)
    val requests = LocalRequests.current
    val settings = LocalSettings.current
    val scope = rememberCoroutineScope()
    var facts by remember(person.id) { mutableStateOf<Jellyfin.PersonFacts?>(null) }
    var films by remember(person.id) { mutableStateOf<List<Item>?>(null) }
    var star by remember(person.id) { mutableStateOf<Star?>(null) }
    var tmdbId by remember(person.id) { mutableStateOf<Int?>(null) }
    var following by remember(person.id) { mutableStateOf<Boolean?>(null) }
    var said by remember(person.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(person.id) {
        // no one on the server by that name: nothing to look up, nothing of theirs here
        if (person.id.isBlank()) films = emptyList()
        else {
            facts = api.personFacts(person.id)
            films = runCatching { api.filmography(person.id) }.getOrDefault(emptyList())
        }
        // everything else about them, from TMDB by way of Seerr
        val seerr = runCatching { requests?.seerr() }.getOrNull()
        tmdbId = facts?.tmdbId ?: seerr?.let { runCatching { it.starId(person.name) }.getOrNull() }
        val list = runCatching { api.following() }.getOrNull()
        following = list?.any { it.isThem(person.id, tmdbId) || (person.id.isBlank() && it.name.equals(person.name, true)) } ?: false
        if (seerr != null) tmdbId?.let { id -> star = runCatching { seerr.star(id) }.getOrNull() }
    }
    // something watched here or elsewhere, or films came or went: their films load again (the page stays built under
    // a film's page, so it shows the change on the way back)
    val watched = app.sykino.client.data.WatchChanged.version
    val library = app.sykino.client.data.LibraryChanged.version
    val firstLook = remember(person.id) { intArrayOf(watched, library) }
    LaunchedEffect(person.id, watched, library) {
        if (person.id.isBlank() || (firstLook[0] == watched && firstLook[1] == library)) return@LaunchedEffect
        runCatching { api.filmography(person.id) }.getOrNull()?.let { f -> films = f; app.sykino.client.data.PlayedMarks.forget(f.map { it.id }) }
    }

    fun follow() {
        val now = following ?: return
        following = !now
        scope.launch {
            val ok = api.setFollowing(Followed(person.id, tmdbId ?: 0, person.name, kotlinx.datetime.LocalDate.now()), !now)
            if (!ok) { following = now; said = "Can't reach your server right now. Try again in a moment."; return@launch }
            said = when {
                now -> null
                settings?.episodeAlerts == false -> "Turn on new episode alerts in Settings to be told about them."
                requests == null -> "You'll be told when something with them comes onto the server."
                else -> "You'll be told when something new with them is out."
            }
        }
    }

    PersonPage(api, person, api.personImage(person, 400) ?: photo ?: star?.photo, facts, films, star, following, said,
        ::follow, onOpen, onWanted, onBack)
}

/** The page itself, from what's known so far (tests paint it from made-up data). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PersonPage(api: Jellyfin, person: Person, photo: String?, facts: Jellyfin.PersonFacts?, films: List<Item>?, star: Star?,
                        following: Boolean?, said: String?, onFollow: () -> Unit,
                        onOpen: (Item) -> Unit, onWanted: (Findable) -> Unit, onBack: () -> Unit,
                        today: kotlinx.datetime.LocalDate = kotlinx.datetime.LocalDate.now()) {
    var shelf by remember(person.id) { mutableStateOf(Shelf.Here) }
    // several picked at once (a hold starts it), to mark watched or not together
    val picking = rememberPicking(person.id)
    var kind by remember(person.id) { mutableStateOf(Kind.Both) }
    var order by remember(person.id) { mutableStateOf(Order.Newest) }

    // the server's films, matched to TMDB's (for the part they play), and TMDB's others
    val works = remember(films, star) {
        val byTmdb = star?.works.orEmpty().associateBy { (if (it.find.tv) "tv" else "film") + it.find.tmdbId }
        val mine = films.orEmpty().map { i ->
            val w = i.tmdbId?.let { byTmdb[(if (i.type == "Series") "tv" else "film") + it] }
            Work(i, w?.find, w?.part, w?.jobs.orEmpty())
        }
        val taken = mine.mapNotNull { w -> w.item?.tmdbId?.let { (if (w.tv) "tv" else "film") + it } }.toSet()
        val rest = star?.works.orEmpty().filter { (if (it.find.tv) "tv" else "film") + it.find.tmdbId !in taken }
            // shows they were in for an episode or two are left out; so is what has no date or picture at all
            .filter { (it.acted && (!it.find.tv || it.episodes >= 3 || it.episodes == 0)) || it.jobs.any { j -> j in MAKERS } }
            .filter { it.find.poster != null || it.find.date != null }
            .map { Work(null, it.find, it.part, it.jobs) }
        mine to rest
    }
    fun dateOf(w: Work) = w.date?.let { runCatching { kotlinx.datetime.LocalDate.parse(it) }.getOrNull() }
    // what the tab and the kind hold; the seen count and its filter go by this, so they follow the tab
    val pool = remember(works, shelf, kind, order) {
        val (mine, rest) = works
        val all = if (shelf == Shelf.Here) mine else mine + rest.filter { dateOf(it)?.isAfter(today) != true }
        all.filter { when (kind) { Kind.Both -> true; Kind.Films -> !it.tv; Kind.Shows -> it.tv } }.let { l ->
            when (order) {
                Order.Newest -> l.sortedByDescending { it.date ?: "" }
                Order.Oldest -> l.sortedBy { it.date ?: "9999" }
                Order.Best -> l.sortedByDescending { it.rating ?: 0.0 }
                Order.Name -> l.sortedBy { it.title.lowercase().removePrefix("the ") }
            }
        }
    }
    // (read each time, not remembered: a film marked watched anywhere moves the count and the filter at once)
    fun seen(w: Work) = w.item?.let { app.sykino.client.data.PlayedMarks.of(it.id, it.played) } == true
    var seenFilter by remember(person.id) { mutableStateOf(SeenFilter.Any) }
    val seenCount = pool.count(::seen)
    val shown = when (seenFilter) { SeenFilter.Any -> pool; SeenFilter.Yes -> pool.filter(::seen); SeenFilter.No -> pool.filterNot(::seen) }
    val coming = remember(works) { works.second.mapNotNull { w -> dateOf(w)?.takeIf { it.isAfter(today) }?.let { w to it } }.minByOrNull { it.second } }
    val latest = remember(works) {
        (works.first + works.second).mapNotNull { w -> dateOf(w)?.takeIf { !it.isAfter(today) && w.year != null }?.let { w to it } }.maxByOrNull { it.second }
    }

    val open: (Work) -> Unit = { w -> w.item?.let(onOpen) ?: w.find?.let(onWanted) }

    BoxWithConstraints(Modifier.fillMaxSize().background(Jb.bg)) {
        val phone = maxWidth < 600.dp
        // wide enough for the profile card to stand on its own on the left, the films beside it
        val side = maxWidth >= 900.dp
        val sideWidth = if (maxWidth >= 1150.dp) 320.dp else 272.dp
        val sideGap = if (maxWidth >= 1150.dp) 40.dp else 28.dp
        val cell = if (maxWidth > 1500.dp) 150.dp else 128.dp
        val gutter = pageGutter(maxWidth, phone)
        val inset = WindowInsets.safeDrawing.asPaddingValues().calculateStartPadding(LayoutDirection.Ltr)
        val tv = LocalIsTv.current
        val firstWork = remember { FocusRequester() }
        val start = rememberStartFocus(tv, person.id)
        val seenOf = SeenState(seenCount, pool.size, seenFilter, shelf, films != null) { seenFilter = it }
        val dossier: @Composable (Modifier, Boolean) -> Unit = { m, upright ->
            Dossier(person, photo, star, facts, following, said, films, seenOf, onFollow, onOpen, start, upright, phone, tv, m)
        }
        val grid: @Composable (Modifier, PaddingValues, @Composable () -> Unit) -> Unit = { m, pad, head ->
            LazyVerticalGrid(
                columns = if (phone) GridCells.Fixed(3) else GridCells.Adaptive(cell),
                flingBehavior = rememberGlide(),
                contentPadding = pad,
                horizontalArrangement = Arrangement.spacedBy(if (phone) 10.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (phone) 18.dp else 24.dp),
                modifier = m,
            ) {
                item(span = { GridItemSpan(maxLineSpan) }, contentType = "head") { head() }
                item(span = { GridItemSpan(maxLineSpan) }, contentType = "bar") {
                    ShelfBar(shelf, works.second.isNotEmpty(), works.first.size,
                        works.first.size + works.second.count { dateOf(it)?.isAfter(today) != true }, kind, order,
                        hasBoth = (works.first + works.second).let { l -> l.any { it.tv } && l.any { !it.tv } }, phone = phone,
                        onShelf = { shelf = it }, onKind = { kind = it }, onOrder = { order = it }, down = firstWork.takeIf { shown.isNotEmpty() })
                }
                if (films == null) item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { LogoLoader(48.dp) }
                } else if (shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(when { seenFilter == SeenFilter.Yes -> "None of these seen yet."; seenFilter == SeenFilter.No -> "You've seen them all."
                        shelf == Shelf.Here -> "Nothing of theirs on your server yet."; else -> "Nothing to show here." },
                        color = Jb.textDim, fontSize = 14.sp, textAlign = if (phone) TextAlign.Center else null,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp))
                }
                itemsIndexed(shown, key = { _, w -> w.key }, contentType = { _, _ -> "work" }) { i, w ->
                    Box(if (i == 0) Modifier.focusRequester(firstWork) else Modifier) { WorkCard(api, w, phone, picking) { open(w) } }
                }
            }
        }

        if (side) Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Box(Modifier.padding(start = gutter)) { PageBack(onBack, inset = inset + gutter) }
            Row(Modifier.fillMaxSize().padding(top = 14.dp)) {
                // the profile card keeps its place while the films scroll beside it
                Column(Modifier.padding(start = gutter).width(sideWidth).fillMaxHeight()
                    .verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(bottom = 32.dp)) {
                    dossier(Modifier.fillMaxWidth(), true)
                }
                Spacer(Modifier.width(sideGap))
                grid(Modifier.weight(1f).fillMaxHeight(), PaddingValues(end = gutter, bottom = 48.dp)) {
                    Strips(api, latest, coming, today, false, Modifier.fillMaxWidth().padding(bottom = 6.dp), open)
                }
            }
        } else grid(Modifier.fillMaxSize().safeDrawingPadding(), PaddingValues(start = gutter, end = gutter, bottom = 48.dp)) {
            Column {
                PageBack(onBack, inset = inset + gutter)
                dossier(Modifier.fillMaxWidth().padding(top = 14.dp), false)
                Strips(api, latest, coming, today, phone, Modifier.fillMaxWidth().padding(top = if (phone) 14.dp else 18.dp), open)
            }
        }
        PickBar(picking, films.orEmpty(), api, phone)
    }
}

/** How many of what's shown they've seen, and the filter it opens (All / Seen / Not seen). */
private class SeenState(val seen: Int, val of: Int, val filter: SeenFilter, val shelf: Shelf, val loaded: Boolean, val onFilter: (SeenFilter) -> Unit)

/**
 * The profile card: their photo, what they do and their name, a few facts (born, from, working since), how many of
 * theirs they've seen (a tap filters), Follow, and a few lines of biography. [upright]: photo on top, for the column
 * beside the films; otherwise the photo sits on the left with the name beside it (phones, tablets).
 */
@Composable
private fun Dossier(person: Person, photo: String?, star: Star?, facts: Jellyfin.PersonFacts?, following: Boolean?, said: String?,
                    films: List<Item>?, seen: SeenState, onFollow: () -> Unit, onOpen: (Item) -> Unit, start: StartFocus,
                    upright: Boolean, phone: Boolean, tv: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(if (phone) 20.dp else 24.dp)
    val followed = following == true
    val card = modifier.clip(shape).background(Brush.verticalGradient(listOf(Color(0xFF1A1A1F), Color(0xFF111114))))
        .border(1.dp, if (followed) Jb.accent.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.06f), shape)
        .padding(if (phone) 12.dp else if (upright) 16.dp else 18.dp)
    val roles = roles(person, star)
    val name: @Composable (Boolean) -> Unit = { big ->
        Column {
            if (roles.isNotEmpty()) Text(roles.joinToString("  ·  ").uppercase(), fontSize = if (phone) 10.sp else 11.sp, letterSpacing = 1.5.sp,
                fontWeight = FontWeight.Bold, color = Jb.accent, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 3.dp))
            Text(person.name, fontSize = if (big) 30.sp else if (phone) 21.sp else 26.sp, fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp, lineHeight = if (big) 34.sp else if (phone) 25.sp else 30.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    val buttons: @Composable (Modifier, Boolean) -> Unit = { m, stretch ->
        val pick = films?.filter { !app.sykino.client.data.PlayedMarks.of(it.id, it.played) }?.ifEmpty { films }?.takeIf { it.isNotEmpty() }
        Row(m, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            JbButton(if (followed) "Following" else "Follow", onFollow, icon = if (followed) JbIcons.check else JbIcons.plus,
                primary = !followed, light = followed, enabled = following != null,
                modifier = (if (stretch) Modifier.weight(1f) else Modifier.widthIn(min = 150.dp)).startFocus(start))
            if (pick != null) JbButton(null, { onOpen(pick.random()) }, icon = JbIcons.spark, round = true, light = true, description = "Pick one of theirs for me")
        }
    }
    val saidText: @Composable () -> Unit = { said?.let { Text(it, fontSize = 12.5.sp, color = Jb.accent, lineHeight = 17.sp) } }
    val bio = (facts?.bio ?: star?.bio)?.trim()?.takeIf { it.isNotBlank() }
    val bioText: @Composable (Int) -> Unit = { lines -> bio?.let { ExpandableText(it, lines = lines, fontSize = 13.sp, lineHeight = 19.sp, color = Jb.textDim) } }

    if (upright) Column(card, verticalArrangement = Arrangement.spacedBy(if (tv) 11.dp else 14.dp)) {
        // on a TV the screen is short: a small photo beside the name keeps Follow in sight
        if (tv) Row(verticalAlignment = Alignment.CenterVertically) {
            Portrait(photo, Modifier.width(84.dp).aspectRatio(0.8f), 14.dp)
            Spacer(Modifier.width(14.dp))
            Box(Modifier.weight(1f)) { name(false) }
        } else {
            Portrait(photo, Modifier.fillMaxWidth().aspectRatio(0.92f), 16.dp)
            name(false)
        }
        FactsTable(star, facts, phone)
        SeenMeter(seen, phone)
        buttons(Modifier.fillMaxWidth(), true)
        saidText()
        bioText(if (tv) 2 else 4)
    } else Column(card, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Portrait(photo, Modifier.width(if (phone) 104.dp else 176.dp).aspectRatio(0.78f), if (phone) 14.dp else 16.dp)
            Spacer(Modifier.width(if (phone) 14.dp else 22.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (phone) 10.dp else 14.dp)) {
                name(!phone)
                FactsTable(star, facts, phone)
                if (!phone) bioText(4)
            }
        }
        if (phone) {
            SeenMeter(seen, true)
            buttons(Modifier.fillMaxWidth(), true)
        } else Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SeenMeter(seen, false) }
            Spacer(Modifier.width(16.dp))
            buttons(Modifier, false)
        }
        saidText()
        if (phone) bioText(3)
    }
}

@Composable
private fun Portrait(photo: String?, modifier: Modifier, corner: Dp) {
    Box(modifier.clip(RoundedCornerShape(corner)).background(Jb.surfaceHi)) {
        if (photo != null) RowImage(photo, Modifier.fillMaxSize(), alignment = Alignment.TopCenter)
        else Image(JbIcons.user, null, Modifier.align(Alignment.Center).size(48.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
    }
}

/** Born, from, working since: quiet names on the left, the answers on the right. */
@Composable
private fun FactsTable(star: Star?, facts: Jellyfin.PersonFacts?, phone: Boolean) {
    val rows = facts(star, facts)
    if (rows.isEmpty()) return
    Column(Modifier.widthIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(if (phone) 4.dp else 7.dp)) {
        rows.forEach { (what, value) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(what, fontSize = if (phone) 12.sp else 13.sp, color = Jb.textFaint, maxLines = 1)
                Spacer(Modifier.width(12.dp))
                Text(value, fontSize = if (phone) 12.sp else 13.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** Born (age and birthday, or the years they lived), where from (town and country), working since (their first film). */
private fun facts(star: Star?, facts: Jellyfin.PersonFacts?): List<Pair<String, String>> {
    fun day(iso: String?) = iso?.let { runCatching { kotlinx.datetime.LocalDate.parse(it.take(10)) }.getOrNull() }
    val b = day(facts?.born ?: star?.born); val d = day(facts?.died ?: star?.died)
    val place = (facts?.birthplace ?: star?.birthplace)?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
        ?.let { p -> if (p.size > 2) listOf(p.first(), p.last()) else p }?.joinToString(", ")
    val first = star?.works?.mapNotNull { it.find.year?.toIntOrNull() }?.filter { it > 1880 }?.minOrNull()
    return buildList {
        if (b != null && d == null) add("Born" to ((app.sykino.client.data.formatDate(b.toString()) ?: b.year.toString()) +
            " · ${b.periodUntil(kotlinx.datetime.LocalDate.now()).years}"))
        if (b != null && d != null) add("Lived" to "${b.year} – ${d.year} · aged ${b.periodUntil(d).years}")
        if (!place.isNullOrBlank()) add("From" to place)
        if (first != null) add("Working" to "since $first")
    }
}

/** "3/8 seen" over a gold bar that fills; a tap opens All / Seen / Not seen to show only those. */
@Composable
private fun SeenMeter(s: SeenState, phone: Boolean) {
    if (!s.loaded || (s.of == 0 && s.filter == SeenFilter.Any)) return
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    var open by remember { mutableStateOf(false) }
    val part by androidx.compose.animation.core.animateFloatAsState(if (s.of == 0) 0f else s.seen / s.of.toFloat(),
        androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.FastOutSlowInEasing), label = "seen")
    val shape = RoundedCornerShape(14.dp)
    val all = s.of > 0 && s.seen == s.of
    Box {
        Row(Modifier.fillMaxWidth().clip(shape).background(if (lit || hovered) Jb.focus.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.035f))
            .border(1.dp, if (s.filter != SeenFilter.Any) Jb.accent.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.05f), shape).tvRing(lit, shape)
            .hoverable(source).clickable(interactionSource = source, indication = null) { open = true }
            .padding(horizontal = 12.dp, vertical = if (phone) 9.dp else 11.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.animation.AnimatedContent(Triple(s.seen, s.of, s.filter), label = "seenWords",
                transitionSpec = { (androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { it / 2 }) togetherWith
                    (androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { -it / 2 }) }) { (n, of, f) ->
                Column {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(n.toString(), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Jb.text, lineHeight = 21.sp, maxLines = 1)
                        Text("/$of", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Jb.textDim, lineHeight = 19.sp, maxLines = 1)
                    }
                    Text(when (f) {
                        SeenFilter.Any -> if (all) "ALL SEEN" else if (s.shelf == Shelf.Here) "SEEN HERE" else "SEEN OF ALL"
                        SeenFilter.Yes -> "SEEN ONLY"; SeenFilter.No -> "NOT SEEN ONLY"
                    }, fontSize = 9.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold, color = Jb.accent.copy(alpha = 0.85f), maxLines = 1, lineHeight = 11.sp)
                }
            }
            Spacer(Modifier.width(14.dp))
            Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.08f))) {
                if (part > 0f) Box(Modifier.fillMaxHeight().fillMaxWidth(part).clip(RoundedCornerShape(50))
                    .background(Brush.horizontalGradient(listOf(Color(0xFFFFA63D), Jb.gold, Color(0xFFFFE7A8)))))
            }
            Image(JbIcons.chevron, null, Modifier.padding(start = 10.dp).size(14.dp).graphicsLayer { rotationZ = 90f }, colorFilter = ColorFilter.tint(Jb.textFaint))
        }
        if (open) DropMenu(listOf("All  ·  ${s.of}", "Seen  ·  ${s.seen}", "Not seen  ·  ${s.of - s.seen}"), s.filter.ordinal,
            { s.onFilter(SeenFilter.entries[it]); open = false }, { open = false })
    }
}

/** Their newest film or show out and the next one coming, as two slim strips: side by side, or one above the other on a phone. */
@Composable
private fun Strips(api: Jellyfin, latest: Pair<Work, kotlinx.datetime.LocalDate>?, coming: Pair<Work, kotlinx.datetime.LocalDate>?, today: kotlinx.datetime.LocalDate,
                   phone: Boolean, modifier: Modifier, onOpen: (Work) -> Unit) {
    if (latest == null && coming == null) return
    val cards = listOfNotNull(
        latest?.let { (w, day) ->
            val new = (day).daysBetween(today) < 60
            Feature(w, "Latest release", if (new) "NEW" else day.year.toString(),
                if (w.here) "ON SERVER" else if (new) "OUT NOW" else "RELEASED")
        },
        coming?.let { (w, day) -> countdown(today, day).let { (n, unit) -> Feature(w, "Coming next", n, unit.uppercase()) } },
    )
    if (phone) Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        cards.forEach { f -> Strip(api, f, phone, Modifier.fillMaxWidth()) { onOpen(f.work) } }
    } else Row(modifier, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        cards.forEach { f -> Strip(api, f, phone, Modifier.weight(1f)) { onOpen(f.work) } }
        if (cards.size == 1) Spacer(Modifier.weight(1f))
    }
}

/** One highlighted film: what it is to them ([label]), and the big word on the right ([big] over [small]: "111" "DAYS", "NEW" "ON SERVER"). */
private data class Feature(val work: Work, val label: String, val big: String, val small: String)

/** A slim strip: the poster, a gold label, the name, the year and their part; the countdown (or NEW) big on the right. */
@Composable
private fun Strip(api: Jellyfin, f: Feature, phone: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val w = f.work
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val lit = hovered || focused
    val shape = RoundedCornerShape(18.dp)
    val poster = w.item?.let { i -> i.imageTags["Primary"]?.let { api.image(i.id, "Primary", 200, it) } } ?: w.find?.poster
    val part = w.part?.takeIf { it.isNotBlank() }?.let { "as $it" } ?: w.jobs.firstOrNull()
    Row(modifier.clip(shape).background(Color(0xFF16161A))
        .border(if (lit && LocalIsTv.current) 2.dp else 1.dp, if (lit) Brush.linearGradient(listOf(Jb.focus, Jb.accent)) else SolidColor(Color.White.copy(alpha = 0.06f)), shape)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .padding(if (phone) 10.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(if (phone) 46.dp else 54.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(Jb.surfaceHi)) {
            poster?.let { RowImage(it, Modifier.fillMaxSize()) }
        }
        Column(Modifier.weight(1f).padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(f.label.uppercase(), fontSize = 10.5.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold, color = Jb.accent, maxLines = 1)
            Text(w.title, fontSize = if (phone) 15.sp else 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(w.year?.toString(), part).joinToString(" · "), fontSize = 12.5.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.padding(start = 10.dp, end = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(f.big, fontSize = if (f.big.length > 4) 20.sp else if (phone) 24.sp else 28.sp, fontWeight = FontWeight.ExtraBold, color = Jb.gold,
                letterSpacing = (-0.5).sp, lineHeight = 30.sp, maxLines = 1)
            Text(f.small, fontSize = 9.5.sp, letterSpacing = 1.3.sp, fontWeight = FontWeight.SemiBold, color = Jb.textFaint, maxLines = 1)
        }
    }
}

/** On your server / Everything as one segmented switch (with counts), and two lists to pick the kind and the order. */
@Composable
private fun ShelfBar(shelf: Shelf, hasAll: Boolean, hereCount: Int, allCount: Int, kind: Kind, order: Order, hasBoth: Boolean,
                     phone: Boolean, onShelf: (Shelf) -> Unit, onKind: (Kind) -> Unit, onOrder: (Order) -> Unit, down: FocusRequester?) {
    val toFirst = if (down != null) Modifier.focusProperties { this.down = down } else Modifier
    var open by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth().padding(top = if (phone) 6.dp else 4.dp).then(toFirst), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row((if (phone) Modifier.weight(1f) else Modifier).clip(RoundedCornerShape(50)).background(glassFill).border(1.dp, glassEdge, RoundedCornerShape(50)).padding(4.dp)) {
            Segment(if (phone) "Here" else "On your server", hereCount, shelf == Shelf.Here, Modifier.weight(1f, fill = phone)) { onShelf(Shelf.Here) }
            if (hasAll) Segment(if (phone) "All" else "Everything", allCount, shelf == Shelf.All, Modifier.weight(1f, fill = phone)) { onShelf(Shelf.All) }
        }
        if (!phone) Spacer(Modifier.weight(1f))
        if (hasBoth) Box {
            Picker(JbIcons.filter, kind.label, kind != Kind.Both, compact = phone) { open = "kind" }
            if (open == "kind") DropMenu(Kind.entries.map { it.label }, kind.ordinal, { onKind(Kind.entries[it]); open = null }, { open = null })
        }
        Box {
            Picker(JbIcons.list, order.label, false, compact = phone) { open = "order" }
            if (open == "order") DropMenu(Order.entries.map { it.label }, order.ordinal, { onOrder(Order.entries[it]); open = null }, { open = null })
        }
    }
}

/** "Actor · Director · Producer": what they're known for first, then what else they did. */
private fun roles(person: Person, star: Star?): List<String> {
    val known = when (star?.knownFor) { "Acting" -> "Actor"; "Directing" -> "Director"; "Writing" -> "Writer"; "Production" -> "Producer"
        "Creator" -> "Creator"; else -> null } ?: person.type.takeIf { it.isNotBlank() && it != "Person" }
    val jobs = star?.works.orEmpty().flatMap { it.jobs }.groupingBy {
        when (it) { "Screenplay", "Writer", "Story", "Novel" -> "Writer"; "Executive Producer", "Producer" -> "Producer"; else -> it }
    }.eachCount().filterKeys { it in setOf("Director", "Writer", "Producer", "Creator") }.filterValues { it >= 2 }
        .entries.sortedByDescending { it.value }.map { it.key }
    val acted = star?.works.orEmpty().count { it.acted } >= 3
    return (listOfNotNull(known) + listOfNotNull("Actor".takeIf { acted }) + jobs).distinct().take(3)
}

/** How long until [day]: the number and its word ("3" "months", "12" "days"); today is "Out" "today". */
private fun countdown(today: kotlinx.datetime.LocalDate, day: kotlinx.datetime.LocalDate): Pair<String, String> {
    val days = (today).daysBetween(day)
    val months = today.monthsUntil(day).toLong()
    return when {
        days <= 0 -> "Out" to "today"
        days == 1L -> "1" to "day"
        days < 14 -> days.toString() to "days"
        days < 60 -> (days / 7).toString() to "weeks"
        months < 24 -> months.toString() to if (months == 1L) "month" else "months"
        else -> (months / 12).toString() to "years"
    }
}

@Composable
private fun Segment(label: String, count: Int, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsFocusedAsState()
    Row(modifier.height(36.dp).clip(RoundedCornerShape(50))
        .background(if (on) Color.White.copy(alpha = 0.11f) else if (lit) Jb.focus.copy(alpha = 0.10f) else Color.Transparent)
        .tvRing(lit, RoundedCornerShape(50)).hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Text(label, fontSize = 13.5.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = if (on) Jb.text else Jb.textDim, maxLines = 1)
        Text(count.toString(), fontSize = 12.sp, color = if (on) Jb.accent else Jb.textFaint, maxLines = 1, modifier = Modifier.padding(start = 7.dp))
    }
}

/** A pill that opens a list: an icon, what's picked, and a small arrow. */
@Composable
private fun Picker(icon: ImageVector, label: String, on: Boolean, compact: Boolean = false, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    Row(Modifier.height(36.dp).clip(RoundedCornerShape(50)).background(if (lit || hovered) Jb.focus.copy(alpha = 0.10f) else glassFill)
        .border(1.dp, if (on) Jb.accent.copy(alpha = 0.5f) else glassEdge, RoundedCornerShape(50)).tvRing(lit, RoundedCornerShape(50))
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .padding(start = 12.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!compact) {
            Image(icon, null, Modifier.size(15.dp), colorFilter = ColorFilter.tint(if (on) Jb.accent else Jb.textDim))
            Spacer(Modifier.width(7.dp))
        }
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Jb.text, maxLines = 1)
        Image(JbIcons.chevron, null, Modifier.padding(start = 4.dp).size(14.dp).graphicsLayer { rotationZ = 90f }, colorFilter = ColorFilter.tint(Jb.textFaint))
    }
}

/** A poster with its name, then year and rating on one quiet line; a tick when watched, a tag when it isn't on the server. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun WorkCard(api: Jellyfin, w: Work, phone: Boolean, picking: Picking, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit = remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val id = w.item?.id
    val picked = id != null && id in picking
    val played = w.item?.let { app.sykino.client.data.PlayedMarks.of(it.id, it.played) } == true
    w.item?.let { GetReady(api, it, source) }
    Column(Modifier.hoverable(source).combinedClickable(interactionSource = source, indication = null,
        // a hold starts picking (only what's on the server can be marked); then a tap picks or unpicks
        onLongClick = id?.let { { HeldOk.use(); picking.hold(it) } },
        onClick = { if (picking.on) { if (id != null) picking.toggle(id) } else onClick() })) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(2f / 3f).posterHover(source, RoundedCornerShape(12.dp), lit = lit)
            .pickedEdge(picked, RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.05f))) {
            val picture = w.item?.let { gridPoster(api, it, with(density) { maxWidth.roundToPx() }) } ?: w.find?.poster
            if (picture != null) RowImage(picture, Modifier.fillMaxSize(), alignment = Alignment.TopCenter)
            else Text(w.title, color = Jb.textFaint, fontSize = 13.sp, maxLines = 3, modifier = Modifier.align(Alignment.Center).padding(8.dp))
            if (!w.here) {
                Box(Modifier.fillMaxSize().background(Jb.bg.copy(alpha = 0.32f)))
                val waits = w.find?.let { stillWaiting(it.tmdbId, it.tv, it.wanted, it.quiet) } == true
                val (label, color) = if (waits) requestedLabel else when (w.find?.wanted) {
                    Wanted.Asked -> "Asked" to Jb.accent
                    Wanted.Coming -> "On its way" to Jb.accent
                    Wanted.Here, Wanted.Some -> "Here" to Jb.text
                    else -> "Not here" to Jb.textDim
                }
                val chip = @Composable {
                    Row(Modifier.clip(RoundedCornerShape(50)).background(Color(0xD90A0A0C)).padding(horizontal = 7.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(label, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
                        if (waits) ChipInfo(color, 11.dp)
                    }
                }
                val at = Modifier.align(Alignment.TopStart).padding(6.dp)
                if (waits && w.find != null) WhyRequested(w.find.tmdbId, w.find.tv, at) { chip() } else Box(at) { chip() }
            } else if (played) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp).clip(CircleShape)
                .background(Jb.accent), contentAlignment = Alignment.Center) {
                Image(JbIcons.check, "Watched", Modifier.size(13.dp), colorFilter = ColorFilter.tint(Jb.onAccent))
            }
            if (picking.on && id != null) PickMark(picked)
        }
        androidx.compose.foundation.text.BasicText(w.title, Modifier.padding(top = 8.dp),
            androidx.compose.material3.LocalTextStyle.current.merge(fontSize = if (phone) 12.5.sp else 13.5.sp, fontWeight = FontWeight.Medium), maxLines = 1,
            overflow = TextOverflow.Ellipsis, color = { if (lit.value) Jb.text else Color(0xFFDCD9E0) })
        Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(listOfNotNull(w.year?.toString(), if (w.tv) "Show" else null).joinToString(" · "), fontSize = 12.sp, color = Jb.textFaint, maxLines = 1)
            w.rating?.takeIf { it > 0 }?.let { r ->
                Text("  ★ " + "%.1f".fmt(r), fontSize = 12.sp, color = Jb.accent.copy(alpha = 0.85f), maxLines = 1)
            }
        }
    }
}

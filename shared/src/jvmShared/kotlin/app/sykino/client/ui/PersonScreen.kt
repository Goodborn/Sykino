// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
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
    /** "as Cobb", "Director", "as Jack · Producer". */
    val said get() = listOfNotNull(part?.let { "as $it" }, jobs.take(2).joinToString(", ").ifBlank { null }).joinToString(" · ")
}

private enum class Shelf { Here, All }
private enum class Kind(val label: String) { Both("Films and shows"), Films("Films"), Shows("Shows") }
private enum class Order(val label: String) { Newest("Newest first"), Oldest("Oldest first"), Best("Best rated"), Name("A to Z") }

/**
 * An actor (or director, writer): a big portrait over the page, who they are (born, age, birthplace, biography), a few
 * numbers about them and this server (how many of theirs are here, how many watched), and everything they're in:
 * what's on the server, and with Seerr everything else too, which opens its page to ask for it. Follow tells them
 * when something new with this person comes onto the server or comes out ([app.sykino.client.data.EpisodeCheck]).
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
    var favourite by remember(person.id) { mutableStateOf(false) }
    var said by remember(person.id) { mutableStateOf<String?>(null) }
    var shelf by remember(person.id) { mutableStateOf(Shelf.Here) }
    var kind by remember(person.id) { mutableStateOf(Kind.Both) }
    var order by remember(person.id) { mutableStateOf(Order.Newest) }

    LaunchedEffect(person.id) {
        // no one on the server by that name: nothing to look up, nothing of theirs here
        if (person.id.isBlank()) films = emptyList()
        else {
            facts = api.personFacts(person.id)?.also { favourite = it.favorite }
            films = runCatching { api.filmography(person.id) }.getOrDefault(emptyList())
        }
        // everything else about them, from TMDB by way of Seerr
        val seerr = runCatching { requests?.seerr() }.getOrNull()
        tmdbId = facts?.tmdbId ?: seerr?.let { runCatching { it.starId(person.name) }.getOrNull() }
        val list = runCatching { api.following() }.getOrNull()
        following = list?.any { it.isThem(person.id, tmdbId) || (person.id.isBlank() && it.name.equals(person.name, true)) } ?: false
        if (seerr != null) tmdbId?.let { id -> star = runCatching { seerr.star(id) }.getOrNull() }
    }

    fun follow() {
        val now = following ?: return
        following = !now
        scope.launch {
            val ok = api.setFollowing(Followed(person.id, tmdbId ?: 0, person.name, java.time.LocalDate.now()), !now)
            if (!ok) { following = now; said = "Can't reach your server right now. Try again in a moment."; return@launch }
            said = when {
                now -> null
                settings?.episodeAlerts == false -> "Following. Turn on new episode alerts in Settings to be told."
                requests == null -> "Following. You're told when something with them comes onto the server."
                else -> "Following. You're told when something new with them is out or on the server."
            }
        }
    }
    fun favour() {
        if (person.id.isBlank()) return
        val now = favourite
        favourite = !now
        scope.launch { if (runCatching { api.setFavoriteId(person.id, !now) }.getOrDefault(false) != true) favourite = now }
    }

    // the server's films, matched to TMDB's (for the part they play), and TMDB's others
    val here = films
    val works = remember(here, star) {
        val byTmdb = star?.works.orEmpty().associateBy { (if (it.find.tv) "tv" else "film") + it.find.tmdbId }
        val mine = here.orEmpty().map { i ->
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
    val today = remember { java.time.LocalDate.now() }
    fun dateOf(w: Work) = w.date?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
    val shown = remember(works, shelf, kind, order) {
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
    val coming = remember(works) {
        works.second.mapNotNull { w -> dateOf(w)?.takeIf { it.isAfter(today) }?.let { w to it } }.minByOrNull { it.second }
    }
    val bigPhoto = star?.photo ?: api.personImage(person, 900) ?: photo
    val smallPhoto = api.personImage(person, 400) ?: photo ?: star?.photo
    val tabsAll = works.second.isNotEmpty()

    BoxWithConstraints(Modifier.fillMaxSize().background(Jb.bg)) {
        val compact = maxWidth < 760.dp
        val gutter = pageGutter(maxWidth, compact)
        val inset = WindowInsets.safeDrawing.asPaddingValues().calculateStartPadding(LayoutDirection.Ltr)
        val cell = if (compact) 108.dp else 150.dp
        val side = if (maxWidth < 1100.dp) 320.dp else 360.dp
        val firstWork = remember { FocusRequester() }
        val start = rememberStartFocus(LocalIsTv.current, person.id)

        val header: @Composable (wide: Boolean) -> Unit = { wide ->
            Identity(person, star, facts, smallPhoto, wide, compact, following, favourite, said,
                onFollow = ::follow, onFavourite = ::favour, start = start,
                onSurprise = here?.filter { !it.played }?.ifEmpty { here }?.takeIf { it.isNotEmpty() }?.let { l -> { onOpen(l.random()) } })
        }
        val gridTop: LazyGridScope.() -> Unit = {
            item(span = { GridItemSpan(maxLineSpan) }, contentType = "numbers") {
                Numbers(here, works.second.size + (here?.size ?: 0), star, coming?.first, coming?.second, compact,
                    onComing = { coming?.first?.find?.let(onWanted) })
            }
            item(span = { GridItemSpan(maxLineSpan) }, contentType = "shelves") {
                Shelves(shelf, tabsAll, here?.size ?: 0, works.first.size + works.second.size, kind, order,
                    hasBoth = (works.first + works.second).let { l -> l.any { it.tv } && l.any { !it.tv } },
                    onShelf = { shelf = it }, onKind = { kind = it }, onOrder = { order = it }, down = firstWork.takeIf { shown.isNotEmpty() })
            }
            if (films == null) item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { LogoLoader(48.dp) }
            } else if (shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Text(if (shelf == Shelf.Here) "Nothing with ${person.name} on your server yet." + (if (tabsAll) " Everything they're in is under Everything." else "")
                    else "Nothing to show here.", color = Jb.textDim, fontSize = 15.sp, modifier = Modifier.padding(vertical = 18.dp))
            }
            itemsIndexed(shown, key = { _, w -> w.key }, contentType = { _, _ -> "work" }) { i, w ->
                Box(if (i == 0) Modifier.focusRequester(firstWork) else Modifier) {
                    WorkCard(api, w, cell) { w.item?.let(onOpen) ?: w.find?.let(onWanted) }
                }
            }
        }

        // the portrait, large and quiet behind the page, fading into it
        Hero(bigPhoto, compact)

        if (!compact) Row(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(Modifier.width(side).fillMaxHeight().verticalScroll(rememberScrollState())
                .padding(start = gutter, end = 8.dp, bottom = 32.dp)) {
                PageBack(onBack, inset = inset + gutter)
                Spacer(Modifier.height(18.dp))
                header(true)
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(cell),
                flingBehavior = rememberGlide(),
                contentPadding = PaddingValues(start = 24.dp, end = gutter, top = 76.dp, bottom = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
                modifier = Modifier.weight(1f).fillMaxHeight(),
            ) { gridTop() }
        } else LazyVerticalGrid(
            columns = GridCells.Adaptive(cell),
            flingBehavior = rememberGlide(),
            contentPadding = PaddingValues(start = gutter, end = gutter, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }, contentType = "head") {
                Column {
                    PageBack(onBack, inset = inset + gutter)
                    // room for the portrait above the name
                    Spacer(Modifier.height(170.dp))
                    header(false)
                }
            }
            gridTop()
        }
    }
}

/** Jobs that make a film theirs as much as a part in it does. */
private val MAKERS = setOf("Director", "Creator", "Screenplay", "Writer", "Producer", "Executive Producer")

/** The portrait across the top right (a phone: the top), blending into the dark page on its left and foot. */
@Composable
private fun Hero(photo: String?, compact: Boolean) {
    if (photo == null) return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = if (compact) maxWidth else maxWidth * 0.62f
        val h = if (compact) 460.dp else maxHeight * 0.92f
        Box(Modifier.align(Alignment.TopEnd).width(w).height(h).paintOnce()) {
            RowImage(photo, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
            // painted once: the left and foot melt into the page, the whole a little dimmed so words stand on it
            Box(Modifier.fillMaxSize().drawWithCache {
                val dim = Jb.bg.copy(alpha = if (compact) 0.25f else 0.38f)
                val left = Brush.horizontalGradient(0f to Jb.bg, 0.35f to Jb.bg.copy(alpha = 0.55f), 0.7f to Color.Transparent)
                val foot = Brush.verticalGradient(0f to Color.Transparent, 0.5f to Jb.bg.copy(alpha = 0.25f), 0.85f to Jb.bg.copy(alpha = 0.9f), 1f to Jb.bg)
                val top = Brush.verticalGradient(0f to Jb.bg.copy(alpha = 0.5f), 0.18f to Color.Transparent)
                onDrawBehind {
                    drawRect(dim)
                    if (!compact) drawRect(left)
                    drawRect(foot); drawRect(top)
                }
            })
        }
    }
}

/** Who they are: photo, name, what they do, Follow, then born/birthplace and the biography, each in its own card. */
@Composable
private fun Identity(person: Person, star: Star?, facts: Jellyfin.PersonFacts?, photo: String?, wide: Boolean, compact: Boolean,
                     following: Boolean?, favourite: Boolean, said: String?, onFollow: () -> Unit, onFavourite: () -> Unit,
                     start: StartFocus, onSurprise: (() -> Unit)?) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(if (wide) 112.dp else 92.dp).clip(RoundedCornerShape(26.dp)).background(Jb.surfaceHi)
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(26.dp))) {
                if (photo != null) RowImage(photo, Modifier.fillMaxSize(), alignment = Alignment.TopCenter)
                else Image(JbIcons.user, null, Modifier.align(Alignment.Center).size(40.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(person.name, fontSize = if (compact) 28.sp else 32.sp, fontWeight = FontWeight.Bold, lineHeight = if (compact) 32.sp else 36.sp,
                    letterSpacing = (-0.5).sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                roles(person, star).takeIf { it.isNotEmpty() }?.let {
                    Text(it.joinToString(" · "), fontSize = 14.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            JbButton(if (following == true) "Following" else "Follow", onFollow,
                icon = if (following == true) JbIcons.bellFilled else JbIcons.plus, primary = following != true, light = following == true,
                enabled = following != null, modifier = Modifier.startFocus(start))
            if (person.id.isNotBlank()) JbButton(null, onFavourite, icon = if (favourite) JbIcons.heartFilled else JbIcons.heart, round = true,
                light = true, tint = if (favourite) Jb.danger else null, description = if (favourite) "Remove from favourites" else "Add to favourites")
            if (onSurprise != null) JbButton(null, onSurprise, icon = JbIcons.spark, round = true, light = true, description = "Pick one of theirs for me")
        }
        said?.let { Text(it, fontSize = 13.sp, color = Jb.accent, lineHeight = 18.sp) }
        FactsCard(star, facts)
        (facts?.bio ?: star?.bio)?.takeIf { it.isNotBlank() }?.let { bio ->
            GlassCard {
                Text("Biography", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                ExpandableText(bio, lines = if (wide) 9 else 5, fontSize = 14.sp, lineHeight = 21.sp, color = Jb.textDim)
            }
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

@Composable
private fun GlassCard(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(Color(0xCC111114)).border(1.dp, Color.White.copy(alpha = 0.08f), shape)
        .padding(horizontal = 18.dp, vertical = 16.dp)) { content() }
}

/** Born (and their age), died, where they're from, and how long they've worked. */
@Composable
private fun FactsCard(star: Star?, facts: Jellyfin.PersonFacts?) {
    val born = facts?.born ?: star?.born
    val died = facts?.died ?: star?.died
    val place = facts?.birthplace ?: star?.birthplace
    fun day(iso: String?) = iso?.let { runCatching { java.time.LocalDate.parse(it.take(10)) }.getOrNull() }
    val b = day(born); val d = day(died)
    val age = b?.let { java.time.Period.between(it, d ?: java.time.LocalDate.now()).years }
    val first = star?.works?.mapNotNull { it.find.year?.toIntOrNull() }?.filter { it > 1880 }?.minOrNull()
    val rows = buildList {
        if (b != null) add(Triple(JbIcons.spark, "Born", app.sykino.client.data.formatDate(born!!).orEmpty() + (if (d == null && age != null) "  ($age)" else "")))
        if (d != null) add(Triple(JbIcons.moon, "Died", app.sykino.client.data.formatDate(died!!).orEmpty() + (age?.let { "  (aged $it)" } ?: "")))
        if (!place.isNullOrBlank()) add(Triple(JbIcons.pin, "From", place))
        if (first != null) add(Triple(JbIcons.film, "Working", "since $first"))
    }
    if (rows.isEmpty()) return
    GlassCard {
        rows.forEachIndexed { i, (icon, label, value) ->
            Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(icon, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
                Text(label, fontSize = 13.5.sp, color = Jb.textFaint, modifier = Modifier.padding(start = 10.dp).width(70.dp))
                Text(value, fontSize = 14.sp, color = Jb.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (i < rows.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.05f)))
        }
    }
}

/**
 * A few numbers to look at: how many of theirs are on the server and how many of those watched (a bar), their best
 * rated one here, what they're in most (a genre), and their next one coming out.
 */
@Composable
private fun Numbers(here: List<Item>?, total: Int, star: Star?, next: Work?, nextDay: java.time.LocalDate?, compact: Boolean, onComing: () -> Unit) {
    if (here == null) return
    val seen = here.count { it.played }
    val best = here.filter { (it.communityRating ?: 0.0) > 0 }.maxByOrNull { it.communityRating!! }
    val genre = here.flatMap { it.genres }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.takeIf { it.value >= 2 }?.key
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Tile("On your server", here.size.toString(), if (star != null && total > here.size) "of $total they're in" else if (here.size == 1) "film or show" else "films and shows") {
            if (here.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Box(Modifier.width(140.dp).height(4.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.08f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(seen / here.size.toFloat()).clip(RoundedCornerShape(50)).background(Jb.accent))
                }
                Spacer(Modifier.height(5.dp))
                Text(if (seen == here.size) "You've seen them all" else "You've seen $seen", fontSize = 12.sp, color = Jb.textDim)
            }
        }
        if (best != null) Tile("Best rated here", "★ " + "%.1f".format(java.util.Locale.ROOT, best.communityRating), best.name)
        if (genre != null) Tile("Mostly in", genre, "on your server")
        if (next != null && nextDay != null) Tile("Coming next", next.title, app.sykino.client.data.formatDate(nextDay.toString()).orEmpty(), onClick = onComing)
    }
}

@Composable
private fun Tile(label: String, big: String, small: String, onClick: (() -> Unit)? = null, extra: @Composable () -> Unit = {}) {
    val shape = RoundedCornerShape(18.dp)
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsFocusedAsState()
    Column(Modifier.widthIn(min = 150.dp, max = 240.dp).clip(shape).background(Color(0xB3111114))
        .border(1.dp, if (lit && LocalIsTv.current) Jb.focus else Color.White.copy(alpha = 0.08f), shape)
        .then(if (onClick != null) Modifier.clickable(interactionSource = source, indication = null, onClick = onClick) else Modifier)
        .padding(horizontal = 16.dp, vertical = 13.dp)) {
        Text(label.uppercase(), fontSize = 11.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold, color = Jb.textFaint)
        Spacer(Modifier.height(4.dp))
        Text(big, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(small, fontSize = 12.5.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        extra()
    }
}

/** On your server / Everything, then which kind and in what order. */
@Composable
private fun Shelves(shelf: Shelf, hasAll: Boolean, hereCount: Int, allCount: Int, kind: Kind, order: Order, hasBoth: Boolean,
                    onShelf: (Shelf) -> Unit, onKind: (Kind) -> Unit, onOrder: (Order) -> Unit, down: FocusRequester?) {
    val toFirst = if (down != null) Modifier.focusProperties { this.down = down } else Modifier
    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (shelf == Shelf.Here) "On your server" else "Everything they're in", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).then(toFirst), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (hasAll) {
                RailPill("On your server", shelf == Shelf.Here, count = null, hint = hereCount.toString()) { onShelf(Shelf.Here) }
                RailPill("Everything", shelf == Shelf.All, hint = allCount.toString()) { onShelf(Shelf.All) }
                Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(22.dp).background(Color.White.copy(alpha = 0.12f)))
            }
            if (hasBoth) RailPill(kind.label, kind != Kind.Both, icon = JbIcons.filter) { onKind(Kind.entries[(kind.ordinal + 1) % Kind.entries.size]) }
            RailPill(order.label, false, icon = JbIcons.list) { onOrder(Order.entries[(order.ordinal + 1) % Order.entries.size]) }
        }
    }
}

/** A poster with its name, year and kind, their part in it, its rating, and whether it's watched or not on the server yet. */
@Composable
private fun WorkCard(api: Jellyfin, w: Work, width: Dp, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit = remember { mutableStateOf(false) }
    val density = LocalDensity.current
    w.item?.let { GetReady(api, it, source) }
    Column(Modifier.hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).posterHover(source, RoundedCornerShape(12.dp), lit = lit)
            .background(Color.White.copy(alpha = 0.05f))) {
            val picture = w.item?.let { gridPoster(api, it, with(density) { width.roundToPx() }) } ?: w.find?.poster
            if (picture != null) RowImage(picture, Modifier.fillMaxSize(), alignment = Alignment.TopCenter)
            else Text(w.title, color = Jb.textFaint, fontSize = 13.sp, maxLines = 3, modifier = Modifier.align(Alignment.Center).padding(8.dp))
            // not on the server: dimmed a little, with where it stands
            if (!w.here) {
                Box(Modifier.fillMaxSize().background(Jb.bg.copy(alpha = 0.28f)))
                val (label, color) = when (w.find?.wanted) {
                    Wanted.Asked -> "Asked for" to Jb.accent
                    Wanted.Coming -> "On its way" to Jb.accent
                    Wanted.Here, Wanted.Some -> "On the server" to Jb.text
                    else -> "Not here yet" to Jb.textDim
                }
                Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1,
                    modifier = Modifier.align(Alignment.TopStart).padding(7.dp).clip(RoundedCornerShape(50))
                        .background(Color(0xD90A0A0C)).padding(horizontal = 8.dp, vertical = 3.dp))
            } else if (w.item?.played == true) Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(22.dp).clip(RoundedCornerShape(50))
                .background(Jb.accent), contentAlignment = Alignment.Center) {
                Image(JbIcons.check, "Watched", Modifier.size(14.dp), colorFilter = ColorFilter.tint(Jb.onAccent))
            }
        }
        run {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Top) {
                androidx.compose.foundation.text.BasicText(w.title, Modifier.weight(1f),
                    androidx.compose.material3.LocalTextStyle.current.merge(fontSize = 13.5.sp, fontWeight = FontWeight.Medium), maxLines = 2,
                    overflow = TextOverflow.Ellipsis, color = { if (lit.value) Jb.text else Color(0xFFDCD9E0) })
                w.rating?.takeIf { it > 0 }?.let { r ->
                    Text("★ " + "%.1f".format(java.util.Locale.ROOT, r), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Jb.accent,
                        modifier = Modifier.padding(start = 6.dp).clip(RoundedCornerShape(50)).background(Jb.accent.copy(alpha = 0.12f))
                            .padding(horizontal = 6.dp, vertical = 2.dp))
                }
            }
            Text(listOfNotNull(w.year?.toString(), if (w.tv) "Show" else "Film").joinToString(" · "), fontSize = 12.sp, color = Jb.textFaint,
                maxLines = 1, modifier = Modifier.padding(top = 2.dp))
            w.said.takeIf { it.isNotBlank() }?.let {
                Text(it, fontSize = 12.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

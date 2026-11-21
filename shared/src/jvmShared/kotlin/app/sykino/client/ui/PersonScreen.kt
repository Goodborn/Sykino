// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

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
            val ok = api.setFollowing(Followed(person.id, tmdbId ?: 0, person.name, java.time.LocalDate.now()), !now)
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
                        today: java.time.LocalDate = java.time.LocalDate.now()) {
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
    fun dateOf(w: Work) = w.date?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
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
        val roomy = maxWidth >= 900.dp
        val sideWidth = if (maxWidth >= 1150.dp) 420.dp else 340.dp
        val gutter = pageGutter(maxWidth, phone)
        val inset = WindowInsets.safeDrawing.asPaddingValues().calculateStartPadding(LayoutDirection.Ltr)
        val firstWork = remember { FocusRequester() }
        val start = rememberStartFocus(LocalIsTv.current, person.id)
        val highlights: @Composable (Modifier, Boolean) -> Unit = { m, stacked ->
            Highlights(api, latest, coming, today, stacked, phone, m, open)
        }

        LazyVerticalGrid(
            columns = if (phone) GridCells.Fixed(3) else GridCells.Adaptive(if (maxWidth > 1500.dp) 160.dp else 148.dp),
            flingBehavior = rememberGlide(),
            contentPadding = PaddingValues(start = gutter, end = gutter, bottom = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(if (phone) 10.dp else 18.dp),
            verticalArrangement = Arrangement.spacedBy(if (phone) 18.dp else 26.dp),
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }, contentType = "head") {
                Column {
                    PageBack(onBack, inset = inset + gutter)
                    if (phone) Column(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Avatar(photo, 104.dp, following == true)
                        Spacer(Modifier.height(16.dp))
                        Identity(person, star, facts, centred = true)
                        Spacer(Modifier.height(18.dp))
                        Actions(person, following, films, onFollow, onOpen, start)
                        said?.let { Text(it, fontSize = 12.5.sp, color = Jb.accent, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp)) }
                        Bio(facts, star, Modifier.padding(top = 18.dp))
                        highlights(Modifier.fillMaxWidth().padding(top = 18.dp), false)
                    } else Column {
                        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.Top) {
                            Avatar(photo, if (roomy) 168.dp else 144.dp, following == true)
                            Spacer(Modifier.width(30.dp))
                            Column(Modifier.weight(1f)) {
                                Identity(person, star, facts, centred = false)
                                Spacer(Modifier.height(18.dp))
                                Actions(person, following, films, onFollow, onOpen, start)
                                said?.let { Text(it, fontSize = 13.sp, color = Jb.accent, modifier = Modifier.padding(top = 10.dp)) }
                                Bio(facts, star, Modifier.padding(top = 16.dp).widthIn(max = 900.dp), lines = 2)
                            }
                        }
                        highlights(Modifier.fillMaxWidth().padding(top = 26.dp), false)
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }, contentType = "bar") {
                ShelfBar(seenCount, pool.size, seenFilter, { seenFilter = it }, films != null, shelf, works.second.isNotEmpty(), works.first.size,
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
        PickBar(picking, films.orEmpty(), api, phone)
    }
}

/** Their photo, softly rounded, with a thin champagne ring while they're followed. */
@Composable
private fun Avatar(photo: String?, size: Dp, followed: Boolean) {
    val shape = RoundedCornerShape(size * 0.3f)
    Box(Modifier.size(size).border(if (followed) 2.dp else 1.dp, if (followed) Jb.accent else Color.White.copy(alpha = 0.12f), shape)
        .padding(if (followed) 4.dp else 0.dp).clip(RoundedCornerShape(size * 0.3f - (if (followed) 4.dp else 0.dp))).background(Jb.surfaceHi)) {
        if (photo != null) RowImage(photo, Modifier.fillMaxSize(), alignment = Alignment.TopCenter)
        else Image(JbIcons.user, null, Modifier.align(Alignment.Center).size(size * 0.36f), colorFilter = ColorFilter.tint(Jb.textFaint))
    }
}

/** What they do (small capitals), their name, and three small pills: age and birthday, where from, working since. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Identity(person: Person, star: Star?, facts: Jellyfin.PersonFacts?, centred: Boolean) {
    val roles = roles(person, star)
    Column(horizontalAlignment = if (centred) Alignment.CenterHorizontally else Alignment.Start) {
        if (roles.isNotEmpty()) Text(roles.joinToString("  ·  ").uppercase(), fontSize = 11.5.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.SemiBold,
            color = Jb.accent, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 6.dp))
        Text(person.name, fontSize = if (centred) 30.sp else 44.sp, fontWeight = FontWeight.Bold, letterSpacing = if (centred) (-0.6).sp else (-1.2).sp,
            lineHeight = if (centred) 34.sp else 48.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = if (centred) TextAlign.Center else null)
        val pills = facts(star, facts)
        if (pills.isNotEmpty()) FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, if (centred) Alignment.CenterHorizontally else Alignment.Start),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            pills.forEach { (icon, text) -> FactPill(icon, text) }
        }
    }
}

@Composable
private fun FactPill(icon: ImageVector, text: String) {
    Row(Modifier.clip(RoundedCornerShape(50)).background(glassFill).border(1.dp, glassEdge, RoundedCornerShape(50))
        .padding(start = 10.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(icon, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
        Spacer(Modifier.width(7.dp))
        Text(text, fontSize = 12.5.sp, color = Jb.textDim, maxLines = 1)
    }
}

/** Age with birthday (or the years they lived), birthplace shortened to town and country, the year they started. */
private fun facts(star: Star?, facts: Jellyfin.PersonFacts?): List<Pair<ImageVector, String>> {
    fun day(iso: String?) = iso?.let { runCatching { java.time.LocalDate.parse(it.take(10)) }.getOrNull() }
    val b = day(facts?.born ?: star?.born); val d = day(facts?.died ?: star?.died)
    val place = (facts?.birthplace ?: star?.birthplace)?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
        ?.let { p -> if (p.size > 2) listOf(p.first(), p.last()) else p }?.joinToString(", ")
    val first = star?.works?.mapNotNull { it.find.year?.toIntOrNull() }?.filter { it > 1880 }?.minOrNull()
    return buildList {
        if (b != null && d == null) add(JbIcons.spark to "${java.time.Period.between(b, java.time.LocalDate.now()).years} · " + (app.sykino.client.data.formatDate(b.toString()) ?: b.year))
        if (b != null && d != null) add(JbIcons.moon to "${b.year} – ${d.year} · aged ${java.time.Period.between(b, d).years}")
        if (!place.isNullOrBlank()) add(JbIcons.pin to place)
        if (first != null) add(JbIcons.film to "Since $first")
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

/** Follow and "pick one for me" (a random unwatched one of theirs on the server). */
@Composable
private fun Actions(person: Person, following: Boolean?, films: List<Item>?, onFollow: () -> Unit,
                    onOpen: (Item) -> Unit, start: StartFocus) {
    val pick = films?.filter { !app.sykino.client.data.PlayedMarks.of(it.id, it.played) }?.ifEmpty { films }?.takeIf { it.isNotEmpty() }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        JbButton(if (following == true) "Following" else "Follow", onFollow,
            icon = if (following == true) JbIcons.check else JbIcons.plus, primary = following != true, light = following == true,
            enabled = following != null, modifier = Modifier.startFocus(start))
        if (pick != null) JbButton(null, { onOpen(pick.random()) }, icon = JbIcons.spark, round = true, light = true, description = "Pick one of theirs for me")
    }
}

/** A few lines of their biography, the rest a tap away. */
@Composable
private fun Bio(facts: Jellyfin.PersonFacts?, star: Star?, modifier: Modifier, lines: Int = 3) {
    val bio = (facts?.bio ?: star?.bio)?.trim()?.takeIf { it.isNotBlank() } ?: return
    Box(modifier) { ExpandableText(bio, lines = lines, fontSize = 14.sp, lineHeight = 21.sp, color = Jb.textDim) }
}

/** Their newest film or show out and the next one coming: two feature cards, side by side or one above the other. */
@Composable
private fun Highlights(api: Jellyfin, latest: Pair<Work, java.time.LocalDate>?, coming: Pair<Work, java.time.LocalDate>?, today: java.time.LocalDate,
                       stacked: Boolean, phone: Boolean, modifier: Modifier, onOpen: (Work) -> Unit) {
    if (latest == null && coming == null) return
    val cards = listOfNotNull(
        latest?.let { (w, day) ->
            val new = java.time.temporal.ChronoUnit.DAYS.between(day, today) < 60
            Feature(w, "Latest release", app.sykino.client.data.formatDate(day.toString()) ?: day.year.toString(),
                if (new) "NEW" to "out now" else day.year.toString() to "released")
        },
        coming?.let { (w, day) -> Feature(w, "Coming next", app.sykino.client.data.formatDate(day.toString()) ?: day.year.toString(), countdown(today, day)) },
    )
    if (stacked) Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        cards.forEach { f -> FeatureCard(api, f, phone, Modifier.fillMaxWidth()) { onOpen(f.work) } }
    } else Row(modifier, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        cards.forEach { f -> FeatureCard(api, f, phone, Modifier.weight(1f)) { onOpen(f.work) } }
        if (cards.size == 1) Spacer(Modifier.weight(1f))
    }
}

/** One highlighted film: what it is to them ([label]), its day, and the big corner ([corner]: "3" over "months", "NEW" over "out now"). */
private data class Feature(val work: Work, val label: String, val day: String, val corner: Pair<String, String>)

/** How long until [day]: the number and its word ("3" "months", "12" "days"); today is "Out" "today". */
private fun countdown(today: java.time.LocalDate, day: java.time.LocalDate): Pair<String, String> {
    val days = java.time.temporal.ChronoUnit.DAYS.between(today, day)
    val months = java.time.temporal.ChronoUnit.MONTHS.between(today, day)
    return when {
        days <= 0 -> "Out" to "today"
        days == 1L -> "1" to "day"
        days < 14 -> days.toString() to "days"
        days < 60 -> (days / 7).toString() to "weeks"
        months < 24 -> months.toString() to if (months == 1L) "month" else "months"
        else -> (months / 12).toString() to "years"
    }
}

/**
 * A feature card. Wide screens: the poster, then the words on a calm solid panel (a gold label, the name, its day,
 * whether it's on the server), then the film's own picture on the right, fading in from the panel, with the countdown
 * (or NEW) on it; the words never lie on the picture. Phones: the picture on top with its badge, the words under it.
 * Under the mouse or the remote only the edge lights up.
 */
@Composable
private fun FeatureCard(api: Jellyfin, f: Feature, phone: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val w = f.work
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val lit = hovered || focused
    val shape = RoundedCornerShape(if (phone) 18.dp else 22.dp)
    val panel = Color(0xFF16161A)
    val poster = w.item?.let { i -> i.imageTags["Primary"]?.let { api.image(i.id, "Primary", 300, it) } } ?: w.find?.poster
    val backdrop = w.item?.let { i -> i.backdropTags.firstOrNull()?.let { api.image(i.id, "Backdrop", 1280, it) } } ?: w.find?.backdrop
    val played = w.item?.let { app.sykino.client.data.PlayedMarks.of(it.id, it.played) } == true
    val status = when {
        w.here -> if (played) "Watched" else "On your server"
        w.find?.wanted == Wanted.Asked -> "Asked for"
        w.find?.wanted == Wanted.Coming -> "On its way"
        w.find?.wanted == Wanted.Here || w.find?.wanted == Wanted.Some -> "On your server"
        else -> null
    }
    val base = Modifier.clip(shape).background(panel)
        .border(if (lit && LocalIsTv.current) 2.dp else 1.dp, if (lit) Brush.linearGradient(listOf(Jb.focus, Jb.accent)) else Jb.cardBorder, shape)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
    val label: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(Jb.gold))
            Text(f.label.uppercase(), fontSize = if (phone) 10.sp else 11.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Bold, color = Jb.accent,
                maxLines = 1, modifier = Modifier.padding(start = 7.dp))
        }
    }
    val badge: @Composable (Modifier) -> Unit = { m ->
        Column(m.clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.6f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp)).padding(horizontal = 11.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(f.corner.first, fontSize = if (f.corner.first.length > 3) (if (phone) 13.sp else 15.sp) else if (phone) 16.sp else 22.sp, fontWeight = FontWeight.ExtraBold,
                color = if (f.corner.first == "NEW") Jb.gold else Color.White, lineHeight = if (phone) 20.sp else 24.sp, maxLines = 1)
            Text(f.corner.second.uppercase(), fontSize = 8.5.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = 0.72f), lineHeight = 10.sp, maxLines = 1)
        }
    }
    val picture: @Composable (Modifier) -> Unit = { m ->
        Box(m.background(Jb.surfaceHi)) {
            (backdrop ?: poster)?.let { RowImage(it, Modifier.fillMaxSize().graphicsLayer { alpha = if (lit) 1f else 0.88f }) }
        }
    }
    BoxWithConstraints(modifier) {
    // a narrow card (a phone, a tablet's half) stacks the picture over the words; a wide one puts them side by side
    val stacked = phone || maxWidth < 400.dp
    if (stacked) Column(base.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().aspectRatio(if (phone) 16f / 9f else 2.4f)) {
            picture(Modifier.fillMaxSize())
            badge(Modifier.align(Alignment.TopEnd).padding(8.dp))
        }
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            label()
            Text(w.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(f.day, status).joinToString(" · "), fontSize = 11.5.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else Box(base.fillMaxWidth().height(164.dp)) {
        // the picture on the right, fading in from the panel, so the words beside it stay on calm colour
        Box(Modifier.fillMaxHeight().fillMaxWidth(0.42f).align(Alignment.CenterEnd)) {
            picture(Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to panel, 0.35f to panel.copy(alpha = 0.35f), 0.6f to Color.Transparent)))
            badge(Modifier.align(Alignment.TopEnd).padding(12.dp))
        }
        Row(Modifier.fillMaxHeight().fillMaxWidth(0.6f).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (poster != null) Box(Modifier.fillMaxHeight().aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp))
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))) { RowImage(poster, Modifier.fillMaxSize()) }
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                label()
                Text(w.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp, lineHeight = 26.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(f.day, fontSize = 13.sp, color = Jb.textDim, maxLines = 1)
                    if (status != null) Text(status, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Jb.accent, maxLines = 1,
                        modifier = Modifier.padding(start = 10.dp).clip(RoundedCornerShape(50)).background(Jb.accent.copy(alpha = 0.10f))
                            .border(1.dp, Jb.accent.copy(alpha = 0.3f), RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 3.dp))
                }
            }
        }
    }
    }
}

/**
 * On your server / Everything as one segmented switch (with counts), a small ring for how many of those here are watched,
 * and two lists to pick the kind and the order.
 */
@Composable
private fun ShelfBar(seen: Int, of: Int, seenFilter: SeenFilter, onSeen: (SeenFilter) -> Unit, loaded: Boolean, shelf: Shelf, hasAll: Boolean, hereCount: Int, allCount: Int, kind: Kind, order: Order, hasBoth: Boolean,
                     phone: Boolean, onShelf: (Shelf) -> Unit, onKind: (Kind) -> Unit, onOrder: (Order) -> Unit, down: FocusRequester?) {
    val toFirst = if (down != null) Modifier.focusProperties { this.down = down } else Modifier
    val switch: @Composable (Modifier) -> Unit = { m ->
        Row(m.clip(RoundedCornerShape(50)).background(glassFill).border(1.dp, glassEdge, RoundedCornerShape(50)).padding(4.dp)) {
            Segment("On your server", hereCount, shelf == Shelf.Here, Modifier.weight(1f, fill = phone)) { onShelf(Shelf.Here) }
            if (hasAll) Segment("Everything", allCount, shelf == Shelf.All, Modifier.weight(1f, fill = phone)) { onShelf(Shelf.All) }
        }
    }
    val pickers: @Composable () -> Unit = {
        var open by remember { mutableStateOf<String?>(null) }
        if (hasBoth) Box {
            Picker(JbIcons.filter, kind.label, kind != Kind.Both) { open = "kind" }
            if (open == "kind") DropMenu(Kind.entries.map { it.label }, kind.ordinal, { onKind(Kind.entries[it]); open = null }, { open = null })
        }
        Box {
            Picker(JbIcons.list, order.label, false) { open = "order" }
            if (open == "order") DropMenu(Order.entries.map { it.label }, order.ordinal, { onOrder(Order.entries[it]); open = null }, { open = null })
        }
    }
    val ring: @Composable () -> Unit = {
        var open by remember { mutableStateOf(false) }
        if (loaded && (of > 0 || seenFilter != SeenFilter.Any)) Box {
            SeenRing(seen, of, seenFilter) { open = true }
            if (open) DropMenu(listOf("All  ·  ${of}", "Seen  ·  $seen", "Not seen  ·  ${of - seen}"), seenFilter.ordinal,
                { onSeen(SeenFilter.entries[it]); open = false }, { open = false })
        }
    }
    if (phone) Column(Modifier.padding(top = 10.dp).then(toFirst), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        switch(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            pickers()
            Spacer(Modifier.weight(1f))
            ring()
        }
    } else Row(Modifier.fillMaxWidth().padding(top = 8.dp).then(toFirst), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        switch(Modifier)
        Spacer(Modifier.width(6.dp))
        ring()
        Spacer(Modifier.weight(1f))
        pickers()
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
private fun Picker(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    Row(Modifier.height(36.dp).clip(RoundedCornerShape(50)).background(if (lit || hovered) Jb.focus.copy(alpha = 0.10f) else glassFill)
        .border(1.dp, if (on) Jb.accent.copy(alpha = 0.5f) else glassEdge, RoundedCornerShape(50)).tvRing(lit, RoundedCornerShape(50))
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .padding(start = 12.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(icon, null, Modifier.size(15.dp), colorFilter = ColorFilter.tint(if (on) Jb.accent else Jb.textDim))
        Spacer(Modifier.width(7.dp))
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Jb.text, maxLines = 1)
        Image(JbIcons.chevron, null, Modifier.padding(start = 4.dp).size(14.dp).graphicsLayer { rotationZ = 90f }, colorFilter = ColorFilter.tint(Jb.textFaint))
    }
}

/**
 * How many of what's shown they've seen, as a ring that fills (and moves when the tab, the kind or a tick changes it);
 * a tap opens All / Seen / Not seen to show only those.
 */
@Composable
private fun SeenRing(seen: Int, of: Int, filter: SeenFilter, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val part by androidx.compose.animation.core.animateFloatAsState(if (of == 0) 0f else seen / of.toFloat(),
        androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.FastOutSlowInEasing), label = "seenRing")
    val on = filter != SeenFilter.Any
    val all = of > 0 && seen == of
    val shape = RoundedCornerShape(50)
    Row(Modifier.height(44.dp).clip(shape)
        .background(Brush.horizontalGradient(listOf(Jb.accent.copy(alpha = if (lit || hovered) 0.20f else 0.11f), Color.White.copy(alpha = 0.03f))))
        .border(1.dp, if (on || lit) Jb.accent.copy(alpha = 0.55f) else Jb.accent.copy(alpha = 0.18f), shape).tvRing(lit, shape)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .padding(start = 5.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        // the ring: a champagne-to-gold arc with a soft glow under it, the share seen written inside
        Box(Modifier.size(34.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(34.dp)) {
                val stroke = 3.dp.toPx()
                val inset = stroke / 2 + 2.dp.toPx()
                val box = Size(size.width - inset * 2, size.height - inset * 2)
                val at = Offset(inset, inset)
                drawArc(Color.White.copy(alpha = 0.10f), 0f, 360f, false, at, box, style = Stroke(stroke))
                if (part > 0f) {
                    val sweep = Brush.sweepGradient(listOf(Color(0xFFFFE7A8), Jb.gold, Color(0xFFFFA63D), Color(0xFFFFE7A8)), center)
                    drawArc(Jb.gold.copy(alpha = 0.22f), -90f, 360f * part, false, at, box, style = Stroke(stroke * 2.6f, cap = StrokeCap.Round))
                    drawArc(sweep, -90f, 360f * part, false, at, box, style = Stroke(stroke, cap = StrokeCap.Round))
                }
            }
            if (all) Image(JbIcons.check, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(Jb.gold))
            else Text("${if (of == 0) 0 else (seen * 100 / of)}%", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Jb.text, maxLines = 1)
        }
        Spacer(Modifier.width(10.dp))
        androidx.compose.animation.AnimatedContent(Triple(seen, of, filter), label = "seenWords",
            transitionSpec = { (androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { it / 2 }) togetherWith
                (androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { -it / 2 }) }) { (s, o, f) ->
            Column(verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(s.toString(), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Jb.text, maxLines = 1, lineHeight = 16.sp)
                    Text(" / $o", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = Jb.textDim, maxLines = 1, lineHeight = 16.sp)
                }
                Text(when (f) { SeenFilter.Any -> if (all) "ALL SEEN" else "SEEN"; SeenFilter.Yes -> "SEEN ONLY"; SeenFilter.No -> "NOT SEEN ONLY" },
                    fontSize = 9.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold, color = Jb.accent.copy(alpha = 0.85f), maxLines = 1, lineHeight = 11.sp)
            }
        }
        Image(JbIcons.chevron, null, Modifier.padding(start = 8.dp).size(14.dp).graphicsLayer { rotationZ = 90f }, colorFilter = ColorFilter.tint(Jb.textFaint))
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
                val (label, color) = when (w.find?.wanted) {
                    Wanted.Asked -> "Asked" to Jb.accent
                    Wanted.Coming -> "On its way" to Jb.accent
                    Wanted.Here, Wanted.Some -> "Here" to Jb.text
                    else -> "Not here" to Jb.textDim
                }
                Text(label, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp).clip(RoundedCornerShape(50))
                        .background(Color(0xD90A0A0C)).padding(horizontal = 7.dp, vertical = 2.dp))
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
                Text("  ★ " + "%.1f".format(java.util.Locale.ROOT, r), fontSize = 12.sp, color = Jb.accent.copy(alpha = 0.85f), maxLines = 1)
            }
        }
    }
}

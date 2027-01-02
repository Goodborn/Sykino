// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.format
import app.sykino.sys.time.*
import app.sykino.sys.fmt
import app.sykino.sys.nowMs
import app.sykino.sys.urlEncode
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import app.sykino.client.data.roomFor
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Credit
import app.sykino.client.data.Findable
import app.sykino.client.data.objects
import app.sykino.client.data.Item
import app.sykino.client.data.Person
import app.sykino.client.data.More
import app.sykino.client.data.Progress
import app.sykino.client.data.Wanted
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Instant

/** The film or show on the server already, found by its name and TMDB id; null when it isn't there (yet). */
internal suspend fun onServer(api: app.sykino.client.data.Jellyfin, f: Findable): String? {
    val q = urlEncode(f.title)
    val o = api.getObj("/Items?searchTerm=$q&IncludeItemTypes=${if (f.tv) "Series" else "Movie"}&Recursive=true&Fields=ProviderIds&Limit=20")
    return o.optJSONArray("Items").objects()
        .firstOrNull { it.optJSONObject("ProviderIds")?.optString("Tmdb") == f.tmdbId.toString() }?.optString("Id")?.ifBlank { null }
}

/** Opens the page of a film or show that isn't on the server yet (null where there's no such page: the sheet then). */
val LocalOpenWanted = staticCompositionLocalOf<((Findable) -> Unit)?> { null }

/** What the pages of films not here yet last learned (asked for, on its way, here), so the tiles they came from say the same. */
internal object AskedFor {
    private val latest = mutableStateMapOf<String, Findable>()
    private fun key(f: Findable) = "${f.tv}/${f.tmdbId}"
    private val deletedAt = mutableMapOf<String, Long>()
    fun note(f: Findable) {
        latest[key(f)] = f
        if (f.wanted == Wanted.None) deletedAt[key(f)] = nowMs() else deletedAt.remove(key(f))
    }
    /** The owner said no: it can be asked for again (unlike a deletion, a fresher list saying it's asked for again wins). */
    fun declined(tv: Boolean, tmdbId: Int) {
        val k = "$tv/$tmdbId"
        latest[k]?.let { latest[k] = it.copy(wanted = Wanted.None, quiet = false) }
        deletedAt.remove(k)
    }
    /**
     * What a tile shows: what a page learned, unless the tile's own (fresher) list is further along, say approved
     * since it was asked for. A deletion stands for a while, as lists still say what was there before it.
     */
    fun latest(f: Findable): Findable {
        val k = key(f)
        val noted = latest[k] ?: return f
        val deleted = deletedAt[k]?.let { nowMs() - it < 10 * 60_000 } == true
        return if (!deleted && f.wanted.ordinal > noted.wanted.ordinal && f.wanted != Wanted.Blocked) f else f.copy(wanted = noted.wanted, quiet = noted.quiet)
    }
    /** Their own requests as Seerr has them now ([app.sykino.client.data.ReadyCheck]): tiles noted as asked for move on (approved, on its way, here). */
    fun sync(mine: List<app.sykino.client.data.FilmRequest>) {
        val seen = mutableSetOf<String>()
        // newest first: only the latest request for each says where it stands
        for (r in mine) {
            val k = "${r.tv}/${r.tmdbId}"
            if (!seen.add(k)) continue
            val noted = latest[k] ?: continue
            if (r.state == 3) { if (noted.wanted == Wanted.Asked) declined(r.tv, r.tmdbId); continue }
            if (r.wanted != Wanted.None && (r.wanted != noted.wanted || r.quiet != noted.quiet) && k !in deletedAt) latest[k] = noted.copy(wanted = r.wanted, quiet = r.quiet)
        }
    }
}

private const val ON_ITS_WAY = "On its way. It shows up in Sykino by itself when it's here."

/**
 * A film or show that isn't on the server yet, drawn like a film's own page (big picture, title, facts, story) but
 * with only one thing to do: ask for it. Nothing else is on it (no watched, favourite, edit or delete), as there's
 * nothing on the server yet for them to work on. Once it's on its way the download's progress shows, and when it's
 * here the page takes you to the film's real page.
 */
@Composable
fun WantedScreen(start: Findable, onOpen: (Item) -> Unit, onBack: () -> Unit,
                 /** Someone in it, as the server knows them (a blank id when it doesn't), and their TMDB picture. */
                 onPerson: (Person, String?) -> Unit = { _, _ -> },
                 /** Where it stood when last looked at (tests paint each state from it, without a server). */
                 seen: app.sykino.client.data.Standing? = null, seenMore: More? = null) {
    BackHandler(onBack = onBack)
    val requests = LocalRequests.current
    val api = LocalApi.current
    val platform = app.sykino.client.LocalPlatform.current
    val scope = rememberCoroutineScope()
    var f by remember(start.tmdbId) { mutableStateOf(AskedFor.latest(start)) }
    var more by remember(start.tmdbId) { mutableStateOf(seenMore) }
    var progress by remember(start.tmdbId) { mutableStateOf(seen?.progress) }
    var jellyfinId by remember(start.tmdbId) { mutableStateOf(seen?.jellyfinId) }
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    // a show's seasons to ask for (the first to start with), listed once Seerr says how many there are
    var seasons by remember { mutableStateOf<List<Int>>(emptyList()) }
    var picked by remember { mutableStateOf(setOf(1)) }
    var allSeasons by remember { mutableStateOf(false) }
    var asks by remember { mutableStateOf(0) }
    // said yes to but not downloading, and why (not out yet, no sources, nothing found): shown in place of the download card
    var notYet by remember(start.tmdbId) { mutableStateOf<app.sykino.client.data.NotYet?>(null) }
    // the owner's way to pick a copy by hand (null for everyone else); opened at once when Server admin asked for it
    var picker by remember(start.tmdbId) { mutableStateOf<app.sykino.client.data.Board?>(null) }
    var choosing by remember(start.tmdbId) { mutableStateOf(CopyPickerStart.tmdbId == start.tmdbId).also { CopyPickerStart.tmdbId = null } }
    LaunchedEffect(start.tmdbId) { if (api?.session?.isAdmin == true) picker = runCatching { requests?.copyPicker() }.getOrNull() }
    var about by remember { mutableStateOf(false) }
    // the person being looked for on the server (one at a time, so a double tap opens one page)
    var finding by remember { mutableStateOf<Int?>(null) }

    fun moved(w: Wanted) {
        if (w != f.wanted) { f = f.copy(wanted = w); AskedFor.note(f) }
        // "On its way" no longer holds once it's here
        if (w == Wanted.Here || w == Wanted.Some) said = null
    }

    LaunchedEffect(start.tmdbId) {
        val seerr = requests?.seerr() ?: return@LaunchedEffect
        more = runCatching { seerr.more(start.tmdbId, start.tv) }.getOrNull()
        if (start.tv) seasons = runCatching { seerr.seasonNumbers(start.tmdbId) }.getOrDefault(emptyList())
    }
    // where it stands, again and again while the page is open: every few seconds while it downloads (Seerr itself learns about once a minute), now and then while it waits
    val pageTop = LocalPageTop.current
    LaunchedEffect(start.tmdbId, asks) {
        val seerr = requests?.seerr() ?: return@LaunchedEffect
        while (true) {
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            runCatching { seerr.standing(start.tmdbId, start.tv) }.getOrNull()?.let { s ->
                // Seerr says nothing for a moment after a yes: keep what the asking said until it knows more (or says no)
                if (s.declined && f.wanted == Wanted.Asked) { f = f.copy(wanted = Wanted.None); AskedFor.declined(f.tv, f.tmdbId) }
                else if (s.wanted != Wanted.None || f.wanted == Wanted.None) moved(s.wanted)
                progress = s.progress
                jellyfinId = s.jellyfinId
            }
            // Seerr hears it's here only minutes after Jellyfin has it: look on the server too, so the page turns to play at once
            // (Seerr can still say "asked" for a request already said yes to)
            if (api != null && jellyfinId == null && (f.wanted == Wanted.Asked || f.wanted == Wanted.Coming || f.wanted == Wanted.Some || progress != null))
                runCatching { onServer(api, f) }.getOrNull()?.let { id -> jellyfinId = id; moved(if (f.tv) Wanted.Some else Wanted.Here) }
            when {
                f.wanted == Wanted.Here || f.wanted == Wanted.Blocked -> return@LaunchedEffect
                f.wanted == Wanted.None -> return@LaunchedEffect
                progress != null -> delay(10_000)
                else -> delay(15_000)
            }
        }
    }

    // why it isn't downloading, looked at again every few minutes while the page is open and nothing downloads
    val waitingNow = f.wanted == Wanted.Coming && progress == null
    LaunchedEffect(start.tmdbId, waitingNow) {
        if (!waitingNow || requests == null) { notYet = null; return@LaunchedEffect }
        while (true) {
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            runCatching { requests.whyNotYet(f.tmdbId, f.tv) }.onSuccess { why ->
                notYet = why
                // the chip here and the tiles it came from say "Requested", not "On its way", while it can't come
                if (f.quiet != (why != null)) { f = f.copy(quiet = why != null); AskedFor.note(f) }
                if (why != null && said == ON_ITS_WAY) said = null
            }
            delay(120_000)
        }
    }

    fun ask() {
        if (busy || requests == null) return
        busy = true; said = null
        scope.launch {
            val seerr = requests.seerr()
            val seasons = if (f.tv && !allSeasons) picked.sorted().ifEmpty { listOf(1) } else emptyList()
            // asked for by someone it's said yes to at once: only when it fits with room to spare
            val room = if (requests.autoApproved && api != null) runCatching { api.roomFor(f.tmdbId, f.tv, seasons) }.getOrNull() else null
            if (room != null && !room.fits) { busy = false; said = "Not enough room for it yet. ${room.words()} Free up space first, then ask again."; return@launch }
            val state = if (seerr == null) null else runCatching { seerr.request(f.tmdbId, f.tv, seasons) }
            busy = false
            val waits = state?.getOrNull() == 1 && !requests.autoApproved
            said = when {
                state == null -> "Can't reach the requests server right now."
                state.isFailure -> state.exceptionOrNull()?.message ?: "That didn't work."
                waits -> "Asked. It comes as soon as the server's owner says yes."
                else -> ON_ITS_WAY
            }
            if (state?.isSuccess == true) {
                f = f.copy(quiet = false)
                // now there is something to be told about: a phone asks to show notifications (once) and starts looking
                platform.readyAlertsChanged(true)
                moved(if (waits) Wanted.Asked else Wanted.Coming)
                asks++
                // it can't come yet (not out to watch at home, nowhere to look): the card says why, in place of "on its way"
                if (!waits) runCatching { requests.blocked(f.tmdbId, f.tv) }.getOrNull()?.let { notYet = it; said = null }
            }
        }
    }

    // an actor or director opens their page with only what of theirs is on the server: the server's own person when it
    // knows them (by TMDB id, or else by the exact name), otherwise a page that says nothing of theirs is here yet
    fun openPerson(c: Credit) {
        if (finding != null) return
        val stand = Person("", c.name, c.role, c.type, null)
        if (api == null) { onPerson(stand, c.photo); return }
        finding = c.tmdbId
        scope.launch {
            val found = runCatching { api.findPerson(c.name, c.tmdbId) }
            finding = null
            found.onSuccess { p -> onPerson(p?.copy(role = c.role, type = c.type) ?: stand, c.photo) }
                .onFailure { said = "Can't reach your server right now. Try again in a moment." }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Jb.bg)) {
        val compact = maxWidth < 600.dp
        val short = maxHeight < 600.dp
        val isTv = LocalIsTv.current
        val tvScale = if (isTv && short) TV_DETAIL_SCALE else 1f
        val g = pageGutter(maxWidth, compact) / tvScale
        val tall = maxWidth < maxHeight * 0.8f
        val pageHeight = maxHeight
        // the same picture and veils as a film's own page
        // on a wide screen the picture fills the page and the cast stands on it, as on a film's own page
        val castAt = remember { mutableStateOf<Float?>(null) }
        var pageTop by remember { mutableStateOf(0f) }
        Box(Modifier.fillMaxWidth().height(if (tall) maxHeight * 0.8f else maxHeight)
            .onGloballyPositioned { pageTop = it.positionInRoot().y }
            .then(if (!tall) Modifier.castShade { castAt.value?.let { it - pageTop } } else Modifier).paintOnce()) {
            val poster = f.poster
            val picture = if (tall && poster != null) poster.replace("/w342/", "/w780/") else (f.backdrop?.replace("/w780/", "/w1280/") ?: f.poster)
            picture?.let { BackdropImage(it, poster = tall && f.poster != null, if (LocalPerformance.current) 0 else 500) }
            Box(Modifier.fillMaxSize().background(if (tall) Brush.verticalGradient(
                0f to Jb.bg.copy(alpha = 0.42f), 0.2f to Color.Transparent, 0.62f to Jb.bg.copy(alpha = 0.28f), 1f to Jb.bg)
              else Brush.verticalGradient(0f to Jb.bg.copy(alpha = 0.42f), 0.2f to Color.Transparent)))
            // (a phone shows its poster as it is, without the left side's shade)
            if (!tall) Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
                0f to Jb.bg.copy(alpha = 0.85f), 0.42f to Jb.bg.copy(alpha = 0.3f), 0.72f to Color.Transparent)))
        }
        val bars = WindowInsets.safeDrawing.asPaddingValues()
        // the page's content sits at its foot, the cast's names just above the bottom edge (it scrolls when it's taller)
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val room = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(Modifier.fillMaxWidth().heightIn(min = room), verticalArrangement = Arrangement.Bottom) {
            Spacer(Modifier.height(pageHeight * (if (compact) 0.42f else 0.4f)))
            Scaled(tvScale) {
            Column(Modifier.padding(start = g, end = g, bottom = 28.dp).widthIn(max = 620.dp).fillMaxWidth(if (compact) 1f else 0.55f),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(f.title, fontSize = if (compact) 30.sp else 40.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp,
                    lineHeight = if (compact) 34.sp else 44.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                FactLine(f, more)
                // (what this page found out itself counts first: a running download is on its way, whatever the last look said)
                if (f.wanted == Wanted.Coming && progress != null) wantedLabel(f.tmdbId, f.tv, f.wanted)?.let { (text, color) -> StatusChip(text, color) }
                else WantedChip(f.tmdbId, f.tv, f.wanted, f.quiet)
                if (f.tv && f.wanted == Wanted.Some) ShowGapsNote(f.tmdbId, jellyfinId)
                // asked for and not here yet: whether they're told when it is
                if (f.wanted == Wanted.Asked || f.wanted == Wanted.Coming) ReadyAlertPill(f.tv, f.tmdbId)
                if (f.overview.isNotBlank()) ExpandableText(f.overview, lines = if (short) 2 else 3, fontSize = 15.sp, lineHeight = 21.sp, color = Jb.textDim)
                // a show partly here shows a download only while one runs (its "looking for a copy" would never end for an ongoing one)
                val why = notYet?.takeIf { f.wanted == Wanted.Coming && progress == null }
                if (why != null && requests != null) NotYetCard(why, f.tmdbId, f.tv, requests, onFound = { notYet = null })
                else if (f.wanted == Wanted.Coming || (f.wanted == Wanted.Some && progress != null)) DownloadCard(progress, more)
                // the owner, while nothing downloads (and there's somewhere to look): pick a copy by hand
                if (picker != null && f.wanted == Wanted.Coming && progress == null && why != app.sykino.client.data.NotYet.NoSources)
                    GlassButton("Choose a copy", JbIcons.download, { choosing = true }, small = true)
                if (f.tv && f.wanted == Wanted.None) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RailPill("Every season", allSeasons) { allSeasons = !allSeasons }
                    (seasons.ifEmpty { listOf(1) }).forEach { n ->
                        RailPill("Season $n", !allSeasons && n in picked) {
                            allSeasons = false
                            picked = if (n in picked && picked.size > 1) picked - n else picked + n
                        }
                    }
                }
                val focus = rememberStartFocus(true, f.wanted)
                val facts = aboutRows(f, more)
                var main = false
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    main = f.wanted == Wanted.None || ((f.wanted == Wanted.Here || f.wanted == Wanted.Some) && jellyfinId != null && api != null)
                    when {
                        // the one button: ask for it
                        f.wanted == Wanted.None -> JbButton(if (busy) "Asking…" else "Request", ::ask, icon = JbIcons.plus, primary = true,
                            busy = busy, enabled = requests != null, modifier = Modifier.startFocus(focus))
                        // here: off to its real page, where it plays
                        (f.wanted == Wanted.Here || f.wanted == Wanted.Some) && jellyfinId != null && api != null ->
                            JbButton("Go to it", {
                                scope.launch { runCatching { api.item(jellyfinId!!) }.getOrNull()?.let(onOpen) ?: run { said = "It's not on the server just yet. Try again in a minute." } }
                            }, icon = JbIcons.play, primary = true, modifier = Modifier.startFocus(focus))
                        else -> {}
                    }
                    // director, writers and the rest, in a panel, as on a film's own page
                    if (facts.isNotEmpty() || more?.genres.orEmpty().isNotEmpty())
                        JbButton(null, { about = true }, icon = JbIcons.info, round = true, iconSize = 22.dp, tint = Jb.accent,
                            description = if (f.tv) "About this show" else "About this film", modifier = if (main) Modifier else Modifier.startFocus(focus))
                }
                val note = said ?: when (f.wanted) {
                    Wanted.Asked -> "Waiting for the server's owner to say yes."
                    Wanted.Blocked -> "This one can't be found to download right now."
                    Wanted.Here -> if (jellyfinId == null) "It's on your server." else null
                    else -> null
                }
                note?.let { Text(it, fontSize = 14.sp, color = Jb.text, lineHeight = 20.sp) }
            }
            val credits = more?.credits.orEmpty()
            if (credits.isNotEmpty()) {
                val byId = remember(credits) { credits.associateBy { "tmdb:${it.tmdbId}/${it.type}" } }
                val people = remember(credits) { credits.map { Person("tmdb:${it.tmdbId}/${it.type}", it.name, it.role, it.type, null) } }
                Box(Modifier.onGloballyPositioned { castAt.value = it.positionInRoot().y }) {
                CastRow(api, people, g, compact || short, onPerson = { p -> byId[p.id]?.let(::openPerson) }, small = isTv && short,
                    photo = { byId[it.id]?.photo }) }
                Spacer(Modifier.height(4.dp))
            }
            }
        }
        }
        }
        // Back and Home over the scrolling page, or it takes their taps
        PageBack(onBack, inset = bars.calculateStartPadding(LayoutDirection.Ltr), Modifier.safeDrawingPadding())
        Leaving(choosing && picker != null) {
            picker?.let { b ->
                CopyPicker(b, f.tmdbId, f.tv, seasons.ifEmpty { listOf(1) }, compact, onDismiss = { choosing = false },
                    onTaken = { choosing = false; notYet = null })
            }
        }
        Leaving(about) {
            AboutPanel(compact, onDismiss = { about = false }, title = if (f.tv) "About this show" else "About this film") {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    aboutRows(f, more).forEach { (k, v) -> FactRow(k, v) }
                    more?.genres?.takeIf { it.isNotEmpty() }?.let { FactRow("Genres", it.joinToString()) }
                }
            }
        }
    }
}

/** What "About this film" lists for a film not on the server yet: released, who made it, the studios. */
private fun aboutRows(f: Findable, m: More?): List<Pair<String, String>> = buildList {
    m ?: return@buildList
    m.released?.let { d -> add((if (f.tv) "First aired" else "Released") to (runCatching {
        kotlinx.datetime.LocalDate.parse(d).format("d MMMM yyyy", app.sykino.sys.deviceLanguage())
    }.getOrNull() ?: d)) }
    fun names(type: String) = m.credits.filter { it.type == type }.joinToString { it.name }.ifBlank { null }
    names("Creator")?.let { add("Created by" to it) }
    names("Director")?.let { add("Director" to it) }
    names("Writer")?.let { add("Writers" to it) }
    m.studios.takeIf { it.isNotEmpty() }?.let { add("Studios" to it.joinToString()) }
}

/** Year, how long, the rating and the first genres, on one line under the title. */
@Composable
private fun FactLine(f: Findable, m: More?) {
    val bits = listOfNotNull(
        f.year,
        if (f.tv) m?.seasons?.size?.takeIf { it > 0 }?.let { if (it == 1) "1 season" else "$it seasons" } ?: "Series"
        else m?.runtime?.let { if (it >= 60) "${it / 60} h ${it % 60} min" else "$it min" },
        m?.genres?.take(2)?.joinToString(", ")?.ifBlank { null },
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (bits.isNotEmpty()) Text(bits.joinToString("  ·  "), color = Jb.textDim, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        m?.rating?.let { Text("★ %.1f".fmt(it), color = Color(0xFFF5C518), fontSize = 14.sp, fontWeight = FontWeight.Medium) }
    }
}

/**
 * The download behind a request, as it goes: a big percentage, a bar that eases from one reading to the next with a
 * soft light running along it, how much of how much and about how long is left. Before a copy is found it says so,
 * with the light running along an empty bar.
 */
@Composable
private fun DownloadCard(p: Progress?, m: More?) {
    val shape = RoundedCornerShape(18.dp)
    val shown by animateFloatAsState(p?.fraction ?: 0f, tween(900), label = "pct")
    Column(Modifier.fillMaxWidth().padding(top = 4.dp).background(Color.Black.copy(alpha = 0.35f), shape)
        .border(1.dp, Color.White.copy(alpha = 0.08f), shape).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(if (p == null) "Getting ready" else if (p.fraction >= 0.999f) "Almost there" else "Downloading",
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                val what = listOfNotNull(m?.quality, if (p == null) "Looking for a good copy" else null).joinToString(" · ")
                if (what.isNotEmpty()) Text(what, fontSize = 12.sp, color = Jb.textDim)
            }
            if (p != null) Text("${(shown * 100).toInt()}%", fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp,
                modifier = Modifier.graphicsLayer { alpha = 0.95f })
        }
        if (p != null) DownloadBar(p.fraction, bad = false, moving = !LocalPerformance.current, height = 10.dp)
        else LookingBar(moving = !LocalPerformance.current)
        if (p != null) Row {
            if (p.size > 0) Text("${formatBytes(p.size - p.left)} of ${formatBytes(p.size)}", fontSize = 13.sp, color = Jb.textDim,
                modifier = Modifier.weight(1f))
            else Spacer(Modifier.weight(1f))
            timeLeft(p.eta)?.let { Text(it, fontSize = 13.sp, color = Jb.text, fontWeight = FontWeight.Medium) }
        }
    }
}

/** No copy found yet: an empty track with a soft light gliding along it, so it plainly isn't stuck. */
@Composable
private fun LookingBar(moving: Boolean) {
    val sweep by endlessWhile(moving, 0f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(tween(1600, easing = androidx.compose.animation.core.LinearEasing)), label = "lookAt")
    Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.08f))
        .drawWithContent {
            drawContent()
            if (moving && size.width > 0f) {
                val w = size.width * 0.35f; val x = (size.width + w) * sweep - w
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Jb.accent.copy(alpha = 0.55f), Color.Transparent), startX = x, endX = x + w))
            }
        })
}

private fun timeLeft(eta: Instant?): String? {
    val s = ((eta ?: return null) - kotlin.time.Clock.System.now()).inWholeSeconds
    return if (s <= 30) "Any moment now" else "About ${duration(s)} left"
}

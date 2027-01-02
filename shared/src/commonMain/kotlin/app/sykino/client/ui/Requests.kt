// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.format
import app.sykino.sys.time.*
import app.sykino.sys.deviceLanguage
import app.sykino.sys.fmt
import app.sykino.client.data.roomFor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.interaction.collectIsPressedAsState
import app.sykino.client.data.automationKeys
import app.sykino.client.data.reachFrom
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
import app.sykino.client.data.muted
import app.sykino.client.data.setMuted
import app.sykino.client.data.episodeAlerts
import app.sykino.client.data.setEpisodeAlerts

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
 * Under a show Seerr calls "partly here": which episodes that are out aren't on the server, or that it's still on air
 * and every episode out so far is here (with when the next one comes).
 */
@Composable
internal fun ShowGapsNote(tmdbId: Int, jellyfinId: String? = null) {
    val requests = LocalRequests.current ?: return
    val gaps by produceState<app.sykino.client.data.ShowGaps?>(null, tmdbId, jellyfinId) {
        value = runCatching { requests.showGaps(tmdbId, jellyfinId) }.getOrNull()
    }
    val g = gaps ?: return
    val nextDay = g.airing.nextDate?.let { d ->
        runCatching { kotlinx.datetime.LocalDate.parse(d).format("d MMM", "en") }.getOrNull()
    }
    val missing = g.missingWords()
    val s = g.airing.nextSeason; val e = g.airing.nextEpisode
    // whole sentences, so each language says them its own way
    val line = when {
        missing != null -> "Missing: $missing"
        g.ongoing && nextDay != null && s != null && e != null -> "Still airing: every episode out so far is here. Next: S$s E$e on $nextDay"
        g.ongoing -> "Still airing: every episode out so far is here"
        else -> null
    } ?: return
    Text(line, fontSize = 13.sp, lineHeight = 19.sp, color = if (missing != null) Color(0xFFE6B36B) else Jb.textDim)
}

/**
 * Where a show still on air stands: the next episode's air day, or the latest one that aired but isn't on the server
 * yet. From TMDB by way of Seerr, so everyone sees it; only for a season that's coming (asked for, or already partly
 * here). Without Seerr there's no day, only whether Jellyfin calls the show continuing ([onAir]).
 */
internal class AirNews(
    /** Still being made: the alert bell shows. */
    val onAir: Boolean,
    /** The episode it's about and its day: the next one's air day, or the day the one on its way aired. No day: nothing to show. */
    val season: Int? = null, val episode: Int? = null, val date: kotlinx.datetime.LocalDate? = null,
    /** It aired already and isn't on the server yet. */
    val aired: Boolean = false,
) {
    /** Days from today to [date] (for one that aired: minus the days since). */
    val days: Long? get() = date?.let { (kotlinx.datetime.LocalDate.now()).daysBetween(it) }

    /** "S3:E8", or "The next episode" when TMDB doesn't number it. */
    val code: String get() = if (season != null && episode != null) "S$season:E$episode" else "The next episode"

    /** "Friday": the day of the week only (the tile already shows the date) */
    private val day: String get() = date?.let {
        runCatching { it.format("EEEE", app.sykino.sys.deviceLanguage()) }.getOrNull() ?: it.toString()
    }.orEmpty()

    /** The line under a TV's title, as it always was ("Next episode in 3 days", "S3:E7 aired yesterday · on its way"). */
    val line: String? get() {
        val n = days ?: return null
        return if (aired) when (val ago = -n) {
            0L -> "$code aired today · on its way"
            1L -> "$code aired yesterday · on its way"
            in 2L..3L -> "$code aired $ago days ago · on its way"
            else -> "$code aired $ago days ago · not here yet"
        } else when (n) {
            0L -> "Next episode today"
            1L -> "Next episode tomorrow"
            in 2L..30L -> "Next episode in $n days"
            else -> null
        }
    }

    /** "Episode 8"; "Next episode" when TMDB doesn't number it. */
    val short: String get() = if (episode == null) "Next episode" else "Episode $episode"

    /** What a tap on the calendar tile says, first line: "Episode 8" (the tile shows the date). */
    val headline: String? get() = if (date == null) null else short

    /** Under it, the day of the week: "Friday". */
    val weekday: String? get() = if (date == null) null else day.replaceFirstChar { it.titlecase() }

    /** Its second line: "In 3 days", "Tomorrow", "Aired yesterday · on its way". */
    val detail: String? get() {
        val n = days ?: return null
        return if (aired) when (val ago = -n) {
            0L -> "Aired today"
            1L -> "Aired yesterday"
            else -> "Aired $ago days ago"
        } + (if (-n <= 3) " · on its way" else " · not here yet")
        else when (n) {
            0L -> "Today"
            1L -> "Tomorrow"
            else -> "In $n days"
        }
    }

    /** All of it, for screen readers: "Episode 8 · Friday · In 3 days". */
    val sentence: String? get() = headline?.let { h -> listOfNotNull(h, weekday, detail).joinToString(" · ") }
}

/** What Seerr (or Jellyfin) says about [show]'s next episode, asked once per page; null while asking or when it's ended. */
@Composable
internal fun rememberAirNews(api: app.sykino.client.data.Jellyfin, show: app.sykino.client.data.Item): AirNews? {
    val requests = LocalRequests.current
    return produceState<AirNews?>(null, show.id, show.tmdbId) {
        value = runCatching { airNews(api, requests, show) }.getOrNull()
    }.value
}

private suspend fun airNews(api: app.sykino.client.data.Jellyfin, requests: Requests?, show: app.sykino.client.data.Item): AirNews? {
    val a = show.tmdbId?.let { runCatching { requests?.seerr()?.airing(it) }.getOrNull() }
        // no Seerr to ask: Jellyfin's own word for a show still being made, and no day
        ?: return AirNews(onAir = runCatching { api.getObj("/Items/${show.id}?userId=${api.session.userId}").optString("Status") == "Continuing" }.getOrDefault(false))
    if (a.ended) return null
    // the newest episode the server has
    val have = runCatching {
        api.getObj("/Items?userId=${api.session.userId}&ParentId=${show.id}&Recursive=true&IncludeItemTypes=Episode" +
            "&IsMissing=false&LocationTypes=FileSystem&SortBy=ParentIndexNumber,IndexNumber&SortOrder=Descending&Limit=1&EnableImages=false")
            .optJSONArray("Items")?.optJSONObject(0)
    }.getOrNull()
    val haveSeason = have?.optInt("ParentIndexNumber") ?: 0
    val haveAt = haveSeason * 1000 + (have?.optInt("IndexNumber") ?: 0)
    val today = kotlinx.datetime.LocalDate.now()
    fun day(d: String?) = d?.let { runCatching { kotlinx.datetime.LocalDate.parse(it.take(10)) }.getOrNull() }
    val last = day(a.lastDate)
    val ago = last?.let { (it).daysBetween(today) }
    if (a.lastSeason * 1000 + a.lastEpisode > haveAt && ago != null && ago in 0..30) {
        // only a season that's coming: one already partly here, or one asked for (Seerr: pending, processing, partly or all here)
        val coming = a.lastSeason == haveSeason || (a.seasonStatus[a.lastSeason] ?: 0) in 2..5
        return if (coming) AirNews(true, a.lastSeason, a.lastEpisode, last, aired = true) else AirNews(true)
    }
    // the next one, up to four months ahead (a new season's first day too)
    val next = day(a.nextDate)?.takeIf { (today).daysBetween(it) in 0..120 }
    val nextS = a.nextSeason; val nextE = a.nextEpisode
    // already on the server: it came out before TMDB's day (another time zone, an early release), so the tile counts
    // down to the first episode after the newest one here instead, from the season's own air days
    if (next != null && nextS != null && nextE != null && nextS * 1000 + nextE <= haveAt) {
        val haveEp = have?.optInt("IndexNumber") ?: 0
        val seerr = requests?.seerr()
        val after = seerr?.let { s ->
            (listOf(haveSeason to s.seasonDays(show.tmdbId!!, haveSeason)) + listOf((haveSeason + 1) to s.seasonDays(show.tmdbId!!, haveSeason + 1)))
                .flatMap { (season, days) -> days.map { (ep, d) -> Triple(season, ep, day(d)) } }
                .filter { (season, ep, d) -> season * 1000 + ep > haveSeason * 1000 + haveEp && d != null && (today).daysBetween(d) in 0..120 }
                .minByOrNull { (season, ep, _) -> season * 1000 + ep }
        }
        return if (after == null) AirNews(true) else AirNews(true, after.first, after.second, after.third)
    }
    return AirNews(true, nextS.takeIf { next != null }, nextE.takeIf { next != null }, next)
}

/**
 * On a TV, under a show's title while it's still on air: when the next episode comes, or that the latest one is on its
 * way, and the alert switch. (A phone and a PC show the same up in the corner instead: [AirCorner].)
 */
@Composable
internal fun NextEpisodeNote(api: app.sykino.client.data.Jellyfin, show: app.sykino.client.data.Item) {
    val news = rememberAirNews(api, show) ?: return
    news.line?.let { Text(it, fontSize = 13.sp, lineHeight = 19.sp, color = Jb.textDim) }
    // still on air: whether this person is told about its new episodes (only when they're caught up, see EpisodeCheck)
    if (news.onAir) EpisodeAlertPill(show.id)
}

/** A TV's switch for a show's new-episode alerts: off until they watch some of it or turn it on ([episodeAlerts]). */
@Composable
private fun EpisodeAlertPill(showId: String) {
    val api = LocalApi.current ?: return
    val scope = rememberCoroutineScope()
    var on by remember(showId) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(showId) { on = runCatching { api.episodeAlerts(showId) }.getOrNull() ?: false }
    val o = on ?: return
    RailPill(if (o) "New episode alerts · On" else "New episode alerts · Off", o, icon = JbIcons.bell) {
        on = !o
        scope.launch { if (!api.setEpisodeAlerts(showId, !o)) on = o }
    }
}

/**
 * A phone's and a PC's top right corner on a show still on air: a small calendar tile with the next episode's air day
 * (or, once it aired, that it's on its way), and the bell that says whether this person is told when it's ready to
 * watch. A tap on either says it in words for a moment. Takes no room under the title.
 */
@Composable
internal fun AirCorner(api: app.sykino.client.data.Jellyfin, show: app.sykino.client.data.Item) {
    val news = rememberAirNews(api, show)
    if (news?.onAir != true) return
    val scope = rememberCoroutineScope()
    var muted by remember(show.id) { mutableStateOf<Boolean?>(null) }
    // off until they watch some of it or turn it on by hand
    LaunchedEffect(show.id) { muted = runCatching { !api.episodeAlerts(show.id) }.getOrNull() ?: true }
    // what a tap says in big words under the tile (which grows meanwhile) or the bell, for a few seconds; a tap
    // anywhere else closes it at once
    var said by remember { mutableStateOf<Triple<String, String?, String?>?>(null) }
    var onTile by remember { mutableStateOf(false) }
    var saidAt by remember { mutableStateOf(0) }
    fun say(headline: String, middle: String?, detail: String?, tile: Boolean = false) { said = Triple(headline, middle, detail); onTile = tile; saidAt++ }
    fun hush() { said = null; onTile = false }
    LaunchedEffect(saidAt) { if (saidAt > 0) { delay(3500); hush() } }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (news.date != null) Box {
            AirTile(news, grown = onTile && said != null) { news.headline?.let { say(it, news.weekday, news.detail, tile = true) } }
            // the tile grows from its right edge: its middle moves left by a quarter of its width
            said?.takeIf { onTile }?.let { (h, m, d) -> CornerNote(h, m, d, below = 74.dp, left = 10.dp, onDismiss = ::hush) }
        }
        val m = muted
        val what = if (news.date != null) news.short else "new episodes"
        Box {
            app.sykino.client.PlayerButton(
                if (m == true) JbIcons.bellOff else JbIcons.bellFilled,
                if (m == false) "New episode alerts on" else "New episode alerts off",
                onClick = {
                    if (m == null) return@PlayerButton
                    val now = !m
                    muted = now
                    if (now) say("Alerts off", null, "For this show")
                    else say("Alerts on", null, "We'll tell you when $what ${if (news.date != null) "is" else "are"} ready to watch")
                    scope.launch {
                        // the server didn't take it (offline): back as it was, and said so
                        if (!api.setEpisodeAlerts(show.id, !now)) { muted = m; say("Couldn't change alerts", null, "Try again in a moment") }
                    }
                },
                on = m == false, glass = true,
            )
            // aired and on its way: a small green dot, the bell is watching for it
            if (news.aired && m == false) Box(
                Modifier.align(Alignment.TopEnd).size(11.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(Color(0xFF0E0E10)).padding(2.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color(0xFF7FD1AE)),
            )
            said?.takeIf { !onTile }?.let { (h, m, d) -> CornerNote(h, m, d, below = 54.dp, left = 0.dp, onDismiss = ::hush) }
        }
    }
}

/**
 * The big words under the tile or the bell: a bold first line and a champagne second one on a dark card, its middle
 * under theirs ([left]: how far their middle moved left). A tap anywhere outside it, or Back, closes it.
 */
@Composable
private fun CornerNote(headline: String, middle: String?, detail: String?, below: androidx.compose.ui.unit.Dp, left: androidx.compose.ui.unit.Dp, onDismiss: () -> Unit) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val y = with(density) { below.roundToPx() }
    val x = with(density) { -left.roundToPx() }
    androidx.compose.ui.window.Popup(
        alignment = Alignment.TopCenter, offset = androidx.compose.ui.unit.IntOffset(x, y), onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.PopupProperties(focusable = true, dismissOnClickOutside = true, dismissOnBackPress = true),
    ) {
        val appear = remember { androidx.compose.animation.core.Animatable(0f) }
        LaunchedEffect(headline, detail) { appear.snapTo(0f); appear.animateTo(1f, androidx.compose.animation.core.tween(180)) }
        val shape = RoundedCornerShape(12.dp)
        Column(
            Modifier.graphicsLayer { alpha = appear.value; translationY = (1 - appear.value) * -6.dp.toPx() }
                .widthIn(max = 300.dp).shadow(12.dp, shape).background(Color(0xF71C1C21), shape)
                .border(1.dp, Color.White.copy(alpha = 0.08f), shape)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(headline, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, color = Jb.text, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            middle?.let { Text(it, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium, color = Jb.text.copy(alpha = 0.85f), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
            detail?.let { Text(it, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = Jb.accent, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        }
    }
}

/**
 * The calendar tile: soft black with champagne words and a fine champagne edge; the month on a band and the date big
 * under it (the episode is in the words a tap shows). On air day (TODAY) and once it aired (AIRED) the band fills
 * champagne. Same size at any text size.
 */
@Composable
private fun AirTile(news: AirNews, grown: Boolean, onClick: () -> Unit) {
    val date = news.date ?: return
    val band = when {
        news.aired -> "AIRED"
        news.days == 0L -> "TODAY"
        else -> runCatching { date.month.getDisplayName(app.sykino.sys.NameStyle.Short, app.sykino.sys.deviceLanguage()) }.getOrDefault("")
            .uppercase().trimEnd('.').take(4)
    }
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    // tapped: half again as big for a few seconds, growing from its top right corner (down and away from the bell)
    val scale by androidx.compose.animation.core.animateFloatAsState(
        when { pressed -> 0.92f; grown -> 1.5f; else -> 1f },
        androidx.compose.animation.core.spring(dampingRatio = 0.7f, stiffness = 500f), label = "tile")
    val shape = RoundedCornerShape(9.dp)
    // air day, or aired and on its way: the band fills champagne and the edge brightens
    val lit = news.aired || news.days == 0L
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 1f),
    ) {
        Column(
            Modifier.zIndex(1f)
                .graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0f) }
                .size(width = 40.dp, height = 44.dp)
                .shadow(6.dp, shape).clip(shape).background(Color(0xF02A2723))
                .border(1.dp, Jb.accent.copy(alpha = if (lit || grown) 0.85f else 0.35f), shape)
                .clickable(interactionSource = source, indication = null, onClick = onClick)
                .semantics { contentDescription = news.sentence.orEmpty() },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.fillMaxWidth().height(12.dp).background(if (lit) Jb.accent else Jb.accent.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                Text(band, fontSize = 7.5.sp, lineHeight = 8.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.6.sp, maxLines = 1,
                    color = if (lit) Jb.onAccent else Jb.accent)
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(date.dayOfMonth.toString(), fontSize = 18.sp, lineHeight = 20.sp, fontWeight = FontWeight.ExtraBold,
                    color = Jb.accent, maxLines = 1)
            }
        }
    }
}

/** A show still on air with every episode out so far on the server: what Seerr calls "partly here" is only that. */
internal val ongoingLabel = "Ongoing" to Color(0xFF9CC9F0)

/**
 * The label as the person should read it: a show Seerr calls "partly here" says "Ongoing" when nothing that's out
 * is missing and more episodes are still to come (looked up once per show, kept a few minutes).
 */
@Composable
internal fun wantedLabel(tmdbId: Int, tv: Boolean, wanted: Wanted): Pair<String, Color>? {
    val requests = LocalRequests.current
    if (!tv || wanted != Wanted.Some || requests == null) return wanted.label()
    val ongoing by produceState<Boolean?>(null, tmdbId) { value = runCatching { requests.showGaps(tmdbId)?.ongoing }.getOrNull() }
    return if (ongoing == true) ongoingLabel else wanted.label()
}

/** Said yes to, but it can't come yet: no good copy anywhere, or not out to watch at home. In place of "On its way", which it isn't. */
internal val requestedLabel = "Requested" to Color(0xFFE6B36B)

/**
 * Whether something said yes to is still waiting for a copy: what the owner's Radarr says of it, else Seerr's own word
 * ([quiet]: nothing has downloaded since a while after the yes).
 */
@Composable
internal fun stillWaiting(tmdbId: Int, tv: Boolean, wanted: Wanted, quiet: Boolean): Boolean {
    val requests = LocalRequests.current
    val look = wanted == Wanted.Coming && !tv && requests != null
    val noCopy by produceState<Boolean?>(null, tmdbId, look, quiet) { value = if (look) runCatching { requests?.noCopy(tmdbId) }.getOrNull() else null }
    return wanted == Wanted.Coming && (noCopy ?: quiet)
}

/**
 * Around the "Requested" chip ([chip]): a mouse resting on it says why it isn't coming yet and that it's looked for by
 * itself. With [tap] a tap says it too (where the chip isn't on something that opens its page, which says the same).
 */
@Composable
internal fun WhyRequested(tmdbId: Int, tv: Boolean, modifier: Modifier = Modifier, tap: Boolean = false, chip: @Composable () -> Unit) {
    val requests = LocalRequests.current
    val h = rememberHint()
    // the exact reason (not out yet, nowhere to look…) is only looked up once someone wants to know
    val why by produceState<String?>(null, tmdbId, tv, h.shown) {
        if (h.shown && value == null) value = (runCatching { requests?.whyNotYet(tmdbId, tv) }.getOrNull() ?: app.sykino.client.data.NotYet.NotFound).words(tv).second
    }
    if (tap) LaunchedEffect(h.shown) { if (h.shown) { delay(8000); h.shown = false } }
    Box(modifier.hint(h, 200).then(if (tap && !LocalIsTv.current) Modifier.clip(RoundedCornerShape(50)).clickable { h.shown = !h.shown } else Modifier)) {
        chip()
        HintBubble(h, why)
    }
}

/** Where a film or show that isn't here stands, as a chip: "Requested" with its reason, else its usual label ([otherwise] when it has none). */
@Composable
internal fun WantedChip(tmdbId: Int, tv: Boolean, wanted: Wanted, quiet: Boolean, modifier: Modifier = Modifier, onPoster: Boolean = false,
                        otherwise: Pair<String, Color>? = null) {
    if (stillWaiting(tmdbId, tv, wanted, quiet)) WhyRequested(tmdbId, tv, modifier) {
        val (text, color) = requestedLabel
        if (onPoster) PosterChip(text, color, info = true) else StatusChip(text, color, info = true)
    } else (wantedLabel(tmdbId, tv, wanted) ?: otherwise)?.let { (text, color) ->
        if (onPoster) PosterChip(text, color, modifier) else StatusChip(text, color, modifier)
    }
}

/**
 * Under a search: films and shows that match but aren't on the server, from Seerr, each one tile to ask for it.
 * Shows nothing at all when there's no Seerr, the feature is off for this person, or nothing matches.
 */
@Composable
internal fun AskRow(query: String, compact: Boolean, cell: Dp, wide: Boolean = false, filter: app.sykino.client.data.Filter? = null) {
    val requests = LocalRequests.current ?: return
    if (!app.sykino.client.LocalFeatures.current.requests) { AskingOff(query); return }
    var all by remember { mutableStateOf<List<Findable>>(emptyList()) }
    var genreNames by remember { mutableStateOf<Map<Int, List<String>>>(emptyMap()) }
    // the search's Years and Genres apply here too
    val found = remember(all, filter, genreNames) { if (filter == null) all else all.filter { it.fits(filter, genreNames) } }
    var open by remember { mutableStateOf<Findable?>(null) }
    val openWanted = LocalOpenWanted.current
    LaunchedEffect(query) {
        all = emptyList()
        if (query.isBlank()) return@LaunchedEffect
        delay(500)
        val seerr = requests.seerr() ?: return@LaunchedEffect
        // in this device's language and in English: the server's own genre names may be in either
        if (genreNames.isEmpty()) genreNames = listOf(deviceLanguage(), "en").distinct()
            .map { l -> runCatching { seerr.genreNames(l) }.getOrDefault(emptyMap()) }
            .flatMap { it.entries }.groupBy({ it.key }, { it.value })
        all = runCatching { seerr.search(query.trim(), deviceLanguage()) }.getOrDefault(emptyList())
            .filter { it.wanted != Wanted.Here }
            // the film with exactly the typed name first, then ones starting with it; Seerr's own order after that
            .sortedBy { app.sykino.client.data.nameRank(it.title, query) }.take(60)
    }
    if (requests.state == Requests.State.NeedsPassword && query.isNotBlank()) { PasswordOnce(requests); return }
    if (requests.state == Requests.State.WaitsForOwner && query.isNotBlank()) {
        GroupCard(Modifier.padding(top = 6.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Ask for films that aren't here yet", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("Almost ready for this profile. It works once the server's owner opens Sykino.", fontSize = 13.sp, color = Jb.textDim)
            }
        }
        return
    }
    if (found.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
        Text("Not in your Library", fontSize = if (compact) 16.sp else 18.sp, fontWeight = FontWeight.SemiBold)
        // nothing of it is here: these are the results, so they fill the page like the library's grid
        if (wide) androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 18.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 14.dp else 22.dp),
            modifier = Modifier.fillMaxWidth().tvRow(),
        ) {
            found.forEach { f ->
                val shown = AskedFor.latest(f)
                androidx.compose.runtime.key("${f.tv}/${f.tmdbId}") { AskTile(shown, cell) { openWanted?.invoke(shown) ?: run { open = shown } } }
            }
        }
        // sideways like Home's rows: a finger, a mouse drag or the remote moves it
        else EagerSideways {
            val rowState = androidx.compose.foundation.lazy.rememberLazyListState()
            LazyRow(state = rowState, flingBehavior = rememberGlide(), horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
                modifier = Modifier.fillMaxWidth().mouseDrag(rowState).tvRow()) {
                itemsIndexed(found, key = { _, f -> "${f.tv}/${f.tmdbId}" }, contentType = { _, _ -> "item" }) { i, f ->
                    val shown = AskedFor.latest(f)
                    Box(Modifier.width(cell).rowEdges(i, found.size)) { AskTile(shown, cell) { openWanted?.invoke(shown) ?: run { open = shown } } }
                }
            }
        }
    }
    Leaving(open) { f -> AskSheet(f, requests, onDone = { updated -> all = all.map { if (it.tmdbId == updated.tmdbId && it.tv == updated.tv) updated else it } },
        onDismiss = { open = null }) }
}

/**
 * Under a search on a grown-up's profile that may not ask for films: says so, and who can change it, instead of the
 * films that aren't here silently missing. Children's profiles see nothing (they never ask).
 */
@Composable
private fun AskingOff(query: String) {
    if (query.isBlank()) return
    val session = LocalApi.current?.session ?: return
    if (app.sykino.client.data.KidProfiles.isKid(session.userId, session.userName)) return
    GroupCard(Modifier.padding(top = 6.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Films that aren't here yet", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("Asking for films is off for this profile. The server's owner can turn it on in Server admin, under this profile.",
                fontSize = 13.sp, color = Jb.textDim)
        }
    }
}

/**
 * Whether a film to ask for fits the search's Years and Genres. A genre counts when its name matches, or one half of
 * a show's paired genre does ("Action & Adventure" is both Action and Adventure).
 */
private fun Findable.fits(filter: app.sykino.client.data.Filter, names: Map<Int, List<String>>): Boolean {
    val y = year?.toIntOrNull()
    val decade = filter.decade
    if (decade != null && (y == null || (if (decade == 0) y >= 1970 else y !in decade until decade + 10))) return false
    val picked = listOfNotNull(filter.genre) + filter.also
    if (picked.isEmpty()) return true
    val mine = genreIds.flatMap { names[it].orEmpty() }.flatMap { listOf(it) + it.split(" & ") }.map { it.trim().lowercase() }.toSet()
    return picked.all { it.lowercase() in mine }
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
            WantedChip(f.tmdbId, f.tv, f.wanted, f.quiet, Modifier.align(Alignment.BottomStart).padding(6.dp), onPoster = true)
        }
        Text(f.title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(width))
        Text(listOfNotNull(f.year, if (f.tv) "Series" else "Film").joinToString(" · "), fontSize = 12.sp, color = Jb.textFaint, maxLines = 1)
    }
}

/**
 * One film or show up close: its picture, its story, and "Ask for it" (a show asks for its first season, or every
 * season; on the owner's devices, any episodes picked one by one, through Sonarr). Says what happens next: on its way, or waiting for the owner's yes.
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
    // asked just now: whether to be told when it's ready is offered under what was said
    var askedOk by remember { mutableStateOf(false) }
    // asked just now with nowhere to look yet: the owner is offered the way to add a source
    var noSources by remember { mutableStateOf(false) }
    val openAdmin = LocalOpenAdmin.current
    // the owner can delete a film that's coming or here for good (one never downloaded has no page of its own to do it on)
    val api = LocalApi.current
    var armed by remember { mutableStateOf(false) }
    var wanted by remember { mutableStateOf(f.wanted) }
    // the owner's devices can pick single episodes (Seerr asks only for whole seasons, so Sonarr is told directly)
    var sonarr by remember { mutableStateOf<app.sykino.client.data.ArrClient?>(null) }
    LaunchedEffect(f.tmdbId) {
        if (f.tv && api != null && api.session.isAdmin) sonarr = runCatching { api.automationKeys() }.getOrNull()
            ?.reachFrom(api.session.serverUrl)?.get(app.sykino.client.data.Service.Sonarr)?.let { app.sykino.client.data.ArrClient(it) }
    }
    // a show partly here (or on its way) can still have more of its episodes picked
    val more2 = sonarr != null && wanted in setOf(Wanted.Some, Wanted.Coming)
    var byEpisode by remember { mutableStateOf(false) }
    var eps by remember { mutableStateOf(mapOf<Int, Set<Int>>()) }
    val episodeMode = byEpisode || (more2 && wanted != Wanted.None)
    val can = wanted == Wanted.None || more2
    ConfirmDialog(
        text = listOfNotNull(f.title, f.year?.let { "($it)" }).joinToString(" "),
        confirm = when {
            busy -> "Asking…"; said != null || !can -> "Close"
            episodeMode && sonarr != null -> eps.values.sumOf { it.size }.let { n -> if (n == 0) "Pick episodes" else if (n == 1) "Ask for 1 episode" else "Ask for $n episodes" }
            else -> "Ask for it"
        },
        image = f.backdrop ?: f.poster,
        onDismiss = onDismiss,
        onConfirm = {
            if (busy) return@ConfirmDialog
            if (said != null || !can) { onDismiss(); return@ConfirmDialog }
            val son = sonarr
            if (episodeMode && son != null) {
                val picks = eps.filterValues { it.isNotEmpty() }
                val count = picks.values.sumOf { it.size }
                if (count == 0) { said = null; return@ConfirmDialog }
                busy = true
                scope.launch {
                    val seerr = requests.seerr()
                    val room = runCatching { api?.roomFor(f.tmdbId, true, picks.keys.sorted(), count) }.getOrNull()
                    if (room != null && !room.fits) { busy = false; said = "Not enough room for them yet. ${room.words()} Free up space first, then ask again."; return@launch }
                    val tvdb = seerr?.tvdbId(f.tmdbId)
                    val result = if (tvdb == null) null else runCatching {
                        val (profile, folder) = seerr.showDefaults()
                        son.fetchEpisodes(tvdb, picks, profile, folder)
                    }
                    busy = false
                    said = when {
                        result == null -> "Can't find this show for Sonarr right now."
                        result.isFailure -> result.exceptionOrNull()?.message ?: "That didn't work."
                        else -> result.getOrNull().let { n -> if (n == 1) "On its way: 1 episode." else "On its way: $n episodes." } + " They show up in Sykino by themselves when they're here."
                    }
                    if (result?.isSuccess == true) { platform.readyAlertsChanged(true); askedOk = true; onDone(f.copy(wanted = if (wanted == Wanted.Some) Wanted.Some else Wanted.Coming)) }
                }
                return@ConfirmDialog
            }
            busy = true
            scope.launch {
                val seerr = requests.seerr()
                val seasons = if (f.tv && !allSeasons) picked.sorted().ifEmpty { listOf(1) } else emptyList()
                // asked for by someone it's said yes to at once: only when it fits with room to spare
                val room = if (requests.autoApproved && api != null) runCatching { api.roomFor(f.tmdbId, f.tv, seasons) }.getOrNull() else null
                if (room != null && !room.fits) { busy = false; said = "Not enough room for it yet. ${room.words()} Free up space first, then ask again."; return@launch }
                val state = if (seerr == null) null else runCatching { seerr.request(f.tmdbId, f.tv, seasons) }
                val waits = state?.getOrNull() == 1 && !requests.autoApproved
                // on its way, unless it can't come yet: not out to watch at home, or nowhere to look (said instead of "on its way")
                val why = if (state?.isSuccess == true && !waits) runCatching { requests.blocked(f.tmdbId, f.tv) }.getOrNull() else null
                busy = false
                noSources = why == app.sykino.client.data.NotYet.NoSources
                said = when {
                    state == null -> "Can't reach the requests server right now."
                    state.isFailure -> state.exceptionOrNull()?.message ?: "That didn't work."
                    waits -> "Asked. It comes as soon as the server's owner says yes."
                    why != null -> why.words(f.tv).second
                    else -> "On its way. It shows up in Sykino by itself when it's here."
                }
                // now there is something to be told about: a phone asks to show notifications (once) and starts looking
                if (state?.isSuccess == true) platform.readyAlertsChanged(true)
                if (state?.isSuccess == true) askedOk = true
                if (state?.isSuccess == true) onDone(f.copy(wanted = if (state.getOrNull() == 1 && !requests.autoApproved) Wanted.Asked else Wanted.Coming))
            }
        },
        extra = {
            WantedChip(f.tmdbId, f.tv, wanted, f.quiet)
            if (f.tv && wanted == Wanted.Some) ShowGapsNote(f.tmdbId)
            // the facts first; the story is a line that opens when pressed
            val m = more
            val facts = listOfNotNull(
                m?.runtime?.let { if (it >= 60) "${it / 60} h ${it % 60} min" else "$it min" },
                m?.rating?.let { "★ %.1f".fmt(it) },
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
            if (api != null && requests.approves && !f.tv && wanted != Wanted.None && said == null)
                GlassButton(if (armed) "Tap again to delete for good" else "Delete from the server", JbIcons.trash, {
                    if (!armed) { armed = true; return@GlassButton }
                    busy = true
                    scope.launch {
                        val keys = runCatching { api.automationKeys(everything = true) }.getOrNull()?.reachFrom(api.session.serverUrl) ?: app.sykino.client.data.AutomationKeys()
                        val problem = app.sykino.client.data.Board(keys).deleteFilm(api, f.tmdbId, null)
                        busy = false; armed = false
                        if (problem == null) { wanted = Wanted.None; said = "Deleted. It can be asked for again."; onDone(f.copy(wanted = Wanted.None)) }
                        else said = "Couldn't delete it: $problem"
                    }
                }, small = true, tint = Color(0xFFE88B7E))
            if (f.overview.isNotBlank()) Text(f.overview, fontSize = 14.sp, color = Jb.textDim, lineHeight = 20.sp,
                maxLines = if (story) 12 else 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { story = !story }.padding(vertical = 2.dp))
            if (f.tv && can && said == null) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!episodeMode) RailPill("Every season", allSeasons) { allSeasons = !allSeasons }
                // a season each, any number of them
                if (!episodeMode) (seasons.ifEmpty { listOf(1) }).forEach { n ->
                    RailPill("Season $n", !allSeasons && n in picked) {
                        allSeasons = false
                        picked = if (n in picked && picked.size > 1) picked - n else picked + n
                    }
                }
                if (sonarr != null && !more2) RailPill("Pick episodes", byEpisode) { byEpisode = !byEpisode }
            }
            // picking episodes: a row of numbers for each season (tap to pick, "All" for the whole season)
            if (f.tv && can && said == null && episodeMode) {
                val counts = more?.seasons.orEmpty()
                if (counts.isEmpty()) Text("Loading the episodes…", fontSize = 13.sp, color = Jb.textDim)
                counts.forEach { (n, total) ->
                    val mine = eps[n].orEmpty()
                    Text(if (mine.isNotEmpty()) "Season $n  ·  ${mine.size} picked" else "Season $n", fontSize = 13.sp, color = Jb.textDim, modifier = Modifier.padding(top = 4.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val all = (1..total.coerceAtLeast(1)).toSet()
                        RailPill("All", mine == all) { eps = eps + (n to if (mine == all) emptySet() else all) }
                        all.forEach { e ->
                            RailPill("$e", e in mine) { eps = eps + (n to if (e in mine) mine - e else mine + e) }
                        }
                    }
                }
            }
            said?.let { Text(it, fontSize = 14.sp, color = Jb.text, modifier = Modifier.padding(top = 4.dp)) }
            if (noSources) GlassButton("Add a source", JbIcons.plus, { onDismiss(); openSources(openAdmin) }, small = true)
            else if (askedOk) ReadyAlertPill(f.tv, f.tmdbId)
        },
    )
}

/**
 * A title's own alert switch, kept on the server with the person ([app.sykino.client.data.muted]): on unless they
 * turned it off. [key] says which list, [what] which title in it.
 */
@Composable
internal fun AlertPill(key: String, what: String, on: String, off: String) {
    val api = LocalApi.current ?: return
    val scope = rememberCoroutineScope()
    var muted by remember(key, what) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(key, what) { muted = runCatching { what in api.muted(key) }.getOrNull() ?: false }
    val m = muted ?: return
    RailPill(if (m) off else on, !m, icon = JbIcons.bell) {
        muted = !m
        scope.launch { if (!api.setMuted(key, what, !m)) muted = m }
    }
}

/** "Tell me when it's ready": for a film or show they asked for, on its page and right after asking. */
@Composable
internal fun ReadyAlertPill(tv: Boolean, tmdbId: Int) =
    AlertPill(app.sykino.client.data.READY_MUTED, app.sykino.client.data.readyKey(tv, tmdbId), "Tell me when it's ready · On", "Tell me when it's ready · Off")

/** "14 Feb" (with the year when it isn't this year's), in the device's language. */
private fun shortDay(d: kotlinx.datetime.LocalDate): String = runCatching {
    d.format(if (d.year == kotlinx.datetime.LocalDate.now().year) "d MMM" else "d MMM yyyy", app.sykino.sys.deviceLanguage())
}.getOrDefault(d.toString())

/** Why it isn't coming yet, as a short title and one plain sentence (whole sentences, so each language says them its own way). */
internal fun app.sykino.client.data.NotYet.words(tv: Boolean): Pair<String, String> = when (this) {
    app.sykino.client.data.NotYet.NoSources -> "Can't look for it yet" to "Your request is saved. Sykino needs a place to find films first."
    app.sykino.client.data.NotYet.NotFound -> "Not found yet" to "Approved, but no good copy is available yet. Sykino keeps searching and downloads it by itself as soon as there is one."
    is app.sykino.client.data.NotYet.NotOutYet -> {
        val o = out; val d = o.date
        val title = if (o.inCinemas) "Still in cinemas" else "Not out yet"
        title to when {
            d == null -> "It comes by itself once it's out to watch at home."
            o.home -> "Out to watch at home around ${shortDay(d)}. It comes by itself after that."
            tv -> "The first episode comes on ${shortDay(d)}. It comes by itself after that."
            else -> "In cinemas from ${shortDay(d)}. It comes by itself once it's out to watch at home."
        }
    }
}

/** Opens Server admin on Automation's Sources page, where the owner adds a place to find films. */
internal fun openSources(openAdmin: () -> Unit) { AdminStart.tab = 5; AdminStart.automationTab = "Sources"; openAdmin() }

/**
 * In place of the download card while a request can't come yet ([app.sykino.client.data.NotYet]): a title, one
 * sentence, and at most one button: Add a source (no sources yet) or, for the owner, Search again (nothing found).
 * [onFound]: a search again found a copy, so the download card takes over.
 */
@Composable
internal fun NotYetCard(why: app.sykino.client.data.NotYet, tmdbId: Int, tv: Boolean, requests: Requests, onFound: () -> Unit) {
    val scope = rememberCoroutineScope()
    val openAdmin = LocalOpenAdmin.current
    var looking by remember(why) { mutableStateOf(false) }
    var said by remember(why) { mutableStateOf<String?>(null) }
    val (title, line) = why.words(tv)
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth().padding(top = 4.dp).background(Color.Black.copy(alpha = 0.35f), shape)
        .border(1.dp, Color.White.copy(alpha = 0.08f), shape).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(said ?: line, fontSize = 13.sp, lineHeight = 19.sp, color = Jb.textDim)
        when {
            why == app.sykino.client.data.NotYet.NoSources ->
                GlassButton("Add a source", JbIcons.plus, { openSources(openAdmin) }, small = true)
            why == app.sykino.client.data.NotYet.NotFound && requests.canSearchAgain ->
                GlassButton(if (looking) "Looking…" else "Search again", JbIcons.refresh, {
                    if (looking) return@GlassButton
                    looking = true; said = null
                    scope.launch {
                        val found = runCatching { requests.searchAgain(tmdbId, tv) }
                        looking = false
                        said = when {
                            found.isFailure -> "Couldn't look right now. Try again in a moment."
                            found.getOrNull() == true -> "Found a copy. Downloading now."
                            found.getOrNull() == false -> "Still no copy anywhere. Sykino keeps checking every day."
                            else -> "Looking now. It comes by itself if a copy turns up."
                        }
                        if (found.getOrNull() == true) { delay(1500); onFound() }
                    }
                }, small = true)
        }
    }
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
internal object AdminStart {
    var tab: Int? = null
    /** Automation's page to open on (its tab's name, "Health"), once. */
    var automationTab: String? = null
    /** Straight into automation's set-up (the computer restarted in the middle of it), once. */
    var setUp: Boolean = false
}

/** Admins: how many requests wait for their yes (0 for everyone else), looked at once a minute while the app is on screen. */
@Composable
internal fun rememberWaitingRequests(): Int {
    val api = LocalApi.current ?: return 0
    val requests = LocalRequests.current
    if (!api.session.isAdmin || requests == null) return 0
    var waiting by remember { mutableStateOf(0) }
    val pageTop = LocalPageTop.current
    LaunchedEffect(requests) {
        while (true) {
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            val seerr = requests.seerr()
            waiting = if (seerr == null || !requests.approves) 0 else runCatching { seerr.requests("pending").size }.getOrDefault(waiting)
            delay(60_000)
        }
    }
    return waiting
}

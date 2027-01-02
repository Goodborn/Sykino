// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.time.*
import app.sykino.sys.nowMs
import app.sykino.sys.stripAccents
import app.sykino.client.Prefs

/**
 * New episodes of shows this person follows, once they're on the server and can be played: told when the file lands
 * in Jellyfin, not when the episode airs, so a Friday episode that only downloads on Sunday is said on Sunday. A show
 * is told only to someone caught up on it: the new episode is the very next one for them (see [follows]). A show that's new to the server
 * isn't said here episode by episode (its request says it's ready). One shared mark for the app and the phone, so
 * neither says an episode the other already did; the bell keeps them all ([Inbox]).
 *
 * New films in a film series are said the same way, to whoever follows that series: watched an earlier film of it,
 * made one (or the collection) a favourite, or asked for one. A film they asked for themselves is its request's news.
 */
class EpisodeCheck(private val prefs: Prefs, serverId: String, private val userId: String) {
    /** One show's new episodes: [first] the earliest of them (what a tap opens), [count] how many. */
    data class News(val seriesId: String, val series: String, val first: Item, val count: Int, val poster: String?,
                    /** Every episode it stands for. */
                    val all: List<Item> = listOf(first),
                    /** A new film in a film series (named [within]), not an episode: [series] is then the film's name. */
                    val film: Boolean = false, val within: String? = null,
                    /** A new season that started airing and isn't on the server ([first] is then the show itself). */
                    val newSeason: Int? = null,
                    /** Someone they follow is in it: "With Leonardo DiCaprio" (the line said), and for a new release, not on the server, what a tap opens. */
                    val starring: String? = null, val release: String? = null) {
        /** "S2:E3 · Its name", or "3 new episodes"; a film: its series' name; a new season: "Season 2 is out". */
        val line get() = if (starring != null) starring else if (newSeason != null) "Season $newSeason is out" else if (film) within.orEmpty()
            else if (count == 1) first.subtitle.ifBlank { "New episode" } else "$count new episodes"
        val stamp get() = if (release != null) "star:$release" else if (newSeason != null) "season:$seriesId:$newSeason" else "ep:${first.id}"
        /** What the bell knows each thing in it by. */
        val stamps get() = if (release != null || newSeason != null || film) listOf(stamp) else (listOf(stamp) + all.map { "ep:${it.id}" }).distinct()
        /** Without the episodes another of their devices already told them about ([BellSync]); null when that's all of it. */
        fun unsaid(prefs: Prefs, owner: String): News? {
            fun said(stamp: String) = BellSync.state(prefs, owner, listOf(stamp)) != null
            if (release != null || newSeason != null || film) return takeIf { !said(stamp) }
            val rest = all.filter { !said("ep:${it.id}") }
            return if (rest.isEmpty()) null else if (rest.size == all.size) this else copy(first = rest.first(), count = rest.size, all = rest)
        }
        /** What a tap opens: the episode (or film), or, when the server renumbered it (a better copy came), the show found by name. */
        val link get() = release ?: Inbox.Find.of(if (first.type == "Series") true else !film, series, first.id)
    }

    private val markKey = "ep-mark:$serverId:$userId"
    private val toldKey = "ep-told:$serverId:$userId"
    /** Shows asked for by this person (their Jellyfin ids), set by [ReadyCheck]. */
    private val askedKey = "ep-asked:$serverId:$userId"
    private val filmMarkKey = "film-mark:$serverId:$userId"
    /** Films asked for by this person: their Jellyfin ids once on the server, and every one's TMDB id. */
    private val filmsAskedKey = "film-asked:$serverId:$userId"
    private val filmsAskedTmdbKey = "film-asked-tmdb:$serverId:$userId"
    /**
     * What already came in (episodes by [slot], films by "tmdb:<id>"), told or not: a better copy of one (Sonarr or
     * Radarr upgrading it) comes back as a new item with a new date, and isn't new to anyone.
     */
    private val seenKey = "ep-seen:$serverId:$userId"

    private fun seen() = getList(prefs, seenKey).toSet()
    private fun noteSeen(what: List<String>) {
        if (what.isNotEmpty()) putList(prefs, seenKey, (getList(prefs, seenKey).filterNot { it in what } + what).takeLast(3000))
    }

    /** The shows they asked for that are on the server now (from their requests), so their new episodes are said too. */
    fun asked(jellyfinIds: Collection<String>) {
        if (jellyfinIds.isEmpty()) return
        putList(prefs, askedKey, (getList(prefs, askedKey) + jellyfinIds).distinct().takeLast(200))
    }

    /** The films they asked for: [jellyfinIds] of those on the server, [tmdbIds] of all of them (from their requests). */
    fun askedFilms(jellyfinIds: Collection<String>, tmdbIds: Collection<Int>) {
        if (jellyfinIds.isNotEmpty()) putList(prefs, filmsAskedKey, (getList(prefs, filmsAskedKey) + jellyfinIds).distinct().takeLast(300))
        if (tmdbIds.isNotEmpty()) putList(prefs, filmsAskedTmdbKey, (getList(prefs, filmsAskedTmdbKey) + tmdbIds.map { it.toString() }).distinct().takeLast(300))
    }

    /**
     * New episodes ([episodes]), new films in a series they follow ([films]) and, with [seerr], new seasons that started
     * airing but aren't on the server ([seasons]); null when the server couldn't be asked.
     */
    suspend fun look(api: Jellyfin, seerr: SeerrClient? = null): List<News>? {
        val eps = episodes(api) ?: return null
        val inSeries = runCatching { films(api) }.getOrNull() ?: emptyList()
        // a film both in a series they follow and with someone they follow is said once (as the series' news)
        val starring = (runCatching { stars(api, seerr) }.getOrNull() ?: emptyList()).filter { n -> inSeries.none { it.first.id == n.first.id } }
        return eps + inSeries + starring +
            (seerr?.let { runCatching { seasons(api, it) }.getOrNull() } ?: emptyList())
    }

    private val starMarkKey = "star-mark:$serverId:$userId"
    private val starLookKey = "star-look:$serverId:$userId"
    private val starToldKey = "star-told:$serverId:$userId"

    /**
     * Films and shows with someone they follow (a person's page, Follow): one that came onto the server since the last
     * look (they're in its cast or made it, it isn't watched, and they didn't ask for it themselves: its request says
     * it's ready), and, with [seerr], one that just came out by TMDB's word and isn't on the server ("With Zendaya",
     * a tap opens its page to ask for it). Only what's new since they followed; releases looked at twice a day at most.
     */
    private suspend fun stars(api: Jellyfin, seerr: SeerrClient?): List<News> {
        val follows = api.following().orEmpty()
        if (follows.isEmpty()) return emptyList()
        fun plain(s: String) = stripAccents(s).trim().lowercase()
        val out = mutableListOf<News>()
        val told = getList(prefs, starToldKey).toMutableList()
        // on the server
        val recent = api.getObj("/Items?userId=$userId&IncludeItemTypes=Movie,Series&Recursive=true&SortBy=DateCreated&SortOrder=Descending" +
            "&Limit=40&Fields=DateCreated,People,ProviderIds,${Jellyfin.FIELDS}&EnableImageTypes=Primary&ImageTypeLimit=1")
            .optJSONArray("Items").objects()
        fun at(o: app.sykino.json.JSONObject) = runCatching { kotlin.time.Instant.parse(o.optString("DateCreated")).toEpochMilli() }.getOrDefault(0L)
        val newest = recent.maxOfOrNull(::at) ?: 0L
        val mark = prefs.getString(starMarkKey, null)?.toLongOrNull()
        if (mark == null) prefs.putString(starMarkKey, newest.toString())
        else {
            val askedTmdb = getList(prefs, filmsAskedTmdbKey).toSet()
            val asked = getList(prefs, askedKey).toSet()
            for (o in recent) {
                if (at(o) <= mark || o.optString("Id") in told || o.optJSONObject("UserData")?.optBoolean("Played") == true) continue
                val item = runCatching { Item.from(o) }.getOrNull() ?: continue
                if (item.id in asked || item.tmdbId?.toString() in askedTmdb) continue
                val day = kotlin.time.Instant.ofEpochMilli(at(o)).atZone(kotlinx.datetime.TimeZone.currentSystemDefault()).toLocalDate()
                // the first ten in its cast, or who made it
                val people = item.people.filter { it.type == "Director" || it.type == "Creator" } + item.people.filter { it.type == "Actor" }.take(10)
                val who = follows.filter { f -> !day.isBefore(f.since) && people.any { p -> p.id == f.jellyfinId || plain(p.name) == plain(f.name) } }
                if (who.isEmpty()) continue
                told += item.id
                out += News(item.id, item.name, item, 1, api.image(item.id, "Primary", 240, null), film = true,
                    starring = "With " + app.sykino.client.ui.namesInWords(who.map { it.name }))
            }
            if (newest > mark) prefs.putString(starMarkKey, newest.toString())
        }
        // just out, not on the server
        val now = nowMs()
        if (seerr != null && now - (prefs.getString(starLookKey, null)?.toLongOrNull() ?: 0L) >= 12 * 60 * 60_000L) {
            prefs.putString(starLookKey, now.toString())
            val today = kotlinx.datetime.LocalDate.now()
            val found = mutableMapOf<String, Pair<Findable, MutableList<String>>>()
            for (f in follows.take(60)) {
                val tmdb = f.tmdbId.takeIf { it > 0 } ?: continue
                val star = seerr.star(tmdb) ?: continue
                for (w in star.works) {
                    val out0 = w.find.date?.let { runCatching { kotlinx.datetime.LocalDate.parse(it.take(10)) }.getOrNull() } ?: continue
                    // out now, since they followed, within the last month (so a long-off device doesn't say old ones)
                    if (out0.isAfter(today) || out0.isBefore(f.since) || out0.isBefore(today.minusDays(30))) continue
                    if (!w.acted && w.jobs.none { it == "Director" || it == "Creator" }) continue
                    if (w.find.wanted != Wanted.None) continue
                    val key = (if (w.find.tv) "tv:" else "film:") + w.find.tmdbId
                    if (key in told) continue
                    found.getOrPut(key) { w.find to mutableListOf() }.second += star.name
                }
            }
            for ((key, v) in found) {
                val (find, names) = v
                told += key
                val link = "@release:${if (find.tv) "tv" else "movie"}:${find.tmdbId}:${find.title}"
                val stand = Item(id = key, name = find.title, type = if (find.tv) "Series" else "Movie", seriesId = null, seriesName = null,
                    overview = find.overview, year = find.year?.toIntOrNull(), officialRating = null, runTimeTicks = 0, positionTicks = 0, played = false,
                    indexNumber = null, parentIndexNumber = null, childCount = null, imageTags = emptyMap(), backdropTags = emptyList(),
                    parentBackdropItemId = null, parentBackdropTags = emptyList(), parentThumbItemId = null, parentThumbTag = null,
                    parentLogoItemId = null, parentLogoTag = null)
                out += News(key, find.title, stand, 1, find.poster, film = true,
                    starring = "With " + app.sykino.client.ui.namesInWords(names.distinct()) + ", just out", release = link)
            }
        }
        putList(prefs, starToldKey, told.distinct().takeLast(600))
        return out
    }

    private val seasonLookKey = "season-look:$serverId:$userId"
    private val seasonToldKey = "season-told:$serverId:$userId"

    /**
     * A new season of a show they follow (its bell on: turned on by hand, or watched some of it and not turned off)
     * that started airing, by TMDB's word through Seerr, and isn't on the server: "Season 2 is out", once. A tap opens
     * the show, where they can ask for it. Only the season right after the newest one here, not one already asked for
     * (its request says when it's ready), and only within two months of airing. Looked at twice a day at most.
     */
    private suspend fun seasons(api: Jellyfin, seerr: SeerrClient): List<News> {
        val now = nowMs()
        if (now - (prefs.getString(seasonLookKey, null)?.toLongOrNull() ?: 0L) < 12 * 60 * 60_000L) return emptyList()
        val muted = api.muted(EPISODES_MUTED)
        val on = api.muted(EPISODES_ON)
        // the shows they watched lately (watching some turns the bell on), and those turned on by hand
        val watched = api.getObj("/Items?userId=$userId&IncludeItemTypes=Episode&Recursive=true&Filters=IsPlayed&SortBy=DatePlayed" +
            "&SortOrder=Descending&Limit=400&EnableImages=false&EnableUserData=false").optJSONArray("Items").objects()
            .mapNotNull { it.optString("SeriesId").ifBlank { null } }
        prefs.putString(seasonLookKey, now.toString())
        val ids = (on + watched).distinct().filter { it !in muted }.take(40)
        if (ids.isEmpty()) return emptyList()
        val shows = api.itemsOf("/Items?userId=$userId&Ids=${ids.joinToString(",")}&Fields=ProviderIds,${Jellyfin.FIELDS}")
        val told = getList(prefs, seasonToldKey).toMutableList()
        val today = kotlinx.datetime.LocalDate.now()
        val out = mutableListOf<News>()
        for (show in shows) {
            val tmdb = show.tmdbId ?: continue
            val a = runCatching { seerr.airing(tmdb) }.getOrNull() ?: continue
            if (a.lastSeason < 2 || a.lastEpisode < 1) continue
            val key = "${show.id}:${a.lastSeason}"
            if (key in told) continue
            val aired = a.lastDate?.let { runCatching { kotlinx.datetime.LocalDate.parse(it.take(10)) }.getOrNull() } ?: continue
            if ((aired).daysBetween(today) !in 0..60) continue
            // the newest season with a file on the server
            val have = runCatching {
                api.getObj("/Items?userId=$userId&ParentId=${show.id}&Recursive=true&IncludeItemTypes=Episode&IsMissing=false" +
                    "&LocationTypes=FileSystem&SortBy=ParentIndexNumber,IndexNumber&SortOrder=Descending&Limit=1&EnableImages=false")
                    .optJSONArray("Items")?.optJSONObject(0)?.optInt("ParentIndexNumber")
            }.getOrNull() ?: continue
            if (a.lastSeason != have + 1) continue
            told += key
            // asked for already, or partly here: its request, or the new-episode alert, says it
            if ((a.seasonStatus[a.lastSeason] ?: 0) in 2..5) continue
            out += News(show.id, show.name, show, 1, api.image(show.id, "Primary", 240, null), newSeason = a.lastSeason)
        }
        putList(prefs, seasonToldKey, told.takeLast(300))
        return out
    }

    /**
     * Films that came in since the last look and belong to a film series they follow, newest first. The first look
     * only sets the mark.
     */
    private suspend fun films(api: Jellyfin): List<News>? {
        val recent = api.getObj("/Items?userId=$userId&IncludeItemTypes=Movie&Recursive=true&SortBy=DateCreated&SortOrder=Descending" +
            "&Limit=30&IsMissing=false&LocationTypes=FileSystem&Fields=DateCreated,ProviderIds,${Jellyfin.FIELDS}&EnableImageTypes=Primary&ImageTypeLimit=1")
            .optJSONArray("Items").objects()
        fun at(o: app.sykino.json.JSONObject) = runCatching { kotlin.time.Instant.parse(o.optString("DateCreated")).toEpochMilli() }.getOrDefault(0L)
        val newest = recent.maxOfOrNull(::at) ?: 0L
        val mark = prefs.getString(filmMarkKey, null)?.toLongOrNull()
        fun tmdbOf(o: app.sykino.json.JSONObject) = o.optJSONObject("ProviderIds")?.optString("Tmdb")?.ifBlank { null }?.let { "tmdb:$it" }
        val seenBefore = seen()
        noteSeen(recent.mapNotNull(::tmdbOf))
        if (mark == null) { prefs.putString(filmMarkKey, newest.toString()); return emptyList() }
        val told = getList(prefs, toldKey).toSet()
        val askedTmdb = getList(prefs, filmsAskedTmdbKey).toSet()
        val fresh = recent.filter { o -> at(o) > mark && o.optString("Id") !in told && o.optJSONObject("UserData")?.optBoolean("Played") != true &&
                // a better copy of a film already here
                tmdbOf(o).let { it == null || it !in seenBefore } }
            .mapNotNull { o -> runCatching { Item.from(o) }.getOrNull() }
            // asked for it themselves: its request says it's ready
            .filter { f -> f.tmdbId == null || f.tmdbId.toString() !in askedTmdb }
        if (fresh.isEmpty()) { if (newest > mark) prefs.putString(filmMarkKey, newest.toString()); return emptyList() }
        // the film series as the app shows them (collections, else TMDB's), read now so the new films are in them
        val series = api.franchises()
        if (newest > mark) prefs.putString(filmMarkKey, newest.toString())
        val asked = getList(prefs, filmsAskedKey).toSet()
        val newIds = fresh.map { it.id }.toSet()
        // a collection marked favourite counts as following it
        val favouriteSets = series.mapNotNull { it.collectionId }.takeIf { it.isNotEmpty() }?.let { ids ->
            runCatching {
                api.getObj("/Items?userId=$userId&Ids=${ids.joinToString(",")}&EnableImages=false").optJSONArray("Items").objects()
                    .filter { it.optJSONObject("UserData")?.optBoolean("IsFavorite") == true }.map { it.optString("Id") }.toSet()
            }.getOrNull()
        }.orEmpty()
        return fresh.mapNotNull { film ->
            val set = series.firstOrNull { s ->
                s.films.any { it.id == film.id } && (s.collectionId in favouriteSets ||
                    // an earlier film of it, already here: watched, a favourite, or asked for
                    s.films.any { o -> o.id !in newIds && (o.played || o.favorite || o.id in asked) })
            } ?: return@mapNotNull null
            News(film.id, film.name, film, 1, api.image(film.id, "Primary", 240, null), film = true, within = set.name)
        }
    }

    /**
     * What came in since the last look, one per show, newest show first; null when the server couldn't be asked. The
     * very first look only sets the mark, so turning this on never floods them with what's there already.
     */
    private suspend fun episodes(api: Jellyfin): List<News>? {
        val recent = runCatching {
            api.getObj("/Items?userId=$userId&IncludeItemTypes=Episode&Recursive=true&SortBy=DateCreated&SortOrder=Descending" +
                "&Limit=60&IsMissing=false&LocationTypes=FileSystem&Fields=DateCreated,${Jellyfin.FIELDS}&EnableImageTypes=Primary,Thumb&ImageTypeLimit=1")
                .optJSONArray("Items").objects()
        }.getOrNull() ?: return null
        fun at(o: app.sykino.json.JSONObject) = runCatching { kotlin.time.Instant.parse(o.optString("DateCreated")).toEpochMilli() }.getOrDefault(0L)
        val newest = recent.maxOfOrNull(::at) ?: 0L
        val mark = prefs.getString(markKey, null)?.toLongOrNull()
        val seenBefore = seen()
        noteSeen(recent.mapNotNull { o -> runCatching { Item.from(o) }.getOrNull()?.takeIf { it.seriesId != null && it.indexNumber != null }?.let(::slot) })
        if (mark == null) { prefs.putString(markKey, newest.toString()); return emptyList() }
        val told = getList(prefs, toldKey).toSet()
        val fresh = recent.filter { o ->
            at(o) > mark && o.optString("Id") !in told && o.optJSONObject("UserData")?.optBoolean("Played") != true
        }.mapNotNull { o -> runCatching { Item.from(o) }.getOrNull()?.takeIf { it.seriesId != null } }
            // a better copy of one already told (Sonarr upgrading it) can come back as a new item: not new to them
            .filter { slot(it) !in told && slot(it) !in seenBefore }
        if (newest > mark) prefs.putString(markKey, newest.toString())
        if (fresh.isEmpty()) return emptyList()
        val asked = getList(prefs, askedKey).toSet()
        // shows they turned new-episode alerts off for on the show's page
        val muted = api.muted(EPISODES_MUTED)
        // shows they turned alerts on for by hand: every new episode, caught up or not
        val on = api.muted(EPISODES_ON)
        return fresh.groupBy { it.seriesId!! }.mapNotNull { (seriesId, eps) ->
            if (seriesId in muted || (seriesId !in on && !follows(api, seriesId, seriesId in asked, eps))) return@mapNotNull null
            val first = eps.minWith(compareBy({ it.parentIndexNumber ?: 0 }, { it.indexNumber ?: 0 }))
            News(seriesId, eps.first().seriesName ?: first.name, first, eps.size, api.image(seriesId, "Primary", 240, null), eps)
        }
    }

    /** These were said (as a card, a notification or both): not again. */
    fun told(news: List<News>, all: Collection<String> = emptyList()) {
        if (news.isEmpty() && all.isEmpty()) return
        val ids = getList(prefs, toldKey) + news.flatMap { n -> n.all.flatMap { listOf(it.id, slot(it)) } } + all
        // the newest 800 kept, in the order they were told
        putList(prefs, toldKey, ids.distinct().takeLast(800))
    }

    /**
     * Is one of these [eps] the very next episode for them: they watched everything up to it (Jellyfin's Next up for
     * the show is one of them). Someone at S1:E1 isn't told S2:E9 is out, and someone who never started (a favourite
     * saved for later, or a show they asked for, whose request already said it's here) isn't told every week.
     */
    @Suppress("UNUSED_PARAMETER")
    private suspend fun follows(api: Jellyfin, seriesId: String, asked: Boolean, eps: List<Item>): Boolean {
        val ids = eps.map { it.id }.toSet()
        // they've watched some of it: Jellyfin's Next up for one show gives a never-started show's first episode
        // (disableFirstEpisode only counts without seriesId), which would tell everyone about every new show
        val started = runCatching {
            api.getObj("/Items?userId=$userId&ParentId=$seriesId&Recursive=true&IncludeItemTypes=Episode&Filters=IsPlayed&Limit=1&EnableImages=false")
                .optInt("TotalRecordCount") > 0
        }.getOrNull() ?: return false
        if (!started) return false
        val next = runCatching {
            api.getObj("/Shows/NextUp?userId=$userId&seriesId=$seriesId&Limit=1&enableRewatching=false&disableFirstEpisode=true&EnableImages=false")
                .optJSONArray("Items").objects().firstOrNull()?.optString("Id")
        }.getOrNull() ?: return false
        return next in ids
    }

    /** Which episode of which show it is, whatever its item id: "s:<series>:<season>:<episode>". */
    private fun slot(e: Item) = "s:${e.seriesId}:${e.parentIndexNumber ?: -1}:${e.indexNumber ?: e.id}"

    companion object {
        /** A list kept in order (a JSON array), so the oldest are the ones let go. */
        internal fun getList(prefs: Prefs, key: String): List<String> = prefs.getString(key, null)?.let { raw ->
            runCatching { app.sykino.json.JSONArray(raw).let { a -> (0 until a.length()).map(a::getString) } }.getOrNull()
        } ?: emptyList()
        internal fun putList(prefs: Prefs, key: String, list: List<String>) = prefs.putString(key, app.sykino.json.JSONArray(list).toString())

        /** "MobLand · S2:E3 · Its name", "MobLand · 3 new episodes". */
        fun sentence(n: News) = "${n.series} · ${n.line}"
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.time.*
import app.sykino.sys.ConcurrentMap
import app.sykino.sys.nowMs
import app.sykino.sys.stripAccents
import app.sykino.sys.urlEncode
import app.sykino.sys.Http
import app.sykino.sys.HttpHeaders
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** Where a film or show stands in Seerr, from nothing yet to ready to watch. */
enum class Wanted { None, Asked, Coming, Some, Here, Blocked;
    companion object {
        /** Seerr's media status (1 unknown … 5 available, 6 blocklisted, 7 deleted). */
        fun of(status: Int) = when (status) { 2 -> Asked; 3 -> Coming; 4 -> Some; 5 -> Here; 6 -> Blocked; else -> None }
    }
}

/** How long after a yes nothing may be downloading before it counts as not found: a copy found starts within minutes. */
internal const val QUIET_SECONDS = 20 * 60L

/**
 * Whether Seerr's own record of a film or show ([info], its "mediaInfo") says it was said yes to a while ago and still
 * nothing downloads: no good copy yet, or not out to watch at home. False when it can't be told.
 */
internal fun quiet(info: JSONObject?, now: Instant = kotlin.time.Clock.System.now()): Boolean {
    if (info == null || Wanted.of(info.optInt("status")) != Wanted.Coming) return false
    // (a Seerr that doesn't list downloads at all can't say there is none)
    val downloads = info.optJSONArray("downloadStatus") ?: return false
    if (downloads.length() > 0) return false
    val since = info.optString("updatedAt").ifBlank { info.optString("createdAt") }
    return runCatching { Instant.parse(since) < now - kotlin.time.Duration.parse("${QUIET_SECONDS}s") }.getOrDefault(false)
}

/** A film or show Seerr knows of (from TMDB): what a search or Discover row shows, with its [wanted] state. */
/**
 * How closely a [title] matches what was typed, best first: 0 the very name ("Life" for life), 1 starts with it,
 * 2 has it as whole words, 3 anything else. Case, punctuation and a leading "The" don't count.
 */
/** Anything but letters and digits (made once: [nameRank] runs for every result of a search). */
private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")

fun nameRank(title: String, query: String): Int {
    fun plain(t: String) = t.lowercase().replace(NOT_WORD, " ").trim().removePrefix("the ")
    val t = plain(title); val q = plain(query)
    if (q.isEmpty()) return 3
    return when {
        t == q -> 0
        t.startsWith("$q ") -> 1
        " $t ".contains(" $q ") -> 2
        else -> 3
    }
}

private val YEAR_AFTER = Regex("^(.*[^\\s,(])[\\s,]*[\\s,(]((?:18|19|20)\\d\\d)\\)?$")

/** "nosferatu 1922" or "Nosferatu (1922)" as its name and year, or null: neither server finds a film by both in one search. */
fun nameAndYear(query: String): Pair<String, Int>? = YEAR_AFTER.find(query.trim())?.let { it.groupValues[1] to it.groupValues[2].toInt() }

data class Findable(
    val tmdbId: Int, val tv: Boolean, val title: String, val year: String?, val overview: String,
    val poster: String?, val backdrop: String?, val wanted: Wanted, val mediaId: Int?, val date: String? = null, val original: String? = null,
    /** TMDB's genre numbers (names from [SeerrClient.genreNames]); only search and Discover results carry them */
    val genreIds: List<Int> = emptyList(),
    /** TMDB's score out of 10, when the list carried it. */
    val rating: Double? = null,
    /** Said yes to, but nothing is downloading ([quiet]): "Requested", not "On its way". */
    val quiet: Boolean = false,
) {
    companion object {
        const val IMAGES = "https://image.tmdb.org/t/p/"
        internal fun of(o: JSONObject): Findable? {
            val type = o.optString("mediaType").ifBlank { if (o.has("firstAirDate")) "tv" else "movie" }
            if (type != "movie" && type != "tv") return null
            val tv = type == "tv"
            val info = o.optJSONObject("mediaInfo")
            app.sykino.client.ui.Words.keep(o.optString(if (tv) "name" else "title"), o.optString("overview"))
            return Findable(o.optInt("id"), tv, o.optString(if (tv) "name" else "title"),
                o.optString(if (tv) "firstAirDate" else "releaseDate").take(4).ifBlank { null }, o.optString("overview"),
                o.optString("posterPath").ifBlank { null }?.let { IMAGES + "w342" + it },
                // 1280 wide: a banner across a TV or a PC's full screen (780 looked soft there)
                o.optString("backdropPath").ifBlank { null }?.let { IMAGES + "w1280" + it },
                Wanted.of(info?.optInt("status") ?: 1), info?.optInt("id"),
                o.optString(if (tv) "firstAirDate" else "releaseDate").ifBlank { null }, o.optString("originalLanguage").ifBlank { null },
                o.optJSONArray("genreIds")?.let { a -> (0 until a.length()).map { a.optInt(it) } }.orEmpty(),
                o.optDouble("voteAverage").takeIf { !it.isNaN() && it > 0 }, quiet(info))
        }
    }
}

/** One request, as the owner sees it to say yes or no. [state]: Seerr's request status (1 waiting, 2 yes, 3 no, 4 failed, 5 done). */
data class FilmRequest(
    val id: Int, val state: Int, val tmdbId: Int, val tv: Boolean, val who: String, val at: Instant?,
    val wanted: Wanted, val seasons: List<Int>, var title: String = "", var poster: String? = null,
    /** The film or show on the Jellyfin server once it's there; [byOther]: approved by someone else (not asked by an admin). */
    val jellyfinId: String? = null, val byOther: Boolean = false,
    /** The Radarr (Sonarr) folder Seerr put it in when it was asked for; null when it has none. */
    val rootFolder: String? = null,
    /** Said yes to, but nothing is downloading ([app.sykino.client.data.quiet]). */
    val quiet: Boolean = false,
) {
    val waiting get() = state == 1
    /** No real name could be found yet ([SeerrClient.named]): [title] is only a stand-in ("A film"), so it isn't announced yet. */
    var unnamed = false
    /** Every request this one stands for when several are said as one ([ReadyCheck.together]), itself among them. */
    var ids: List<Int> = listOf(id)
}

/** A request's name and poster from the Jellyfin server, by its Jellyfin id: for when Seerr can't reach TMDB. */
typealias NameFromServer = suspend (jellyfinId: String) -> Pair<String, String?>?

/** More about a film or show, from Seerr: [seasons] are (number, episodes); [size] and [quality] only once a download is running. */
data class More(
    val runtime: Int?, val rating: Double?, val genres: List<String>, val seasons: List<Pair<Int, Int>>,
    val size: Long, val quality: String?,
    /** Actors first, then who made it (as a film's own page lists them); [released] as Seerr writes it, 2008-05-30. */
    val credits: List<Credit> = emptyList(), val released: String? = null, val studios: List<String> = emptyList(),
)

/** Someone in a film or show from TMDB: [type] is Jellyfin's word for it (Actor, Director, Writer, Producer, Creator). */
data class Credit(val tmdbId: Int, val name: String, val role: String?, val type: String, val photo: String?) {
    // people and the parts they play are the film's, not Sykino's words
    init { app.sykino.client.ui.Words.keep(name, role) }

    companion object {
        /** The first 20 actors, then the show's creators or the film's directors, a few writers and producers; each person and part once. */
        internal fun credits(o: JSONObject, tv: Boolean): List<Credit> {
            val c = o.optJSONObject("credits") ?: return emptyList()
            fun photo(x: JSONObject) = x.optString("profilePath").ifBlank { null }?.takeIf { it != "null" }?.let { Findable.IMAGES + "w185" + it }
            val cast = c.optJSONArray("cast").objects().sortedBy { it.optInt("order") }.take(20)
                .map { Credit(it.optInt("id"), it.optString("name"), it.optString("character").ifBlank { null }, "Actor", photo(it)) }
            val crew = c.optJSONArray("crew").objects()
            fun crewOf(jobs: Set<String>, type: String, n: Int) = crew.filter { it.optString("job") in jobs }.distinctBy { it.optInt("id") }.take(n)
                .map { Credit(it.optInt("id"), it.optString("name"), null, type, photo(it)) }
            val makers = if (tv) o.optJSONArray("createdBy").objects().map { Credit(it.optInt("id"), it.optString("name"), null, "Creator", photo(it)) }
                else crewOf(setOf("Director"), "Director", 3)
            return (cast + makers + crewOf(setOf("Screenplay", "Writer"), "Writer", 3) + crewOf(setOf("Producer"), "Producer", 2))
                .filter { it.tmdbId > 0 && it.name.isNotBlank() }.distinctBy { "${it.tmdbId}/${it.type}" }
        }
    }
}

/** A download behind a request ("43% · 12 minutes left"); [size] and [left] in bytes. */
data class Progress(val fraction: Float, val eta: Instant?, val size: Long = 0, val left: Long = 0)

/**
 * Where a film or show stands right now: how far its download is ([progress], null when none runs) and, once it's here, its Jellyfin item.
 * [declined]: every request for it was said no to, so it can be asked for again.
 */
data class Standing(val wanted: Wanted, val progress: Progress?, val jellyfinId: String?, val declined: Boolean = false,
                    /** When it was last asked for or said yes to (its newest request's last change); null when Seerr doesn't say. */
                    val since: Instant? = null)

/**
 * A film or show that can't be fetched yet because it isn't out to watch at home: [date] is when it should be (null
 * when nobody knows yet), [inCinemas] that it's only on in cinemas so far. A date with [inCinemas] false and no home
 * release known is its first day out anywhere (a show's first episode, or a film not in cinemas yet).
 */
data class NotOut(val date: kotlinx.datetime.LocalDate?, val inCinemas: Boolean, /** [date] is when it's out to watch at home. */ val home: Boolean = false)

/**
 * A person as TMDB knows them: [born] and [died] as TMDB writes them (1974-11-11), [knownFor] its word for their work
 * (Acting, Directing), [photo] a large portrait, and [works] everything they're in or made.
 */
data class Star(val tmdbId: Int, val name: String, val bio: String?, val born: String?, val died: String?, val birthplace: String?,
                val knownFor: String?, val photo: String?, val works: List<Work>)

/** One film or show of a person's: the [part] they play, their [jobs] behind the camera, [episodes] of a show they're in. */
data class Work(val find: Findable, val part: String?, val jobs: List<String>, val episodes: Int, val acted: Boolean)

/** TMDB's genres that aren't parts anyone plays: News, Reality, Talk. */
private val NOT_A_PART = setOf(10763, 10764, 10767)
/** Playing themselves (a documentary, an awards night). */
private val SELF = Regex("(?i)^\\s*(self|himself|herself|themselves|themself)\\b.*")

/** Where Seerr's picture relay sits, after its address: TMDB's own picture paths follow it. */
private const val RELAY = "/imageproxy/tmdb/t/p"

/** A picture's own TMDB address, also when it was handed out by way of a Seerr's relay (any Seerr, any address). */
fun tmdbAddress(url: String): String =
    if (url.startsWith(Findable.IMAGES) || !url.contains("$RELAY/")) url else Findable.IMAGES + url.substringAfter("$RELAY/")

/** Whether each Seerr (by address) has a picture relay, once known. */
private val relays = ConcurrentMap<String, Boolean>()

/** Each Seerr's genre names (by address and language), once fetched. */
private val genreCache = ConcurrentMap<String, Map<Int, String>>()

/**
 * Seerr: requests, search and Discover. The owner's devices sign in with its API key ([key] in the link, and
 * [actAs] to request as someone else); everyone else with their own Seerr session ([cookie]), made from their
 * Jellyfin name and password when they sign in to Sykino.
 */
class SeerrClient(link: ServiceLink, var cookie: String? = null, private val actAs: Int? = null, http: Http = ServiceHttp.client)
    : ServiceHttp(link, http) {

    override fun headers(b: HttpHeaders) {
        if (link.key.isNotEmpty()) b.header("X-Api-Key", link.key)
        actAs?.let { b.header("X-Api-User", it.toString()) }
        cookie?.let { b.header("Cookie", it) }
    }

    suspend fun version(): String = obj("/api/v1/status").optString("version")

    /** Whether its first-time setup is done (false right after it's installed). */
    suspend fun initialized(): Boolean = obj("/api/v1/settings/public").optBoolean("initialized")

    /**
     * Signs in with a Jellyfin account and keeps Seerr's session cookie in [cookie]; null when it worked, else
     * what went wrong in words. Seerr asks Jellyfin itself, so the password is only passed through.
     */
    suspend fun signIn(name: String, password: String, email: String? = null): String? {
        val body = JSONObject().put("username", name).put("password", password).apply { email?.let { put("email", it) } }
        val r = send("POST", "/api/v1/auth/jellyfin", body)
        if (r.code !in 200..299) return when (r.code) {
            401 -> "Seerr didn't accept that name and password"
            403 -> "Seerr doesn't let this person in yet"
            else -> "Seerr answered ${r.code}"
        }
        cookie = r.cookies.map { it.substringBefore(';') }.firstOrNull { it.startsWith("connect.sid=") } ?: return "Seerr gave no session"
        return null
    }

    /**
     * Signs in with a Seerr sign-in of its own (email and password, see [giveSeerrSignIns]) and keeps the session in
     * [cookie]; true when it worked.
     */
    suspend fun signInLocal(email: String, password: String): Boolean {
        val r = runCatching { send("POST", "/api/v1/auth/local", JSONObject().put("email", email).put("password", password)) }.getOrNull() ?: return false
        if (r.code !in 200..299) return false
        cookie = r.cookies.map { it.substringBefore(';') }.firstOrNull { it.startsWith("connect.sid=") } ?: return false
        return true
    }

    /** The signed-in person's Seerr id and whether they may request without asking; null when the session has ended. */
    suspend fun me(): Me? {
        val r = send("GET", "/api/v1/auth/me")
        if (r.code == 401 || r.code == 403) return null
        if (r.code !in 200..299) throw ServiceException(service, r.code, "Seerr answered ${r.code}")
        val o = JSONObject(r.text)
        return Me(o.optInt("id"), o.optString("displayName"), o.optInt("permissions"))
    }

    data class Me(val id: Int, val name: String, val permissions: Int) {
        /** Seerr's permission bits: ADMIN 2, MANAGE_REQUESTS 16, AUTO_APPROVE 128. */
        val approves get() = permissions and (2 or 16) != 0
        val autoApproved get() = permissions and (2 or 128) != 0
    }

    /** Films and shows matching [query]: Seerr gives 20 a page (people too), so the first [pages] of them. */
    suspend fun search(query: String, language: String? = null, pages: Int = 3): List<Findable> = coroutineScope {
        // with a year after the name: that name's films of that year first, then what the whole of it finds ("Blade Runner 2049")
        val ofYear = nameAndYear(query)?.let { (name, year) ->
            async { runCatching { found(name, language, pages) }.getOrDefault(emptyList()).filter { it.year == year.toString() } }
        }
        val all = found(query, language, pages)
        (ofYear?.await().orEmpty() + all).distinctBy { it.tv to it.tmdbId }
    }

    private suspend fun found(query: String, language: String?, pages: Int): List<Findable> {
        val first = obj("/api/v1/search?query=${enc(query)}&page=1" + lang(language))
        val more = (2..minOf(pages, first.optInt("totalPages", 1))).flatMap { pg ->
            runCatching { obj("/api/v1/search?query=${enc(query)}&page=$pg" + lang(language)).optJSONArray("results").objects() }.getOrDefault(emptyList())
        }
        return relayed((first.optJSONArray("results").objects() + more).mapNotNull(Findable::of).distinctBy { (if (it.tv) "tv" else "movie") + it.tmdbId })
    }

    /** TMDB's genre numbers with their names, films' and shows' together (fetched once per Seerr and language). */
    suspend fun genreNames(language: String? = null): Map<Int, String> {
        val key = link.base + "|" + language
        genreCache[key]?.let { return it }
        val names = listOf("movie", "tv").flatMap { kind ->
            runCatching { arr("/api/v1/genres/$kind" + lang(language).replaceFirst('&', '?')).objects() }.getOrDefault(emptyList())
        }.associate { it.optInt("id") to it.optString("name") }
        if (names.isNotEmpty()) genreCache[key] = names
        return names
    }

    /** A Discover row: "trending", "movies/upcoming", "tv/upcoming", "movies", "tv". */
    suspend fun discover(row: String, language: String? = null, extra: String = "", page: Int = 1): List<Findable> =
        relayed(obj("/api/v1/discover/$row?page=$page" + lang(language) + extra).optJSONArray("results").objects().mapNotNull(Findable::of))

    /**
     * Top new releases: films that came out in the last four months, most popular first (with a few votes, so not
     * every obscure one). Seerr's plain Movies list is popular of all time, which put old films like The Dark Knight here.
     */
    suspend fun topNew(language: String? = null): List<Findable> {
        val today = kotlinx.datetime.LocalDate.now()
        val extra = "&sortBy=popularity.desc&primaryReleaseDateGte=${today.minusDays(120)}&primaryReleaseDateLte=$today&voteCountGte=20"
        return (1..2).flatMap { runCatching { discover("movies", language, extra = extra, page = it) }.getOrDefault(emptyList()) }
            .filter { !it.tv }.distinctBy { it.tmdbId }.take(48)
    }

    /** A TMDB collection's name and films: TMDB id, title, year, released yet, and Seerr's media status (5: on the server). */
    suspend fun collectionParts(id: Int): Pair<String, List<Part>> = obj("/api/v1/collection/$id").let { c ->
        app.sykino.client.ui.Words.keep(c.optString("name"))
        c.optString("name") to c.optJSONArray("parts").objects().map { p ->
            val date = p.optString("releaseDate")
            Part(p.optInt("id"), p.optString("title"), date.take(4).toIntOrNull(),
                date.isNotBlank() && date <= kotlinx.datetime.LocalDate.now().toString(), p.optJSONObject("mediaInfo")?.optInt("status") ?: 1,
                p.optString("posterPath").ifBlank { null }?.let { Findable.IMAGES + "w185" + it })
        }
    }
    data class Part(val tmdbId: Int, val title: String, val year: Int?, val released: Boolean, val status: Int, val poster: String? = null) {
        init { app.sykino.client.ui.Words.keep(title) }
    }

    suspend fun details(tmdbId: Int, tv: Boolean): Findable? = runCatching {
        Findable.of(obj("/api/v1/${if (tv) "tv" else "movie"}/$tmdbId").put("mediaType", if (tv) "tv" else "movie"))
    }.getOrNull()?.let { relayed(listOf(it)).first() }

    /**
     * TMDB's pictures by way of Seerr's own picture relay (/imageproxy) when it has one, so a device that can't reach
     * TMDB itself (a blocking DNS, an ad blocker, a carrier) still sees them; Seerr keeps that cache and clears it out
     * by itself. Older Seerrs without the relay keep TMDB's own addresses.
     */
    private suspend fun relayed(list: List<Findable>): List<Findable> {
        // (a list kept from before may carry a relay's address that no longer answers: back to TMDB's own first)
        val plain = list.map { it.copy(poster = it.poster?.let(::tmdbAddress), backdrop = it.backdrop?.let(::tmdbAddress)) }
        val via = relay(plain.firstNotNullOfOrNull { it.poster ?: it.backdrop }) ?: return plain
        return plain.map { it.copy(poster = it.poster?.let(via), backdrop = it.backdrop?.let(via)) }
    }

    /** [list]'s pictures by way of this Seerr's relay as it's reached now (for a list kept on the device). */
    suspend fun pictures(list: List<Findable>): List<Findable> = relayed(list)

    /**
     * What turns a TMDB picture address into Seerr's relay of it; null when this Seerr has no relay (or can't say yet).
     * The relay goes by the address Seerr answers at now ([reachedAt]), not only the saved one: away from home, or once
     * the computer's home-network address changed, the saved one is out of reach while the server's still answers.
     */
    private suspend fun relay(sample: String?): ((String) -> String)? {
        val has = relays[link.base] ?: run {
            val path = sample?.takeIf { it.startsWith(Findable.IMAGES) }?.substringAfter(Findable.IMAGES)?.substringAfter('/') ?: return null
            // a small picture it should have; only a sure answer is kept (a moment offline asks again next time)
            val r = runCatching { send("GET", "$RELAY/w92/$path") }.getOrNull() ?: return null
            val has = r.code == 200 && !r.text.trimStart().startsWith("<")
            if (r.code == 200 || r.code == 404) relays[link.base] = has
            has
        }
        if (!has) return null
        val to = "$reachedAt$RELAY/"
        return { u -> if (u.startsWith(Findable.IMAGES)) to + u.removePrefix(Findable.IMAGES) else u }
    }

    /** Clears Seerr's record of a film it wrongly thinks is on the server (its files are never touched). True when done. */
    suspend fun forget(mediaId: Int): Boolean = runCatching { send("DELETE", "/api/v1/media/$mediaId").code in 200..299 }.getOrDefault(false)

    /** One thing Seerr thinks is on the server: its media id, the Jellyfin item it points at, and its TMDB id. */
    data class OnServer(val mediaId: Int, val jellyfinId: String, val tmdbId: Int, val tv: Boolean)

    /** Everything Seerr thinks is on the server. */
    suspend fun onServer(): List<OnServer> =
        obj("/api/v1/media?take=2000&skip=0&filter=allavailable").optJSONArray("results").objects()
            .mapNotNull { o -> o.optString("jellyfinMediaId").ifBlank { null }?.let { OnServer(o.optInt("id"), it, o.optInt("tmdbId"), o.optString("mediaType") == "tv") } }

    /** Whether someone asked for the film with this TMDB id (Seerr also lists films Radarr wants by itself). */
    suspend fun requested(tmdbId: Int): Boolean = runCatching {
        obj("/api/v1/movie/$tmdbId").optJSONObject("mediaInfo")?.optJSONArray("requests").objects().isNotEmpty()
    }.getOrDefault(false)

    /** Films Seerr calls on their way: (its media id, TMDB id). */
    suspend fun comingFilms(): List<Pair<Int, Int>> =
        obj("/api/v1/media?take=2000&skip=0&filter=processing").optJSONArray("results").objects()
            .filter { it.optString("mediaType") == "movie" }.map { it.optInt("id") to it.optInt("tmdbId") }.filter { it.second > 0 }

    /** A person as TMDB knows them (born, biography) with everything they're in; null when Seerr can't say. */
    suspend fun star(tmdbId: Int): Star? = runCatching {
        val p = obj("/api/v1/person/$tmdbId")
        val credits = runCatching { obj("/api/v1/person/$tmdbId/combined_credits") }.getOrNull()
        val cast = credits?.optJSONArray("cast").objects()
        val crew = credits?.optJSONArray("crew").objects()
        val works = (cast + crew).groupBy { it.optString("mediaType") + it.optInt("id") }.mapNotNull { (_, all) ->
            val f = Findable.of(all.first()) ?: return@mapNotNull null
            // talk shows, the news, reality TV and award nights: not something they're in
            if (f.genreIds.any { it in NOT_A_PART }) return@mapNotNull null
            val part = all.firstNotNullOfOrNull { it.str("character")?.takeIf { c -> c.isNotBlank() } }
            if (part != null && SELF.matches(part)) return@mapNotNull null
            Work(f, part, all.mapNotNull { it.str("job") }.distinct(), all.maxOf { it.optInt("episodeCount") },
                acted = all.any { it.has("character") })
        }
        val relay = relay(works.firstNotNullOfOrNull { it.find.poster } ?: p.str("profilePath")?.let { Findable.IMAGES + "w185" + it })
        app.sykino.client.ui.Words.keep(p.optString("name"))
        Star(tmdbId, p.optString("name"), p.str("biography"), p.str("birthday"), p.str("deathday"), p.str("placeOfBirth"),
            p.str("knownForDepartment"),
            p.str("profilePath")?.let { Findable.IMAGES + "h632" + it }?.let { relay?.invoke(it) ?: it },
            works.map { w -> if (relay == null) w else w.copy(find = w.find.copy(poster = w.find.poster?.let(relay), backdrop = w.find.backdrop?.let(relay))) })
    }.getOrNull()

    /** The TMDB id of the person called [name] (the best known of that exact name); null when TMDB knows no one by it. */
    suspend fun starId(name: String): Int? = runCatching {
        fun plain(s: String) = stripAccents(s).trim().lowercase()
        obj("/api/v1/search?query=${urlEncode(name).replace("+", "%20")}&page=1")
            .optJSONArray("results").objects().filter { it.optString("mediaType") == "person" && plain(it.optString("name")) == plain(name) }
            .maxByOrNull { it.optDouble("popularity", 0.0) }?.optInt("id")?.takeIf { it > 0 }
    }.getOrNull()

    suspend fun more(tmdbId: Int, tv: Boolean): More? = runCatching {
        val o = obj("/api/v1/${if (tv) "tv" else "movie"}/$tmdbId")
        val d = o.optJSONObject("mediaInfo")?.optJSONArray("downloadStatus").objects()
        // the release's own name says the quality ("Film.2024.1080p.BluRay…")
        val quality = d.firstNotNullOfOrNull { Regex("(2160p|1080p|720p|480p)", RegexOption.IGNORE_CASE).find(it.optString("title"))?.value?.lowercase() }
        More(
            (if (tv) o.optJSONArray("episodeRunTime")?.optInt(0, 0) else o.optInt("runtime")).takeIf { it != null && it > 0 },
            o.optDouble("voteAverage").takeIf { !it.isNaN() && it > 0 },
            o.optJSONArray("genres").objects().map { it.optString("name") }.filter { it.isNotBlank() },
            o.optJSONArray("seasons").objects().filter { it.optInt("seasonNumber") > 0 }.map { it.optInt("seasonNumber") to it.optInt("episodeCount") }.sortedBy { it.first },
            d.sumOf { it.optLong("size") }, quality,
            Credit.credits(o, tv).let { c -> relay(c.firstNotNullOfOrNull { it.photo })?.let { via -> c.map { it.copy(photo = it.photo?.let(via)) } } ?: c },
            o.optString(if (tv) "firstAirDate" else "releaseDate").ifBlank { null },
            o.optJSONArray("productionCompanies").objects().map { it.optString("name") }.filter { it.isNotBlank() }.take(3),
        )
    }.getOrNull()

    /**
     * Where a show stands on TV (TMDB, by way of Seerr): which episode aired last, the next one, and how many episodes
     * each season has and whether Seerr counts each as here. Kept a few minutes. Null for a film or when it can't say.
     */
    suspend fun airing(tmdbId: Int): Airing? {
        airings[tmdbId]?.takeIf { nowMs() - it.first < 10 * 60_000 }?.let { return it.second }
        val a = runCatching { Airing.of(obj("/api/v1/tv/$tmdbId")) }.getOrNull() ?: return null
        airings[tmdbId] = nowMs() to a
        return a
    }
    private val airings = ConcurrentMap<Int, Pair<Long, Airing>>()

    /** The numbers of a show's seasons (specials, season 0, left out), as Seerr knows them; empty when it can't say. */
    /** A season's episodes and their air days as TMDB has them (number to "2026-11-14"); empty when it can't say. */
    suspend fun seasonDays(tmdbId: Int, season: Int): List<Pair<Int, String>> = runCatching {
        obj("/api/v1/tv/$tmdbId/season/$season").optJSONArray("episodes").objects()
            .mapNotNull { e -> e.optString("airDate").takeIf { it.length >= 10 && it != "null" }?.let { e.optInt("episodeNumber") to it.take(10) } }
    }.getOrDefault(emptyList())

    suspend fun seasonNumbers(tmdbId: Int): List<Int> = runCatching {
        obj("/api/v1/tv/$tmdbId").optJSONArray("seasons").objects().map { it.optInt("seasonNumber") }.filter { it > 0 }.sorted()
    }.getOrDefault(emptyList())

    /** A show's TVDB id (what Sonarr knows it by), from Seerr; null when it can't say. */
    suspend fun tvdbId(tmdbId: Int): Int? = runCatching {
        obj("/api/v1/tv/$tmdbId").optJSONObject("externalIds")?.optInt("tvdbId")?.takeIf { it > 0 }
    }.getOrNull()

    /** The Sonarr profile id and folder Seerr puts new shows in (its default server's); nulls when it has none. */
    suspend fun showDefaults(): Pair<Int?, String?> = runCatching {
        JSONArray(ok("GET", "/api/v1/settings/sonarr")).objects().firstOrNull { it.optBoolean("isDefault") && !it.optBoolean("is4k") }
            ?.let { it.optInt("activeProfileId").takeIf { n -> n > 0 } to it.optString("activeDirectory").ifBlank { null } }
    }.getOrNull() ?: (null to null)

    /** Where [tmdbId] stands: asked for, on its way (and how far its download is) or here. */
    suspend fun standing(tmdbId: Int, tv: Boolean): Standing {
        val info = obj("/api/v1/${if (tv) "tv" else "movie"}/$tmdbId").optJSONObject("mediaInfo") ?: return Standing(Wanted.None, null, null)
        val d = info.optJSONArray("downloadStatus").objects()
        val progress = if (d.isEmpty()) null else {
            val size = d.sumOf { it.optLong("size") }; val left = d.sumOf { it.optLong("sizeLeft") }
            val eta = d.mapNotNull { it.optString("estimatedCompletionTime").ifBlank { null }?.let { s -> runCatching { Instant.parse(s) }.getOrNull() } }.maxOrNull()
            Progress(if (size > 0) ((size - left).toFloat() / size).coerceIn(0f, 1f) else 0f, eta, size, left)
        }
        val asks = info.optJSONArray("requests").objects()
        val since = asks.mapNotNull { a -> (a.optString("updatedAt").ifBlank { null } ?: a.optString("createdAt").ifBlank { null })
            ?.let { runCatching { Instant.parse(it) }.getOrNull() } }.maxOrNull()
        return Standing(Wanted.of(info.optInt("status")), progress, info.optString("jellyfinMediaId").takeIf { it.isNotBlank() && it != "null" },
            asks.isNotEmpty() && asks.all { it.optInt("status") == 3 }, since)
    }

    /** Seerr's Radarr connections set to hand films over to be looked for only once they're out to watch at home ([CopyGuard]). */
    suspend fun waitForHomeRelease() {
        for (r in arr("/api/v1/settings/radarr").objects()) {
            if (r.optString("minimumAvailability") == "released") continue
            val id = r.optInt("id")
            // (Seerr refuses its read-only id being sent back)
            r.remove("id")
            r.put("minimumAvailability", "released")
            ok("PUT", "/api/v1/settings/radarr/$id", r)
        }
    }

    /**
     * Whether [tmdbId] can't be had yet because it isn't out to watch at home anywhere (TMDB's release dates: digital,
     * disc or TV; any country counts, since a copy turns up once it's out somewhere). Null when it's out, or when
     * Seerr can't say (then nothing is claimed).
     */
    suspend fun notOutYet(tmdbId: Int, tv: Boolean): NotOut? = runCatching {
        val today = kotlinx.datetime.LocalDate.now()
        fun day(s: String?) = s?.take(10)?.ifBlank { null }?.let { runCatching { kotlinx.datetime.LocalDate.parse(it) }.getOrNull() }
        val o = obj("/api/v1/${if (tv) "tv" else "movie"}/$tmdbId")
        if (tv) return@runCatching day(o.optString("firstAirDate"))?.takeIf { it.isAfter(today) }?.let { NotOut(it, false) }
        val dates = o.optJSONObject("releases")?.optJSONArray("results").objects()
            .flatMap { c -> c.optJSONArray("release_dates").objects() }
            .mapNotNull { d -> day(d.optString("release_date"))?.let { d.optInt("type") to it } }
        // 4 digital, 5 disc, 6 TV: out to watch at home
        val home = dates.filter { it.first in 4..6 }.map { it.second }
        if (home.any { !it.isAfter(today) }) return@runCatching null
        val cinemas = dates.filter { it.first in 1..3 }.map { it.second }.ifEmpty { listOfNotNull(day(o.optString("releaseDate"))) }
        val onNow = cinemas.any { !it.isAfter(today) }
        when {
            home.isNotEmpty() -> NotOut(home.min(), onNow, home = true)
            // no home date yet: still in cinemas when it opened in the last four months, else it's simply out
            onNow -> if (cinemas.max().isAfter(today.minusDays(120))) NotOut(null, true) else null
            cinemas.isNotEmpty() -> NotOut(cinemas.min(), false)
            else -> null
        }
    }.getOrNull()

    /**
     * Asks for a film, or a show's [seasons] (empty = every season Seerr knows). Returns the new request's
     * state: 1 waiting for the owner, 2 on its way.
     */
    suspend fun request(tmdbId: Int, tv: Boolean, seasons: List<Int> = emptyList()): Int {
        val body = JSONObject().put("mediaType", if (tv) "tv" else "movie").put("mediaId", tmdbId)
        if (tv) body.put("seasons", if (seasons.isEmpty()) "all" else JSONArray(seasons))
        val r = send("POST", "/api/v1/request", body)
        // someone already asked: it's on the list either way
        if (r.code == 409) return 1
        if (r.code !in 200..299) throw ServiceException(service, r.code, if (r.code == 403) "You can't ask for films here" else "Seerr answered ${r.code}")
        ReadyCheck.asked.value++
        return JSONObject(r.text).optInt("status", 1)
    }

    /** Requests, newest first; [filter]: "pending", "approved", "processing", "available", "all". [by]: only this Seerr user's. */
    suspend fun requests(filter: String = "pending", take: Int = 50, by: Int? = null): List<FilmRequest> =
        obj("/api/v1/request?take=$take&skip=0&filter=$filter&sort=added" + (by?.let { "&requestedBy=$it" } ?: "")).optJSONArray("results").objects().map { o ->
            val m = o.optJSONObject("media") ?: JSONObject()
            val asker = o.optJSONObject("requestedBy")?.optInt("id") ?: 0
            val approver = o.optJSONObject("modifiedBy")?.optInt("id") ?: 0
            FilmRequest(o.optInt("id"), o.optInt("status"), m.optInt("tmdbId"), m.optString("mediaType") == "tv",
                o.optJSONObject("requestedBy")?.optString("displayName").orEmpty(),
                o.optString("createdAt").ifBlank { null }?.let { runCatching { Instant.parse(it) }.getOrNull() },
                Wanted.of(m.optInt("status")), o.optJSONArray("seasons").objects().map { it.optInt("seasonNumber") },
                jellyfinId = m.optString("jellyfinMediaId").takeIf { it.isNotBlank() && it != "null" },
                byOther = approver != 0 && approver != asker,
                rootFolder = o.optString("rootFolder").takeIf { it.isNotBlank() && it != "null" }, quiet = quiet(m))
        }

    /**
     * Fills in each request's title and poster (Seerr's list has only the TMDB id), [cache] kept across calls. When Seerr
     * can't say (it lost TMDB for a moment), one already on the server takes its name and poster from there ([onServer]);
     * failing that it gets a plain stand-in and is marked [FilmRequest.unnamed], never a bare TMDB number.
     */
    suspend fun named(list: List<FilmRequest>, cache: MutableMap<String, Findable> = mutableMapOf(), onServer: NameFromServer? = null): List<FilmRequest> {
        for (r in list) {
            val k = "${if (r.tv) "tv" else "movie"}/${r.tmdbId}"
            val f = (cache[k] ?: details(r.tmdbId, r.tv)?.takeIf { it.title.isNotBlank() }?.also { cache[k] = it })
            if (f != null) { r.title = f.title; r.poster = f.poster; r.unnamed = false; continue }
            val there = r.jellyfinId?.let { id -> onServer?.let { runCatching { it(id) }.getOrNull() } }?.takeIf { it.first.isNotBlank() }
            r.title = there?.first ?: if (r.tv) "A show" else "A film"
            r.poster = there?.second
            r.unnamed = there == null
        }
        return list
    }

    suspend fun approve(id: Int) { ok("POST", "/api/v1/request/$id/approve") }

    /** Sends request [id] to Radarr's or Sonarr's [folder] once it's approved; its server, profile and seasons stay as they were. */
    suspend fun placeIn(id: Int, folder: String) {
        val r = obj("/api/v1/request/$id")
        val tv = r.optString("type") == "tv"
        val body = JSONObject().put("mediaType", if (tv) "tv" else "movie").put("rootFolder", folder)
        // Seerr replaces these with whatever comes in, so the old ones go back
        for (k in listOf("serverId", "profileId", "languageProfileId", "tags")) if (r.has(k) && !r.isNull(k)) body.put(k, r.get(k))
        if (tv) body.put("seasons", JSONArray(r.optJSONArray("seasons").objects().map { it.optInt("seasonNumber") }))
        ok("PUT", "/api/v1/request/$id", body)
    }
    suspend fun decline(id: Int) { ok("POST", "/api/v1/request/$id/decline") }

    /** Takes request [id] off Seerr's list; the film itself (on the server or not) is left as it is. */
    suspend fun forgetRequest(id: Int) { ok("DELETE", "/api/v1/request/$id") }

    /** The Radarr (Sonarr when [tv]) profile new requests download with: Seerr's default server's; null when it has none. */
    suspend fun defaultProfile(tv: Boolean): String? =
        JSONArray(ok("GET", "/api/v1/settings/${if (tv) "sonarr" else "radarr"}")).objects()
            .firstOrNull { it.optBoolean("isDefault") && !it.optBoolean("is4k") }?.optString("activeProfileName")?.ifBlank { null }

    /** Makes profile [id] ([name]) the one new requests download with, on Seerr's default Radarr (Sonarr when [tv]). */
    suspend fun useProfile(tv: Boolean, id: Int, name: String) {
        val path = "/api/v1/settings/${if (tv) "sonarr" else "radarr"}"
        val s = JSONArray(ok("GET", path)).objects().firstOrNull { it.optBoolean("isDefault") && !it.optBoolean("is4k") } ?: return
        // (Seerr refuses its read-only id being sent back)
        s.remove("id")
        s.put("activeProfileId", id).put("activeProfileName", name)
        if (tv) s.put("activeAnimeProfileId", id).put("activeAnimeProfileName", name)
        ok("PUT", "$path/${s.optInt("id")}", s)
    }

    private fun lang(l: String?) = l?.takeIf { it.isNotBlank() }?.let { "&language=${enc(it)}" }.orEmpty()
}

/**
 * A show's airing, for telling "partly here" (episodes really missing) from "ongoing" (Seerr counts the episodes
 * announced but not out yet, so a show still on air never looks complete to it).
 */
data class Airing(
    val ended: Boolean,
    /** The last episode out: its season and number (0, 0 before the first one airs). */
    val lastSeason: Int, val lastEpisode: Int,
    /** The next one, as TMDB dates it (2026-11-12); null when none is announced. */
    val nextDate: String?, val nextSeason: Int?, val nextEpisode: Int?,
    /** Episodes per season (announced ones too) and Seerr's status for each (5 = all here). */
    val seasonEpisodes: Map<Int, Int>, val seasonStatus: Map<Int, Int>,
    /** The show on the Jellyfin server, when Seerr knows it. */
    val jellyfinId: String? = null,
    /** The day the last episode out aired ("2026-11-14"). */
    val lastDate: String? = null,
) {
    /** How many of a season's episodes are out by now. */
    fun airedIn(season: Int): Int = when {
        season < lastSeason -> seasonEpisodes[season] ?: 0
        season == lastSeason -> lastEpisode
        else -> 0
    }

    /** Still on air, and everything not here is the season airing now or later: what Seerr calls "partly here" is only that. */
    val onlyWaitingForNew: Boolean get() = !ended && lastSeason > 0 && (1..lastSeason).all { n ->
        val st = seasonStatus[n] ?: return@all seasonEpisodes[n] == null
        st == 5 || (n == lastSeason && lastEpisode < (seasonEpisodes[n] ?: 0))
    }

    companion object {
        internal fun of(o: JSONObject): Airing? {
            if (!o.has("numberOfSeasons") && !o.has("seasons")) return null
            val last = o.optJSONObject("lastEpisodeToAir")
            val next = o.optJSONObject("nextEpisodeToAir")
            val status = o.optString("status")
            val ended = status.equals("Ended", true) || status.equals("Canceled", true) || status.equals("Cancelled", true) ||
                (next == null && !o.optBoolean("inProduction", false) && status.isNotBlank() && !status.equals("Returning Series", true))
            val eps = o.optJSONArray("seasons").objects().filter { it.optInt("seasonNumber") > 0 }
                .associate { it.optInt("seasonNumber") to it.optInt("episodeCount") }
            val st = o.optJSONObject("mediaInfo")?.optJSONArray("seasons").objects().filter { it.optInt("seasonNumber") > 0 }
                .associate { it.optInt("seasonNumber") to it.optInt("status") }
            return Airing(ended, last?.optInt("seasonNumber") ?: 0, last?.optInt("episodeNumber") ?: 0,
                next?.optString("airDate")?.ifBlank { null }, next?.optInt("seasonNumber"), next?.optInt("episodeNumber"), eps, st,
                o.optJSONObject("mediaInfo")?.optString("jellyfinMediaId")?.takeIf { it.isNotBlank() && it != "null" },
                last?.optString("airDate")?.ifBlank { null })
        }
    }
}

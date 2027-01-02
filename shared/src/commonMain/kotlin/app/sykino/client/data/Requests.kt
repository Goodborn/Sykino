// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.time.*
import app.sykino.sys.ConcurrentMap
import app.sykino.sys.nowMs
import app.sykino.sys.urlHost
import kotlinx.coroutines.IO
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.sykino.sys.WebAddress
import app.sykino.sys.webAddress

/**
 * Asking for films and shows that aren't on the server yet, through Seerr, for whoever is signed in. Admins use
 * the automation keys; everyone else has their own Seerr session, made from their Jellyfin name and password
 * when they sign in to Sykino ([signInQuietly]) and kept, so they never type anything for it. Seerr is found
 * by itself: where the keys say, or next to Jellyfin on its usual port.
 */
class Requests(private val api: Jellyfin) {
    /**
     * Where this person stands: still looking, no Seerr here, needs their password once, a profile with no password
     * whose own Seerr sign-in the owner's Sykino hasn't made yet ([giveSeerrSignIns]), or ready.
     */
    enum class State { Looking, None, NeedsPassword, WaitsForOwner, Ready }

    var state by mutableStateOf(State.Looking)
        private set
    /** Admins (or anyone Seerr lets approve) see the Requests list and can say yes or no. */
    var approves by mutableStateOf(false)
        private set
    /** Their requests go through without waiting for anyone. */
    var autoApproved by mutableStateOf(false)
        private set

    private var client: SeerrClient? = null
    /** The Jellyfin address [client] was found from, and when it last answered. */
    private var foundFrom = ""
    private var checkedAt = 0L
    private var noneUntil = 0L
    private val lock = Mutex()
    /** Titles and posters of requests already looked up. */
    val known = mutableMapOf<String, Findable>()

    /** The Seerr to use, found once (and again after [forget]); null when there's none or no way in yet. */
    suspend fun seerr(): SeerrClient? = lock.withLock {
        // the device moved (home Wi-Fi to Tailscale, say): Jellyfin follows by itself ([Jellyfin.pickAddress]), Seerr
        // has to be found again, or the one found at home stays in use where it can't be reached and everything only
        // Seerr knows (an actor's films that aren't on the server, requests, what's coming) quietly goes missing
        if (foundFrom != api.session.serverUrl) { client = null; noneUntil = 0L; foundFrom = api.session.serverUrl }
        client?.let { c ->
            if (nowMs() - checkedAt < 60_000) return c
            val at = runCatching { webAddress(c.link.url) }.getOrNull()?.takeIf { !it.host.isNullOrEmpty() }
            if (at == null || answers(at.host!!, port(at))) { checkedAt = nowMs(); return c }
            client = null
        }
        checkedAt = nowMs()
        // no Seerr found a moment ago: not looked for again yet. Most servers have none, and Home, the bell and the
        // new-episode checks each asked, every one costing two questions to the server and a try at Seerr's port
        // (seconds where a firewall drops it), several times a second while Home first loaded
        if (state == State.None && nowMs() < noneUntil && api.keysSavedAt < noneUntil - 120_000) return null
        val keys = runCatching { api.automationKeys() }.getOrNull()
        val link = keys?.get(Service.Seerr)?.reachFrom(api.session.serverUrl)
        if (link != null) {
            val c = SeerrClient(link)
            val me = runCatching { c.me() }.getOrNull()
            if (me != null) { approves = true; autoApproved = true; state = State.Ready; client = c; return c }
        }
        val url = link?.url ?: findSeerr(api) ?: run { state = State.None; noneUntil = nowMs() + 120_000; return null }
        val c = SeerrClient(ServiceLink(Service.Seerr, url), cookie = api.session.seerrCookie)
        var me = if (c.cookie != null) runCatching { c.me() }.getOrNull() else null
        // signed in with the Seerr sign-in the owner's Sykino gave this profile
        if (me == null) api.seerrSignIn()?.let { (email, password) ->
            if (c.signInLocal(email, password)) { api.session.seerrCookie = c.cookie; me = runCatching { c.me() }.getOrNull() }
        }
        // a profile that signs in here with one tap has no password to type: it waits for the owner's Sykino instead
        if (me == null) { state = if (api.session.needsPassword(api.session.userName)) State.NeedsPassword else State.WaitsForOwner; return null }
        approves = me.approves; autoApproved = me.autoApproved
        state = State.Ready
        client = c
        c
    }

    /**
     * Puts Seerr and Radarr straight with what's really there, so a poster never says a film is on the server or on
     * its way when it isn't, and a deleted film isn't brought back by itself. Owners only (it needs the automation
     * keys), and only when asked: Home's pull-down on a phone, Home pressed on Home on a PC or TV. Films are matched
     * to Jellyfin by TMDB id ([Jellyfin.tmdbIds]). Returns how many films were cleared in Seerr.
     *
     * - Radarr has a film's file, or Seerr says it's on the server, but Jellyfin doesn't have it: Radarr looks at the
     *   disk again. Only when the file really is gone is the film let go: Radarr stops wanting it, a copy still seeding
     *   is removed, and Seerr forgets it so its poster offers a request. A file still there (Jellyfin hasn't taken it
     *   in yet) is left alone. Shows, and films Radarr doesn't have, are only forgotten in Seerr.
     * - Seerr says a requested film is on its way but nobody is fetching it ([ArrClient.abandoned]): let go the same way.
     * - Downloads whose files were deleted from the folder are tidied away ([Board.downloads]).
     * - Radarr and Sonarr are set never to download a deleted film or episode again ([ArrClient.keepDeletedGone]), and to
     *   rename what comes in ([ArrClient.keepRenaming]).
     * - Prowlarr's sources that stopped answering days ago are paused, and turned back on once they answer
     *   ([ArrClient.restFailingSources]).
     */
    suspend fun clearDeleted(): Int {
        val seerr = seerr() ?: return 0
        if (!approves) return 0
        val keys = runCatching { api.automationKeys(everything = true) }.getOrNull()?.reachFrom(api.session.serverUrl)
        keys?.let { runCatching { Board(it).downloads() } }
        val radarr = keys?.get(Service.Radarr)?.let(::ArrClient)
        // profiles with no password get their own Seerr sign-in
        runCatching { giveSignIns() }
        // (set up before Sykino had this rule: deleted films and episodes are never fetched again by themselves)
        for (s in listOf(Service.Radarr, Service.Sonarr)) keys?.get(s)?.let { l ->
            runCatching { ArrClient(l).keepDeletedGone() }
            runCatching { ArrClient(l).keepRenaming() }
        }
        keys?.get(Service.Prowlarr)?.let { l -> runCatching { ArrClient(l).restFailingSources() } }
        val programs = keys?.links.orEmpty().filter { it.service.downloads }.map { Downloader.of(it) }
        var cleared = 0
        val inRadarr = radarr?.let { r -> runCatching { r.films() }.getOrNull() }.orEmpty().associateBy { it.tmdbId }
        // what Jellyfin has; none at all means something is wrong with the server, not that every film is gone
        api.tmdbIds()?.takeIf { it.first.isNotEmpty() || it.second.isNotEmpty() }?.let { (films, shows) ->
            val listed = runCatching { seerr.onServer() }.getOrNull().orEmpty()
            // (a show Jellyfin knows only by its TVDB id counts as there while Seerr's own link to it still works)
            val unmatched = listed.filter { it.tv && it.tmdbId !in shows }
            val linked = if (unmatched.isEmpty()) emptySet() else api.stillThere(unmatched.map { it.jellyfinId }) ?: return@let
            val missing = listed.filter { it.tmdbId > 0 && if (it.tv) it.tmdbId !in shows && it.jellyfinId !in linked else it.tmdbId !in films }

            // Radarr looks again at every film Jellyfin lacks that Radarr thinks it has, or that Seerr calls on the server
            val doubtful = inRadarr.values.filter { it.tmdbId !in films && (it.hasFile || missing.any { m -> !m.tv && m.tmdbId == it.tmdbId }) }
            radarr?.let { r -> runCatching { r.lookAgain(doubtful.map { it.id }) } }
            val goneFromDisk = doubtful.filter { f -> runCatching { !radarr!!.hasFile(f.id) }.getOrDefault(false) }
            for (f in goneFromDisk) runCatching { radarr!!.letGo(f.id, programs) }
            val goneIds = goneFromDisk.map { it.tmdbId }.toSet()

            for (m in missing) {
                val f = if (m.tv) null else inRadarr[m.tmdbId]
                // still on the disk (Jellyfin just hasn't taken it in): Seerr is right to call it there
                if (f != null && m.tmdbId !in goneIds) continue
                if (seerr.forget(m.mediaId)) cleared++
            }
            // let go in Radarr but not listed as on the server (Seerr may have forgotten it already, and would take it
            // back from Radarr): anything Seerr still has of it goes too
            for (t in goneIds - missing.map { it.tmdbId }.toSet()) seerr.details(t, false)?.mediaId?.let { if (seerr.forget(it)) cleared++ }
        }

        // on its way, says Seerr; nobody is fetching it, says Radarr (only films someone asked for)
        if (radarr != null) {
            val queued = runCatching { radarr.queuedFilms() }.getOrNull()
            if (queued != null) for ((mediaId, tmdbId) in runCatching { seerr.comingFilms() }.getOrDefault(emptyList())) {
                if (!seerr.requested(tmdbId)) continue
                val id = inRadarr[tmdbId]?.id ?: continue
                if (runCatching { radarr.abandoned(id, queued) }.getOrDefault(false)) {
                    runCatching { radarr.letGo(id, programs) }
                    if (seerr.forget(mediaId)) cleared++
                }
            }
        }
        return cleared
    }

    /**
     * Owners only: profiles that may ask for films get their own Seerr sign-in ([giveSeerrSignIns]). Quiet; returns how many
     * were given. [once]: only the first time in this run of the app (when it starts), not on every look.
     */
    suspend fun giveSignIns(once: Boolean = false): Int {
        if (once && gaveThisRun) return 0
        gaveThisRun = true
        val seerr = seerr() ?: return 0
        if (!approves || seerr.link.key.isEmpty()) return 0
        return runCatching { giveSeerrSignIns(api, seerr) }.getOrDefault(0)
    }
    private var gaveThisRun = false

    /** Signs in to Seerr with this person's Jellyfin password (once, when the kept session has run out). */
    suspend fun signIn(password: String): String? {
        val url = findSeerr(api) ?: return "Can't find the requests server"
        val c = SeerrClient(ServiceLink(Service.Seerr, url))
        c.signIn(api.session.userName, password)?.let { return it }
        api.session.seerrCookie = c.cookie
        forget()
        seerr()
        return null
    }

    /** Looks again next time (keys or a session changed). */
    /**
     * What of a show is really missing: the episodes already out that the server doesn't have, by season and number,
     * checked against the server's own episodes when Seerr knows where the show is. Kept a few minutes; null when
     * Seerr can't say.
     */
    suspend fun showGaps(tmdbId: Int, jellyfinId: String? = null): ShowGaps? {
        gaps[tmdbId]?.takeIf { nowMs() - it.first < 5 * 60_000 }?.let { return it.second }
        val airing = seerr()?.airing(tmdbId) ?: return null
        val id = jellyfinId ?: airing.jellyfinId
        val have: Map<Int, Set<Int>>? = id?.let { runCatching { episodesOnServer(it) }.getOrNull() }
        val missing = if (have == null) null else (1..airing.lastSeason).flatMap { n ->
            val got = have[n].orEmpty()
            (1..airing.airedIn(n)).filter { it !in got }.map { n to it }
        }
        return ShowGaps(airing, missing).also { gaps[tmdbId] = nowMs() to it }
    }
    private val gaps = ConcurrentMap<Int, Pair<Long, ShowGaps>>()

    /** The episode numbers the server really has (files, not the placeholders it can list), by season. */
    private suspend fun episodesOnServer(seriesId: String): Map<Int, Set<Int>> {
        val items = api.getObj("/Shows/$seriesId/Episodes?userId=${api.session.userId}&IsMissing=false&Fields=LocationType")
            .optJSONArray("Items").objects()
        val out = HashMap<Int, MutableSet<Int>>()
        for (e in items) {
            if (e.optString("LocationType") == "Virtual") continue
            val season = e.optInt("ParentIndexNumber", -1).takeIf { it >= 0 } ?: continue
            val from = e.optInt("IndexNumber", -1).takeIf { it > 0 } ?: continue
            val to = e.optInt("IndexNumberEnd", from).coerceAtLeast(from)
            out.getOrPut(season) { HashSet() }.addAll(from..to)
        }
        return out
    }

    fun forget() { client = null; noneUntil = 0L; state = State.Looking }

    /** The owner's view of the services, as this device reaches them; null for everyone else or without automation. */
    private suspend fun ownerBoard(): Board? = if (!api.session.isAdmin) null
        else runCatching { api.automationKeys() }.getOrNull()?.reachFrom(api.session.serverUrl)?.let(::Board)

    /** Whether this person can have it looked for again by hand ([searchAgain]): the owner. */
    val canSearchAgain get() = api.session.isAdmin && Edition.downloadTools

    /**
     * Right after asking: whether it can't be fetched yet, because it isn't out to watch at home, or (seen on the
     * owner's devices) there's nowhere to look yet. Null when nothing stands in its way.
     */
    suspend fun blocked(tmdbId: Int, tv: Boolean): NotYet? {
        seerr()?.notOutYet(tmdbId, tv)?.let { return NotYet.NotOutYet(it) }
        return if (ownerBoard()?.hasSources() == false) NotYet.NoSources else null
    }

    /**
     * Something said yes to that isn't downloading: why, when it can be told. Not out to watch at home yet; no sources
     * (the owner's devices); or looked for and no source had it (the owner's devices ask Radarr; everyone else, and
     * shows, go by nothing downloading a while after the yes). Null while it may just be on its way.
     */
    suspend fun whyNotYet(tmdbId: Int, tv: Boolean): NotYet? {
        val seerr = seerr() ?: return null
        seerr.notOutYet(tmdbId, tv)?.let { return NotYet.NotOutYet(it) }
        val board = ownerBoard()
        if (board != null) {
            if (board.hasSources() == false) return NotYet.NoSources
            if (!tv) board.noCopyYet(tmdbId)?.let { return if (it) NotYet.NotFound else null }
        }
        val since = runCatching { seerr.standing(tmdbId, tv) }.getOrNull()?.takeIf { it.progress == null }?.since ?: return null
        return if (since.isBefore(kotlin.time.Clock.System.now().minusSeconds(QUIET_SECONDS))) NotYet.NotFound else null
    }

    /**
     * The owner's devices, for a film on any poster: true when Radarr looked and found no copy, false when one is here or
     * downloading; null for everyone else, or when Radarr can't say. Asked once for all films, kept two minutes.
     */
    suspend fun noCopy(tmdbId: Int): Boolean? = copiesLock.withLock {
        if (nowMs() - copiesAt > 120_000) { copiesAt = nowMs(); copies = ownerBoard()?.copyStates() }
        copies
    }?.get(tmdbId)
    private val copiesLock = Mutex()
    private var copiesAt = 0L
    private var copies: Map<Int, Boolean>? = null

    /** The owner's way to pick a copy by hand ([Board.copies], [Board.take]); null for everyone else or without automation. */
    suspend fun copyPicker(): Board? = if (Edition.downloadTools) ownerBoard() else null

    /** The owner: [tmdbId] looked for everywhere again now ([Board.searchAgain]); null when it's still looking (or can't be). */
    suspend fun searchAgain(tmdbId: Int, tv: Boolean): Boolean? = ownerBoard()?.searchAgain(tmdbId, tv)

    companion object {
        /** For sign-in's own Seerr session, which never holds the sign-in up. */
        val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * Where Seerr answers for this device: the address the admin shared on the server, else Seerr's usual port
         * on the same computer as Jellyfin (where Sykino's own setup puts it).
         */
        suspend fun findSeerr(api: Jellyfin): String? {
            val serverUrl = api.session.serverUrl
            val shared = api.sharedSeerr()?.let { ServiceLink(Service.Seerr, it).reachFrom(serverUrl).url }
            val host = runCatching { webAddress(serverUrl) }.getOrNull()?.takeIf { !it.host.isNullOrEmpty() }
            val usual = host?.let { it.rebuild(scheme = it.scheme ?: "http", port = Service.Seerr.port, path = "", query = null, userInfo = null) }
            return listOfNotNull(shared, usual).distinct().firstOrNull { url ->
                runCatching { SeerrClient(ServiceLink(Service.Seerr, url)).version() }.isSuccess
            }
        }

        /** Right after a Jellyfin sign-in: the same name and password open this person's Seerr session too. Quiet when there's no Seerr. */
        suspend fun signInQuietly(api: Jellyfin, name: String, password: String) {
            val url = findSeerr(api) ?: return
            val c = SeerrClient(ServiceLink(Service.Seerr, url))
            if (runCatching { c.signIn(name, password) }.getOrNull() == null) api.session.seerrCookie = c.cookie
        }
    }
}

/**
 * The same service seen from this device: an address on "this computer" (127.0.0.1, localhost) means the
 * computer that runs Jellyfin, so on a phone or TV it becomes that computer's address.
 */
fun ServiceLink.reachableFrom(serverUrl: String): ServiceLink {
    val mine = runCatching { webAddress(url) }.getOrNull() ?: return this
    if (mine.host !in setOf("127.0.0.1", "localhost", "::1")) return this
    val server = urlHost(serverUrl) ?: return this
    if (server in setOf("127.0.0.1", "localhost", "::1")) return this
    return copy(url = mine.rebuild(host = server))
}

/**
 * [reachableFrom], and when that address doesn't answer from this device (another network's, say a Tailscale
 * address on a phone at home), the same port on the computer this device reaches Jellyfin at, if that answers.
 * Only for this device: what's saved stays as the owner set it.
 */
suspend fun ServiceLink.reachFrom(serverUrl: String): ServiceLink {
    val near = reachableFrom(serverUrl)
    // on the server's own computer, a service that only listens there (the VPN's control page) is reached as saved:
    // at the network address it never answered, so its health (and the kill switch's notice) went unseen
    if (near.url != url) runCatching { webAddress(url) }.getOrNull()?.let { saved ->
        val there = runCatching { webAddress(near.url) }.getOrNull()
        val thereHost = there?.host
        if (thereHost != null && !answers(thereHost, port(there)) && answers("127.0.0.1", port(saved))) return this
    }
    val mine = runCatching { webAddress(near.url) }.getOrNull()?.takeIf { it.host != null } ?: return near
    val mineHost = mine.host!!
    val server = urlHost(serverUrl) ?: return near
    if (mineHost == server || answers(mineHost, port(mine))) return near
    if (!answers(server, port(mine))) return near
    return near.copy(url = mine.rebuild(host = server))
}

/** Every link in [keys] as this device reaches it ([reachFrom]), all at once. */
suspend fun AutomationKeys.reachFrom(serverUrl: String): AutomationKeys = kotlinx.coroutines.coroutineScope {
    copy(links = links.map { l -> async { l.reachFrom(serverUrl) } }.map { it.await() })
}

private fun port(u: WebAddress) = if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80

/** Whether something listens at [host]:[port], within a second and a half. */
private suspend fun answers(host: String, port: Int): Boolean = app.sykino.sys.canConnect(host, port, 1500)

/** Why something said yes to isn't downloading ([Requests.whyNotYet]). */
sealed interface NotYet {
    /** Nowhere to find downloads yet (a new setup: Sykino comes with no sources). */
    data object NoSources : NotYet
    /** Not out to watch at home yet. */
    data class NotOutYet(val out: NotOut) : NotYet
    /** Looked for, and no source had a copy (Sykino keeps looking every day). */
    data object NotFound : NotYet
}

/** A show's [airing] and the episodes out that aren't on the server ([missing]; null when the server couldn't be checked). */
data class ShowGaps(val airing: Airing, val missing: List<Pair<Int, Int>>?) {
    /** Nothing that's out is missing, and more is still to come: "Ongoing", not "Partly here". */
    val ongoing get() = !airing.ended && (missing?.isEmpty() ?: airing.onlyWaitingForNew)
    /** "S2 E5, E6 · S3 E1": the missing episodes, short. */
    fun missingWords(max: Int = 8): String? {
        val m = missing?.takeIf { it.isNotEmpty() } ?: return null
        val parts = m.take(max).groupBy({ it.first }, { it.second }).map { (s, e) -> "S$s " + e.joinToString(", ") { "E$it" } }
        return parts.joinToString(" · ") + if (m.size > max) " and ${m.size - max} more" else ""
    }
}

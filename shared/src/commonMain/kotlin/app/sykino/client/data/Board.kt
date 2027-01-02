// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.time.*
import app.sykino.sys.nowMs
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.datetime.LocalDate

/** One service as the Health page shows it: its version when it answers, else what's wrong, and its own warnings. */
data class ServiceHealth(val link: ServiceLink, val version: String?, val problem: String?, val notes: List<HealthNote> = emptyList(),
                         /** It said it's updating itself (Radarr, Sonarr, Prowlarr), so a few minutes away is expected. */
                         val updating: Boolean = false,
                         /** Started here moments ago and not answering yet, which is how it should be. */
                         val starting: Boolean = false) {
    val ok get() = problem == null
    /** Something to look at: not one that's fine, out of this device's sight or still waking up. */
    val broken get() = !ok && !onlyOnServer && !starting
    /**
     * Not reachable from this device, though it may be fine: one Sykino set up to answer on the server's computer only
     * (qBittorrent behind the VPN, the VPN's own page). The server's own Sykino sees how it really is.
     */
    val onlyOnServer get() = link.savedAs != null && problem == ONLY_ON_SERVER

    companion object {
        const val NOT_ANSWERING = "Not answering. Is it running?"
        const val ONLY_ON_SERVER = "Only answers on the server's own computer, so it's checked there"
    }
}

/**
 * One download as the owner sees it: what it is (from Radarr or Sonarr when they asked for it) and how it's
 * going (from the download program). Either side can be missing: a torrent someone added by hand has no
 * [queue], a Usenet download Sykino can't see in a program has no [transfer].
 */
data class Fetching(val title: String, val detail: String?, val fraction: Float, val speed: Long, val etaSeconds: Long?,
                    val state: TransferState, val problem: String?, val queue: QueueEntry?, val transfer: Transfer?) {
    val key get() = transfer?.id ?: "q${queue?.service}/${queue?.id}"
    /** The same for every episode of a season that comes as one download. */
    val download get() = queue?.downloadId?.lowercase() ?: key
    val poster get() = queue?.poster
    /** Bytes in all, from the download program or else from Radarr's or Sonarr's queue. */
    val size get() = transfer?.size?.takeIf { it > 0 } ?: queue?.size ?: 0L
}

/** Everything Server admin's Automation page shows, read from the services in [keys] (each one may be down). */
class Board(val keys: AutomationKeys) {
    private val radarr = keys[Service.Radarr]?.let(::ArrClient)
    private val sonarr = keys[Service.Sonarr]?.let(::ArrClient)
    private val lastQueue = mutableMapOf<Service, List<QueueEntry>>()
    private val prowlarr = keys[Service.Prowlarr]?.let(::ArrClient)
    private val downloaders = keys.links.filter { it.service.downloads }.map { Downloader.of(it) }
    val seerr = keys[Service.Seerr]?.let { SeerrClient(it) }

    /**
     * Once a day per server (whichever admin device gets there first: the open app, or a phone in the background):
     * Sonarr looks again for episodes that aired this past week but never came in ([ArrClient.searchLateEpisodes]).
     * Null when it wasn't time yet or there's no Sonarr.
     */
    suspend fun dailyLateSearch(prefs: app.sykino.client.Prefs, serverId: String): Int? {
        val sonarr = sonarr ?: return null
        val key = "late-search:$serverId"
        val last = prefs.getString(key, null)?.toLongOrNull() ?: 0L
        if (nowMs() - last < 20 * 60 * 60_000L) return null
        val n = runCatching { sonarr.searchLateEpisodes() }.getOrNull() ?: return null
        prefs.putString(key, nowMs().toString())
        return n
    }

    /**
     * Once a day per server: Sonarr watches for the next seasons of shows still being made that someone on the server
     * follows (their bell is on, [Jellyfin.followedByAnyone]), so a new season shows under Missing once it airs
     * ([ArrClient.watchNewSeasons]). Null when it wasn't time yet or there's no Sonarr; else how many shows changed.
     */
    suspend fun dailyNewSeasons(api: Jellyfin, prefs: app.sykino.client.Prefs, serverId: String): Int? {
        val sonarr = sonarr ?: return null
        val key = "new-seasons:$serverId"
        val last = prefs.getString(key, null)?.toLongOrNull() ?: 0L
        if (nowMs() - last < 20 * 60 * 60_000L) return null
        val running = runCatching { sonarr.runningShows() }.getOrNull() ?: return null
        // the same shows in Jellyfin, by their TVDB or TMDB id
        val onServer = runCatching {
            api.getObj("/Items?userId=${api.session.userId}&IncludeItemTypes=Series&Recursive=true&Fields=ProviderIds&EnableImages=false&EnableUserData=false")
                .optJSONArray("Items").objects()
        }.getOrNull() ?: return null
        fun idOf(o: app.sykino.json.JSONObject, k: String) = o.optJSONObject("ProviderIds")?.optString(k)?.toIntOrNull()
        val byTvdb = onServer.mapNotNull { o -> idOf(o, "Tvdb")?.let { it to o.optString("Id") } }.toMap()
        val byTmdb = onServer.mapNotNull { o -> idOf(o, "Tmdb")?.let { it to o.optString("Id") } }.toMap()
        val pairs = running.mapNotNull { (id, tvdb, tmdb) -> (byTvdb[tvdb].takeIf { tvdb > 0 } ?: byTmdb[tmdb].takeIf { tmdb > 0 })?.let { id to it } }
        val followed = if (pairs.isEmpty()) emptySet() else api.followedByAnyone(pairs.map { it.second }) ?: return null
        var changed = 0
        for ((id, show) in pairs) if (show in followed && runCatching { sonarr.watchNewSeasons(id) }.getOrDefault(false)) changed++
        prefs.putString(key, nowMs().toString())
        return changed
    }

    /** Every linked service: up (its version) or not (why), with its warnings. */
    suspend fun health(): List<ServiceHealth> = coroutineScope {
        // more looks, further apart, before anything is called broken: one slow answer or a Wi-Fi blip isn't a problem
        keys.links.map { l -> async { checkPatiently(l) } }.awaitAll()
    }

    private suspend fun checkPatiently(l: ServiceLink): ServiceHealth {
        var h = check(l)
        for (wait in longArrayOf(2_000, 5_000)) {
            if (h.ok || h.onlyOnServer) return h
            kotlinx.coroutines.delay(wait)
            h = check(l)
        }
        return h
    }

    private suspend fun check(l: ServiceLink): ServiceHealth =
                try {
                    when (l.service) {
                        Service.Radarr, Service.Sonarr, Service.Prowlarr -> {
                            val a = ArrClient(l)
                            ServiceHealth(l, a.status().version, null, runCatching { a.health() }.getOrDefault(emptyList()), runCatching { a.updating() }.getOrDefault(false))
                        }
                        Service.Seerr -> ServiceHealth(l, SeerrClient(l).version(), null)
                        Service.Bazarr -> ServiceHealth(l, bazarrVersion(l), null)
                        // no key: its own page says it's ready and which version
                        Service.FlareSolverr -> ServiceHealth(l, ServiceHttp(l).obj("/").optString("version").ifBlank { null }, null)
                        Service.Downarr -> {
                            val h = object : ServiceHttp(l) { override fun headers(b: app.sykino.sys.HttpHeaders) { b.header("X-API-Key", l.key) } }
                            val o = h.obj("/api/v1/status")
                            // its own words about the debrid account and JDownloader
                            val wrong = o.optJSONObject("services")?.let { sv -> sv.keys().asSequence().mapNotNull { sv.optJSONObject(it) }
                                .firstOrNull { !it.optBoolean("ok", true) }?.optString("message") }
                            ServiceHealth(l, o.optString("version").ifBlank { "on" }, wrong)
                        }
                        Service.Vpn -> {
                            val h = object : ServiceHttp(l) { override fun headers(b: app.sykino.sys.HttpHeaders) { b.header("X-API-Key", l.key) } }
                            val ip = h.obj("/v1/publicip/ip").optString("public_ip")
                            if (ip.isBlank()) ServiceHealth(l, null, "Not connected: its kill switch has paused downloads (check the VPN's details)")
                            else ServiceHealth(l, "connected", null)
                        }
                        else -> ServiceHealth(l, Downloader.of(l).version(), null)
                    }
                } catch (e: ServiceException) {
                    ServiceHealth(l, null, when {
                        // Sykino's own setup keeps these two on the server's computer only when there's a VPN
                        e.unreachable && l.savedAs != null && keys[Service.Vpn] != null &&
                            (l.service == Service.Vpn || l.service == Service.QBittorrent) -> ServiceHealth.ONLY_ON_SERVER
                        e.unreachable -> ServiceHealth.NOT_ANSWERING
                        e.refused -> "Doesn't accept the key or password any more"
                        else -> e.message ?: "Answered with an error"
                    })
                } catch (e: Exception) {
                    ServiceHealth(l, null, "Answered something unexpected")
                }

    private suspend fun bazarrVersion(l: ServiceLink): String {
        val h = object : ServiceHttp(l) { override fun headers(b: app.sykino.sys.HttpHeaders) { b.header("X-API-KEY", l.key) } }
        return h.obj("/api/system/status").optJSONObject("data")?.optString("bazarr_version").orEmpty()
    }

    /**
     * Radarr's and Sonarr's queues joined with what the download programs say, the busiest first. One whose files
     * were deleted from the folder is removed as if the owner had removed it here ([remove]), so it doesn't hang on
     * as an error and its film can be asked for again.
     */
    suspend fun downloads(): List<Fetching> = coroutineScope {
        // one that doesn't answer this time: what it said last, so a download keeps its name, its page and its buttons
        val queued = listOfNotNull(radarr, sonarr).map { a -> async { runCatching { a.queue() }.onSuccess { lastQueue[a.service] = it }
            .getOrElse { lastQueue[a.service].orEmpty().filter { q -> q.downloadId != null } } } }
        val moving = downloaders.map { async { runCatching { it.transfers() }.getOrDefault(emptyList()) } }
        val all = merge(queued.awaitAll().flatten(), moving.awaitAll().flatten())
        val gone = all.filter { it.transfer?.gone == true && it.queue != null }
        gone.forEach { runCatching { remove(it) } }
        all - gone.toSet()
    }

    suspend fun upcoming(from: LocalDate = LocalDate.now(), days: Long = 14): List<Upcoming> = coroutineScope {
        listOfNotNull(radarr, sonarr).map { async { runCatching { it.calendar(from, days) }.getOrDefault(emptyList()) } }.awaitAll().flatten().sortedBy { it.date }
    }

    /**
     * The gaps: films of franchises the server has some of (released, not on the server, not asked for), and episodes of
     * shows it has. Only shown: nothing is fetched until the owner asks for one ([getIt]).
     */
    suspend fun missing(api: Jellyfin): List<Missing> = coroutineScope {
        val films = async { runCatching { franchiseGaps(api) }.getOrDefault(emptyList()) }
        val episodes = async { sonarr?.let { runCatching { it.episodeGaps() }.getOrDefault(emptyList()) }.orEmpty() }
        films.await() + episodes.await()
    }

    private suspend fun franchiseGaps(api: Jellyfin): List<Missing> = coroutineScope {
        val s = seerr ?: return@coroutineScope emptyList()
        val (have, _) = api.tmdbIds() ?: return@coroutineScope emptyList()
        // a few at a time: a big library has hundreds of franchises, and Seerr asks TMDB for each
        val few = kotlinx.coroutines.sync.Semaphore(6)
        api.collectionIds().map { id ->
            async {
                val (name, parts) = few.withPermit { runCatching { s.collectionParts(id) }.getOrDefault("" to emptyList()) }
                // status 1 or 0: nobody asked for it and it isn't there; asked-for ones show under Requests
                parts.filter { it.released && it.tmdbId !in have && it.status <= 1 }
                    .map { Missing(Service.Radarr, -it.tmdbId, it.title, listOfNotNull(name.ifBlank { null }, it.year?.toString()).joinToString(" · "), tmdbId = it.tmdbId, poster = it.poster) }
            }
        }.awaitAll().flatten().distinctBy { it.tmdbId }
    }

    /**
     * Fetches [m] now, as the owner asked: a franchise film is asked for in Seerr, an episode wanted in Sonarr and
     * looked for. True when it's on its way, false when an episode wasn't found yet (Sonarr keeps looking).
     */
    suspend fun getIt(m: Missing): Boolean {
        if (m.tmdbId != null) {
            val s = seerr ?: error("Seerr isn't connected")
            // only when it fits, with room to spare (the same judging as a yes on Requests)
            SpaceNeed.check(this, s.more(m.tmdbId, false), false, emptyList(), quality()?.first, null)?.takeIf { !it.fits }
                ?.let { error("there isn't enough room for ${m.title}. ${it.words()} Free up space, then try again") }
            s.request(m.tmdbId, tv = false)
            // asked for: now whether any source has a copy (Radarr looks everywhere), so a no is said, not left as "on its way"
            return radarr?.let { runCatching { it.fetchFilm(m.tmdbId) }.getOrNull() } ?: true
        }
        return (sonarr ?: error("Sonarr isn't connected")).fetchEpisode(m.id)
    }

    /**
     * Whether there's anywhere to find downloads: a source switched on in Prowlarr, else (no Prowlarr) one in Radarr.
     * False on a new setup until the owner adds one (Sykino comes with none); null when it can't be told.
     */
    suspend fun hasSources(): Boolean? {
        prowlarr?.let { p -> return runCatching { p.indexers().any { it.enabled } }.getOrNull() }
        return radarr?.let { r -> runCatching { r.searchesAnywhere() }.getOrNull() }
    }

    /** Whether film [tmdbId] was looked for and no source had a copy; null when Radarr can't say. */
    suspend fun noCopyYet(tmdbId: Int): Boolean? = radarr?.let { runCatching { it.noCopyYet(tmdbId) }.getOrNull() }

    /**
     * Looks for [tmdbId] everywhere again now: a film waits for the answer (true found, false still none, null still
     * looking), a show only starts the search (null).
     */
    suspend fun searchAgain(tmdbId: Int, tv: Boolean): Boolean? {
        if (!tv) return lookAgain(tmdbId)
        (sonarr ?: error("Sonarr isn't connected")).searchShow(tmdbId)
        return null
    }

    /**
     * Called with each health look on an admin's device ([sources]: [hasSources] just now). The moment the first source
     * is added, everything already asked for is looked for, so those requests come without asking again; and once a
     * day, what no source had yet is looked for again ([ArrClient.searchUnfound]).
     */
    suspend fun keepLooking(prefs: app.sykino.client.Prefs, serverId: String, sources: Boolean?) {
        val none = "no-sources:$serverId"
        if (sources == false) { prefs.putBoolean(none, true); return }
        if (sources == true && prefs.getBoolean(none, false)) {
            prefs.putBoolean(none, false)
            // Prowlarr hands a new source to Radarr and Sonarr within moments
            kotlinx.coroutines.delay(20_000)
            runCatching { searchAllMissing() }
            prefs.putString("unfound-search:$serverId", nowMs().toString())
            return
        }
        if (sources != true) return
        val key = "unfound-search:$serverId"
        val last = prefs.getString(key, null)?.toLongOrNull() ?: 0L
        if (nowMs() - last < 20 * 60 * 60_000L) return
        // (one that didn't answer, say right after the PC started, is asked again at the next look, not tomorrow)
        val went = listOfNotNull(radarr, sonarr).map { runCatching { it.searchUnfound() }.isSuccess }
        if (went.all { it }) prefs.putString(key, nowMs().toString())
    }

    /**
     * Every few hours on an admin's device (and at once the first time): Radarr, Sonarr and Seerr kept to [CopyGuard],
     * never a copy below 720p or one filmed in a cinema, on any setup. A film whose file is such a copy is looked for
     * again, so a good one replaces it. Quiet; each part on its own. True when it ran.
     */
    suspend fun keepGuard(prefs: app.sykino.client.Prefs, serverId: String, force: Boolean = false): Boolean {
        val key = "copy-guard:$serverId"
        val last = prefs.getString(key, null)?.toLongOrNull() ?: 0L
        if (!force && nowMs() - last < 6 * 60 * 60_000L) return false
        prefs.putString(key, nowMs().toString())
        radarr?.let { r -> runCatching { r.keepGuard() }.getOrNull()?.take(30)?.takeIf { it.isNotEmpty() }?.let { runCatching { r.searchNow(it) } } }
        sonarr?.let { runCatching { it.keepGuard() } }
        // Seerr hands films to Radarr: only to be looked for once they're out to watch at home
        seerr?.let { runCatching { it.waitForHomeRelease() } }
        return true
    }

    /** Every good copy the sources have of film [tmdbId], or of season [season] of show [tmdbId] ([ArrClient.copies]). */
    suspend fun copies(tmdbId: Int, tv: Boolean, season: Int? = null): List<Copy> =
        ((if (tv) sonarr else radarr) ?: error(if (tv) "Sonarr isn't connected" else "Radarr isn't connected")).copies(tmdbId, season)

    /**
     * Downloads [c], picked by hand: only when it fits on the drive with room to spare (null), else what's in the way,
     * in plain words. [instead]: the download it takes the place of.
     */
    suspend fun take(c: Copy, tv: Boolean, tmdbId: Int? = null, instead: Fetching? = null): String? {
        val arr = (if (tv) sonarr else radarr) ?: return if (tv) "Sonarr isn't connected." else "Radarr isn't connected."
        val free = runCatching { freeFor(tv) }.getOrNull()
        if (free != null && c.size > 0 && c.size + SpaceNeed.LEEWAY > free)
            return "Not enough room for this one: it needs ${sizeWords(c.size)} and only ${sizeWords(free)} is free. Pick a smaller one or free up space."
        return runCatching { instead?.queue?.let { arr.swap(it.id, c) } ?: arr.take(c, tmdbId) }.exceptionOrNull()?.let { "Couldn't start it right now. Try another, or again in a moment." }
    }

    /**
     * Sources that aren't answering are tried again: Prowlarr's, then the ones Radarr and Sonarr leave out themselves.
     * True when one came back, so it's worth searching again.
     */
    suspend fun trySources(): Boolean {
        val back = prowlarr?.let { runCatching { it.tryBlocked() }.getOrDefault(false) } ?: false
        // (they ask through Prowlarr, so only once that has heard from them)
        return coroutineScope { listOfNotNull(radarr, sonarr).map { a -> async { runCatching { a.tryBlocked() }.getOrDefault(false) } }.awaitAll().any { it } } || back
    }

    /**
     * On an admin's device, often: with every new request (whoever made it, on whichever device) every source that isn't
     * answering is tried again, and when one is back, what's still missing is looked for there too.
     */
    suspend fun sourcesForNewRequests(prefs: app.sykino.client.Prefs, serverId: String) {
        val asked = seerr?.let { s -> runCatching { s.requests("all", 20) }.getOrNull() }.orEmpty()
        val newest = asked.maxOfOrNull { it.id } ?: return
        val key = "sources-tried-for:$serverId"
        val before = prefs.getInt(key, -1)
        if (newest <= before) return
        runCatching { prowlarr?.keepSourcesOn() }
        prefs.putInt(key, newest)
        if (!trySources()) return
        // the new ones first (just looked for, without the source that's back), then what else is due
        val new = asked.filter { if (before < 0) it.id == newest else it.id > before }
        runCatching { radarr?.searchMissing(new.filter { !it.tv }.map { it.tmdbId }.toSet()) }
        runCatching { sonarr?.searchMissing(new.filter { it.tv }.map { it.tmdbId }.toSet()) }
        listOfNotNull(radarr, sonarr).forEach { runCatching { it.searchUnfound() } }
    }

    /** Which of Radarr's films are still without a copy ([ArrClient.copyStates]); null when Radarr can't say. */
    suspend fun copyStates(): Map<Int, Boolean>? = radarr?.let { runCatching { it.copyStates() }.getOrNull() }

    /** The films asked for that have nothing on its way, and those no source had a copy of; null when Radarr can't say. */
    suspend fun copyReport(): CopyReport? = radarr?.let { runCatching { it.copyReport() }.getOrNull() }

    /** Radarr looks for film [tmdbId] everywhere again now. */
    /** Radarr looks everywhere for film [tmdbId] and says how it went (see [ArrClient.lookAgain]). */
    suspend fun lookAgain(tmdbId: Int): Boolean? {
        val r = radarr ?: error("Radarr isn't connected")
        val found = r.lookAgain(tmdbId)
        // none: the sources that weren't answering are tried once more, and asked too when one is back
        return if (found == false && trySources()) r.lookAgain(tmdbId) else found
    }

    /** Jellyfin's film (or show) folders a yes can send a request into ([places]); more than one means asking where. */
    suspend fun places(api: Jellyfin, tv: Boolean): List<Place> =
        (if (tv) sonarr else radarr)?.let { runCatching { app.sykino.client.data.places(api, it, tv) }.getOrNull() }.orEmpty()

    /** Bytes free on the fullest drive films and shows go to (Radarr's and Sonarr's folders); null when neither answers. */
    suspend fun freeBytes(): Long? = listOfNotNull(radarr, sonarr).flatMap { runCatching { it.rootFolders() }.getOrDefault(emptyList()) }
        .filter { it.reachable && it.free > 0 }.minOfOrNull { it.free }

    /** Bytes free where Radarr ([tv] false) or Sonarr would put something: [rootFolder] when it names one, else its fullest folder. */
    suspend fun freeFor(tv: Boolean, rootFolder: String? = null): Long? {
        val folders = (if (tv) sonarr else radarr)?.let { runCatching { it.rootFolders() }.getOrNull() }?.filter { it.reachable && it.free > 0 } ?: return freeBytes()
        return (rootFolder?.let { r -> folders.firstOrNull { it.path.trimEnd('/') == r.trimEnd('/') } } ?: folders.minByOrNull { it.free })?.free ?: freeBytes()
    }

    /** Dead download [d] ([DeadDownloads]): its queue entries [ids] go, that copy is blocklisted, and another is looked for. */
    suspend fun dropDead(d: Fetching, ids: List<Int>) {
        val q = d.queue ?: return
        ((if (q.service == Service.Radarr) radarr else sonarr) ?: return).dropDead(ids)
    }

    /** Whether the internet answers: the VPN (when there is one) is connected, or else Prowlarr's sources answer. Null: can't tell. */
    suspend fun online(): Boolean? {
        keys[Service.Vpn]?.let { l ->
            val h = object : ServiceHttp(l) { override fun headers(b: app.sykino.sys.HttpHeaders) { b.header("X-API-Key", l.key) } }
            return runCatching { h.obj("/v1/publicip/ip").optString("public_ip").isNotBlank() }.getOrNull()
        }
        return prowlarr?.let { runCatching { it.sourcesAnswer() }.getOrNull() }
    }

    /** Every transfer in the download programs, for pausing and resuming them all at once. */
    suspend fun transfers(): List<Transfer> = downloaders.flatMap { runCatching { it.transfers() }.getOrDefault(emptyList()) }
    suspend fun pause(t: Transfer) { program(t)?.pause(t.id) }
    suspend fun resume(t: Transfer) { program(t)?.resume(t.id) }

    /** Makes [place] one of Radarr's (Sonarr's) folders when it isn't yet. */
    suspend fun keep(place: Place, tv: Boolean) { (if (tv) sonarr else radarr)?.keep(place) }

    /**
     * How new requests download: the [Quality] Seerr's default Radarr profile is, or the name of the owner's own
     * profile when it's none of Sykino's ([Pair.second]); null when Seerr can't say.
     */
    suspend fun quality(): Pair<Quality?, String>? = seerr?.let { s ->
        runCatching { s.defaultProfile(tv = false) }.getOrNull()?.let { Quality.ofProfile(it) to it }
    }

    /** New requests (films and shows) download in [q] from now on; what's already there is left as it is. */
    suspend fun setQuality(q: Quality) {
        val s = seerr ?: return
        radarr?.let { s.useProfile(tv = false, Wiring.qualityProfile(it, q), q.profile) }
        sonarr?.let { a -> runCatching { s.useProfile(tv = true, Wiring.qualityProfile(a, q), q.profile) } }
    }

    suspend fun indexers(): List<Indexer>? = prowlarr?.let { runCatching { it.indexers() }.getOrNull() }

    suspend fun searchNow(m: Missing) { (if (m.service == Service.Radarr) radarr else sonarr)?.searchNow(listOf(m.id)) }
    suspend fun ignore(m: Missing) { (if (m.service == Service.Radarr) radarr else sonarr)?.ignore(listOf(m.id)) }
    suspend fun searchAllMissing() { radarr?.searchNow(); sonarr?.searchNow() }

    private fun program(t: Transfer) = downloaders.firstOrNull { it.service == t.service }
    suspend fun pause(d: Fetching) { d.transfer?.let { program(it)?.pause(it.id) } }
    suspend fun resume(d: Fetching) { d.transfer?.let { program(it)?.resume(it.id) } }

    /**
     * Gone from the queue and the program, and no longer wanted: Radarr or Sonarr don't fetch it again by themselves
     * (that release is blocklisted, the film or episode unmonitored), and when nothing of it is on the disk Seerr
     * forgets it, so its poster offers a request again. [others]: the rest of the episodes in the same download.
     */
    suspend fun remove(d: Fetching, others: List<Fetching> = emptyList()) {
        val q = d.queue ?: run { d.transfer?.let { program(it)?.remove(it.id, files = true) }; return }
        val arr = (if (q.service == Service.Radarr) radarr else sonarr) ?: return
        arr.removeFromQueue(q.id, findAnother = false)
        others.forEach { o -> o.queue?.let { runCatching { arr.stopWanting(it) } } }
        val tmdbId = runCatching { arr.stopWanting(q) }.getOrNull() ?: return
        seerr?.let { s -> s.details(tmdbId, q.service == Service.Sonarr)?.mediaId?.let { s.forget(it) } }
    }

    /** Every other copy of what [d] is downloading, in any quality, to choose from ([ArrClient.otherCopies]). */
    suspend fun otherCopies(d: Fetching): List<Copy> {
        val q = d.queue ?: throw IllegalStateException("Radarr and Sonarr can't say what this one is for right now. Try again in a minute.")
        return of(q).otherCopies(q.id)
    }

    private fun of(q: QueueEntry) = (if (q.service == Service.Radarr) radarr else sonarr) ?: throw IllegalStateException("${q.service.label} isn't connected.")

    /** Radarr's films that were looked for and have nothing on their way; empty when it can't say. */
    suspend fun unfound(): List<Triple<Int, String, String?>> = radarr?.let { runCatching { it.unfound() }.getOrNull() }.orEmpty()

    /**
     * Deletes a film for good, as the owner asked: its folder with the film and its subtitles (through Radarr, which
     * then forgets it, or through Jellyfin when Radarr doesn't have it), every download of it in the download program,
     * and Seerr's record, so its poster offers a request again and nothing fetches it by itself. [tmdbId] finds it in
     * Radarr and Seerr, [jellyfinId] in Jellyfin. Null when it's gone; otherwise what went wrong, in words.
     */
    suspend fun deleteFilm(api: Jellyfin, tmdbIdGiven: Int?, jellyfinId: String?): String? {
        // a film opened from a list may not have its TMDB id yet: Jellyfin has it
        val tmdbId = tmdbIdGiven ?: jellyfinId?.let { runCatching { api.item(it)?.tmdbId }.getOrNull() }
        // every step is tried whatever the one before said, and judged by what's left after it: Radarr can answer with
        // an error and still have deleted the film (it trips over a subtitle file once the folder is gone)
        val problems = mutableListOf<String>()
        var found = false
        val radarr = radarr
        val id = if (radarr != null && tmdbId != null) runCatching { radarr.filmId(tmdbId) }.getOrNull() else null
        if (radarr != null && id != null) {
            found = true
            val grabs = runCatching { radarr.downloadIds(id) }.getOrDefault(emptySet())
            val error = runCatching { radarr.ok("DELETE", "${radarr.api}/movie/$id?deleteFiles=true&addImportExclusion=false") }.exceptionOrNull()
            if (error != null && runCatching { radarr.filmId(tmdbId!!) }.getOrNull() != null) problems += "Radarr couldn't delete it: ${error.message}"
            for (p in downloaders) runCatching { p.transfers().filter { it.id.lowercase() in grabs }.forEach { p.remove(it.id, files = true) } }
        }
        // Jellyfin deletes it itself when Radarr doesn't have it, else only lets go of what Radarr already deleted
        // (found by TMDB id: the id Seerr kept may be an old one)
        val item = tmdbId?.let { api.filmByTmdb(it) } ?: jellyfinId
        if (item != null) {
            found = true
            val error = runCatching { api.delete("/Items/$item") }.exceptionOrNull()
            if (error != null && api.stillThere(listOf(item))?.contains(item) != false) problems += "Jellyfin couldn't delete it: ${error.message}"
        }
        if (tmdbId != null) seerr?.let { s ->
            runCatching { s.details(tmdbId, false)?.mediaId }.getOrNull()?.let { media ->
                found = true
                if (!s.forget(media)) problems += "Seerr couldn't forget it"
            }
        }
        if (!found) return "It isn't in Radarr, Jellyfin or Seerr"
        // Jellyfin looks at its folders now, and this device's lists load again without it
        runCatching { api.lookAtFolders() }
        LibraryChanged.bump()
        return problems.firstOrNull()
    }

    /**
     * Deletes show [jellyfinId] for good, the same way as [deleteFilm]: every episode file (Sonarr's, or Jellyfin's when
     * Sonarr doesn't have it), every download of it, and Seerr's record so it can be asked for again. Null when it's gone.
     */
    suspend fun deleteShow(api: Jellyfin, jellyfinId: String, tmdbIdGiven: Int?): String? {
        val ids = runCatching {
            api.getObj("/Items?Ids=$jellyfinId&Fields=ProviderIds&EnableImages=false").optJSONArray("Items").objects().firstOrNull()?.optJSONObject("ProviderIds")
        }.getOrNull()
        val tvdbId = ids?.optString("Tvdb")?.toIntOrNull()
        val tmdbId = tmdbIdGiven ?: ids?.optString("Tmdb")?.toIntOrNull()
        val problems = mutableListOf<String>()
        val sonarr = sonarr
        val id = if (sonarr != null && (tvdbId != null || tmdbId != null)) runCatching { sonarr.showId(tvdbId, tmdbId) }.getOrNull() else null
        if (sonarr != null && id != null) {
            val grabs = runCatching { sonarr.showDownloadIds(id) }.getOrDefault(emptySet())
            val error = runCatching { sonarr.ok("DELETE", "${sonarr.api}/series/$id?deleteFiles=true&addImportListExclusion=false") }.exceptionOrNull()
            if (error != null && runCatching { sonarr.showId(tvdbId, tmdbId) }.getOrNull() != null) problems += "Sonarr couldn't delete it: ${error.message}"
            for (p in downloaders) runCatching { p.transfers().filter { it.id.lowercase() in grabs }.forEach { p.remove(it.id, files = true) } }
        }
        val error = runCatching { api.delete("/Items/$jellyfinId") }.exceptionOrNull()
        if (error != null && api.stillThere(listOf(jellyfinId))?.contains(jellyfinId) != false) problems += "Jellyfin couldn't delete it: ${error.message}"
        if (tmdbId != null) seerr?.let { s ->
            runCatching { s.details(tmdbId, true)?.mediaId }.getOrNull()?.let { media -> if (!s.forget(media)) problems += "Seerr couldn't forget it" }
        }
        runCatching { api.lookAtFolders() }
        LibraryChanged.bump()
        return problems.firstOrNull()
    }

    companion object {
        /** Joins queue entries to transfers by the download's id (a torrent's hash, any case). */
        internal fun merge(queue: List<QueueEntry>, transfers: List<Transfer>): List<Fetching> {
            val byId = transfers.associateBy { it.id.lowercase() }
            val used = mutableSetOf<String>()
            val joined = queue.map { q ->
                val t = q.downloadId?.lowercase()?.let(byId::get)?.also { used += it.id.lowercase() }
                Fetching(q.title, q.detail, t?.fraction ?: q.fraction, t?.speed ?: 0, t?.etaSeconds
                    ?: q.eta?.let { (it.epochSecond - nowMs() / 1000).takeIf { s -> s > 0 } },
                    t?.state ?: TransferState.Waiting, q.problem ?: t?.problem, q, t)
            }
            // what nobody asked Radarr or Sonarr for, but is still downloading (seeding is left out: it's done)
            val alone = transfers.filter { it.id.lowercase() !in used && it.state !in setOf(TransferState.Seeding, TransferState.Done) }
                .map { Fetching(it.name, null, it.fraction, it.speed, it.etaSeconds, it.state, it.problem, null, it) }
            return (joined + alone).sortedWith(compareByDescending<Fetching> { it.state == TransferState.Downloading }.thenByDescending { it.speed })
        }
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.time.*
import app.sykino.sys.urlEncode
import app.sykino.sys.urlHost
import app.sykino.sys.Http
import app.sykino.sys.HttpHeaders
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

/** Something on its way: a film or episode in Radarr's or Sonarr's queue. [left] and [size] in bytes. */
data class QueueEntry(
    val id: Int, val service: Service, val title: String, val detail: String?, val size: Long, val left: Long,
    val state: String, val problem: String?, val eta: Instant?, val client: String?, val downloadId: String?,
    /** The film's or show's poster, as Radarr or Sonarr know it. */
    val poster: String? = null,
    /** Radarr's film id, or Sonarr's show and episode ids, and the film's or show's TMDB id (what Seerr knows it by). */
    val movieId: Int? = null, val seriesId: Int? = null, val episodeId: Int? = null, val tmdbId: Int? = null,
    /** An episode's place in its show, for a show's downloads shown together. */
    val season: Int? = null, val episode: Int? = null,
) {
    val fraction get() = if (size <= 0) 0f else ((size - left).toFloat() / size).coerceIn(0f, 1f)
}

/** Coming out soon: a film's release ([service] Radarr) or an episode's air date (Sonarr). */
data class Upcoming(val service: Service, val title: String, val detail: String?, val date: Instant, val has: Boolean, val tmdbId: Int?, val tvdbId: Int?,
                    /** The film's poster, or the show's for an episode (TMDB/TVDB, as Radarr and Sonarr have it). */
                    val poster: String? = null,
                    /** A wide picture of it (the film's or show's backdrop), for the calendar's days; null when there's none. */
                    val wide: String? = null)

/** Wanted but not here yet. [id] is the film's (Radarr) or the episode's (Sonarr), for "Search now". */
/**
 * A gap: a film of a franchise the server has others of ([tmdbId], not in Radarr until someone asks for it), or an
 * episode of a show the server has ([id], Sonarr's). Nothing here downloads by itself.
 */
data class Missing(val service: Service, val id: Int, val title: String, val detail: String?, val tmdbId: Int? = null,
                   /** Its poster (the film's, or the show's for an episode), from TMDB or Sonarr. */
                   val poster: String? = null,
                   /** An episode Sonarr already looks for by itself (it's monitored): Get it only looks again now. */
                   val wanted: Boolean = false,
                   val season: Int = 0, val episode: Int = 0)

/**
 * A copy Radarr or Sonarr found for a film or episode ([guid] and [indexerId] fetch it). [usable] when the profile
 * takes it and, for a torrent, someone is sharing it. [resolution] 2160, 1080…; [score] higher for what the profile
 * prefers (HEVC); [fullSeason] when it's a whole season.
 */
data class Release(val guid: String, val indexerId: Int, val title: String, val torrent: Boolean, val seeders: Int,
                   val resolution: Int, val score: Int, val infoHash: String?, val fullSeason: Boolean, val usable: Boolean,
                   /** Bytes, and whether its size is the only thing the profile has against it (someone is sharing it). */
                   val size: Long = 0, val onlyTooBig: Boolean = false) {
    companion object {
        fun of(o: JSONObject): Release? {
            val guid = o.optString("guid").ifBlank { return null }
            val torrent = o.optString("protocol") == "torrent"
            val seeders = o.optInt("seeders")
            // a copy already downloading makes every other one "not wanted": that's the one being swapped, so it doesn't count
            val refused = o.optJSONArray("rejections").strings().filter { "queue" !in it.lowercase() }
            val able = o.optBoolean("downloadAllowed", true) && (!torrent || seeders > 0)
            val usable = refused.isEmpty() && able
            val onlyTooBig = able && refused.isNotEmpty() && refused.all { "larger than maximum allowed" in it.lowercase() }
            return Release(guid, o.optInt("indexerId"), o.optString("title"), torrent, seeders,
                o.optJSONObject("quality")?.optJSONObject("quality")?.optInt("resolution") ?: 0, o.optInt("customFormatScore"),
                o.optString("infoHash").lowercase().ifBlank { null }, o.optBoolean("fullSeason"), usable, o.optLong("size"), onlyTooBig)
        }
    }
}

/** Something a service wants the owner to know ("No indexers available"). [level]: notice, warning or error. */
data class HealthNote(val service: Service, val level: String, val message: String, val help: String?)

data class RootFolder(val id: Int, val path: String, val free: Long, val reachable: Boolean)
data class QualityProfile(val id: Int, val name: String)
data class ServiceStatus(val service: Service, val version: String, val name: String)

/**
 * A kind of source Prowlarr can use ([privacy]: public, semiPrivate or private, the last two needing an account
 * there); [schema] is Prowlarr's own description of it, fields and all.
 */
data class SourceKind(val name: String, val description: String, val protocol: String, val privacy: String, val schema: JSONObject) {
    /** The fields worth asking about: not Prowlarr's advanced ones. */
    val fields: List<JSONObject> get() = schema.optJSONArray("fields").objects().filter { !it.optBoolean("advanced") && it.optString("type") in ASKED }

    companion object { private val ASKED = setOf("textbox", "password", "select", "checkbox", "url") }
}

/** What Radarr says of its films ([ArrClient.copyReport]): which have nothing on its way, and which were looked for in vain. */
class CopyReport(val waits: Map<Int, Boolean> = emptyMap(), val looked: Set<Int> = emptySet(), val nowhere: Boolean = false)

/** A source in Prowlarr: [ok] false when Prowlarr has paused it after failures. */
data class Indexer(val id: Int, val name: String, val protocol: String, val enabled: Boolean, val ok: Boolean = true)

/**
 * Radarr, Sonarr and Prowlarr: one API ("Servarr") with small differences, reached with the service's API key.
 * Radarr and Sonarr are /api/v3, Prowlarr /api/v1.
 */
class ArrClient(link: ServiceLink, http: Http = ServiceHttp.client) : ServiceHttp(link, http) {
    /** "/api/v3", or "/api/v1" for Prowlarr. */
    val api = if (link.service == Service.Prowlarr) "/api/v1" else "/api/v3"
    private val films get() = service == Service.Radarr

    override fun headers(b: HttpHeaders) { b.header("X-Api-Key", link.key) }

    suspend fun status(): ServiceStatus = obj("$api/system/status").let {
        ServiceStatus(service, it.optString("version"), it.optString("instanceName").ifBlank { it.optString("appName") })
    }

    suspend fun health(): List<HealthNote> = arr("$api/health").objects().map {
        HealthNote(service, it.optString("type"), it.optString("message"), it.optString("wikiUrl").ifBlank { null })
    }

    /** It's updating itself right now (it restarts on the way, so for a few minutes it may not answer). */
    suspend fun updating(): Boolean = arr("$api/command").objects().any {
        it.optString("name") == "ApplicationUpdate" && it.optString("status") in setOf("queued", "started")
    }

    suspend fun rootFolders(): List<RootFolder> = arr("$api/rootfolder").objects().map {
        RootFolder(it.optInt("id"), it.optString("path"), it.optLong("freeSpace"), it.optBoolean("accessible", true))
    }

    suspend fun qualityProfiles(): List<QualityProfile> = arr("$api/qualityprofile").objects().map { QualityProfile(it.optInt("id"), it.optString("name")) }

    /** What's downloading right now, newest first as the service keeps it. */
    suspend fun queue(): List<QueueEntry> {
        return queueRecords(100).map { r ->
            val art = (if (films) r.optJSONObject("movie") else r.optJSONObject("series"))?.optJSONArray("images").objects()
                .firstOrNull { it.optString("coverType") == "poster" }?.optString("remoteUrl")?.takeIf { it.startsWith("http") }
            val (title, detail) = if (films) {
                val m = r.optJSONObject("movie")
                (m?.optString("title") ?: r.optString("title")) to m?.optInt("year")?.takeIf { it > 0 }?.toString()
            } else {
                val s = r.optJSONObject("series"); val e = r.optJSONObject("episode")
                (s?.optString("title") ?: r.optString("title")) to e?.let { episodeLabel(it) }
            }
            // what's being fetched: "Bluray-1080p" (Radarr/Sonarr's own name for the release's quality)
            val quality = r.optJSONObject("quality")?.optJSONObject("quality")?.optString("name")?.takeIf { it.isNotBlank() && it != "Unknown" }
            val shown = listOfNotNull(detail, quality).joinToString(" · ").ifEmpty { null }
            val problem = r.optJSONArray("statusMessages").objects().flatMap { it.optJSONArray("messages").strings() }.firstOrNull()
                ?: r.optString("errorMessage").ifBlank { null }
            QueueEntry(r.optInt("id"), service, title, shown, r.optLong("size"), r.optLong("sizeleft"),
                r.optString("trackedDownloadState").ifBlank { r.optString("status") },
                problem?.takeIf { r.optString("trackedDownloadStatus") != "ok" },
                r.optString("estimatedCompletionTime").ifBlank { null }?.let { runCatching { Instant.parse(it) }.getOrNull() },
                r.optString("downloadClient").ifBlank { null }, r.optString("downloadId").ifBlank { null }, art,
                r.optInt("movieId").takeIf { it > 0 }, r.optInt("seriesId").takeIf { it > 0 }, r.optInt("episodeId").takeIf { it > 0 },
                (if (films) r.optJSONObject("movie") else r.optJSONObject("series"))?.optInt("tmdbId")?.takeIf { it > 0 },
                if (films) null else (r.optJSONObject("episode")?.optInt("seasonNumber", -1) ?: r.optInt("seasonNumber", -1)).takeIf { it >= 0 },
                if (films) null else r.optJSONObject("episode")?.optInt("episodeNumber")?.takeIf { it > 0 })
        }
    }

    /**
     * The queue as the service lists it, each download with its film or its show and episode. After any change to a film
     * or show (another quality, say) the service reads the file's own name again, and one it can't read ("Всегда
     * говори ДА.mkv") belongs to nothing for up to a minute: its history still says what it was fetched for.
     */
    private suspend fun queueRecords(size: Int): List<JSONObject> {
        val with = if (films) "includeMovie=true" else "includeSeries=true&includeEpisode=true"
        val unknown = if (films) "includeUnknownMovieItems=true" else "includeUnknownSeriesItems=true"
        val owner = if (films) "movieId" else "episodeId"
        return obj("$api/queue?page=1&pageSize=$size&$with&$unknown").optJSONArray("records").objects().flatMap { r ->
            if (r.optInt(owner) > 0) return@flatMap listOf(r)
            val id = r.optString("downloadId").ifBlank { return@flatMap emptyList() }
            // (a season in one download: an entry for each of its episodes, as it's listed otherwise)
            runCatching { obj("$api/history?page=1&pageSize=100&downloadId=$id&$with").optJSONArray("records").objects() }.getOrDefault(emptyList())
                .filter { it.optString("eventType") == "grabbed" && it.optInt(owner) > 0 }.distinctBy { it.optInt(owner) }
                .map { h ->
                    val whole = JSONObject(r.toString())
                    for (k in listOf("movieId", "seriesId", "episodeId")) if (h.optInt(k) > 0) whole.put(k, h.optInt(k))
                    for (k in listOf("movie", "series", "episode", "quality")) h.optJSONObject(k)?.let { whole.put(k, it) }
                    whole
                }
        }
    }

    /**
     * Takes [id] out of the queue and the download program, its release blocklisted (never taken again); with
     * [findAnother] the service looks for a different one at once.
     */
    suspend fun removeFromQueue(id: Int, findAnother: Boolean) {
        ok("DELETE", "$api/queue/$id?removeFromClient=true&blocklist=true&skipRedownload=${!findAnother}")
    }

    /**
     * A dead download ([DeadDownloads]): queue entries [ids] (a season pack is several, one download) leave the queue
     * and the download program, that copy is blocklisted, and the service looks for a different one at once.
     */
    suspend fun dropDead(ids: List<Int>) {
        if (ids.size == 1) return removeFromQueue(ids[0], findAnother = true)
        ok("DELETE", "$api/queue/bulk?removeFromClient=true&blocklist=true&skipRedownload=false", JSONObject().put("ids", JSONArray(ids)))
    }

    /**
     * Prowlarr: the internet answers here, as far as it can tell: some source is on and hasn't failed in the last half
     * hour. Throws when it can't be asked.
     */
    suspend fun sourcesAnswer(): Boolean {
        val recent = kotlin.time.Clock.System.now().minusSeconds(30 * 60)
        val failing = arr("$api/indexerstatus").objects().filter { st ->
            st.optString("mostRecentFailure").ifBlank { null }?.let { runCatching { Instant.parse(it) }.getOrNull() }?.isAfter(recent) == true
        }.map { it.optInt("indexerId") }.toSet()
        return arr("$api/indexer").objects().any { it.optBoolean("enable") && it.optInt("id") !in failing }
    }

    /** The name of the quality profile [q]'s film (or show) downloads with; null when it can't be read. */
    suspend fun profileOf(q: QueueEntry): String? {
        val id = (if (films) q.movieId?.let { obj("$api/movie/$it") } else q.seriesId?.let { obj("$api/series/$it") })
            ?.optInt("qualityProfileId")?.takeIf { it > 0 } ?: return null
        return qualityProfiles().firstOrNull { it.id == id }?.name
    }

    /**
     * Swaps queue entry [id] for a better shared copy: with [profileId], the film (or show) downloads in that profile
     * from now on. Looks first and only then lets go of the old one, so nothing is lost when there's nothing better:
     * the best copy the profile accepts (its highest resolution, HEVC first when the profile prefers it, then the most
     * people sharing it) starts, and the old one leaves the queue and the download program, blocklisted. Returns the
     * copy that started, or null when there's none (the old one keeps going and the profile is put back).
     */
    suspend fun findAnother(id: Int, profileId: Int?): Release? {
        val all = queueRecords(1000)
        val rec = all.firstOrNull { it.optInt("id") == id } ?: throw IllegalStateException("It isn't downloading any more")
        val hash = rec.optString("downloadId").lowercase().ifBlank { null }
        // a season pack is one download for many episodes: its replacement has to be a whole season too
        val siblings = if (hash == null) listOf(rec) else all.filter { it.optString("downloadId").lowercase() == hash }
        val pack = !films && siblings.size > 1
        val seriesId = rec.optInt("seriesId"); val movieId = rec.optInt("movieId")
        val ownerId = if (films) movieId else seriesId
        if (ownerId <= 0) throw IllegalStateException("${service.label} doesn't say what it is")
        val (owner, path) = if (films) "$api/movie/$movieId" to "$api/release?movieId=$movieId"
            else "$api/series/$seriesId" to if (pack) "$api/release?seriesId=$seriesId&seasonNumber=${seasonOf(rec)}" else "$api/release?episodeId=${rec.optInt("episodeId")}"
        // the copy it has now, as its source lists it: many sources don't say a torrent's hash, and the queue goes by the
        // file's own name, so without this the same copy was picked again and the download program refused it
        val had = rec.optString("downloadId").ifBlank { null }?.let { id ->
            runCatching { obj("$api/history?page=1&pageSize=100&downloadId=$id").optJSONArray("records").objects() }.getOrDefault(emptyList())
        }.orEmpty().filter { it.optString("eventType") == "grabbed" }
        val hadGuids = had.mapNotNull { it.optJSONObject("data")?.optString("guid")?.ifBlank { null } }.toSet()
        val hadTitles = had.mapNotNull { it.optString("sourceTitle").ifBlank { null } }.toSet() + rec.optString("title")
        val before = obj(owner).optInt("qualityProfileId")
        val changed = profileId != null && profileId > 0 && profileId != before
        if (changed) setProfile(ownerId, profileId!!)
        val pick = try {
            // Radarr and Sonarr ask every source, which can take a minute or two
            val found = patient.arr(path).objects().mapNotNull { Release.of(it) }
                .filter { r -> (r.usable || r.onlyTooBig) && (hash == null || r.infoHash != hash) && r.guid !in hadGuids && r.title !in hadTitles && (!pack || r.fullSeason) }
            // none within the quality's size: one only a little over it (at most half as big again as the one it
            // replaces) is better than a download nobody is sharing
            val size = rec.optLong("size")
            val fits = found.filter { it.usable }.ifEmpty { found.filter { it.size in 1..(size + size / 2) } }
            startFirst(fits.sortedWith(compareByDescending<Release> { it.resolution }.thenByDescending { it.score }.thenByDescending { it.seeders }))
        } catch (e: Exception) {
            if (changed) runCatching { setProfile(ownerId, before) }
            throw e
        }
        if (pick == null) { if (changed) runCatching { setProfile(ownerId, before) }; return null }
        // the new one is on its way: now the old one goes (one entry is enough, the program holds it once)
        ok("DELETE", "$api/queue/$id?removeFromClient=true&blocklist=true&skipRedownload=true")
        return pick
    }

    /**
     * Starts the first of [best] the service and its download program take, a few tries at most: one can be refused (the
     * same torrent under another name, a dead link) while the next is fine. Only a clear no goes on to the next; with no
     * answer at all it may have started, so that one is the last. Null when there are none.
     */
    private suspend fun startFirst(best: List<Release>): Release? {
        var no: ServiceException? = null
        for (r in best.take(4)) try {
            patient.ok("POST", "$api/release", JSONObject().put("guid", r.guid).put("indexerId", r.indexerId))
            return r
        } catch (e: ServiceException) {
            if (e.unreachable || e.refused) throw e
            no = e
        }
        no?.let { throw it }
        return null
    }

    private suspend fun seasonOf(rec: JSONObject): Int = rec.optInt("seasonNumber", -1).takeIf { it >= 0 }
        ?: obj("$api/episode/${rec.optInt("episodeId")}").optInt("seasonNumber")

    /** Film [id] (Radarr) or show [id] (Sonarr) downloads in profile [profileId] from now on. */
    private suspend fun setProfile(id: Int, profileId: Int) {
        if (films) ok("PUT", "$api/movie/editor", JSONObject().put("movieIds", JSONArray(listOf(id))).put("qualityProfileId", profileId))
        else ok("PUT", "$api/series/editor", JSONObject().put("seriesIds", JSONArray(listOf(id))).put("qualityProfileId", profileId))
    }

    /** Calls that wait for every source to answer (a search), not the few seconds the rest get. */
    private val patient by lazy { ArrClient(link, patientHttp) }

    /**
     * No longer wanted (its download was removed or deleted): the film, or [q]'s episode, is unmonitored, so Radarr
     * or Sonarr don't fetch it again by themselves. A later request in Seerr monitors it again. Returns the TMDB id
     * when nothing of the film or show is on the disk, so Seerr can forget it too and offer it as a request again.
     */
    suspend fun stopWanting(q: QueueEntry): Int? {
        if (films) {
            val id = q.movieId ?: return null
            ok("PUT", "$api/movie/editor", JSONObject().put("movieIds", JSONArray(listOf(id))).put("monitored", false))
            val m = obj("$api/movie/$id")
            return if (m.optBoolean("hasFile")) null else m.optInt("tmdbId").takeIf { it > 0 } ?: q.tmdbId
        }
        q.episodeId?.let { ok("PUT", "$api/episode/monitor", JSONObject().put("episodeIds", JSONArray(listOf(it))).put("monitored", false)) }
        val s = obj("$api/series/${q.seriesId ?: return null}")
        return if ((s.optJSONObject("statistics")?.optInt("episodeFileCount") ?: 1) == 0) s.optInt("tmdbId").takeIf { it > 0 } ?: q.tmdbId else null
    }

    /**
     * A film or episode deleted from the disk is never downloaded again by itself: Radarr or Sonarr unmonitor it once
     * they notice. Whoever wants it back asks for it again. Set on services Sykino only connected to as well.
     */
    suspend fun keepDeletedGone() {
        val mm = obj("$api/config/mediamanagement")
        val k = if (films) "autoUnmonitorPreviouslyDownloadedMovies" else "autoUnmonitorPreviouslyDownloadedEpisodes"
        if (mm.optBoolean(k)) return
        ok("PUT", "$api/config/mediamanagement", mm.put(k, true))
    }

    /**
     * Radarr renames films, and Sonarr episodes, as they come in, with whatever name pattern is set there; files
     * already in the library keep their names. Set on services Sykino only connected to as well.
     */
    suspend fun keepRenaming() {
        val n = obj("$api/config/naming")
        val k = if (films) "renameMovies" else "renameEpisodes"
        if (n.optBoolean(k)) return
        ok("PUT", "$api/config/naming", n.put(k, true))
    }

    /**
     * Prowlarr: a source failing for [days] days or more (a site that's gone or blocked) is paused: turned off and
     * tagged [PAUSED], so Radarr, Sonarr and Prowlarr stop warning about it. Each time this runs, the ones Sykino paused
     * are tried, and a source that answers again is turned back on. Sources the owner turned off are left alone.
     * Returns the names paused and the names back on.
     */
    suspend fun restFailingSources(days: Long = 2): Pair<List<String>, List<String>> {
        val since = kotlin.time.Clock.System.now().minusSeconds(days * 86_400)
        val failing = arr("$api/indexerstatus").objects().filter { st ->
            st.optString("initialFailure").ifBlank { null }?.let { runCatching { Instant.parse(it) }.getOrNull() }?.isBefore(since) == true
        }.map { it.optInt("indexerId") }.toSet()
        val all = arr("$api/indexer").objects()
        val toPause = all.any { it.optBoolean("enable") && it.optInt("id") in failing }
        // the tag is made only when there's something to pause
        val tag = arr("$api/tag").objects().firstOrNull { it.optString("label") == PAUSED }?.optInt("id")
            ?: if (toPause) JSONObject(ok("POST", "$api/tag", JSONObject().put("label", PAUSED))).optInt("id") else return emptyList<String>() to emptyList()
        val paused = mutableListOf<String>(); val back = mutableListOf<String>()
        for (ix in all) {
            val tags = ix.optJSONArray("tags")?.let { t -> (0 until t.length()).map { t.optInt(it) } }.orEmpty()
            val id = ix.optInt("id")
            if (ix.optBoolean("enable") && id in failing) {
                ix.put("enable", false).put("tags", JSONArray(tags + tag))
                // (forceSave: Prowlarr would otherwise try the dead site before saving, and refuse)
                runCatching { ok("PUT", "$api/indexer/$id?forceSave=true", ix) }.onSuccess { paused += ix.optString("name") }
            } else if (!ix.optBoolean("enable") && tag in tags) {
                val on = JSONObject(ix.toString()).put("enable", true).put("tags", JSONArray(tags - tag))
                // a site can take a while to answer a test
                if (patient.send("POST", "$api/indexer/test", on).code in 200..299)
                    runCatching { ok("PUT", "$api/indexer/$id", on) }.onSuccess { back += ix.optString("name") }
            }
        }
        return paused to back
    }

    /** One of Radarr's films: its [id], TMDB id, and whether it has the file (as of its last look at the disk). */
    data class Film(val id: Int, val tmdbId: Int, val hasFile: Boolean)

    suspend fun films(): List<Film> = arr("$api/movie").objects().map { Film(it.optInt("id"), it.optInt("tmdbId"), it.optBoolean("hasFile")) }

    /** Radarr's id for the film with this TMDB id; null when Radarr doesn't have it. */
    suspend fun filmId(tmdbId: Int): Int? = arr("$api/movie?tmdbId=$tmdbId").objects().firstOrNull()?.optInt("id")?.takeIf { it > 0 }

    /** Whether Radarr has film [id]'s file (as of its last look at the disk, see [lookAgain]). */
    suspend fun hasFile(id: Int): Boolean = obj("$api/movie/$id").optBoolean("hasFile")

    /**
     * Radarr looks at these films' folders on the disk again (it otherwise only notices a deleted folder on its own
     * slow schedule) and waits until it's done, at most [seconds].
     */
    suspend fun lookAgain(ids: List<Int>, seconds: Int = 60) {
        if (ids.isEmpty()) return
        val c = JSONObject(ok("POST", "$api/command", JSONObject().put("name", "RescanMovie").put("movieIds", JSONArray(ids)))).optInt("id")
        repeat(seconds) {
            val s = runCatching { obj("$api/command/$c").optString("status") }.getOrDefault("")
            if (s in setOf("completed", "failed", "aborted", "cancelled", "orphaned")) return
            kotlinx.coroutines.delay(1000)
        }
    }

    /**
     * Nobody is fetching film [id] any more, though it isn't on the disk: Radarr doesn't want it, or its last download
     * was removed by hand, or it went from the download program (deleted there) [quietMinutes] or more ago without
     * arriving. A film Radarr is still looking for, or whose download failed by itself (Radarr then looks again), is not.
     */
    suspend fun abandoned(id: Int, queued: Set<Int>, quietMinutes: Long = 30): Boolean {
        if (id in queued) return false
        val m = obj("$api/movie/$id")
        if (m.optBoolean("hasFile")) return false
        if (!m.optBoolean("monitored")) return true
        val last = arr("$api/history/movie?movieId=$id").objects()
            .filter { it.optString("eventType") in setOf("grabbed", "downloadFailed", "downloadIgnored", "downloadFolderImported", "movieFileDeleted") }
            .maxByOrNull { it.optString("date") } ?: return false
        val at = runCatching { Instant.parse(last.optString("date")) }.getOrNull() ?: return false
        return when (last.optString("eventType")) {
            "downloadIgnored" -> true
            "downloadFailed" -> "manually" in last.optJSONObject("data")?.optString("message").orEmpty().lowercase()
            "grabbed" -> at.isBefore(kotlin.time.Clock.System.now().minusSeconds(quietMinutes * 60))
            else -> false
        }
    }

    /** Sonarr's id for the show with this TVDB (else TMDB) id; null when Sonarr doesn't have it. */
    suspend fun showId(tvdbId: Int?, tmdbId: Int?): Int? = arr("$api/series").objects().firstOrNull {
        (tvdbId != null && it.optInt("tvdbId") == tvdbId) || (tmdbId != null && it.optInt("tmdbId") == tmdbId)
    }?.optInt("id")?.takeIf { it > 0 }

    /** Every download Sonarr ever fetched for show [id], by the download program's id for it (lowercase). */
    suspend fun showDownloadIds(id: Int): Set<String> =
        arr("$api/history/series?seriesId=$id").objects().mapNotNull { it.optString("downloadId").ifBlank { null }?.lowercase() }.toSet()

    /** Every download Radarr ever fetched for film [id], by the download program's id for it (lowercase). */
    suspend fun downloadIds(id: Int): Set<String> =
        arr("$api/history/movie?movieId=$id").objects().mapNotNull { it.optString("downloadId").ifBlank { null }?.lowercase() }.toSet()

    /** The films in the queue right now, by Radarr's id. */
    suspend fun queuedFilms(): Set<Int> = queuedIds()

    /** What's in the queue right now: films for Radarr, episodes for Sonarr, by the service's id. */
    private suspend fun queuedIds(): Set<Int> = obj("$api/queue?page=1&pageSize=1000").optJSONArray("records").objects()
        .map { it.optInt(if (films) "movieId" else "episodeId") }.filter { it > 0 }.toSet()

    /**
     * Film [id] is gone and no longer wanted: unmonitored, so Radarr doesn't fetch it again by itself, and a copy of it
     * still seeding in [programs] (one Radarr already brought into the library, which takes the same room on the disk)
     * removed with its files. A download that never reached the library is left alone: it may be the only copy.
     */
    suspend fun letGo(id: Int, programs: List<Downloader>) {
        ok("PUT", "$api/movie/editor", JSONObject().put("movieIds", JSONArray(listOf(id))).put("monitored", false))
        val imported = arr("$api/history/movie?movieId=$id").objects().filter { it.optString("eventType") == "downloadFolderImported" }
            .mapNotNull { it.optString("downloadId").ifBlank { null }?.lowercase() }.toSet()
        if (imported.isEmpty()) return
        for (p in programs) runCatching {
            p.transfers().filter { it.id.lowercase() in imported && it.state in setOf(TransferState.Seeding, TransferState.Done) }
                .forEach { p.remove(it.id, files = true) }
        }
    }

    /** Films coming out, or episodes airing, from [from] for [days] days. */
    suspend fun calendar(from: LocalDate, days: Long = 14): List<Upcoming> {
        val q = "start=$from&end=${from.plusDays(days)}&unmonitored=false" + if (films) "" else "&includeSeries=true"
        val start = from.atStartOfDay(kotlinx.datetime.TimeZone.currentSystemDefault()).toInstant()
        val end = from.plusDays(days + 1).atStartOfDay(kotlinx.datetime.TimeZone.currentSystemDefault()).toInstant()
        fun posterOf(o: JSONObject?) = o?.optJSONArray("images").objects().firstOrNull { it.optString("coverType") == "poster" }
            ?.optString("remoteUrl")?.takeIf { it.startsWith("http") }
        // the backdrop, small: TMDB's in a calendar-sized copy instead of the full-size original
        fun wideOf(o: JSONObject?) = o?.optJSONArray("images").objects().firstOrNull { it.optString("coverType") == "fanart" }
            ?.optString("remoteUrl")?.takeIf { it.startsWith("http") }?.replace("image.tmdb.org/t/p/original/", "image.tmdb.org/t/p/w300/")
        return arr("$api/calendar?$q").objects().mapNotNull { o ->
            if (films) {
                // the release that falls in these days (Radarr lists a film for any of its three). The disc only counts
                // for a film with no release at home: a film out at home in October showed again in December for its
                // disc, as if it were coming, though it had long been on the server
                fun at(k: String) = o.optString(k).ifBlank { null }?.let { runCatching { Instant.parse(it) }.getOrNull() }
                val home = at("digitalRelease")?.let { "At home" to it } ?: at("physicalRelease")?.let { "At home" to it }
                val (kind, date) = listOfNotNull(home, at("inCinemas")?.let { "In cinemas" to it })
                    .firstOrNull { it.second >= start && it.second < end } ?: return@mapNotNull null
                // already on the server: nothing to wait for
                if (o.optBoolean("hasFile") && date > kotlin.time.Clock.System.now()) return@mapNotNull null
                Upcoming(service, o.optString("title"), listOfNotNull(kind, o.optInt("year").takeIf { it > 0 }?.toString()).joinToString(" · "),
                    date, o.optBoolean("hasFile"), o.optInt("tmdbId").takeIf { it > 0 }, null, posterOf(o), wideOf(o))
            } else {
                val date = o.optString("airDateUtc").ifBlank { null }?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return@mapNotNull null
                val s = o.optJSONObject("series")
                Upcoming(service, s?.optString("title") ?: o.optString("title"), episodeLabel(o), date, o.optBoolean("hasFile"),
                    null, s?.optInt("tvdbId")?.takeIf { it > 0 }, posterOf(s), wideOf(s))
            }
        }.sortedBy { it.date }
    }

    /**
     * Wanted and released, but not downloaded yet. What's already in the queue is left out: it has been found and is on
     * its way. If the queue can't be read, everything wanted shows, so nothing is hidden by mistake.
     */
    suspend fun missing(): List<Missing> {
        val with = if (films) "" else "&includeSeries=true"
        val queued = runCatching { queuedIds() }.getOrDefault(emptySet())
        return obj("$api/wanted/missing?page=1&pageSize=100&monitored=true$with").optJSONArray("records").objects()
            .filter { it.optInt("id") !in queued }.map { o ->
            if (films) Missing(service, o.optInt("id"), o.optString("title"), o.optInt("year").takeIf { it > 0 }?.toString())
            else Missing(service, o.optInt("id"), o.optJSONObject("series")?.optString("title") ?: o.optString("title"), episodeLabel(o))
        }
    }

    /**
     * Episodes not on the disk yet of shows that have some already (aired ones only, wanted or not): the gaps in a
     * series. Episodes downloading now aren't gaps.
     */
    suspend fun episodeGaps(): List<Missing> {
        val queued = runCatching { queuedIds() }.getOrDefault(emptySet())
        val started = arr("$api/series").objects()
            .filter { (it.optJSONObject("statistics")?.optInt("episodeFileCount") ?: 0) > 0 }.map { it.optInt("id") }.toSet()
        return listOf(true, false).flatMap { m ->
            runCatching { obj("$api/wanted/missing?page=1&pageSize=250&monitored=$m&includeSeries=true").optJSONArray("records").objects() }.getOrDefault(emptyList())
        }.filter { it.optInt("seriesId") in started && it.optInt("id") !in queued && it.optInt("seasonNumber") > 0 }
            .distinctBy { it.optInt("id") }
            .map { o ->
                val series = o.optJSONObject("series")
                val poster = series?.optJSONArray("images").objects().firstOrNull { it.optString("coverType") == "poster" }
                    ?.let { it.optString("remoteUrl").ifBlank { null } }
                Missing(service, o.optInt("id"), series?.optString("title") ?: o.optString("title"), episodeLabel(o), poster = poster,
                    wanted = o.optBoolean("monitored"), season = o.optInt("seasonNumber"), episode = o.optInt("episodeNumber"))
            }
            .sortedWith(compareBy({ it.title.lowercase() }, { it.season }, { it.episode }))
    }

    /**
     * Episode [id], wanted from now on (Sonarr keeps looking for it by itself), and looked for now. True when it's
     * downloading once the search is done (about a minute at most), false when nothing was found yet.
     */
    suspend fun fetchEpisode(id: Int): Boolean {
        ok("PUT", "$api/episode/monitor", JSONObject().put("episodeIds", JSONArray(listOf(id))).put("monitored", true))
        val cmd = JSONObject(ok("POST", "$api/command", JSONObject().put("name", "EpisodeSearch").put("episodeIds", JSONArray(listOf(id))))).optInt("id")
        repeat(45) {
            kotlinx.coroutines.delay(2000)
            val state = runCatching { obj("$api/command/$cmd").optString("status") }.getOrDefault("")
            if (state in setOf("completed", "failed", "aborted", "cancelled", "orphaned")) return id in runCatching { queuedIds() }.getOrDefault(emptySet())
        }
        return id in runCatching { queuedIds() }.getOrDefault(emptySet())
    }

    /**
     * Radarr: film [tmdbId] just asked for (Seerr hands it over within moments), looked for everywhere now. True when a
     * copy is downloading (or already here), false when no source had one, null when Radarr never got the film.
     */
    suspend fun fetchFilm(tmdbId: Int): Boolean? {
        var id: Int? = null
        repeat(30) { if (id == null) { id = runCatching { filmId(tmdbId) }.getOrNull(); if (id == null) kotlinx.coroutines.delay(2000) } }
        val film = id ?: return null
        if (runCatching { hasFile(film) }.getOrDefault(false) || film in runCatching { queuedIds() }.getOrDefault(emptySet())) return true
        val cmd = JSONObject(ok("POST", "$api/command", JSONObject().put("name", "MoviesSearch").put("movieIds", JSONArray(listOf(film))))).optInt("id")
        repeat(60) {
            kotlinx.coroutines.delay(2000)
            val state = runCatching { obj("$api/command/$cmd").optString("status") }.getOrDefault("")
            if (state in setOf("completed", "failed", "aborted", "cancelled", "orphaned")) return@repeat
        }
        // a grab shows in the queue a moment after the search ends
        repeat(3) {
            if (film in runCatching { queuedIds() }.getOrDefault(emptySet()) || runCatching { hasFile(film) }.getOrDefault(false)) return true
            kotlinx.coroutines.delay(2000)
        }
        return false
    }

    /**
     * Radarr: the TMDB ids of films it wants and has looked for, but found no copy of: no file, nothing downloading.
     * (Radarr keeps looking by itself as new copies turn up.)
     */
    suspend fun noCopyYet(): Set<Int> = copyReport().looked

    /**
     * Radarr: for each of its films (TMDB ids) whether nothing of it is on its way: looked for without a copy ([noCopy]),
     * not out to watch at home yet, or no source to look on at all. False when one is here or downloading. Films it
     * can't say of (looked for this minute) are left out.
     */
    suspend fun copyStates(): Map<Int, Boolean> = copyReport().waits

    /** Both at once, for one look at Radarr's whole list; [CopyReport.nowhere]: it has no source to look on. */
    suspend fun copyReport(): CopyReport {
        val queued = queuedIds()
        val nowhere = runCatching { !searchesAnywhere() }.getOrDefault(false)
        val waits = mutableMapOf<Int, Boolean>(); val looked = mutableSetOf<Int>()
        for (m in arr("$api/movie").objects()) {
            val id = m.optInt("tmdbId").takeIf { it > 0 } ?: continue
            val none = noCopy(m, queued)
            if (none) looked += id
            when {
                m.optBoolean("hasFile") || m.optInt("id") in queued -> waits[id] = false
                none || nowhere || !m.optBoolean("isAvailable", true) -> waits[id] = true
            }
        }
        return CopyReport(waits, looked, nowhere)
    }

    /** Radarr: whether film [tmdbId] was looked for and no source had a copy ([noCopyYet], for one film); null when Radarr doesn't have it. */
    suspend fun noCopyYet(tmdbId: Int): Boolean? {
        val m = arr("$api/movie?tmdbId=$tmdbId").objects().firstOrNull() ?: return null
        return noCopy(m, queuedIds())
    }

    private fun noCopy(m: JSONObject, queued: Set<Int>): Boolean {
        val now = kotlin.time.Clock.System.now()
        return m.optBoolean("monitored") && !m.optBoolean("hasFile") && m.optInt("id") !in queued && m.optBoolean("isAvailable", true) &&
            // looked for at least once: its last search (one begun this minute may still be finding it), else added over
            // ten minutes ago (Seerr's add searches at once)
            (runCatching { kotlin.time.Instant.parse(m.optString("lastSearchTime")).isBefore(now.minusSeconds(120)) }.getOrDefault(false) ||
                runCatching { kotlin.time.Instant.parse(m.optString("added")).isBefore(now.minusSeconds(600)) }.getOrDefault(false))
    }

    /** Radarr or Sonarr: whether it has any source it may search on (Prowlarr hands them theirs). */
    suspend fun searchesAnywhere(): Boolean = arr("$api/indexer").objects().any { it.optBoolean("enableAutomaticSearch") }

    /** Sonarr: looks for everything wanted of the show with TMDB id [tmdbId] now; false when Sonarr doesn't have it. */
    suspend fun searchShow(tmdbId: Int): Boolean {
        val id = showId(null, tmdbId) ?: return false
        ok("POST", "$api/command", JSONObject().put("name", "SeriesSearch").put("seriesId", id))
        return true
    }

    /**
     * Wanted and not found yet, looked for again: Radarr and Sonarr only watch their sources' newest-uploads lists by
     * themselves, so a film (or an older episode) no source had when it was asked for would never come, even once a
     * copy turns up. Up to [max] at a time, those looked for longest ago first; films only once they're out to watch
     * at home. How often each is looked for slows as it ages, so a pile that never turns up stays light on the sources:
     * daily its first month after it was added, weekly until six months, then monthly. Returns how many.
     */
    suspend fun searchUnfound(max: Int = 30): Int {
        val queued = queuedIds()
        val now = kotlin.time.Clock.System.now()
        fun time(s: String) = s.ifBlank { null }?.let { runCatching { kotlin.time.Instant.parse(it) }.getOrNull() }
        fun last(o: JSONObject) = time(o.optString("lastSearchTime"))
        fun due(o: JSONObject): Boolean {
            // (wanted since: the film's, or the show's, day it was added)
            val since = time(if (films) o.optString("added") else o.optJSONObject("series")?.optString("added").orEmpty()) ?: return true
            val days = (now - since).inWholeDays
            val gap = when { days < 30 -> 20L; days < 180 -> 7 * 24L - 4; else -> 30 * 24L - 4 }
            return last(o)?.isBefore(now.minusSeconds(gap * 3600)) ?: true
        }
        val wanted = if (films) arr("$api/movie").objects().filter { m ->
            m.optBoolean("monitored") && !m.optBoolean("hasFile") && m.optBoolean("isAvailable", true) && m.optInt("id") !in queued
        } else obj("$api/wanted/missing?page=1&pageSize=250&monitored=true&includeSeries=true").optJSONArray("records").objects().filter { e ->
            // aired over a week ago: newer ones are the late-episode search's ([searchLateEpisodes])
            val aired = e.optString("airDateUtc").ifBlank { null }?.let { runCatching { kotlin.time.Instant.parse(it) }.getOrNull() }
            aired != null && aired.isBefore(kotlin.time.Clock.System.now().minusSeconds(7 * 86_400)) && e.optInt("id") !in queued
        }
        // (shuffled first: where the service doesn't say when it last looked, each day takes a different few)
        val ids = wanted.filter { due(it) }.shuffled()
            .sortedBy { last(it) ?: kotlin.time.Instant.EPOCH }.take(max).map { it.optInt("id") }.filter { it > 0 }
        if (ids.isNotEmpty()) searchNow(ids)
        return ids.size
    }

    /** Radarr: looks for film [tmdbId] everywhere again now (in the background; the queue shows what it finds). */
    /**
     * Radarr looks everywhere for film [tmdbId] now, and this waits for it to finish (at most [seconds]): true when it
     * found a copy and is downloading it, false when none of the sources has one yet, null when it's still looking.
     */
    suspend fun lookAgain(tmdbId: Int, seconds: Int = 90): Boolean? {
        val id = filmId(tmdbId) ?: return false
        val c = JSONObject(ok("POST", "$api/command", JSONObject().put("name", "MoviesSearch").put("movieIds", JSONArray(listOf(id))))).optInt("id")
        repeat(seconds / 2) {
            kotlinx.coroutines.delay(2000)
            val s = runCatching { obj("$api/command/$c").optString("status") }.getOrDefault("")
            if (s in setOf("completed", "failed", "aborted", "cancelled", "orphaned")) {
                // (a grab shows in the queue a moment after the search ends)
                repeat(3) { if (id in runCatching { queuedIds() }.getOrDefault(emptySet())) return true; kotlinx.coroutines.delay(1500) }
                return false
            }
        }
        return if (id in runCatching { queuedIds() }.getOrDefault(emptySet())) true else null
    }

    /**
     * Sonarr: only these [episodes] (season number to episode numbers) of show [tvdbId] wanted from now on, and looked
     * for now; the rest of the show stays as it was. A show Sonarr doesn't have yet is added with nothing else wanted
     * (in [folder] with [profileId], else Sonarr's first), so it never fetches whole seasons. Returns how many episodes.
     */
    suspend fun fetchEpisodes(tvdbId: Int, episodes: Map<Int, Set<Int>>, profileId: Int? = null, folder: String? = null): Int {
        var id = showId(tvdbId, null)
        if (id == null) {
            val found = arr("$api/series/lookup?term=" + urlEncode("tvdb:$tvdbId")).objects().firstOrNull()
                ?: throw ServiceException(service, 404, "Sonarr can't find this show")
            val profile = profileId ?: qualityProfiles().firstOrNull()?.id ?: throw ServiceException(service, 400, "Sonarr has no quality profile")
            val root = folder ?: rootFolders().firstOrNull()?.path ?: throw ServiceException(service, 400, "Sonarr has no folder for shows")
            found.put("qualityProfileId", profile).put("rootFolderPath", root).put("monitored", true).put("seasonFolder", true)
                .put("addOptions", JSONObject().put("monitor", "none").put("searchForMissingEpisodes", false).put("searchForCutoffUnmetEpisodes", false))
            found.optJSONArray("seasons").objects().forEach { it.put("monitored", false) }
            id = JSONObject(ok("POST", "$api/series", found)).optInt("id").takeIf { it > 0 } ?: throw ServiceException(service, 500, "Sonarr didn't add the show")
        }
        // a show just added has its episodes a few seconds later
        var list = emptyList<JSONObject>()
        repeat(30) {
            if (list.isEmpty()) { list = runCatching { arr("$api/episode?seriesId=$id").objects() }.getOrDefault(emptyList()); if (list.isEmpty()) kotlinx.coroutines.delay(2000) }
        }
        val wanted = list.filter { episodes[it.optInt("seasonNumber")]?.contains(it.optInt("episodeNumber")) == true }.map { it.optInt("id") }
        if (wanted.isEmpty()) throw ServiceException(service, 404, "Sonarr doesn't know these episodes yet")
        val before = list.filter { it.optBoolean("monitored") }.map { it.optInt("id") }.toSet()
        // the show and its picked seasons wanted, so Sonarr keeps looking by itself (Sonarr then wants every episode of
        // a season it just turned on; those not picked, and not wanted before, are turned off again)
        val show = obj("$api/series/$id")
        show.put("monitored", true)
        show.optJSONArray("seasons").objects().filter { it.optInt("seasonNumber") in episodes.keys }.forEach { it.put("monitored", true) }
        ok("PUT", "$api/series/$id", show)
        val off = list.filter { it.optInt("seasonNumber") in episodes.keys && it.optInt("id") !in wanted && it.optInt("id") !in before }.map { it.optInt("id") }
        if (off.isNotEmpty()) ok("PUT", "$api/episode/monitor", JSONObject().put("episodeIds", JSONArray(off)).put("monitored", false))
        ok("PUT", "$api/episode/monitor", JSONObject().put("episodeIds", JSONArray(wanted)).put("monitored", true))
        searchNow(wanted)
        return wanted.size
    }

    /** Stops wanting these [ids] (films for Radarr, episodes for Sonarr): they leave Missing and nothing looks for them. */
    suspend fun ignore(ids: List<Int>) {
        if (films) ok("PUT", "$api/movie/editor", JSONObject().put("movieIds", JSONArray(ids)).put("monitored", false))
        else ok("PUT", "$api/episode/monitor", JSONObject().put("episodeIds", JSONArray(ids)).put("monitored", false))
    }

    /** Sonarr's shows still being made (not ended): their Sonarr id with their TVDB and TMDB ids. */
    suspend fun runningShows(): List<Triple<Int, Int, Int>> = arr("$api/series").objects()
        .filter { it.optString("status").lowercase() !in setOf("ended", "deleted") }
        .map { Triple(it.optInt("id"), it.optInt("tvdbId"), it.optInt("tmdbId")) }

    /**
     * Sonarr watches for show [id]'s new seasons: those it learns of later are monitored as they come, and every
     * season after the newest one with files (announced or airing) is monitored now, episodes too, so its aired
     * episodes show under Missing. Earlier seasons stay as they are. True when something changed.
     */
    suspend fun watchNewSeasons(id: Int): Boolean {
        val show = obj("$api/series/$id")
        val seasons = show.optJSONArray("seasons").objects()
        val newest = seasons.filter { (it.optJSONObject("statistics")?.optInt("episodeFileCount") ?: 0) > 0 }
            .maxOfOrNull { it.optInt("seasonNumber") } ?: return false
        val turnOn = seasons.filter { it.optInt("seasonNumber") > newest && !it.optBoolean("monitored") }
        if (show.optBoolean("monitored") && show.optString("monitorNewItems") == "all" && turnOn.isEmpty()) return false
        show.put("monitored", true).put("monitorNewItems", "all")
        turnOn.forEach { it.put("monitored", true) }
        ok("PUT", "$api/series/$id", show)
        for (season in turnOn.map { it.optInt("seasonNumber") }) {
            val eps = arr("$api/episode?seriesId=$id&seasonNumber=$season").objects().map { it.optInt("id") }
            if (eps.isNotEmpty()) ok("PUT", "$api/episode/monitor", JSONObject().put("episodeIds", JSONArray(eps)).put("monitored", true))
        }
        return true
    }

    /**
     * Sonarr: wanted episodes that aired in the last [days] days and still aren't on the disk or downloading, looked
     * for again; how many. Sonarr only watches its indexers' newest-releases lists, so an episode whose release came
     * out while it was off or busy, and has since scrolled off those lists, would otherwise wait for a search by hand.
     * One that came out an hour ago is left alone: its release often comes later the same day.
     */
    suspend fun searchLateEpisodes(days: Long = 7): Int {
        if (films) return 0
        val queued = runCatching { queuedIds() }.getOrDefault(emptySet())
        val now = kotlin.time.Clock.System.now()
        val from = now.minusSeconds(days * 86_400); val until = now.minusSeconds(6 * 3_600)
        val late = obj("$api/wanted/missing?page=1&pageSize=100&monitored=true&sortKey=episodes.airDateUtc&sortDirection=descending")
            .optJSONArray("records").objects().filter { o ->
                val aired = o.optString("airDateUtc").ifBlank { null }?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return@filter false
                aired.isAfter(from) && aired.isBefore(until) && o.optInt("id") !in queued
            }.map { it.optInt("id") }
        if (late.isNotEmpty()) searchNow(late)
        return late.size
    }

    /** Looks for these [ids] now (films for Radarr, episodes for Sonarr); all missing ones when empty. */
    suspend fun searchNow(ids: List<Int> = emptyList()) {
        val body = when {
            ids.isEmpty() -> JSONObject().put("name", if (films) "MissingMoviesSearch" else "MissingEpisodeSearch")
            films -> JSONObject().put("name", "MoviesSearch").put("movieIds", JSONArray(ids))
            else -> JSONObject().put("name", "EpisodeSearch").put("episodeIds", JSONArray(ids))
        }
        ok("POST", "$api/command", body)
    }

    // --- Prowlarr ---------------------------------------------------------------------------------

    suspend fun indexers(): List<Indexer> {
        val failing = runCatching { arr("$api/indexerstatus").objects().map { it.optInt("indexerId") }.toSet() }.getOrDefault(emptySet())
        return arr("$api/indexer").objects().map {
            Indexer(it.optInt("id"), it.optString("name"), it.optString("protocol"), it.optBoolean("enable"), it.optInt("id") !in failing)
        }
    }

    /** Prowlarr's catalogue of sources it knows how to use (hundreds, each with its own fields to fill in). */
    suspend fun catalogue(): List<SourceKind> = arr("$api/indexer/schema").objects().map {
        SourceKind(it.optString("name"), it.optString("description"), it.optString("protocol"), it.optString("privacy"), it)
    }.sortedBy { it.name.lowercase() }

    /**
     * Adds a source from the catalogue, [values] by field name, at once: Prowlarr's own try (a real search on the site)
     * can take minutes or fail for reasons that don't make the source wrong (a slow site, a "checking your browser"
     * page), so it's tried afterwards with [checkSource]. The new source's id, or the reason Prowlarr refused it
     * (a field it can't take, say).
     */
    suspend fun addSource(kind: SourceKind, values: Map<String, Any?>): Pair<Int?, String?> {
        val o = JSONObject(kind.schema.toString())
        for (f in o.optJSONArray("fields").objects()) if (values.containsKey(f.optString("name"))) f.put("value", values[f.optString("name")] ?: JSONObject.NULL)
        o.put("enable", true).put("appProfileId", runCatching { arr("$api/appprofile").objects().first().optInt("id") }.getOrDefault(1))
        // through FlareSolverr when the site puts up a "checking your browser" page (Prowlarr only uses it then)
        flareTag()?.let { t -> o.put("tags", JSONArray((o.optJSONArray("tags")?.let { a -> (0 until a.length()).map(a::getInt) } ?: emptyList()) + t)) }
        val name = o.optString("name")
        val before = runCatching { arr("$api/indexer").objects().map { it.optInt("id") }.toSet() }.getOrNull()
        val r = try { patient.send("POST", "$api/indexer?forceSave=true", o) } catch (e: ServiceException) {
            // the answer got lost on the way: it may be in Prowlarr anyway, and is never sent twice
            return addedId(name, before)?.let { it to null } ?: throw e
        }
        if (r.code in 200..299) return runCatching { JSONObject(r.text).optInt("id") }.getOrNull() to null
        // (Prowlarr 2 refuses a source whose site it can't reach at all, even saved without a try)
        return addedId(name, before)?.let { it to null } ?: (null to plainRefusal(reason(r.text) ?: "Prowlarr answered ${r.code}"))
    }

    /**
     * Prowlarr tries source [id] (a real search on its site, up to 3 minutes). Null when it works, else what's wrong in
     * plain words.
     */
    suspend fun checkSource(id: Int): String? {
        val o = obj("$api/indexer/$id")
        val r = try { patient.send("POST", "$api/indexer/test", o) } catch (e: ServiceException) {
            return if (e.status == -1) plainSourceProblem("timed out") else e.message
        }
        return if (r.code in 200..299) null else plainSourceProblem(reason(r.text) ?: "Prowlarr answered ${r.code}")
    }

    /** The id of a source called [name] that's in Prowlarr now and wasn't among [before] (looked at a few times, it may be saving). */
    private suspend fun addedId(name: String, before: Set<Int>?): Int? {
        repeat(6) {
            val now = runCatching { arr("$api/indexer").objects() }.getOrNull()
            now?.firstOrNull { it.optString("name") == name && (before == null || it.optInt("id") !in before) }?.let { return it.optInt("id") }
            kotlinx.coroutines.delay(5000)
        }
        return null
    }

    /** The tag of Prowlarr's FlareSolverr (made with it when Sykino connects it); null when there's no FlareSolverr. */
    suspend fun flareTag(): Int? = runCatching {
        arr("$api/tag").objects().firstOrNull { it.optString("label") == FLARE_TAG }?.optInt("id")
    }.getOrNull()

    /**
     * FlareSolverr as Prowlarr has it: whether it's linked (its proxy carries the tag), how many sources of [total]
     * go through it, and Prowlarr's own test of it (null problem: it answered).
     */
    data class Flare(val linked: Boolean, val tagged: Int, val total: Int, val problem: String?)

    /**
     * [test]: Prowlarr also sends a page through it (a FlareSolverr on a modest computer can take a minute to answer);
     * without it, only whether it's connected, at once.
     */
    suspend fun flare(test: Boolean = true): Flare {
        val tag = flareTag()
        val proxy = arr("$api/indexerproxy").objects().firstOrNull { it.optString("implementation") == "FlareSolverr" }
        val sources = arr("$api/indexer").objects()
        fun JSONObject.tags() = optJSONArray("tags")?.let { a -> (0 until a.length()).map(a::getInt) } ?: emptyList()
        val linked = proxy != null && tag != null && tag in proxy.tags()
        val tagged = if (tag == null) 0 else sources.count { tag in it.tags() }
        val problem = when {
            proxy == null -> FLARE_MISSING
            !linked || !test -> null
            else -> try {
                val r = patient.send("POST", "$api/indexerproxy/test", proxy)
                if (r.code in 200..299) null
                // it got there but took too long: running, only slow (its browser needs more time on this computer)
                else if ("timed out" in r.text.lowercase() || "timeout" in r.text.lowercase()) FLARE_SLOW
                else reason(r.text) ?: "Prowlarr couldn't reach it."
            } catch (e: ServiceException) { if (e.status == -1) FLARE_SLOW else e.message }
        }
        return Flare(linked, tagged, sources.size, problem)
    }

    /**
     * Whether Prowlarr has a FlareSolverr, asked quickly (no test): the address it reaches it at ("" when it has one
     * without an address), or null when it has none.
     */
    suspend fun flareHost(): String? = arr("$api/indexerproxy").objects().firstOrNull { it.optString("implementation") == "FlareSolverr" }
        ?.let { p -> p.optJSONArray("fields").objects().firstOrNull { it.optString("name") == "host" }?.optString("value").orEmpty() }

    /**
     * A FlareSolverr already running beside Prowlarr, found and connected without a terminal: Prowlarr itself tries the
     * usual places ([hosts] first, then Docker's own name for it, the computer Docker runs on, and Prowlarr's own
     * computer), keeps the first it reaches, and every source then goes through it. The address kept, or null when
     * none of them answered.
     */
    suspend fun connectFlare(hosts: List<String>): String? {
        val prowlarrHost = urlHost(link.url)
        val tries = (hosts + listOf("http://flaresolverr:8191/", "http://FlareSolverr:8191/", "http://host.docker.internal:8191/",
            "http://172.17.0.1:8191/") + listOfNotNull(prowlarrHost?.let { "http://$it:8191/" }) + "http://127.0.0.1:8191/").distinct()
        val schema = arr("$api/indexerproxy/schema").objects().firstOrNull { it.optString("implementation") == "FlareSolverr" } ?: return null
        val tag = flareTagMade()
        fun filled(host: String) = JSONObject(schema.toString()).also { o ->
            o.put("name", "FlareSolverr")
            for (f in o.optJSONArray("fields").objects()) when (f.optString("name")) { "host" -> f.put("value", host); "requestTimeout" -> f.put("value", 60) }
            o.put("tags", JSONArray().put(tag))
        }
        val host = tries.firstOrNull { h -> runCatching { patient.send("POST", "$api/indexerproxy/test", filled(h)).code in 200..299 }.getOrDefault(false) } ?: return null
        ok("POST", "$api/indexerproxy?forceSave=true", filled(host))
        setFlare(true)
        return host
    }

    /** Sources no longer go through FlareSolverr ([on] false), or all of them do again. */
    suspend fun setFlare(on: Boolean) {
        fun JSONObject.tags() = optJSONArray("tags")?.let { a -> (0 until a.length()).map(a::getInt) } ?: emptyList()
        val tag = if (on) flareTagMade() else flareTag() ?: return
        fun moved(o: JSONObject): JSONObject? {
            val t = o.tags()
            return when {
                on && tag !in t -> o.put("tags", JSONArray(t + tag))
                !on && tag in t -> o.put("tags", JSONArray(t - tag))
                else -> null
            }
        }
        for (p in arr("$api/indexerproxy").objects().filter { it.optString("implementation") == "FlareSolverr" })
            moved(p)?.let { ok("PUT", "$api/indexerproxy/${p.optInt("id")}?forceSave=true", it) }
        for (ix in arr("$api/indexer").objects())
            moved(ix)?.let { runCatching { ok("PUT", "$api/indexer/${ix.optInt("id")}?forceSave=true", it) } }
        // and new sources aren't tagged for it while it's off
        if (!on) runCatching { ok("DELETE", "$api/tag/$tag") }
    }

    /** That tag, made when missing (for connecting FlareSolverr). */
    suspend fun flareTagMade(): Int = flareTag() ?: JSONObject(ok("POST", "$api/tag", JSONObject().put("label", FLARE_TAG))).optInt("id")

    /** Source [id] as Prowlarr has it now, with its own values filled in, for [saveSource]. */
    suspend fun source(id: Int): SourceKind = obj("$api/indexer/$id").let {
        SourceKind(it.optString("name"), it.optString("description"), it.optString("protocol"), it.optString("privacy"), it)
    }

    /** Saves a source from [source] with [values] by field name, switched on or off, after Prowlarr has tried it (when on). Null when saved, else why not. */
    suspend fun saveSource(kind: SourceKind, values: Map<String, Any?>, on: Boolean): String? {
        val o = JSONObject(kind.schema.toString())
        for (f in o.optJSONArray("fields").objects()) if (values.containsKey(f.optString("name"))) f.put("value", values[f.optString("name")] ?: JSONObject.NULL)
        o.put("enable", on)
        val id = o.optInt("id")
        // saved at once; tried afterwards ([checkSource]), as when it was added
        val r = patient.send("PUT", "$api/indexer/$id?forceSave=true", o)
        return if (r.code in 200..299) null else reason(r.text) ?: "Prowlarr answered ${r.code}"
    }

    /** Takes source [id] out of Prowlarr (Radarr and Sonarr lose it within a minute). */
    suspend fun removeSource(id: Int) { ok("DELETE", "$api/indexer/$id") }

    companion object {
        /** For calls that wait on a service trying something itself: a source, FlareSolverr, a search (up to 3 minutes). */
        val patientHttp: Http by lazy { ServiceHttp.client.withReadTimeout(180_000) }

        /** The first message in a Servarr error reply ([{"errorMessage": …}] or {"message": …}). */
        /** What [flare] says when Prowlarr has no FlareSolverr at all. */
        const val FLARE_MISSING = "Prowlarr doesn't have it."
        /** What [flare] says when FlareSolverr answered Prowlarr's test, but too late. */
        const val FLARE_SLOW = "slow"
        /** The Prowlarr tag that sends a source through FlareSolverr when its site checks for a person. */
        const val FLARE_TAG = "flaresolverr"
        /** The Prowlarr tag on sources Sykino paused because their site stopped answering. */
        const val PAUSED = "sykino-paused"

        /** Prowlarr's reason a source failed its try, in words that say what it means for the person. */
        internal fun plainSourceProblem(said: String): String {
            val t = said.lowercase()
            return when {
                "timed out" in t || "timeout" in t || "taking long" in t ->
                    "The site is slow to answer Prowlarr right now. It stays in and is tried again on every search."
                "cloudflare" in t || "challenge" in t || "flaresolverr" in t || "403" in t || "blocked" in t ->
                    "The site checks for a person first and won't let Prowlarr in. It may find nothing; you can keep it or remove it."
                "password" in t || "username" in t || "api key" in t || "apikey" in t || "cookie" in t || "login" in t || "unauthorized" in t || "401" in t ->
                    "The site didn't accept the sign-in details. Tap it to change them."
                "unable to connect" in t || "unavailable" in t || "name or service" in t || "no such host" in t ->
                    "The site isn't answering right now. It stays in and is tried again on every search."
                else -> said
            }
        }

        /** Why Prowlarr wouldn't add a source, in words that say what to do. */
        internal fun plainRefusal(said: String): String {
            val t = said.lowercase()
            return when {
                "unable to connect" in t || "name does not resolve" in t || "name or service" in t || "no such host" in t || "dns" in t ->
                    "Prowlarr couldn't reach this site, so it wasn't added. The site may be down, or your internet provider may block it (a VPN gets round that). Try again later."
                "password" in t || "username" in t || "api key" in t || "apikey" in t || "cookie" in t || "login" in t || "unauthorized" in t || "401" in t ->
                    "The site didn't accept the sign-in details, so it wasn't added. Check them and try again."
                "cloudflare" in t || "challenge" in t || "403" in t || "blocked" in t ->
                    "The site checks for a person first and won't let Prowlarr in, so it wasn't added."
                else -> said
            }
        }

        internal fun reason(text: String): String? = runCatching {
            val t = text.trim()
            if (t.startsWith("[")) JSONArray(t).objects().firstNotNullOfOrNull { it.optString("errorMessage").ifBlank { null } }
            else JSONObject(t).optString("message").ifBlank { null }
        }.getOrNull()

        /** "S2 · E5 · The Name". */
        internal fun episodeLabel(e: JSONObject): String {
            val name = e.optString("title").takeIf { it.isNotBlank() && !it.equals("TBA", true) }
            return listOfNotNull("S${e.optInt("seasonNumber")} · E${e.optInt("episodeNumber")}", name).joinToString(" · ")
        }
    }
}


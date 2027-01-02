// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.json.JSONArray
import app.sykino.json.JSONObject

/**
 * Never a bad copy, on any setup: nothing below 720p and nothing filmed in a cinema (CAM, TELESYNC and the like), in
 * Sykino's own profiles and in any the owner made, and films only looked for once they're out to watch at home.
 * Kept so by the owner's devices a few times a day ([Board.keepGuard]), quietly; each step on its own, so one that
 * fails leaves the rest done, and a profile is never left with nothing it may take.
 */
object CopyGuard {
    /** Nothing below this many lines is taken (nor a copy whose quality isn't known). */
    const val MIN_RESOLUTION = 720

    /** The custom format that turns down cinema copies by their name, in Radarr. */
    const val FORMAT = "Sykino: never cinema copies"
    private const val SCORE = -10_000

    /** Radarr's and Sonarr's own words for a copy filmed or leaked from a cinema. */
    private val CINEMA_QUALITY = Regex("cam|telesync|telecine|workprint|dvdscr|screener|regional", RegexOption.IGNORE_CASE)

    /**
     * The tags a cinema copy carries in its name, only after the year, so a film called "Cam" (2018) or "TC" stays
     * findable: "Dune.2021.HDCAM.x264", "Film 2024 1080p HDTS". The same for Radarr (.NET) and here.
     */
    const val CINEMA_NAME = "\\b(?:19|20)\\d{2}\\b.*?(?<![a-z0-9])(?:cam|camrip|hdcam|ts|hdts|tsrip|telesync|pdvd|predvd|tc|hdtc|telecine|workprint|scr|screener|dvdscr|dvdscreener|bdscr)(?![a-z0-9])"
    private val cinemaName = Regex(CINEMA_NAME, RegexOption.IGNORE_CASE)

    /** A quality never to take: below [MIN_RESOLUTION] (or unknown), or a cinema copy. */
    fun badQuality(q: JSONObject?): Boolean {
        if (q == null) return true
        return q.optInt("resolution") < MIN_RESOLUTION || CINEMA_QUALITY.containsMatchIn(q.optString("name")) ||
            q.optString("source").lowercase() in setOf("cam", "telesync", "telecine", "workprint")
    }

    /** Radarr's or Sonarr's quality for a copy filmed in a cinema. */
    fun cinemaQuality(q: JSONObject?) = q != null && (CINEMA_QUALITY.containsMatchIn(q.optString("name")) ||
        q.optString("source").lowercase() in setOf("cam", "telesync", "telecine", "workprint"))

    /** The Radarr tag on a film whose cinema copy the owner chose: the guard leaves that download alone. */
    const val CINEMA_OK = "sykino-cinema-ok"

    /** A copy whose name says it was filmed in a cinema, whatever quality it claims. */
    fun cinemaCopy(title: String) = cinemaName.containsMatchIn(title)

    /**
     * Profile [p] (Radarr's or Sonarr's JSON) made safe in place: bad qualities ([badQuality]) not allowed, taken out of
     * a group they share with good ones (as Radarr's own page does it, the group keeps the good ones), the cut-off moved
     * to an allowed one, and [format] (when given) scored so low a copy with it is never taken. A profile left with
     * nothing allowed gets its plain 720p and 1080p back. True when something changed.
     */
    fun fix(p: JSONObject, format: Int? = null): Boolean {
        val items = p.optJSONArray("items").objects()
        if (items.isEmpty()) return false
        var changed = false
        val out = JSONArray()
        for (item in items) {
            val inner = item.optJSONArray("items").objects()
            if (inner.isEmpty()) {
                if (item.optBoolean("allowed") && badQuality(item.optJSONObject("quality"))) { item.put("allowed", false); changed = true }
                out.put(item)
                continue
            }
            val bad = inner.filter { badQuality(it.optJSONObject("quality")) }
            when {
                bad.isEmpty() -> out.put(item)
                bad.size == inner.size -> {
                    if (item.optBoolean("allowed")) changed = true
                    item.put("allowed", false); inner.forEach { it.put("allowed", false) }
                    out.put(item)
                }
                else -> {
                    // the bad ones leave the group, just below it and not allowed
                    bad.forEach { b -> out.put(JSONObject().put("quality", b.getJSONObject("quality")).put("items", JSONArray()).put("allowed", false)) }
                    item.put("items", JSONArray().also { a -> inner.filter { it !in bad }.forEach { a.put(it) } })
                    out.put(item)
                    changed = true
                }
            }
        }
        fun allowed() = out.objects().filter { it.optBoolean("allowed") }
        // never nothing at all: 720p and 1080p back on (they're never bad)
        if (allowed().isEmpty()) for (item in out.objects()) {
            val qs = item.optJSONArray("items").objects().map { it.optJSONObject("quality") }.ifEmpty { listOf(item.optJSONObject("quality")) }
            // (plain files only: never a raw disc or a remux, huge and hard to play)
            if (qs.all { it != null && !badQuality(it) && it.optInt("resolution") in setOf(720, 1080) &&
                    listOf("remux", "br-disk", "raw").none { w -> w in it.optString("name").lowercase() } }) {
                item.put("allowed", true); item.optJSONArray("items").objects().forEach { it.put("allowed", true) }
                changed = true
            }
        }
        if (allowed().isEmpty()) return false   // nothing safe to allow: left as it was rather than broken
        p.put("items", out)
        // the cut-off (what it upgrades up to) has to be one it may take: the best allowed one otherwise
        fun idOf(item: JSONObject) = if (item.optJSONArray("items").objects().isEmpty()) item.optJSONObject("quality")?.optInt("id") else item.optInt("id")
        val cutoff = p.optInt("cutoff")
        if (allowed().none { idOf(it) == cutoff }) allowed().lastOrNull()?.let(::idOf)?.let { p.put("cutoff", it); changed = true }
        if (format != null) {
            val fi = p.optJSONArray("formatItems") ?: JSONArray().also { p.put("formatItems", it) }
            val have = fi.objects().firstOrNull { it.optInt("format") == format }
            if (have == null) { fi.put(JSONObject().put("format", format).put("name", FORMAT).put("score", SCORE)); changed = true }
            else if (have.optInt("score") != SCORE) { have.put("score", SCORE); changed = true }
            // a copy scoring below the profile's least is turned down: make sure that least is above ours
            if (p.optInt("minFormatScore") <= SCORE) { p.put("minFormatScore", 0); changed = true }
        }
        return changed
    }

    /** The format's JSON for Radarr: one required rule on the release's name. */
    fun formatJson(): JSONObject {
        val spec = JSONObject().put("name", "Cinema copy").put("implementation", "ReleaseTitleSpecification")
            .put("negate", false).put("required", true)
            .put("fields", JSONArray().put(JSONObject().put("name", "value").put("value", CINEMA_NAME)))
        return JSONObject().put("name", FORMAT).put("includeCustomFormatWhenRenaming", false).put("specifications", JSONArray().put(spec))
    }
}

/**
 * Radarr or Sonarr kept to [CopyGuard]: every quality profile made safe, Radarr's cinema-copy format there and in each
 * profile, films that aren't here looked for only once they're out to watch at home, and a cinema copy or one below
 * 720p already downloading dropped (another is looked for). Returns the films (Radarr ids) whose file on the disk is
 * such a copy, for a better one to be looked for. Each step stands alone: one failing doesn't stop the others.
 */
suspend fun ArrClient.keepGuard(): List<Int> {
    val films = service == Service.Radarr
    val format = if (!films) null else runCatching {
        arr("$api/customformat").objects().firstOrNull { it.optString("name") == CopyGuard.FORMAT }?.let { have ->
            // brought up to date when an older Sykino made it differently
            val now = CopyGuard.formatJson().put("id", have.optInt("id"))
            val rule = have.optJSONArray("specifications").objects().firstOrNull()?.optJSONArray("fields").objects().firstOrNull()?.optString("value")
            if (rule != CopyGuard.CINEMA_NAME) ok("PUT", "$api/customformat/${have.optInt("id")}", now)
            have.optInt("id")
        } ?: JSONObject(ok("POST", "$api/customformat", CopyGuard.formatJson())).optInt("id")
    }.getOrNull()?.takeIf { it > 0 }
    for (p in runCatching { arr("$api/qualityprofile").objects() }.getOrDefault(emptyList()))
        runCatching { if (CopyGuard.fix(p, format)) ok("PUT", "$api/qualityprofile/${p.optInt("id")}", p) }
    val all = if (films) runCatching { arr("$api/movie").objects() }.getOrDefault(emptyList()) else emptyList()
    // films whose cinema copy the owner chose by hand: left alone until a good one is there
    val cinemaTag = if (!films) null else runCatching { arr("$api/tag").objects().firstOrNull { it.optString("label") == CopyGuard.CINEMA_OK }?.optInt("id") }.getOrNull()
    val chosen = all.filter { m -> cinemaTag != null && m.optJSONArray("tags")?.let { t -> (0 until t.length()).any { t.optInt(it) == cinemaTag } } == true }
    // what's downloading now: a cinema copy or one below 720p goes, and another is looked for
    runCatching {
        val keep = chosen.map { it.optInt("id") }.toSet()
        val bad = obj("$api/queue?page=1&pageSize=1000").optJSONArray("records").objects().filter { r ->
            r.optInt("movieId") !in keep &&
                (CopyGuard.badQuality(r.optJSONObject("quality")?.optJSONObject("quality")) || CopyGuard.cinemaCopy(r.optString("title")))
        }.map { it.optInt("id") }.filter { it > 0 }
        if (bad.isNotEmpty()) dropDead(bad)
    }
    if (!films) return emptyList()
    // a good copy came for a film chosen in cinema quality: its tag goes
    runCatching {
        val done = chosen.filter { m -> m.optBoolean("hasFile") && m.optJSONObject("movieFile")?.let { f ->
            !CopyGuard.badQuality(f.optJSONObject("quality")?.optJSONObject("quality")) } == true }.map { it.optInt("id") }
        if (done.isNotEmpty() && cinemaTag != null)
            ok("PUT", "$api/movie/editor", JSONObject().put("movieIds", JSONArray(done)).put("tags", JSONArray(listOf(cinemaTag))).put("applyTags", "remove"))
    }
    // not here yet: looked for only once it's out to watch at home, never while it's only in cinemas
    runCatching {
        val early = all.filter { !it.optBoolean("hasFile") && it.optString("minimumAvailability") !in setOf("released", "") }.map { it.optInt("id") }
        if (early.isNotEmpty()) ok("PUT", "$api/movie/editor", JSONObject().put("movieIds", JSONArray(early)).put("minimumAvailability", "released"))
    }
    return all.filter { m ->
        m.optBoolean("hasFile") && m.optBoolean("monitored") &&
            m.optJSONObject("movieFile")?.let { f -> CopyGuard.badQuality(f.optJSONObject("quality")?.optJSONObject("quality")) || CopyGuard.cinemaCopy(f.optString("relativePath")) } == true
    }.map { it.optInt("id") }
}

/**
 * A copy the owner can pick by hand ([ArrClient.copies]): never one below 720p, a cinema copy, one nobody shares, or
 * one the service can't fetch. [best]: the one the automatic pick would take (no objections). [reason]: why the
 * automatic pick skipped it, in a few plain words; null when it didn't.
 */
data class Copy(val guid: String, val indexerId: Int, val title: String, val resolution: Int, val size: Long,
                val seeders: Int, val torrent: Boolean, val smaller: Boolean, val best: Boolean, val reason: String?, val score: Int,
                /** Filmed in a cinema: only offered when there's nothing better, and only taken after a second yes. */
                val cinema: Boolean = false) {
    /** "4K", "1080p", "720p". */
    val quality get() = if (resolution >= 2160) "4K" else "${resolution}p"
}

/**
 * Every copy the sources have of film [tmdbId] (Radarr) or of season [season] of show [tmdbId] (Sonarr, whole seasons
 * only), good ones only ([Copy]), those in the usual quality first, then the others, the most shared first in each.
 * Asking every source can take a minute or two. Throws, in plain words, when it can't be asked.
 */
suspend fun ArrClient.copies(tmdbId: Int, season: Int? = null): List<Copy> {
    val films = service == Service.Radarr
    val path = if (films) {
        val id = filmId(tmdbId) ?: throw IllegalStateException("This film isn't handed over for downloading yet. Try again in a minute.")
        "$api/release?movieId=$id"
    } else {
        val id = showId(null, tmdbId) ?: throw IllegalStateException("This show isn't handed over for downloading yet. Try again in a minute.")
        "$api/release?seriesId=$id&seasonNumber=${season ?: 1}"
    }
    // what it's downloading now isn't a choice: the download program would refuse it
    val held = if (films) filmId(tmdbId)?.let { id -> runCatching { held(queuedFor(id)) }.getOrNull() }.orEmpty() else emptySet()
    return judgeCopies(path, wholeSeasons = !films, held)
}

/** The copies every source lists at [path], good ones only and none of [held] ([ArrClient.held]), the best first. */
internal suspend fun ArrClient.judgeCopies(path: String, wholeSeasons: Boolean, held: Set<String>): List<Copy> {
    val hevc = Regex("\\b(x265|h\\.?265|hevc)\\b", RegexOption.IGNORE_CASE)
    val found = ArrClient(link, ArrClient.patientHttp).arr(path).objects()
    // nothing at all: whether the sources were even asked (each paused after failing), so "none anywhere" isn't said wrongly
    if (found.isEmpty() && runCatching { health() }.getOrDefault(emptyList()).any { n ->
            n.message.lowercase().let { "indexers" in it && ("unavailable" in it || "no indexers" in it) } })
        throw IllegalStateException("Your sources aren't answering right now, so nothing could be asked. Sykino tries them again by itself; look again later.")
    return found.mapNotNull { o ->
        val guid = o.optString("guid").ifBlank { return@mapNotNull null }
        val q = o.optJSONObject("quality")?.optJSONObject("quality")
        val title = o.optString("title")
        if (guid in held || title in held || o.optString("infoHash").lowercase().let { it.isNotBlank() && it in held }) return@mapNotNull null
        val torrent = o.optString("protocol") == "torrent"
        val cinema = CopyGuard.cinemaQuality(q) || CopyGuard.cinemaCopy(title)
        // below 720p is never offered; a cinema copy only as a last resort (see [Copy.cinema])
        if (!cinema && CopyGuard.badQuality(q)) return@mapNotNull null
        if (!o.optBoolean("downloadAllowed", true) || (torrent && o.optInt("seeders") <= 0)) return@mapNotNull null
        if (wholeSeasons && !o.optBoolean("fullSeason")) return@mapNotNull null
        val refused = o.optJSONArray("rejections").strings().map { it.lowercase() }.filter { "queue" !in it }
        // never one already turned down for good (blocklisted, or the owner's own rules)
        if (refused.any { "blocklist" in it || "must contain" in it || "must not contain" in it }) return@mapNotNull null
        val reason = when {
            refused.isEmpty() -> null
            refused.any { "size" in it || "larger" in it || "smaller" in it } -> "Bigger than your usual size"
            refused.any { "quality" in it || "not wanted" in it } -> "Not your usual quality"
            refused.any { "available" in it || "release" in it } -> "Not out at home yet"
            else -> "Skipped by the automatic pick"
        }
        Copy(guid, o.optInt("indexerId"), title, q?.optInt("resolution") ?: 0, o.optLong("size"), o.optInt("seeders"), torrent,
            hevc.containsMatchIn(title), refused.isEmpty() && !cinema, if (cinema) null else reason, o.optInt("customFormatScore"), cinema)
    }.distinctBy { it.title.lowercase() }
        // the usual quality first, and in each the most shared: a sharper one nobody is sharing never arrives
        .sortedWith(compareBy<Copy> { it.cinema }.thenByDescending { it.best }.thenByDescending { it.seeders }
            .thenByDescending { it.resolution.coerceAtMost(2160) }.thenByDescending { it.score })
}

/**
 * Downloads [c], picked by hand. A cinema copy (films only) tags the film [CopyGuard.CINEMA_OK] first, so the guard
 * doesn't drop it, on whichever device it runs; a good copy replaces it by itself later (it's below the profile).
 * What was downloading for the film until now goes once the new one has started, and only then.
 */
suspend fun ArrClient.take(c: Copy, tmdbId: Int? = null) {
    if (c.cinema && service == Service.Radarr && tmdbId != null) {
        val tag = arr("$api/tag").objects().firstOrNull { it.optString("label") == CopyGuard.CINEMA_OK }?.optInt("id")
            ?: JSONObject(ok("POST", "$api/tag", JSONObject().put("label", CopyGuard.CINEMA_OK))).optInt("id")
        val id = filmId(tmdbId) ?: throw IllegalStateException("Radarr doesn't have this film")
        ok("PUT", "$api/movie/editor", JSONObject().put("movieIds", JSONArray(listOf(id))).put("tags", JSONArray(listOf(tag))).put("applyTags", "add"))
    }
    val before = if (service == Service.Radarr && tmdbId != null)
        filmId(tmdbId)?.let { id -> runCatching { queuedFor(id).map { it.optInt("id") } }.getOrNull() }.orEmpty() else emptyList()
    fetch(c)
    before.forEach { runCatching { letGoOf(it) } }
}

/** Downloads [c] instead of what queue entry [id] has now, which goes once the new one has started. */
suspend fun ArrClient.swap(id: Int, c: Copy) { fetch(c); runCatching { letGoOf(id) } }

private suspend fun ArrClient.fetch(c: Copy) {
    ArrClient(link, ArrClient.patientHttp).ok("POST", "$api/release", JSONObject().put("guid", c.guid).put("indexerId", c.indexerId))
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.deviceLanguage
import app.sykino.sys.nowMs
import kotlinx.coroutines.delay
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject

/**
 * What Bazarr can do for the subtitles playing: line them up with the film's speech ([fixTiming]) or make a copy in
 * another language ([translate]). Bazarr does the work on the server and saves the file next to the film, so it's done
 * once for everyone; Jellyfin is then asked to look at the film again. Only admins' devices can, since only they hold
 * Bazarr's key ([forAdmin]).
 */
class SubtitleHelp private constructor(private val api: Jellyfin, private val keys: AutomationKeys) {

    /** Why it couldn't be done, in words for the player's panel. */
    class Trouble(message: String) : Exception(message)

    private class BazarrHttp(link: ServiceLink) : ServiceHttp(link) {
        override fun headers(b: okhttp3.Request.Builder) { b.header("X-API-KEY", link.key) }
    }

    private val bazarr = BazarrHttp(keys[Service.Bazarr]!!)

    /** Bazarr's name for the film or episode: "movie" + Radarr's id, or "episode" + Sonarr's episode id, and its subtitles. */
    private data class Target(val type: String, val id: Int, val subs: List<JSONObject>)

    /** The stream [index] of the version [sourceId] of [itemId], as the server describes it now. */
    private suspend fun stream(itemId: String, sourceId: String?, index: Int): JSONObject? {
        val json = api.itemJson(itemId) ?: throw Trouble("Can't reach the server.")
        val sources = json.optJSONArray("MediaSources").objects()
        val src = sources.firstOrNull { it.optString("Id") == sourceId } ?: sources.firstOrNull()
        return src?.optJSONArray("MediaStreams").objects().firstOrNull { it.optInt("Index", -9) == index }
    }

    private suspend fun target(itemId: String): Target {
        val json = api.itemJson(itemId) ?: throw Trouble("Can't reach the server.")
        if (json.optString("Type") == "Episode") {
            val sonarr = keys[Service.Sonarr]?.let(::ArrClient) ?: throw Trouble("Sonarr isn't linked, so Bazarr can't find this episode.")
            val series = json.optString("SeriesId").ifEmpty { null }?.let { api.itemJson(it) }?.optJSONObject("ProviderIds")
            val showId = sonarr.showId(series?.str("Tvdb")?.toIntOrNull(), series?.str("Tmdb")?.toIntOrNull())
                ?: throw Trouble("Bazarr doesn't know this show.")
            val season = json.optInt("ParentIndexNumber", -1); val number = json.optInt("IndexNumber", -1)
            val ep = JSONObject(bazarr.ok("GET", "/api/episodes?seriesid[]=$showId")).optJSONArray("data").objects()
                .firstOrNull { it.optInt("season") == season && it.optInt("episode") == number }
                ?: throw Trouble("Bazarr doesn't know this episode yet.")
            return Target("episode", ep.optInt("sonarrEpisodeId"), ep.optJSONArray("subtitles").objects())
        }
        val radarr = keys[Service.Radarr]?.let(::ArrClient) ?: throw Trouble("Radarr isn't linked, so Bazarr can't find this film.")
        val tmdb = json.optJSONObject("ProviderIds")?.str("Tmdb")?.toIntOrNull() ?: throw Trouble("Bazarr can't tell which film this is.")
        val id = radarr.filmId(tmdb) ?: throw Trouble("Bazarr doesn't know this film.")
        val movie = JSONObject(bazarr.ok("GET", "/api/movies?radarrid[]=$id")).optJSONArray("data").objects().firstOrNull()
            ?: throw Trouble("Bazarr doesn't know this film yet.")
        return Target("movie", id, movie.optJSONArray("subtitles").objects())
    }

    /** Bazarr's own record of the subtitles in [stream]: the same file next to the film, else the track inside it. */
    private fun match(t: Target, stream: JSONObject): JSONObject? {
        val code = twoLetter(stream.str("Language"))
        val forced = stream.optBoolean("IsForced")
        val inFile = t.subs.filter { it.str("path") == null || !it.isNull("embedded_track_id") }
        val files = t.subs - inFile.toSet()
        if (stream.optBoolean("IsExternal")) {
            val name = stream.str("Path")?.substringAfterLast('/')?.substringAfterLast('\\')
            files.firstOrNull { name != null && it.str("path")?.substringAfterLast('/')?.substringAfterLast('\\') == name }?.let { return it }
            return files.filter { it.str("code2") == code && it.optBoolean("forced") == forced }.singleOrNull()
        }
        return inFile.filter { it.str("code2") == code && it.optBoolean("forced") == forced }.firstOrNull()
    }

    /** Asks Bazarr to [action] these subtitles; it does that as a job of its own, which this waits for. */
    private suspend fun run(t: Target, action: String, language: String, sub: JSONObject, jobLike: (String) -> Boolean) {
        val form = mutableMapOf<String, Any>("action" to action, "language" to language, "type" to t.type, "id" to t.id,
            "forced" to if (sub.optBoolean("forced")) "True" else "False", "hi" to if (sub.optBoolean("hi")) "True" else "False")
        sub.str("path")?.takeIf { sub.isNull("embedded_track_id") }?.let { form["path"] = it } ?: run { form["subtitles_id"] = sub.optInt("id") }
        val before = jobs()?.filter { jobLike(it.optString("job_name")) }?.map { it.optInt("job_id") }?.toSet().orEmpty()
        val r = try { bazarr.send("PATCH", "/api/subtitles", form = form) }
            // an older Bazarr does the work before it answers: it's under way
            catch (e: ServiceException) { if (e.status == -1) null else throw Trouble("Can't reach Bazarr.") }
        if (r != null && r.code !in 200..299) throw Trouble(when (r.code) {
            415 -> "These subtitles are pictures (from a Blu-ray or DVD), so Bazarr can't read them."
            500 -> "Bazarr can't find the subtitle file. Its folders may not match Jellyfin's."
            502 -> "The translation didn't work. Try again later."
            else -> "Bazarr couldn't do it (${r.code})."
        })
        // Bazarr 1.6 and later: a job, done when it's done (an older one has no job list and has already finished)
        val until = nowMs() + 10 * 60_000
        while (nowMs() < until) {
            delay(3000)
            val list = jobs() ?: return
            val mine = list.filter { jobLike(it.optString("job_name")) && it.optInt("job_id") !in before }
            if (mine.isEmpty()) { if (r == null) continue else return }
            when {
                mine.any { it.optString("status") == "failed" } -> throw Trouble(
                    if (action == "sync") "Bazarr couldn't line them up with the speech." else "The translation didn't work. Try again later.")
                mine.all { it.optString("status") == "completed" } -> return
            }
        }
        throw Trouble("Bazarr is still at it. Try again in a few minutes.")
    }

    private suspend fun jobs(): List<JSONObject>? = runCatching {
        val r = bazarr.send("GET", "/api/system/jobs")
        if (r.code == 404) null else JSONObject(r.text).optJSONArray("data").objects()
    }.getOrElse { emptyList() }

    /** Jellyfin looks at the film's files again, so new or changed subtitles show. */
    private suspend fun refresh(itemId: String) = runCatching {
        api.call("POST", api.session.serverUrl +
            "/Items/$itemId/Refresh?metadataRefreshMode=Default&imageRefreshMode=None&replaceAllMetadata=false&replaceAllImages=false")
    }

    /** Lines the subtitles in stream [index] up with the film's speech. Throws [Trouble] with the reason when it can't. */
    suspend fun fixTiming(itemId: String, sourceId: String?, index: Int) {
        val stream = stream(itemId, sourceId, index) ?: throw Trouble("Can't find these subtitles on the server.")
        if (!stream.optBoolean("IsExternal"))
            throw Trouble("These subtitles are inside the film's file, so they usually match it. Only added subtitle files can be fixed.")
        val t = target(itemId)
        val sub = match(t, stream) ?: throw Trouble("Bazarr doesn't know this subtitle file yet. Try again in a few minutes.")
        val path = sub.optString("path")
        run(t, "sync", sub.optString("code2"), sub) { path in it }
        refresh(itemId)
    }

    /**
     * Makes a copy of stream [index] in [to] (a two-letter code) and returns the new subtitles' stream index once
     * Jellyfin has them (null if they haven't shown up yet). Throws [Trouble] with the reason when it can't.
     */
    suspend fun translate(itemId: String, sourceId: String?, index: Int, to: String): Int? {
        val stream = stream(itemId, sourceId, index) ?: throw Trouble("Can't find these subtitles on the server.")
        val t = target(itemId)
        val sub = match(t, stream) ?: throw Trouble("Bazarr doesn't know these subtitles yet. Try again in a few minutes.")
        run(t, "translate", to, sub) { it.startsWith("Translat") && "to ${to.uppercase()}" in it }
        refresh(itemId)
        // the new file, once Jellyfin has read it in
        repeat(15) {
            delay(2000)
            val json = api.itemJson(itemId) ?: return@repeat
            val sources = json.optJSONArray("MediaSources").objects()
            val src = sources.firstOrNull { it.optString("Id") == sourceId } ?: sources.firstOrNull()
            src?.optJSONArray("MediaStreams").objects().firstOrNull {
                it.optString("Type") == "Subtitle" && it.optBoolean("IsExternal") && twoLetter(it.str("Language")) == to
            }?.let { return it.optInt("Index") }
        }
        return null
    }

    /** The language this profile reads subtitles in (its Jellyfin choice, else the device's), as a two-letter code. */
    suspend fun wanted(): String =
        runCatching { api.getObj("/Users/${api.session.userId}").optJSONObject("Configuration")?.str("SubtitleLanguagePreference") }
            .getOrNull()?.let(::twoLetter) ?: deviceLanguage().ifEmpty { "en" }

    companion object {
        /** For admins whose server has Bazarr linked to Radarr or Sonarr; null for everyone else. */
        suspend fun forAdmin(api: Jellyfin): SubtitleHelp? {
            val keys = runCatching { api.automationKeys() }.getOrNull() ?: return null
            if (keys[Service.Bazarr] == null || (keys[Service.Radarr] == null && keys[Service.Sonarr] == null)) return null
            return SubtitleHelp(api, keys)
        }

        // Jellyfin keeps some languages by their older three-letter names
        private val OLD = mapOf("ger" to "de", "fre" to "fr", "chi" to "zh", "alb" to "sq", "cze" to "cs", "dut" to "nl", "gre" to "el",
            "per" to "fa", "rum" to "ro", "slo" to "sk", "ice" to "is", "arm" to "hy", "geo" to "ka", "mac" to "mk", "may" to "ms",
            "bur" to "my", "wel" to "cy", "baq" to "eu", "tib" to "bo", "scc" to "sr", "scr" to "hr")
        private val THREE by lazy {
            java.util.Locale.getISOLanguages().associateBy { runCatching { java.util.Locale(it).isO3Language }.getOrDefault(it) }
        }

        /** "eng", "ger", "en-US", "en" -> "en"; null when unknown. */
        fun twoLetter(code: String?): String? {
            val c = code?.lowercase()?.substringBefore('-')?.substringBefore('_')?.trim()?.ifEmpty { null } ?: return null
            if (c.length == 2) return c
            return OLD[c] ?: THREE[c]
        }

        /** A language's name in the app's language [inLanguage] ("de" -> "German", or "Deutsch" in German). */
        fun name(code: String, inLanguage: String = "en"): String =
            java.util.Locale(code).getDisplayLanguage(java.util.Locale(inLanguage)).ifEmpty { code }
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase(java.util.Locale(inLanguage)) else it.toString() }
    }
}

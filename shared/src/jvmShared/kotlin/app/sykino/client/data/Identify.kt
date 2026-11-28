// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import org.json.JSONArray
import org.json.JSONObject

/** Jellyfin's own "Identify": finds a film or show in the online databases and puts its details and pictures on the server's copy. Admins only. */
class Identify(private val api: Jellyfin) {
    /** One film or show the databases offer; [raw] goes back to the server as it came. */
    class Match(val raw: JSONObject) {
        val name: String get() = raw.optString("Name")
        val year: Int? get() = raw.optInt("ProductionYear").takeIf { it > 0 }
        val overview: String? get() = raw.optString("Overview").takeIf { it.isNotBlank() && it != "null" }
        val picture: String? get() = raw.optString("ImageUrl").takeIf { it.startsWith("http") }
        val source: String get() = raw.optString("SearchProviderName")
    }

    /** What was typed: a number alone is a TMDb id, a year at the end (with or without brackets) narrows the name. Best first. */
    suspend fun find(item: Item, typed: String): List<Match> {
        val text = typed.trim()
        val series = item.type == "Series"
        if (text.all { it.isDigit() } && text.isNotEmpty())
            return search(item.id, series, JSONObject().put("ProviderIds", JSONObject().put("Tmdb", text))).map(::Match)
        val year = Regex("""[\s(\[]*((?:19|20)\d\d)[)\]]?$""").find(text)
        val guess = FilmName.Guess(year?.let { text.removeRange(it.range).trim() }?.ifEmpty { text } ?: text, year?.groupValues?.get(1)?.toIntOrNull())
        var found = search(item.id, series, info(guess))
        // the year may be off by one (a festival year, a release elsewhere): the name alone then
        if (found.isEmpty() && guess.year != null) found = search(item.id, series, info(guess.copy(year = null)))
        return FilmPick.rank(guess, found, { it.optString("Name") }, { it.optInt("ProductionYear").takeIf { y -> y > 0 } }, { it.isTmdb() }).map(::Match)
    }

    /**
     * The film or show the file at [path] is, when one answer is clearly it: every reading of the file's and its
     * folder's name, with the year and then without, the surest answer over all of them. Null when none is sure.
     */
    suspend fun bestFor(itemId: String, path: String, name: String, series: Boolean): JSONObject? {
        var best: Pair<JSONObject, Double>? = null
        for (g in AutoMatch.guessesFor(path, name, series).take(5)) {
            for (y in if (g.year == null) listOf(null) else listOf(g.year, null)) {
                val found = runCatching { search(itemId, series, info(g.copy(year = y))) }.getOrDefault(emptyList())
                // scored against the year the name carried, so a same-name film from another year loses
                val b = FilmPick.best(g, found, { it.optString("Name") }, { it.optInt("ProductionYear").takeIf { v -> v > 0 } }, { it.isTmdb() })
                if (b != null && (best == null || b.second > best.second)) best = b
                if (b != null) break
            }
            if (best != null && best.second >= 1.15) return best.first
        }
        return best?.first
    }

    private fun info(g: FilmName.Guess) = JSONObject().put("Name", g.name).also { o -> g.year?.let { o.put("Year", it) } }

    private suspend fun search(itemId: String, series: Boolean, info: JSONObject): List<JSONObject> {
        val body = JSONObject().put("SearchInfo", info).put("ItemId", itemId).put("IncludeDisabledProviders", true)
        val found = JSONArray(api.post("/Items/RemoteSearch/${if (series) "Series" else "Movie"}", body))
        return (0 until found.length()).map { found.getJSONObject(it) }
    }

    /** Puts the match on the item: its name, story, cast and all pictures replaced, then locked to it for later refreshes. */
    suspend fun apply(item: Item, match: Match) = apply(item.id, match.raw, item.type == "Series")

    /**
     * [raw] onto item [itemId]. An answer from the IMDb side (OMDb) carries only a small poster and no TMDb id, so its
     * TMDb twin, found by the same IMDb id, goes on instead when there is one: sharp pictures, the film's series, Seerr
     * seeing it as here.
     */
    suspend fun apply(itemId: String, raw: JSONObject, series: Boolean = false) {
        var m = raw
        val ids = raw.optJSONObject("ProviderIds")
        val imdb = ids?.optString("Imdb")?.takeIf { it.startsWith("tt") }
        if (!raw.isTmdb() && imdb != null) runCatching {
            search(itemId, series, JSONObject().put("ProviderIds", JSONObject().put("Imdb", imdb))).firstOrNull { it.isTmdb() }
        }.getOrNull()?.let { m = it }
        api.post("/Items/RemoteSearch/Apply/$itemId?replaceAllImages=true", m)
    }

    /** A picture the online databases offer for the item: [url] to use, [thumb] to show. */
    class Picture(val url: String, val thumb: String, val provider: String, val language: String?, val size: String)

    suspend fun pictures(item: Item): List<Picture> {
        val o = api.getObj("/Items/${item.id}/RemoteImages?type=Primary&includeAllLanguages=true&limit=36")
        val a = o.optJSONArray("Images") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("Url").isNotEmpty() }.map {
            Picture(it.optString("Url"), it.optString("ThumbnailUrl").ifEmpty { it.optString("Url") }, it.optString("ProviderName"),
                it.optString("Language").takeIf { l -> l.isNotEmpty() && l != "null" }, "${it.optInt("Width")}×${it.optInt("Height")}")
        }
    }

    /** Fetches the picture at [url] (one of [pictures], or any link) to the server and makes it the poster. */
    suspend fun usePicture(item: Item, url: String) {
        api.post("/Items/${item.id}/RemoteImages/Download?type=Primary&imageUrl=${java.net.URLEncoder.encode(url, "UTF-8")}", JSONObject())
    }

    /** A picture from this computer becomes the poster. */
    suspend fun uploadPicture(item: Item, bytes: ByteArray, contentType: String) {
        api.uploadImage("/Items/${item.id}/Images/Primary", bytes, contentType)
    }

    /** New title and story, saved the way Jellyfin's own editor does and locked so a refresh keeps them. */
    suspend fun saveDetails(item: Item, name: String, overview: String) {
        val dto = api.getObj("/Items/${item.id}?userId=${api.session.userId}")
        dto.put("Name", name).put("Overview", overview)
        val locked = dto.optJSONArray("LockedFields") ?: JSONArray()
        val has = (0 until locked.length()).map { locked.optString(it) }
        for (f in listOf("Name", "Overview")) if (f !in has) locked.put(f)
        dto.put("LockedFields", locked)
        api.post("/Items/${item.id}", dto)
    }
}

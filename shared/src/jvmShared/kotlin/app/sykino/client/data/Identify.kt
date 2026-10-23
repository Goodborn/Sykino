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

    /** What was typed: a number alone is a TMDb id, a year at the end (with or without brackets) narrows the name. */
    suspend fun find(item: Item, typed: String): List<Match> {
        val text = typed.trim()
        val info = JSONObject()
        if (text.all { it.isDigit() } && text.isNotEmpty()) info.put("ProviderIds", JSONObject().put("Tmdb", text))
        else {
            val year = Regex("""[\s(\[]*((?:19|20)\d\d)[)\]]?$""").find(text)
            info.put("Name", year?.let { text.removeRange(it.range).trim() }?.ifEmpty { text } ?: text)
            year?.groupValues?.get(1)?.toIntOrNull()?.let { info.put("Year", it) }
        }
        val kind = if (item.type == "Series") "Series" else "Movie"
        val body = JSONObject().put("SearchInfo", info).put("ItemId", item.id).put("IncludeDisabledProviders", true)
        val found = JSONArray(api.post("/Items/RemoteSearch/$kind", body))
        return (0 until found.length()).map { Match(found.getJSONObject(it)) }
    }

    /** Puts the match on the item: its name, story, cast and all pictures replaced, then locked to it for later refreshes. */
    suspend fun apply(item: Item, match: Match) {
        api.post("/Items/RemoteSearch/Apply/${item.id}?replaceAllImages=true", match.raw)
    }
}

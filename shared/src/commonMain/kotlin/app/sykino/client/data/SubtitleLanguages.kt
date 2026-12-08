// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import app.sykino.sys.deviceCountry
import app.sykino.sys.deviceLanguage
import app.sykino.sys.deviceScript
import app.sykino.sys.languageName

/**
 * The languages Bazarr fetches subtitles in, first one first: asked when automation is set up and changed from
 * Server admin (Requests tab), so nobody has to open Bazarr's own page. Sykino keeps one list for the whole server:
 * Bazarr's default language profile (the one new films and shows get), with every film and show already there
 * following it, and its name and any other profile the owner made in Bazarr left as they are.
 */
object SubtitleLanguages {
    /**
     * The languages offered, as Bazarr knows them (its own codes, ISO 639-1 plus a few of its own: Brazilian
     * Portuguese, Latin-American Spanish, Traditional Chinese).
     */
    val CODES = listOf(
        "af", "sq", "ar", "hy", "az", "eu", "be", "bn", "bs", "bg", "ca", "zh", "zt", "hr", "cs", "da", "nl", "en", "et",
        "fa", "fi", "fr", "gl", "ka", "de", "el", "he", "hi", "hu", "is", "id", "ga", "it", "ja", "kn", "kk", "ko", "ku",
        "lv", "lt", "mk", "ms", "ml", "mt", "mr", "mn", "no", "ps", "pl", "pt", "pb", "ro", "ru", "sr", "sk", "sl", "so",
        "es", "ea", "sw", "sv", "tl", "ta", "te", "th", "tr", "uk", "ur", "uz", "vi", "cy",
    )

    /** What a new set-up starts with: this device's language, then English. */
    fun defaults(): List<String> = listOf(bazarrCode(deviceLanguage(), deviceCountry(), deviceScript()), "en").distinct()

    /** A language's name, in the app's own language ("Albanian", "Portuguese (Brazil)"). */
    fun name(code: String): String {
        val tag = when (code) {
            "pb" -> "pt-BR"
            "ea" -> "es-419"
            "zt" -> "zh-Hant"
            else -> code
        }
        val name = languageName(tag, deviceLanguage()).ifBlank { code }
        return name.replaceFirstChar { it.titlecase() }
    }

    /** "English and Albanian", "English, Albanian and French": the list in words. */
    fun words(codes: List<String>): String = codes.map(::name).let { n ->
        if (n.size <= 1) n.firstOrNull().orEmpty() else n.dropLast(1).joinToString(", ") + " and " + n.last()
    }

    /** Every language offered, by name, with [first] on top (what's picked, then this device's language and English). */
    fun all(first: List<String> = emptyList()): List<String> {
        val top = (first + defaults()).distinct().filter { it in CODES }
        return top + (CODES - top.toSet()).sortedBy { name(it) }
    }

    private fun bazarrCode(language: String, country: String, script: String): String = when {
        language == "pt" && country == "BR" -> "pb"
        language == "zh" && (script == "Hant" || country in setOf("TW", "HK", "MO")) -> "zt"
        language == "nb" || language == "nn" -> "no"
        language == "iw" -> "he"
        language == "in" -> "id"
        language == "fil" -> "tl"
        language in CODES -> language
        else -> "en"
    }

    /** The languages Bazarr fetches now (its default profile's), first one first; null when Bazarr can't be asked. */
    suspend fun read(link: ServiceLink): List<String>? = runCatching {
        val http = BazarrHttp(link)
        val profiles = http.arr("/api/system/languages/profiles").objects()
        val id = defaultProfile(http)
        val p = profiles.firstOrNull { it.optInt("profileId") == id } ?: profiles.firstOrNull() ?: return@runCatching emptyList()
        p.optJSONArray("items").objects().map { it.optString("language") }.filter { it.isNotBlank() }.distinct()
    }.getOrNull()

    /**
     * Bazarr fetches subtitles in [langs] from now on, for every film and show (new ones too), and looks for the
     * ones now missing straight away. The default profile keeps its name and, for a language it had already, how
     * it was set (hearing-impaired, forced); with no profile yet one called "Sykino" is made.
     */
    suspend fun save(link: ServiceLink, langs: List<String>) {
        require(langs.isNotEmpty()) { "Pick at least one language" }
        val http = BazarrHttp(link)
        val profiles = runCatching { http.arr("/api/system/languages/profiles").objects() }.getOrDefault(emptyList())
        val id = runCatching { defaultProfile(http) }.getOrNull()?.takeIf { d -> profiles.any { it.optInt("profileId") == d } }
            ?: profiles.firstOrNull()?.optInt("profileId") ?: 1
        val form = form(profiles, id, langs)
        http.ok("POST", "/api/system/settings", form = form)
        // everything already on the server: what's missing in the new languages is looked for now, not at the next round
        for (t in listOf("wanted_search_missing_subtitles_movies", "wanted_search_missing_subtitles_series"))
            runCatching { http.ok("POST", "/api/system/tasks", form = mapOf("taskid" to t)) }
    }

    /**
     * What Bazarr's settings are sent for [langs] in profile [id]: every profile it has (Bazarr deletes the ones a
     * save leaves out), that one with the new languages, the languages any profile uses switched on, and that
     * profile the default for new films and shows.
     */
    internal fun form(profiles: List<JSONObject>, id: Int, langs: List<String>): MutableMap<String, Any> {
        val old = profiles.firstOrNull { it.optInt("profileId") == id }
        val had = old?.optJSONArray("items").objects().associateBy { it.optString("language") }
        val items = JSONArray(langs.distinct().mapIndexed { i, l ->
            // every field Bazarr reads: without audio_only_include its missing-subtitles scan stops at the first film (Bazarr 1.6)
            JSONObject().put("id", i + 1).put("language", l)
                .put("audio_exclude", had[l]?.optString("audio_exclude")?.ifBlank { null } ?: "False")
                .put("audio_only_include", had[l]?.optString("audio_only_include")?.ifBlank { null } ?: "False")
                .put("hi", had[l]?.optString("hi")?.ifBlank { null } ?: "False")
                .put("forced", had[l]?.optString("forced")?.ifBlank { null } ?: "False")
        })
        val mine = (old?.let { JSONObject(it.toString()) } ?: JSONObject().put("profileId", id).put("name", "Sykino")
            .put("mustContain", JSONArray()).put("mustNotContain", JSONArray()).put("originalFormat", false).put("tag", JSONObject.NULL))
            .put("items", items)
            // the cutoff named one of the old items; with new ones it could point at the wrong language
            .put("cutoff", JSONObject.NULL)
        val all = profiles.filter { it.optInt("profileId") != id } + mine
        val enabled = all.flatMap { p -> p.optJSONArray("items").objects().map { it.optString("language") } }.filter { it.isNotBlank() }.distinct()
        return mutableMapOf(
            "languages-enabled" to enabled,
            "languages-profiles" to JSONArray(all.sortedBy { it.optInt("profileId") }).toString(),
            "settings-general-serie_default_enabled" to "true", "settings-general-serie_default_profile" to id.toString(),
            "settings-general-movie_default_enabled" to "true", "settings-general-movie_default_profile" to id.toString(),
        )
    }

    private suspend fun defaultProfile(http: BazarrHttp): Int? =
        http.obj("/api/system/settings").optJSONObject("general")?.let { g ->
            g.optInt("movie_default_profile", 0).takeIf { it > 0 } ?: g.optInt("serie_default_profile", 0).takeIf { it > 0 }
        }

    internal class BazarrHttp(link: ServiceLink) : ServiceHttp(link) {
        override fun headers(b: app.sykino.sys.HttpHeaders) { b.header("X-API-KEY", link.key) }
    }
}

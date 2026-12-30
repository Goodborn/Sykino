// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.time.*
import app.sykino.sys.fmt
import app.sykino.sys.nowMs
import kotlin.concurrent.Volatile
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import app.sykino.json.JSONObject

/**
 * Leaving soon, an admin's choice under Server admin (off until switched on): films (and, if chosen, shows) nobody at
 * home has watched for [months] go onto a Leaving soon list that everyone sees on Home, for [graceDays]. Watching one,
 * or anyone marking it a favourite, takes it off the list; an admin can also Keep it for good. When its time is up it's
 * deleted for good ([auto]), or the admin is asked first (the default).
 */
data class LeavingRules(val on: Boolean = false, val months: Int = 6, val shows: Boolean = false, val graceDays: Int = 14,
                        val auto: Boolean = false) {
    fun toJson(): JSONObject = JSONObject().put("on", on).put("months", months).put("shows", shows).put("grace", graceDays).put("auto", auto)

    companion object {
        val MONTHS = listOf(3, 6, 12, 24)
        val GRACE = listOf(7, 14, 30)
        fun from(o: JSONObject?) = if (o == null) LeavingRules() else LeavingRules(o.optBoolean("on"), o.optInt("months", 6).takeIf { it in MONTHS } ?: 6,
            o.optBoolean("shows"), o.optInt("grace", 14).takeIf { it in GRACE } ?: 14, o.optBoolean("auto"))
    }
}

/** A film or show on the list, and the day it leaves. */
data class LeavingTitle(val id: String, val name: String, val year: Int?, val show: Boolean, val day: LocalDate, val poster: String?) {
    val due get() = !day.isAfter(LocalDate.now())
    fun daysLeft() = (LocalDate.now()).daysBetween(day).coerceAtLeast(0)
}

object LeavingSoon {
    private const val PREFS = "/DisplayPreferences/sykino-leaving?userId=%s&client=sykino-leaving"
    private val MARK = Regex("""/\* sykino-leaving: ([^*]*?) ?\*/""")
    /** At most this many on the list (the oldest-watched first), so the shared list stays small. */
    private const val MOST = 200

    /** The rules, the list ("id:epochDay") and the titles kept for good, as every admin's devices have them. */
    private data class Saved(val rules: LeavingRules, val list: Map<String, Long>, val kept: Set<String>)

    private suspend fun Jellyfin.saved(): Saved = runCatching {
        val c = getObj(PREFS.fmt(session.userId)).optJSONObject("CustomPrefs")
        Saved(LeavingRules.from(c?.optString("rules")?.ifBlank { null }?.let(::JSONObject)),
            c?.optString("list").orEmpty().split(',').mapNotNull { e -> e.split(':').takeIf { it.size == 2 }?.let { it[0] to (it[1].toLongOrNull() ?: return@mapNotNull null) } }.toMap(),
            c?.optString("kept").orEmpty().split(',').filter { it.isNotBlank() }.toSet())
    }.getOrDefault(Saved(LeavingRules(), emptyMap(), emptySet()))

    private suspend fun Jellyfin.save(s: Saved) {
        saveForAdmins(PREFS, "sykino-leaving", JSONObject().put("rules", s.rules.toJson().toString())
            .put("list", s.list.entries.joinToString(",") { "${it.key}:${it.value}" })
            .put("kept", s.kept.toList().takeLast(2000).joinToString(",")))
        share(s.list)
    }

    /** The list for everyone (Home's Leaving soon row): in Jellyfin's custom CSS as a comment, as [Jellyfin.shareKids] does. */
    private suspend fun Jellyfin.share(list: Map<String, Long>) {
        val config = getObj("/System/Configuration/branding")
        val css = config.optString("CustomCss")
        val text = list.entries.joinToString(" ") { "${it.key}:${it.value}" }
        if (MARK.find(css)?.groupValues?.get(1) == text) return
        if (list.isEmpty() && MARK.find(css) == null) return
        val rest = css.replace(MARK, "").trim()
        config.put("CustomCss", listOfNotNull(rest.ifEmpty { null }, text.takeIf { it.isNotEmpty() }?.let { "/* sykino-leaving: $it */" }).joinToString("\n"))
        post("/System/Configuration/branding", config)
    }

    /** What's leaving and when, for anyone (by Jellyfin id). */
    suspend fun shared(api: Jellyfin): Map<String, LocalDate> = runCatching {
        MARK.find(api.getObj("/Branding/Configuration").optString("CustomCss"))?.groupValues?.get(1).orEmpty().split(' ')
            .mapNotNull { e -> e.split(':').takeIf { it.size == 2 }?.let { it[0] to LocalDate.ofEpochDay(it[1].toLongOrNull() ?: return@mapNotNull null) } }.toMap()
    }.getOrDefault(emptyMap())

    suspend fun rules(api: Jellyfin): LeavingRules = api.saved().rules

    /** New rules: the list is worked out again at once (switched off: it's emptied). */
    suspend fun setRules(api: Jellyfin, rules: LeavingRules) {
        val s = api.saved()
        api.save(s.copy(rules = rules, list = if (rules.on) s.list else emptyMap()))
        lastLook = 0
        if (rules.on) look(api)
    }

    /** The titles on the list now, with their names and pictures, soonest first. Admins only. */
    suspend fun list(api: Jellyfin): List<LeavingTitle> {
        val s = api.saved()
        if (s.list.isEmpty()) return emptyList()
        return s.list.keys.chunked(100).flatMap { part ->
            runCatching { api.getObj("/Items?Ids=${part.joinToString(",")}&userId=${api.session.userId}&Fields=ProductionYear").optJSONArray("Items").objects() }
                .getOrDefault(emptyList())
        }.mapNotNull { o ->
            val id = o.optString("Id"); val day = s.list[id] ?: return@mapNotNull null
            val tag = o.optJSONObject("ImageTags")?.optString("Primary")?.ifEmpty { null }
            LeavingTitle(id, o.optString("Name"), o.optInt("ProductionYear").takeIf { it > 0 }, o.optString("Type") == "Series",
                LocalDate.ofEpochDay(day), api.image(id, "Primary", 200, tag))
        }.sortedBy { it.day }
    }

    /** Keeps these off the list for good (an admin said Keep). */
    suspend fun keep(api: Jellyfin, ids: Collection<String>) {
        val s = api.saved()
        api.save(s.copy(list = s.list - ids.toSet(), kept = s.kept + ids))
    }

    /** Deletes these for good now (their time is up and the admin said so): files, Radarr or Sonarr, Seerr. How many went. */
    suspend fun remove(api: Jellyfin, titles: List<LeavingTitle>): Int {
        val keys = runCatching { api.automationKeys(everything = true)?.reachFrom(api.session.serverUrl) }.getOrNull() ?: AutomationKeys()
        val board = Board(keys)
        val gone = titles.filter { t ->
            (if (t.show) board.deleteShow(api, t.id, null) else board.deleteFilm(api, null, t.id)) == null
        }
        val s = api.saved()
        api.save(s.copy(list = s.list - gone.map { it.id }.toSet()))
        return gone.size
    }

    @Volatile private var lastLook = 0L

    /**
     * Works the list out again (at most every few hours, or straight after the rules changed): new titles join it with
     * their leaving day, ones watched or made a favourite since leave it. With [LeavingRules.auto], titles whose time
     * is up are deleted. Returns the titles whose time is up and that wait for the admin's say (empty when none, or
     * when it's off). Admins only.
     */
    suspend fun look(api: Jellyfin): List<LeavingTitle> {
        if (!api.session.isAdmin) return emptyList()
        val s = api.saved()
        if (!s.rules.on) return emptyList()
        val now = nowMs()
        if (now - lastLook > 4 * 3_600_000L) {
            lastLook = now
            val found = candidates(api, s.rules) - s.kept
            val today = LocalDate.now().toEpochDay()
            // a title already on the list keeps its day; a new one gets the grace period
            val list = found.associateWith { s.list[it] ?: (today + s.rules.graceDays) }.entries
                .sortedBy { it.value }.take(MOST).associate { it.key to it.value }
            if (list != s.list) api.save(s.copy(list = list))
        }
        // nothing's time is up: no need to read the titles
        if (api.saved().list.values.none { it <= LocalDate.now().toEpochDay() }) return emptyList()
        val due = list(api).filter { it.due }
        if (due.isEmpty()) return emptyList()
        if (s.rules.auto) { remove(api, due); return emptyList() }
        return due
    }

    /** Films (and shows) nobody has watched for the rules' months, nor marked as a favourite, and on the server longer. */
    private suspend fun candidates(api: Jellyfin, rules: LeavingRules): Set<String> {
        val users = api.getArr("/Users").objects().filter { it.optJSONObject("Policy")?.optBoolean("IsDisabled") != true }.map { it.getString("Id") }
        if (users.isEmpty()) return emptySet()
        val since = LocalDate.now().minusMonths(rules.months.toLong()).atStartOfDay(TimeZone.currentSystemDefault()).toInstant()
        fun at(s: String?) = s?.takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(if (it.endsWith("Z") || '+' in it) it else it + "Z") }.getOrNull() }
        val lastSeen = HashMap<String, Instant>()
        val favourite = HashSet<String>()
        val added = HashMap<String, Instant?>()
        fun saw(id: String, t: Instant?) { if (t != null && (lastSeen[id]?.isBefore(t) != false)) lastSeen[id] = t }
        val types = if (rules.shows) "Movie,Series" else "Movie"
        for (u in users) {
            // every film (and show) with this person's last play and favourite
            api.getObj("/Items?userId=$u&IncludeItemTypes=$types&Recursive=true&Fields=DateCreated&EnableImages=false")
                .optJSONArray("Items").objects().forEach { o ->
                    val id = o.optString("Id")
                    added.getOrPut(id) { at(o.optString("DateCreated")) }
                    val d = o.optJSONObject("UserData")
                    if (d?.optBoolean("IsFavorite") == true) favourite += id
                    saw(id, at(d?.optString("LastPlayedDate")))
                }
            // a show was watched when any of its episodes was (the newest plays first)
            if (rules.shows) for (filter in listOf("IsPlayed", "IsResumable"))
                api.getObj("/Items?userId=$u&IncludeItemTypes=Episode&Recursive=true&Filters=$filter&SortBy=DatePlayed&SortOrder=Descending&Limit=2000&Fields=&EnableImages=false")
                    .optJSONArray("Items").objects().forEach { o ->
                        val series = o.optString("SeriesId").ifEmpty { return@forEach }
                        saw(series, at(o.optJSONObject("UserData")?.optString("LastPlayedDate")))
                    }
        }
        return added.filter { (id, came) ->
            id !in favourite && came != null && came.isBefore(since) && lastSeen[id]?.isBefore(since) != false
        }.keys
    }
}

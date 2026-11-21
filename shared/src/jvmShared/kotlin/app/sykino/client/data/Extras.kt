// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** A marked part of a film or episode that can be skipped: "Intro", "Outro" (credits) or "Recap". */
data class Segment(val type: String, val startMs: Long, val endMs: Long)

/** One subtitle line, for "Find a line". */
data class Line(val startMs: Long, val text: String)

/** Where Jellyfin marked the intro, credits or recap (Intro Skipper or its own detection). */
suspend fun Jellyfin.segments(itemId: String): List<Segment> = try {
    getObj("/MediaSegments/$itemId?includeSegmentTypes=Intro&includeSegmentTypes=Outro&includeSegmentTypes=Recap")
        .optJSONArray("Items").objects()
        .map { Segment(it.optString("Type"), it.optLong("StartTicks") / 10_000, it.optLong("EndTicks") / 10_000) }
        .filter { it.endMs > it.startMs }
} catch (_: Exception) { emptyList() }

/**
 * The film's lines from its text subtitles, the server converting whatever format they're in.
 * Picks [language] when there is one, else the first full (not forced) track.
 */
suspend fun Jellyfin.subtitleLines(itemId: String, sourceId: String?, language: String?): List<Line> = try {
    val sources = getObj("/Items/$itemId?userId=${session.userId}&Fields=MediaSources").optJSONArray("MediaSources").objects()
    val source = sources.firstOrNull { it.optString("Id") == sourceId } ?: sources.firstOrNull()
    val subs = source?.optJSONArray("MediaStreams").objects()
        .filter { it.optString("Type") == "Subtitle" && it.optBoolean("IsTextSubtitleStream") }
    val pick = subs.firstOrNull { language != null && it.optString("Language").equals(language, true) && !it.optBoolean("IsForced") }
        ?: subs.firstOrNull { !it.optBoolean("IsForced") } ?: subs.firstOrNull()
    if (source == null || pick == null) emptyList()
    else parseSrt(getText("/Videos/$itemId/${source.optString("Id")}/Subtitles/${pick.optInt("Index")}/0/Stream.srt"))
} catch (_: Exception) { emptyList() }

/** One subtitle line with when it shows and goes, for drawing subtitles shifted in time. */
data class TimedLine(val startMs: Long, val endMs: Long, val text: String)

/**
 * The text subtitle track in [language] (ISO 639, two or three letters) as timed lines, for
 * showing it earlier or later than the film says. Empty when that track is pictures (PGS, VobSub),
 * which can't be redrawn.
 */
suspend fun Jellyfin.timedSubtitles(itemId: String, sourceId: String?, language: String?): List<TimedLine> = try {
    val sources = getObj("/Items/$itemId?userId=${session.userId}&Fields=MediaSources").optJSONArray("MediaSources").objects()
    val source = sources.firstOrNull { it.optString("Id") == sourceId } ?: sources.firstOrNull()
    val subs = source?.optJSONArray("MediaStreams").objects().filter { it.optString("Type") == "Subtitle" }
    fun iso3(l: String?) = l?.takeIf { it.isNotBlank() && it != "und" }?.let { runCatching { java.util.Locale.forLanguageTag(it).isO3Language }.getOrNull() ?: it }
    val want = iso3(language)
    val pick = subs.filter { want == null || iso3(it.optString("Language")) == want }
        .sortedBy { it.optBoolean("IsForced") }.firstOrNull()
    if (source == null || pick == null || !pick.optBoolean("IsTextSubtitleStream")) emptyList()
    else parseSrtTimed(getText("/Videos/$itemId/${source.optString("Id")}/Subtitles/${pick.optInt("Index")}/0/Stream.srt"))
} catch (_: Exception) { emptyList() }

/**
 * The lines on screen at [positionMs] of the film when subtitles are shifted by [delayMs]
 * (+ later, - earlier): a line meant for 0:10 shows at 0:11 with a 1 s delay.
 */
fun activeLines(lines: List<TimedLine>, positionMs: Long, delayMs: Long): List<TimedLine> {
    val at = positionMs - delayMs
    return lines.filter { at >= it.startMs && at < it.endMs }
}

internal fun parseSrtTimed(text: String): List<TimedLine> {
    val time = Regex("""(\d+):(\d+):(\d+)[,.](\d+)\s*-->\s*(\d+):(\d+):(\d+)[,.](\d+)""")
    fun ms(h: String, m: String, s: String, f: String) = ((h.toLong() * 60 + m.toLong()) * 60 + s.toLong()) * 1000 + f.padEnd(3, '0').take(3).toLong()
    return text.replace("\r", "").split(Regex("\n\\s*\n")).mapNotNull { block ->
        val rows = block.trim().lines()
        val at = rows.indexOfFirst { time.containsMatchIn(it) }.takeIf { it >= 0 } ?: return@mapNotNull null
        val g = time.find(rows[at])!!.groupValues
        // keeps its line breaks, as the film shows them
        val words = rows.drop(at + 1).joinToString("\n") { it.replace(Regex("<[^>]*>|\\{[^}]*\\}"), "").trim() }.trim()
        if (words.isEmpty()) null else TimedLine(ms(g[1], g[2], g[3], g[4]), ms(g[5], g[6], g[7], g[8]), words)
    }
}

internal fun parseSrt(text: String): List<Line> {
    val time = Regex("""(\d+):(\d+):(\d+)[,.](\d+)\s*-->""")
    return text.replace("\r", "").split(Regex("\n\\s*\n")).mapNotNull { block ->
        val rows = block.trim().lines()
        val at = rows.indexOfFirst { time.containsMatchIn(it) }.takeIf { it >= 0 } ?: return@mapNotNull null
        val (h, m, s, ms) = time.find(rows[at])!!.destructured
        val words = rows.drop(at + 1).joinToString(" ")
            .replace(Regex("<[^>]*>|\\{[^}]*\\}"), "").replace(Regex("\\s+"), " ").trim()
        if (words.isEmpty()) null
        else Line(((h.toLong() * 60 + m.toLong()) * 60 + s.toLong()) * 1000 + ms.padEnd(3, '0').take(3).toLong(), words)
    }
}

/**
 * App features. All are on for everyone; only asking for films is switched per person (Server admin → People),
 * off for Kids. A feature switched off gets a marker in the person's Jellyfin policy, among its blocked tags ("sykino-off:find-a-line"): only an
 * admin can change a policy (the server refuses anyone else, whatever app or tool they use), while the
 * person's own app can still read it, so nobody can switch a feature back on for themselves. No film carries
 * such a tag, so the marker hides nothing. Missing means on.
 */
class Features {
    var findLine by mutableStateOf(true)
    var storySearch by mutableStateOf(true)
    var skipIntro by mutableStateOf(true)
    var chapterPictures by mutableStateOf(true)
    var smoother by mutableStateOf(true)
    /** Asking for films and shows that aren't on the server yet (Seerr); off for Kids when automation is set up. */
    var requests by mutableStateOf(true)

    companion object {
        const val FIND_LINE = "jb.findLine"
        const val STORY_SEARCH = "jb.storySearch"
        const val SKIP_INTRO = "jb.skipIntro"
        const val CHAPTER_PICTURES = "jb.chapterPictures"
        const val SMOOTHER = "jb.smoother"
        const val REQUESTS = "jb.requests"
        internal val KEYS = listOf(FIND_LINE, STORY_SEARCH, SKIP_INTRO, CHAPTER_PICTURES, SMOOTHER, REQUESTS)
        /** What marks a switched-off feature in a policy's blocked tags. */
        internal const val MARKER = "sykino-off:"

        /** The marker for the feature [key]: readable in Jellyfin's own dashboard too ("sykino-off:find-a-line"). */
        internal fun marker(key: String) = MARKER + when (key) {
            FIND_LINE -> "find-a-line"; STORY_SEARCH -> "story-search"; SKIP_INTRO -> "skip-intro"
            CHAPTER_PICTURES -> "chapter-pictures"; SMOOTHER -> "smoother-playback"; REQUESTS -> "requests"; else -> key
        }
    }
}

private fun prefsPath(userId: String) = "/DisplayPreferences/sykino?userId=$userId&client=sykino"

/** This person's Sykino preferences on the server. */
private suspend fun Jellyfin.storedPrefs(userId: String): JSONObject? = runCatching { getObj(prefsPath(userId)) }.getOrNull()

/**
 * The preferences to change and save back: none yet (404) starts empty, but a failed read throws, so a
 * dropped connection can never save one switch over everything else (the admin's other switches, the
 * hidden Next up episodes).
 */
private suspend fun Jellyfin.prefsToChange(userId: String): JSONObject = try {
    getObj(prefsPath(userId))
} catch (e: ApiException) {
    if (e.status == 404) JSONObject() else throw e
}

/**
 * One change to the server's preferences at a time: each reads them, changes one thing and saves them whole, so two at
 * once (a switch tapped twice quickly, a Remove meanwhile) would save over each other.
 */
private val prefsWrites = kotlinx.coroutines.sync.Mutex()

private suspend fun <T> changingPrefs(block: suspend () -> T): T = prefsWrites.withLock { block() }

private suspend fun Jellyfin.savePrefs(userId: String, prefs: JSONObject) =
    post(prefsPath(userId), prefs.put("Id", "sykino").put("Client", "sykino"))

/**
 * This person's feature switches: the markers in their policy (as last read, when the server can't be
 * asked), and switches from before the markers, in their own display preferences, until an admin's app
 * has turned those into markers too ([markOldFeatureSwitches]).
 */
suspend fun Jellyfin.loadFeatures(into: Features) {
    val off = runCatching {
        getObj("/Users/Me").optJSONObject("Policy")?.optJSONArray("BlockedTags").strings().filter { it.startsWith(Features.MARKER) }.toSet()
    }.getOrNull()?.also { session.rememberFeaturesOff(it) } ?: session.featuresOff()
    val custom = storedPrefs(session.userId)?.optJSONObject("CustomPrefs")
    fun on(key: String) = Features.marker(key) !in off && custom?.optString(key) != "false"
    // every other feature is on for everyone, whatever was switched before
    into.findLine = true
    into.storySearch = true
    into.skipIntro = true
    into.chapterPictures = true
    into.smoother = true
    into.requests = on(Features.REQUESTS)
}

/**
 * Sets one switch for [userId]: its marker in their policy, which only an admin can change (the server
 * refuses anyone else), and the old way too, in their display preferences, keeping their other preferences.
 */
suspend fun Jellyfin.setFeature(userId: String, key: String, on: Boolean) {
    val marker = Features.marker(key)
    changePolicy(userId) { policy ->
        val tags = policy.optJSONArray("BlockedTags").strings().filter { it != marker }
        policy.put("BlockedTags", JSONArray(if (on) tags else tags + marker))
    }
    changingPrefs {
        val prefs = prefsToChange(userId)
        val custom = prefs.optJSONObject("CustomPrefs") ?: JSONObject()
        custom.put(key, on.toString())
        savePrefs(userId, prefs.put("CustomPrefs", custom))
    }
}

/**
 * Watch party chat for [userId]: Jellyfin only lets a profile send something to another profile's device with
 * "remote control of other users" allowed, so chat switches that. (It also lets them pause or stop anyone's film
 * from Jellyfin's own apps; Sykino only uses it for chat.)
 */
suspend fun Jellyfin.setPartyChat(userId: String, on: Boolean) =
    changePolicy(userId) { it.put("EnableRemoteControlOfOtherUsers", on) }

/**
 * Switches turned off before the markers existed (only in each person's display preferences, which they
 * could change themselves) get their markers. Done by an admin's app, as only an admin can; true once
 * everyone's were looked at (a person whose preferences couldn't be read is tried again next time).
 */
suspend fun Jellyfin.markOldFeatureSwitches(): Boolean = runCatching {
    for (u in getArr("/Users").objects()) {
        val id = u.getString("Id")
        val custom = prefsToChange(id).optJSONObject("CustomPrefs") ?: continue
        val off = listOf(Features.REQUESTS).filter { custom.optString(it) == "false" }.map(Features::marker)
        val has = u.optJSONObject("Policy")?.optJSONArray("BlockedTags").strings()
        if (off.any { it !in has }) changePolicy(id) { p ->
            p.put("BlockedTags", JSONArray((p.optJSONArray("BlockedTags").strings() + off).distinct()))
        }
    }
}.isSuccess

/**
 * Every feature on for everyone, once per server from an admin's app: the old switches' markers go (asking for
 * films stays as set per person) and every profile but the admins' gets watch party chat. True when it all went
 * through.
 */
suspend fun Jellyfin.turnEveryFeatureOn(admin: Admin): Boolean = runCatching {
    val gone = (Features.KEYS - Features.REQUESTS).map(Features::marker).toSet()
    for (u in getArr("/Users").objects()) {
        val id = u.getString("Id")
        if (u.optJSONObject("Policy")?.optJSONArray("BlockedTags").strings().any { it in gone })
            changePolicy(id) { p -> p.put("BlockedTags", JSONArray(p.optJSONArray("BlockedTags").strings().filter { it !in gone })) }
        if (u.optJSONObject("Policy")?.optBoolean("IsAdministrator") != true && u.optJSONObject("Policy")?.optBoolean("EnableRemoteControlOfOtherUsers") != true)
            setPartyChat(id, true)
    }
    // chapter pictures stay as they are: making them is hours of work for a small server, so the admin turns them on
    // (Server admin → Library Folders), warned
}.isSuccess

/** Next up episodes taken off Home (kept with the person on the server, so every device agrees). */
private const val NEXT_UP_HIDDEN = "jb.nextUpHidden"

suspend fun Jellyfin.hiddenNextUp(): Set<String> =
    storedPrefs(session.userId)?.optJSONObject("CustomPrefs")?.optString(NEXT_UP_HIDDEN)
        ?.split(",")?.filter { it.isNotBlank() }?.toSet().orEmpty()

/**
 * Titles this person doesn't want to be told about, kept on the server with them (every device agrees): requests not
 * to be told are ready ("movie:<tmdb>", "tv:<tmdb>", [READY_MUTED]), shows not to be told have new episodes (their
 * Jellyfin ids, [EPISODES_MUTED]).
 */
const val READY_MUTED = "jb.readyMuted"
const val EPISODES_MUTED = "jb.episodesMuted"

suspend fun Jellyfin.muted(key: String): Set<String> =
    storedPrefs(session.userId)?.optJSONObject("CustomPrefs")?.optString(key)
        ?.split(",")?.filter { it.isNotBlank() }?.toSet().orEmpty()

/** Mutes or unmutes [what] in [key]'s list (the newest 500 kept). True when the server took it. */
suspend fun Jellyfin.setMuted(key: String, what: String, mute: Boolean): Boolean = try { changingPrefs {
    val prefs = prefsToChange(session.userId)
    val custom = prefs.optJSONObject("CustomPrefs") ?: JSONObject()
    val list = custom.optString(key).split(",").filter { it.isNotBlank() && it != what } + listOfNotNull(what.takeIf { mute })
    custom.put(key, list.takeLast(500).joinToString(","))
    savePrefs(session.userId, prefs.put("CustomPrefs", custom))
    true
} } catch (_: Exception) { false }

/** Shows this person turned new-episode alerts on for by hand (the bell is off until then, unless they watched some of it). */
const val EPISODES_ON = "jb.episodesOn"

/**
 * Whether this person is told about [showId]'s new episodes: turned off by hand, no; turned on by hand, yes; else
 * only once they've watched at least one episode of it, so nobody hears about a show they never started.
 */
suspend fun Jellyfin.episodeAlerts(showId: String): Boolean {
    val custom = storedPrefs(session.userId)?.optJSONObject("CustomPrefs")
    fun has(key: String) = custom?.optString(key)?.split(",")?.contains(showId) == true
    if (has(EPISODES_MUTED)) return false
    if (has(EPISODES_ON)) return true
    return watchedSome(showId)
}

/** They (or profile [userId]) watched at least one episode of [showId]. */
suspend fun Jellyfin.watchedSome(showId: String, userId: String = session.userId): Boolean = runCatching {
    getObj("/Items?userId=$userId&ParentId=$showId&Recursive=true&IncludeItemTypes=Episode&Filters=IsPlayed&Limit=1&EnableImages=false")
        .optInt("TotalRecordCount") > 0
}.getOrDefault(false)

/**
 * Of [showIds], those whose bell is on for at least one profile on the server (admins only: it reads everyone's
 * switches): turned on by hand, or watched some of it and not turned off. Null when the server couldn't be asked.
 */
suspend fun Jellyfin.followedByAnyone(showIds: Collection<String>): Set<String>? {
    val users = runCatching { getArr("/Users").objects() }.getOrNull() ?: return null
    val out = mutableSetOf<String>()
    for (u in users) {
        if (u.optJSONObject("Policy")?.optBoolean("IsDisabled") == true) continue
        val uid = u.optString("Id").ifBlank { null } ?: continue
        val custom = storedPrefs(uid)?.optJSONObject("CustomPrefs")
        fun list(key: String) = custom?.optString(key)?.split(",")?.filter { it.isNotBlank() }?.toSet().orEmpty()
        val on = list(EPISODES_ON); val muted = list(EPISODES_MUTED)
        for (id in showIds) if (id !in out && id !in muted && (id in on || watchedSome(id, uid))) out += id
    }
    return out
}

/** Turns [showId]'s new-episode alerts on or off by hand (one save, both lists). True when the server took it. */
suspend fun Jellyfin.setEpisodeAlerts(showId: String, on: Boolean): Boolean = try { changingPrefs {
    val prefs = prefsToChange(session.userId)
    val custom = prefs.optJSONObject("CustomPrefs") ?: JSONObject()
    fun edit(key: String, add: Boolean) {
        val list = custom.optString(key).split(",").filter { it.isNotBlank() && it != showId } + listOfNotNull(showId.takeIf { add })
        custom.put(key, list.takeLast(500).joinToString(","))
    }
    edit(EPISODES_ON, on); edit(EPISODES_MUTED, !on)
    savePrefs(session.userId, prefs.put("CustomPrefs", custom))
    true
} } catch (_: Exception) { false }

fun readyKey(tv: Boolean, tmdbId: Int) = (if (tv) "tv:" else "movie:") + tmdbId

/** Shows taken off Continue watching as up next: show id to when (epoch ms), kept on the server like [hiddenNextUp]. */
private const val UP_NEXT_HIDDEN = "jb.upNextHidden"

suspend fun Jellyfin.hiddenUpNext(): Map<String, Long> =
    storedPrefs(session.userId)?.optJSONObject("CustomPrefs")?.optString(UP_NEXT_HIDDEN)
        ?.split(",")?.mapNotNull { e -> e.split("@").takeIf { it.size == 2 }?.let { (id, at) -> at.toLongOrNull()?.let { id to it } } }
        ?.toMap().orEmpty()

/** Takes [episode]'s show off Continue watching until a new episode of it comes onto the server. The newest 300 kept. */
suspend fun Jellyfin.hideUpNext(episode: Item): Boolean = try { changingPrefs {
    val show = episode.seriesId ?: episode.id
    val prefs = prefsToChange(session.userId)
    val custom = prefs.optJSONObject("CustomPrefs") ?: JSONObject()
    val list = custom.optString(UP_NEXT_HIDDEN).split(",").filter { it.isNotBlank() && !it.startsWith("$show@") } + "$show@${System.currentTimeMillis()}"
    custom.put(UP_NEXT_HIDDEN, list.takeLast(300).joinToString(","))
    savePrefs(session.userId, prefs.put("CustomPrefs", custom))
    true
} } catch (_: Exception) { false }

/**
 * Takes [episode] off Next up. Only that episode: once they watch on, the show's next one shows again.
 * The newest 300 are kept.
 */
suspend fun Jellyfin.hideFromNextUp(episode: Item): Boolean = try { changingPrefs {
    val prefs = prefsToChange(session.userId)
    val custom = prefs.optJSONObject("CustomPrefs") ?: JSONObject()
    val ids = custom.optString(NEXT_UP_HIDDEN).split(",").filter { it.isNotBlank() && it != episode.id } + episode.id
    custom.put(NEXT_UP_HIDDEN, ids.takeLast(300).joinToString(","))
    savePrefs(session.userId, prefs.put("CustomPrefs", custom))
    true
} } catch (_: Exception) { false }

/**
 * Films and shows whose story, cast, crew or genres (or with [peopleOnly], cast and crew names) hold every word of [query] (no AI: plain words,
 * so it's instant and private). The whole list is fetched once and kept for five minutes.
 */
suspend fun Jellyfin.storyMatches(query: String, types: String, peopleOnly: Boolean = false): List<Item> {
    val words = query.lowercase().split(Regex("[^\\p{L}\\p{N}']+")).filter { it.length >= 2 }
    if (words.isEmpty()) return emptyList()
    val owner = "${session.serverUrl}|${session.userId}"
    val cached = storyCache?.takeIf { it.first == owner && System.currentTimeMillis() - it.second < 5 * 60_000 }?.third
    val all = cached ?: itemsOf("/Items?userId=${session.userId}&Recursive=true&IncludeItemTypes=Movie,Series" +
        "&Fields=${Jellyfin.FIELDS},Genres,People&EnableImageTypes=Primary,Backdrop,Thumb,Logo&ImageTypeLimit=1")
        .also { if (it.isNotEmpty()) storyCache = Triple(owner, System.currentTimeMillis(), it) }
    val wanted = types.split(",").toSet()
    return all.filter { it.type in wanted }.filter { item ->
        // by actor: only the names of the people in it; by story: the story, cast and genres
        val text = buildString {
            if (peopleOnly) item.people.forEach { append(it.name).append(' ') }
            else {
                append(item.overview.orEmpty()).append(' ')
                item.people.forEach { append(it.name).append(' ').append(it.role.orEmpty()).append(' ') }
                item.genres.forEach { append(it).append(' ') }
            }
        }.lowercase()
        words.all { it in text }
    }
}

/** The people this person follows (a person's page, Follow), kept with their other preferences so every device knows. */
const val FOLLOWING = "jb.following"

/**
 * Someone followed: their Jellyfin id (blank when the server knows no one by them yet), TMDB id (0 when unknown), name,
 * and the day they were followed (only films and shows from then on are news).
 */
data class Followed(val jellyfinId: String, val tmdbId: Int, val name: String, val since: java.time.LocalDate) {
    /** Kept without commas (the list's own separator): "id~tmdb~Name%20Here~2026-11-21". */
    internal fun stored() = listOf(jellyfinId, tmdbId.toString(), java.net.URLEncoder.encode(name, "UTF-8"), since.toString()).joinToString("~")
    fun isThem(jellyfinId: String?, tmdbId: Int?): Boolean =
        (!jellyfinId.isNullOrBlank() && jellyfinId == this.jellyfinId) || (tmdbId != null && tmdbId > 0 && tmdbId == this.tmdbId)

    companion object {
        internal fun of(raw: String): Followed? = raw.split("~").takeIf { it.size == 4 }?.let { p ->
            Followed(p[0], p[1].toIntOrNull() ?: 0, runCatching { java.net.URLDecoder.decode(p[2], "UTF-8") }.getOrDefault(p[2]),
                runCatching { java.time.LocalDate.parse(p[3]) }.getOrDefault(java.time.LocalDate.now()))
        }
    }
}

/** Everyone this person follows; null when the server couldn't be asked. */
suspend fun Jellyfin.following(): List<Followed>? = storedPrefs(session.userId)?.let { prefs ->
    prefs.optJSONObject("CustomPrefs")?.optString(FOLLOWING)?.split(",")?.mapNotNull { Followed.of(it) }.orEmpty()
}

/**
 * Follows (or stops following) [who]; an earlier entry for the same person (by either id) is replaced, which also fills
 * in an id learned since. True when the server took it.
 */
suspend fun Jellyfin.setFollowing(who: Followed, follow: Boolean): Boolean = try { changingPrefs {
    val prefs = prefsToChange(session.userId)
    val custom = prefs.optJSONObject("CustomPrefs") ?: JSONObject()
    val list = custom.optString(FOLLOWING).split(",").mapNotNull { Followed.of(it) }
    val old = list.firstOrNull { it.isThem(who.jellyfinId, who.tmdbId) }
    val kept = list.filterNot { it.isThem(who.jellyfinId, who.tmdbId) } +
        listOfNotNull(who.copy(since = old?.since ?: who.since).takeIf { follow })
    custom.put(FOLLOWING, kept.takeLast(200).joinToString(",") { it.stored() })
    savePrefs(session.userId, prefs.put("CustomPrefs", custom))
    true
} } catch (_: Exception) { false }

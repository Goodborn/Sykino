// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.nowMs
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.sykino.client.Prefs
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject

/**
 * The top bar's bell, for everyone: what they were told (a request ready or approved, new episodes of a show they
 * follow), kept here whether its card was seen, closed with its × or tapped away, or its phone notification was; and
 * for admins what they should know now (requests waiting for a yes, something wrong with the automation). What they were
 * told is read or cleared for that person, on all their devices ([BellSync]); an admin's own on this one. A cleared admin one comes back only when there's something
 * new: more requests waiting than when it was cleared, or a different thing wrong.
 */
object Inbox {
    enum class Kind { Requests, Health, Ready, Approved, Episodes, Report, Choice }
    data class Note(val kind: Kind, val text: String, val red: Boolean, val unread: Boolean, internal val stamp: String,
                    /** What a kept one opens: a Jellyfin id, or [Find] when only its name is known. */
                    val open: String? = null, val poster: String? = null, val at: Long = 0,
                    /** Every stamp it stands for (a few episodes, a show's seasons), its own among them. */
                    internal val all: List<String> = listOf(stamp))

    /** A kept one's [Note.open] when the server's id isn't known yet: "@find:tv:Name" or "@find:film:Name". */
    object Find {
        const val PREFIX = "@find:"
        /**
         * Its page by [id] when the server still knows that id, else found by [title] (a season's " · Seasons 1, 2"
         * left off): Seerr's link to a Jellyfin item goes stale whenever Jellyfin renumbers it.
         */
        fun of(tv: Boolean?, title: String, id: String? = null) =
            PREFIX + (when (tv) { true -> "tv:"; false -> "film:"; null -> "any:" }) + (id?.let { "#$it#" } ?: "") + title
        data class Target(val tv: Boolean?, val title: String, val id: String?) {
            /** The name a library search matches: without the seasons. */
            val name get() = title.substringBefore(" \u00b7 ")
        }
        /** What [open] points to, or null when it isn't one of these (a plain Jellyfin id). */
        fun parse(open: String): Target? = open.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.let {
            val tv = when { it.startsWith("tv:") -> true; it.startsWith("film:") -> false; else -> null }
            val rest = it.substringAfter(':')
            if (rest.startsWith("#") && rest.indexOf('#', 1) > 0) Target(tv, rest.substring(rest.indexOf('#', 1) + 1), rest.substring(1, rest.indexOf('#', 1)))
            else Target(tv, rest, null)
        }
        /** The name in a kept note's sentence ("MobLand · Seasons 1, 2 · episodes are in…", "Dune is ready to watch"). */
        fun titleIn(text: String) = text.substringBefore(" \u00b7 ").removeSuffix(" is ready to watch").removeSuffix(" was approved").trim()
    }

    /** Bumped on every read, clear or new one, so the bell shows it at once. */
    var version by mutableIntStateOf(0)
        private set
    /** Bumped when something was seen, read or cleared here, so their other devices are told (see [BellSync.sync]). */
    val toShare = kotlinx.coroutines.flow.MutableStateFlow(0)

    // the kept ones: the newest 40, none older than a month
    private const val KEEP = 40
    private const val KEEP_MS = 30L * 24 * 60 * 60_000

    /**
     * Keeps one for the bell (unread). [stamp] says what it is ("ready:12", "ep:<episode id>"): the same stamp again
     * replaces the old one instead of showing twice, and one already cleared doesn't come back.
     */
    fun keep(prefs: Prefs, owner: String, kind: Kind, stamp: String, text: String, open: String? = null, poster: String? = null,
             all: List<String> = listOf(stamp)) {
        val gone = EpisodeCheck.getList(prefs, goneKey(owner))
        if (stamp in gone) return
        // cleared on another of their devices: never here either; read there: not new here
        val seen = BellSync.state(prefs, owner, all)
        if (seen == BellSync.Seen.Cleared) return
        val now = nowMs()
        val list = kept(prefs, owner).filterNot { it.stamp == stamp } + Note(kind, text, false, seen != BellSync.Seen.Read, stamp, open, poster, now, all)
        save(prefs, owner, list)
        version++
    }

    /** What there is to show now: the kept ones newest first, then ([waiting] requests, the [health] light) for admins. */
    fun notes(prefs: Prefs, owner: String, waiting: Int, health: HealthLight.Light?): List<Note> {
        val live = buildList {
            if (waiting > 0) add(Note(Kind.Requests, if (waiting == 1) "1 request waiting" else "$waiting requests waiting", false, true, waiting.toString()))
            else forget(prefs, owner, Kind.Requests)
            val sentence = health?.sentence
            if (health != null && health.level != HealthLight.Level.Green && sentence != null)
                add(Note(Kind.Health, sentence, health.level == HealthLight.Level.Red, true, sentence))
            else forget(prefs, owner, Kind.Health)
        }.filterNot { covered(it, prefs.getString(key(owner, it.kind, "cleared"), null)) }
            .map { it.copy(unread = !covered(it, prefs.getString(key(owner, it.kind, "read"), null))) }
        return live + kept(prefs, owner).sortedByDescending { it.at }
    }

    fun read(prefs: Prefs, owner: String, n: Note) {
        if (n.kind.isKept) return seen(prefs, owner, n.all, BellSync.Seen.Read)
        prefs.putString(key(owner, n.kind, "read"), n.stamp)
        version++
    }

    /** A kept one ([stamp]) was opened from its card: read in the bell too. */
    fun readKept(prefs: Prefs, owner: String, stamp: String) =
        seen(prefs, owner, kept(prefs, owner).firstOrNull { it.stamp == stamp }?.all ?: listOf(stamp), BellSync.Seen.Read)

    /** [stamps] were said, read or cleared here ([how]): so on all their devices. */
    fun seen(prefs: Prefs, owner: String, stamps: List<String>, how: BellSync.Seen) {
        if (stamps.isEmpty()) return
        BellSync.mark(prefs, owner, stamps, how)
        follow(prefs, owner)
        toShare.value++
    }

    /** What [prefix] starts is dealt with: gone from the bell, on all their devices. */
    fun settle(prefs: Prefs, owner: String, prefix: String) =
        seen(prefs, owner, kept(prefs, owner).filter { it.stamp.startsWith(prefix) }.flatMap { it.all }, BellSync.Seen.Cleared)

    /** The kept ones as [BellSync] has them now: cleared ones go, read ones aren't new any more. */
    internal fun follow(prefs: Prefs, owner: String) {
        val now = kept(prefs, owner)
        val then = now.mapNotNull { n -> when (BellSync.state(prefs, owner, n.all)) {
            BellSync.Seen.Cleared -> null
            BellSync.Seen.Read -> if (n.unread) n.copy(unread = false) else n
            else -> n
        } }
        if (then != now) save(prefs, owner, then)
        version++
    }

    /** What this device had already read or cleared before its devices shared it. */
    internal fun already(prefs: Prefs, owner: String): Map<String, BellSync.Seen> =
        EpisodeCheck.getList(prefs, goneKey(owner)).associateWith { BellSync.Seen.Cleared } +
            kept(prefs, owner).filter { !it.unread }.flatMap { n -> n.all.map { it to BellSync.Seen.Read } }

    fun clear(prefs: Prefs, owner: String, n: Note) {
        if (n.kind.isKept) {
            save(prefs, owner, kept(prefs, owner).filterNot { it.stamp == n.stamp })
            // a cleared one isn't kept again when the same thing is said once more (the phone, then the app)
            EpisodeCheck.putList(prefs, goneKey(owner), (EpisodeCheck.getList(prefs, goneKey(owner)) + n.stamp).distinct().takeLast(200))
            seen(prefs, owner, n.all, BellSync.Seen.Cleared)
        } else { prefs.putString(key(owner, n.kind, "cleared"), n.stamp); prefs.putString(key(owner, n.kind, "read"), n.stamp) }
        version++
    }

    private val Kind.isKept get() = this == Kind.Ready || this == Kind.Approved || this == Kind.Episodes || this == Kind.Report || this == Kind.Choice

    private fun kept(prefs: Prefs, owner: String): List<Note> {
        val raw = prefs.getString(keptKey(owner), null) ?: return emptyList()
        val since = nowMs() - KEEP_MS
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val kind = runCatching { Kind.valueOf(o.optString("kind")) }.getOrNull() ?: return@mapNotNull null
                Note(kind, o.optString("text"), false, o.optBoolean("unread", true), o.optString("stamp"),
                    o.optString("open").ifBlank { null }, o.optString("poster").ifBlank { null }, o.optLong("at"),
                    o.optString("all").split('|').filter { it.isNotBlank() }.ifEmpty { listOf(o.optString("stamp")) })
            }.filter { it.at >= since }
        }.getOrDefault(emptyList())
    }

    private fun save(prefs: Prefs, owner: String, list: List<Note>) {
        val a = JSONArray()
        list.sortedBy { it.at }.takeLast(KEEP).forEach { n ->
            a.put(JSONObject().put("kind", n.kind.name).put("text", n.text).put("unread", n.unread).put("stamp", n.stamp)
                .put("open", n.open ?: "").put("poster", n.poster ?: "").put("at", n.at)
                .put("all", if (n.all.size > 1) n.all.joinToString("|") else ""))
        }
        prefs.putString(keptKey(owner), a.toString())
    }

    /** Requests count as seen up to as many as were waiting then; anything else only when it's the very same. */
    private fun covered(n: Note, seen: String?): Boolean = seen != null &&
        if (n.kind == Kind.Requests) (seen.toIntOrNull() ?: 0) >= n.stamp.toInt() else seen == n.stamp

    /** Nothing waiting or wrong any more: the next one is new again. */
    private fun forget(prefs: Prefs, owner: String, kind: Kind) {
        for (what in listOf("read", "cleared")) if (prefs.getString(key(owner, kind, what), null) != null) prefs.putString(key(owner, kind, what), null)
    }

    private fun key(owner: String, kind: Kind, what: String) = "$owner|${kind.name}|$what"
    private fun keptKey(owner: String) = "$owner|kept"
    private fun goneKey(owner: String) = "$owner|kept-gone"

    /** Who a server's bell is for: "<server id>|<user id>". */
    fun owner(serverId: String, userId: String) = "$serverId|$userId"

    /** A request ready or approved, kept for the bell (said as the card or notification said it). */
    fun keepRequest(prefs: Prefs, owner: String, r: FilmRequest, ready: Boolean, stuck: Boolean = false, notOut: Boolean = false) {
        val name = r.title.ifBlank { "Your request" }
        if (stuck) {
            keep(prefs, owner, Kind.Approved, "stuck:" + r.id, if (notOut) "$name isn't out to watch at home yet · it comes by itself"
                else "$name couldn't be found yet · Sykino keeps looking", Find.of(r.tv, name, r.jellyfinId), r.poster)
            return
        }
        val text = when {
            !ready -> "$name was approved · downloading"
            r.tv && r.wanted == Wanted.Some -> "$name · episodes are in, more as they air"
            else -> "$name is ready to watch"
        }
        val what = if (ready) "ready:" else "yes:"
        keep(prefs, owner, if (ready) Kind.Ready else Kind.Approved, what + r.id, text,
            Find.of(r.tv, name, r.jellyfinId), r.poster, r.ids.map { what + it })
    }
}

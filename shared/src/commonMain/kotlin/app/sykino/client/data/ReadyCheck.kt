// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.time.*
import app.sykino.sys.ConcurrentSet
import app.sykino.sys.nowMs
import app.sykino.client.Prefs

/**
 * Which of this person's own requests were approved, or became ready to watch, since they were last told, so it
 * can be said: a card while the app is open, and on phones a notification from [app.sykino.client.ReadyJob] even
 * when it's closed. Each [channel] ("app", "phone") keeps what it told in [prefs], so neither says a thing twice
 * and the app still shows its card for something the phone already announced.
 */
class ReadyCheck(private val prefs: Prefs, private val serverId: String, private val userId: String, channel: String = "app") {
    /**
     * [fresh]: ready since last told; [approved]: said yes to by someone else and on its way, not told yet (both
     * with titles and posters filled in); [waiting]: some request of theirs isn't ready yet.
     */
    class Look(val fresh: List<FilmRequest>, val waiting: Boolean, val approved: List<FilmRequest> = emptyList(),
               /** All their requests as Seerr has them now; [asking]: one still waits for a yes. */
               val mine: List<FilmRequest> = emptyList(), val asking: Boolean = false,
               /**
                * Said yes to, but nothing could be fetched: no source has a copy yet, or it isn't out to watch at home
                * yet (ids in [notOut]). Told once; Sykino keeps looking, and the ready notice still comes if it turns up.
                */
               val stuck: List<FilmRequest> = emptyList(), val notOut: Set<Int> = emptySet()) {
        /** Only what none of this person's devices has told them yet ([BellSync]): what a card or notification is for. */
        fun unsaid(prefs: Prefs, owner: String): Look {
            fun List<FilmRequest>.new(what: String) = filter { BellSync.state(prefs, owner, listOf(what + it.id)) == null }
            return Look(fresh.new("ready:"), waiting, approved.new("yes:"), mine, asking, stuck.new("stuck:"), notOut)
        }
    }

    // the app keeps the keys it always had
    private val pre = if (channel == "app") "" else "$channel-"
    private val seenKey = "${pre}seen:$serverId:$userId"
    private val startedKey = "${pre}started:$serverId:$userId"
    private val yesKey = "${pre}yes:$serverId:$userId"
    private val askedKey = "${pre}asked:$serverId:$userId"
    private val stuckKey = "${pre}stuck:$serverId:$userId"
    /** "id=millis": when each said-yes request was first seen with nothing downloading. */
    private val idleKey = "${pre}idle:$serverId:$userId"
    private val stuckAtKey = "${pre}stuck-at:$serverId:$userId"
    private val hold = NameHold(prefs, "${pre}unnamed:$serverId:$userId")
    private var me: Int? = null

    /** Ready ones the lists already loaded again for (once each, not on every look until they're told). */
    private val reloadedFor = ConcurrentSet<Int>()

    /** Null when there's no Seerr to ask ([seerr] null: no way in yet), or it didn't answer. [known]: titles already looked up. */
    /** [muted]: the ones they said not to be told about ([readyKey]s): marked told without a word. */
    /** [onServer]: names and posters from the Jellyfin server when Seerr can't reach TMDB. */
    suspend fun look(seerr: SeerrClient?, known: MutableMap<String, Findable> = mutableMapOf(), muted: Set<String> = emptySet(),
                     onServer: NameFromServer? = null): Look? {
        if (seerr == null) return null
        val id = me ?: runCatching { seerr.me() }.getOrNull()?.id?.also { me = it } ?: return null
        val mine = runCatching { seerr.requests("all", take = 50, by = id) }.getOrNull() ?: return null
        // an approved (or finished) request whose film or show is now on the server: a film whole, a show from its
        // first episodes on. Seerr calls a show that's still airing "partly there" until its last episode is in (it
        // counts the ones TMDB lists ahead), which would leave it never ready and looked for every hour; its new
        // episodes are told one by one by EpisodeCheck instead
        fun inNow(r: FilmRequest) = r.wanted == Wanted.Here || (r.tv && r.wanted == Wanted.Some)
        val ready = mine.filter { (it.state == 2 || it.state == 5) && inNow(it) }
        val waiting = mine.any { it.state in 1..2 && !inNow(it) && it.wanted != Wanted.Blocked }
        // the shows they asked for that are on the server: their new episodes are said from now on
        EpisodeCheck(prefs, serverId, userId).asked(mine.filter { it.tv && it.jellyfinId != null && inNow(it) }.mapNotNull { it.jellyfinId })
        // and the films: a new film in the same series is said to them, and the one they asked for only by its request
        EpisodeCheck(prefs, serverId, userId).askedFilms(mine.filter { !it.tv && it.wanted == Wanted.Here }.mapNotNull { it.jellyfinId },
            mine.filter { !it.tv }.map { it.tmdbId })
        // asked and waiting for a yes: remembered, so the yes can be told even when Seerr doesn't say who gave it
        val asked = prefs.getStringSet(askedKey) + mine.filter { it.state == 1 }.map { it.id.toString() }
        prefs.putStringSet(askedKey, keepNewest(asked))
        val yes = mine.filter { it.state == 2 && !inNow(it) && (it.byOther || it.id.toString() in asked) }
        // the very first look only learns what is already there, so turning this on never floods them
        if (!prefs.getBoolean(startedKey, false)) {
            prefs.putStringSet(seenKey, ready.map { it.id.toString() }.toSet())
            prefs.putStringSet(yesKey, yes.map { it.id.toString() }.toSet())
            prefs.putBoolean(startedKey, true)
            return Look(emptyList(), waiting, mine = mine, asking = mine.any { it.state == 1 })
        }
        val told = prefs.getStringSet(seenKey)
        val toldYes = prefs.getStringSet(yesKey)
        // turned off on its page: not told while it's off (turned back on, it's told then)
        val fresh = ready.filter { it.id.toString() !in told && readyKey(it.tv, it.tmdbId) !in muted }
        // a film or show just came in: every list here shows it now, not on the next pull
        if (fresh.any { reloadedFor.add(it.id) }) LibraryChanged.changedOnServer()
        val approved = yes.filter { it.id.toString() !in toldYes && readyKey(it.tv, it.tmdbId) !in muted }
        val (stuck, notOut) = runCatching { stuck(seerr, mine.filter { it.state == 2 && !inNow(it) && it.wanted != Wanted.Blocked }, muted) }
            .getOrDefault(emptyList<FilmRequest>() to emptySet())
        val f = if (fresh.isEmpty()) fresh else seerr.named(fresh, known, onServer)
        val a = if (approved.isEmpty()) approved else seerr.named(approved, known, onServer)
        val s = if (stuck.isEmpty()) stuck else seerr.named(stuck, known, onServer)
        // one whose name couldn't be found waits for a later look instead of being said with a stand-in
        val sayNow = hold.sayNow(f + a + s)
        return Look(f.filter { it in sayNow }, waiting, a.filter { it in sayNow }, mine, mine.any { it.state == 1 },
            s.filter { it in sayNow }, notOut)
    }

    /**
     * Of [yes] (said yes to, not here yet): those nothing could be fetched for, not told yet. One counts once Seerr has
     * shown nothing downloading for it on looks at least a quarter of an hour apart, two hours or more after the yes
     * (a copy found starts within minutes). Looked at every quarter of an hour at most, however many wait, so a pile
     * of them costs little.
     */
    private suspend fun stuck(seerr: SeerrClient, yes: List<FilmRequest>, muted: Set<String>): Pair<List<FilmRequest>, Set<Int>> {
        val now = nowMs()
        val idle = prefs.getStringSet(idleKey).mapNotNull { e -> e.split('=').takeIf { it.size == 2 }?.let { (id, t) -> t.toLongOrNull()?.let { id to it } } }.toMap()
        val waiting = yes.map { it.id.toString() }.toSet()
        // gone from the list (here now, said no to, deleted): forgotten
        if (idle.keys.any { it !in waiting }) prefs.putStringSet(idleKey, idle.filterKeys { it in waiting }.map { (k, v) -> "$k=$v" }.toSet())
        if (now - (prefs.getString(stuckAtKey, null)?.toLongOrNull() ?: 0L) < 15 * 60_000L) return emptyList<FilmRequest>() to emptySet()
        prefs.putString(stuckAtKey, now.toString())
        val told = prefs.getStringSet(stuckKey)
        val marks = idle.filterKeys { it in waiting }.toMutableMap()
        val out = mutableListOf<FilmRequest>(); val notOut = mutableSetOf<Int>()
        for (r in yes.filter { it.id.toString() !in told }.take(25)) {
            val st = runCatching { seerr.standing(r.tmdbId, r.tv) }.getOrNull() ?: continue
            if (st.progress != null || st.wanted == Wanted.Here) { marks.remove(r.id.toString()); continue }
            val since = marks.getOrPut(r.id.toString()) { now }
            val askedLongAgo = (st.since ?: r.at)?.let { now - it.toEpochMilli() >= 2 * 3600_000L } ?: false
            if (now - since < 15 * 60_000L || !askedLongAgo) continue
            // turned off on its page: marked as told without a word
            if (readyKey(r.tv, r.tmdbId) in muted) { told(listOf(r), stuck = true); continue }
            out += r
            if (seerr.notOutYet(r.tmdbId, r.tv) != null) notOut += r.id
        }
        prefs.putStringSet(idleKey, marks.map { (k, v) -> "$k=$v" }.toSet())
        return out to notOut
    }

    /** These have been told, whether as a card or a notification: ready ones, and approved ones ([approved]). */
    fun told(list: List<FilmRequest>, approved: Boolean = false, stuck: Boolean = false) {
        if (list.isEmpty()) return
        val key = if (stuck) stuckKey else if (approved) yesKey else seenKey
        prefs.putStringSet(key, keepNewest(prefs.getStringSet(key) + list.map { it.id.toString() }))
    }

    // only the newest few hundred are kept
    private fun keepNewest(all: Set<String>) = if (all.size <= 300) all else all.sortedByDescending { it.toIntOrNull() ?: 0 }.take(300).toSet()

    companion object {
        /**
         * Counts what was asked for from this app: the app looks again at once instead of at its next turn (up to ten
         * minutes away), so a film that downloads in a minute is told as it comes in.
         */
        val asked = kotlinx.coroutines.flow.MutableStateFlow(0)
        /**
         * One per film or show, for saying it: a show's requests (each season asked for on its own is a request of
         * its own) fold into the first, named with their seasons, "Lupin · Season 1", "Lupin · Seasons 1, 2".
         */
        fun together(list: List<FilmRequest>): List<FilmRequest> = list.groupBy { it.tv to it.tmdbId }.values.map { same ->
            val first = same.first()
            if (!first.tv) return@map first
            // no seasons named: the whole show was asked for
            val seasons = if (same.any { it.seasons.isEmpty() }) emptyList() else same.flatMap { it.seasons }.distinct().sorted()
            val name = first.title.ifBlank { "Your request" }
            first.copy(seasons = seasons).also {
                it.ids = same.map { r -> r.id }
                it.poster = first.poster
                it.unnamed = first.unnamed
                it.title = when (seasons.size) {
                    0 -> name
                    1 -> "$name \u00b7 Season ${seasons[0]}"
                    else -> "$name \u00b7 Seasons ${seasons.joinToString(", ")}"
                }
            }
        }

        /** What's said about a request nothing could be fetched for ([Look.stuck]); Sykino keeps looking either way. */
        fun stuckLine(notOut: Boolean) =
            if (notOut) "Not out to watch at home yet. It comes by itself once it is." else "Couldn't be found yet. Sykino keeps looking and tells you when it's here."

        /** "Dune is ready to watch", "Dune and Alien are ready to watch", "4 films are ready to watch". */
        fun sentence(list: List<FilmRequest>): String {
            val names = list.map { it.title.ifBlank { "Your request" } }
            return when {
                names.size == 1 -> "${names[0]} is ready to watch"
                names.size == 2 -> "${names[0]} and ${names[1]} are ready to watch"
                else -> "${names.size} of your requests are ready to watch"
            }
        }
    }
}

/**
 * Requests whose name couldn't be found ([FilmRequest.unnamed]: Seerr lost TMDB for a moment and the server doesn't
 * have them yet) aren't announced with a stand-in: they wait for a later look, which finds the name. Only one still
 * nameless after six hours is said anyway, as "A film" or "A show", so nothing is held back for good. [key] keeps
 * when each was first held.
 */
internal class NameHold(private val prefs: Prefs, private val key: String) {
    fun sayNow(list: List<FilmRequest>): Set<FilmRequest> {
        val now = nowMs()
        val held = prefs.getStringSet(key).mapNotNull { e -> e.split('=').takeIf { it.size == 2 }?.let { (id, t) -> t.toLongOrNull()?.let { id to it } } }.toMap()
        val keep = mutableMapOf<String, Long>()
        val out = list.filterTo(mutableSetOf()) { r ->
            if (!r.unnamed) return@filterTo true
            val since = held[r.id.toString()] ?: now
            keep[r.id.toString()] = since
            now - since >= 6 * 3600_000L
        }
        if (keep.keys != held.keys) prefs.putStringSet(key, keep.map { (k, v) -> "$k=$v" }.toSet())
        return out
    }
}

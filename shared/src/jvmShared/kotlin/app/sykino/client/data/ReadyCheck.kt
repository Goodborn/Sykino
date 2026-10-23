// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.client.Prefs

/**
 * Which of this person's own requests have become ready to watch since they were last told, so the app can say
 * so (a message while it's open; on phones a notification from [app.sykino.client.ReadyJob] even when it's closed).
 * What was already told is kept in [prefs], so the app and the phone's background check never say it twice.
 */
class ReadyCheck(private val prefs: Prefs, serverId: String, userId: String) {
    /** [fresh]: ready since last told (titles and posters filled in); [waiting]: some request of theirs isn't ready yet. */
    class Look(val fresh: List<FilmRequest>, val waiting: Boolean)

    private val seenKey = "seen:$serverId:$userId"
    private val startedKey = "started:$serverId:$userId"
    private var me: Int? = null

    /** Null when there's no Seerr to ask ([seerr] null: no way in yet), or it didn't answer. [known]: titles already looked up. */
    suspend fun look(seerr: SeerrClient?, known: MutableMap<String, Findable> = mutableMapOf()): Look? {
        if (seerr == null) return null
        val id = me ?: runCatching { seerr.me() }.getOrNull()?.id?.also { me = it } ?: return null
        val mine = runCatching { seerr.requests("all", take = 50, by = id) }.getOrNull() ?: return null
        // an approved (or finished) request whose film or show is now fully on the server
        val ready = mine.filter { (it.state == 2 || it.state == 5) && it.wanted == Wanted.Here }
        val waiting = mine.any { it.state in 1..2 && it.wanted != Wanted.Here && it.wanted != Wanted.Blocked }
        // the very first look only learns what is already there, so turning this on never floods them
        if (!prefs.getBoolean(startedKey, false)) {
            prefs.putStringSet(seenKey, ready.map { it.id.toString() }.toSet())
            prefs.putBoolean(startedKey, true)
            return Look(emptyList(), waiting)
        }
        val told = prefs.getStringSet(seenKey)
        val fresh = ready.filter { it.id.toString() !in told }
        return Look(if (fresh.isEmpty()) fresh else seerr.named(fresh, known), waiting)
    }

    /** These have been told, whether as a message or a notification. */
    fun told(list: List<FilmRequest>) {
        if (list.isEmpty()) return
        val all = prefs.getStringSet(seenKey) + list.map { it.id.toString() }
        // only the newest few hundred are kept
        prefs.putStringSet(seenKey, if (all.size <= 300) all else all.sortedByDescending { it.toIntOrNull() ?: 0 }.take(300).toSet())
    }

    companion object {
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

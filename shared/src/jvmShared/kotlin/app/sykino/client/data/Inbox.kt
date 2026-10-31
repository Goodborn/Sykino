// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.sykino.client.Prefs

/**
 * The top bar's bell: what an admin should know (requests waiting for a yes, something wrong with the automation), each
 * one read or cleared on this device, per server and profile. A cleared one comes back only when there's something new:
 * more requests waiting than when it was cleared, or a different thing wrong.
 */
object Inbox {
    enum class Kind { Requests, Health }
    data class Note(val kind: Kind, val text: String, val red: Boolean, val unread: Boolean, internal val stamp: String)

    /** Bumped on every read or clear, so the bell shows it at once. */
    var version by mutableIntStateOf(0)
        private set

    /** What there is to show now ([waiting] requests, the [health] light), without the cleared ones. */
    fun notes(prefs: Prefs, owner: String, waiting: Int, health: HealthLight.Light?): List<Note> {
        val all = buildList {
            if (waiting > 0) add(Note(Kind.Requests, if (waiting == 1) "1 request waiting" else "$waiting requests waiting", false, true, waiting.toString()))
            else forget(prefs, owner, Kind.Requests)
            val sentence = health?.sentence
            if (health != null && health.level != HealthLight.Level.Green && sentence != null)
                add(Note(Kind.Health, sentence, health.level == HealthLight.Level.Red, true, sentence))
            else forget(prefs, owner, Kind.Health)
        }
        return all.filterNot { covered(it, prefs.getString(key(owner, it.kind, "cleared"), null)) }
            .map { it.copy(unread = !covered(it, prefs.getString(key(owner, it.kind, "read"), null))) }
    }

    fun read(prefs: Prefs, owner: String, n: Note) { prefs.putString(key(owner, n.kind, "read"), n.stamp); version++ }
    fun clear(prefs: Prefs, owner: String, n: Note) {
        prefs.putString(key(owner, n.kind, "cleared"), n.stamp); prefs.putString(key(owner, n.kind, "read"), n.stamp); version++
    }

    /** Requests count as seen up to as many as were waiting then; anything else only when it's the very same. */
    private fun covered(n: Note, seen: String?): Boolean = seen != null &&
        if (n.kind == Kind.Requests) (seen.toIntOrNull() ?: 0) >= n.stamp.toInt() else seen == n.stamp

    /** Nothing waiting or wrong any more: the next one is new again. */
    private fun forget(prefs: Prefs, owner: String, kind: Kind) {
        for (what in listOf("read", "cleared")) if (prefs.getString(key(owner, kind, what), null) != null) prefs.putString(key(owner, kind, what), null)
    }

    private fun key(owner: String, kind: Kind, what: String) = "$owner|${kind.name}|$what"
}

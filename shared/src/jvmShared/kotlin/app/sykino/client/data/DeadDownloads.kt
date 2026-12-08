// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.nowMs
import app.sykino.client.Prefs
import app.sykino.json.JSONObject

/**
 * Downloads that died, looked after from an admin's app (and an admin's phone in the background): a film or episode
 * Radarr or Sonarr asked for that hasn't moved for [STILL_MINUTES], or that its download program says failed for
 * [FAILED_MINUTES], is dropped, that copy blocklisted, and Radarr or Sonarr look for a different one at once. When
 * there's none yet the film or episode stays wanted, so it comes in once a copy turns up.
 *
 * Time only counts while the internet is known to work (something else downloaded, the VPN is connected, or
 * Prowlarr's sources answer), so a night with the internet or the VPN down never throws good downloads away.
 * Paused ones (by the owner, or for room by [DiskGuard]), ones waiting for their turn, and finished ones waiting to be
 * moved into the library are never touched. At most [MOST] in one look. Each device keeps its own count.
 */
class DeadDownloads(private val prefs: Prefs, serverId: String) {
    private val marksKey = "dead-marks:$serverId"
    private val lastKey = "dead-last:$serverId"

    /** One download's count: the bytes it had [left] when last seen moving, and the minutes it's been still since. */
    private data class Mark(val left: Long, val still: Long, val failed: Long)

    /** One look. Returns the titles dropped for another copy (empty most of the time). */
    suspend fun look(board: Board): List<String> {
        val now = nowMs() / 60_000
        val last = prefs.getString(lastKey, null)?.toLongOrNull() ?: now
        // a phone that slept counts at most half an hour for one look: it didn't see what happened meanwhile
        val passed = (now - last).coerceIn(0, 30)
        prefs.putString(lastKey, now.toString())

        val marks = read()
        val all = board.downloads()
        // only what Radarr or Sonarr say is downloading and the download program itself shows (so it answers, and a
        // copy held back on purpose, not sent to a program yet, is left alone)
        val watched = all.filter { it.queue?.state.equals("downloading", true) && it.queue?.downloadId != null && it.transfer != null }
            .distinctBy { "${it.queue!!.service}/${it.queue.downloadId!!.lowercase()}" }
        fun key(d: Fetching) = d.queue!!.let { q -> "${q.service}/${q.downloadId!!.lowercase()}" }
        if (watched.isEmpty()) { prefs.putString(marksKey, null); return emptyList() }

        // the internet works when anything moved, else when the VPN or Prowlarr says so
        val moved = all.any { it.speed > 0 } || watched.any { d -> marks[key(d)]?.let { d.queue!!.left < it.left } == true }
        val online = moved || board.online() == true

        val next = mutableMapOf<String, Mark>()
        val dead = mutableListOf<Fetching>()
        for (d in watched) {
            val k = key(d); val q = d.queue!!
            val was = marks[k]
            val state = d.transfer?.state
            next[k] = when {
                // first seen, it moved, or it's not meant to be downloading right now: its count starts again
                was == null || q.left < was.left || state == TransferState.Paused || state == TransferState.Waiting
                    || state == TransferState.Checking -> Mark(q.left, 0, 0)
                state == TransferState.Failed -> was.copy(failed = was.failed + passed)
                online -> was.copy(still = was.still + passed, failed = 0)
                else -> was
            }.also { if (it.still >= STILL_MINUTES || it.failed >= FAILED_MINUTES) dead += d }
        }

        val dropped = mutableListOf<String>()
        for (d in dead.take(MOST)) {
            val q = d.queue!!
            // a season pack is one download for many episodes: every one of its entries goes together
            val ids = all.mapNotNull { it.queue }.filter { it.service == q.service && it.downloadId.equals(q.downloadId, true) }
                .map { it.id }.ifEmpty { listOf(q.id) }.distinct()
            if (runCatching { board.dropDead(d, ids) }.isSuccess) {
                next.remove(key(d))
                dropped += listOfNotNull(q.title, q.detail?.substringBefore(" · ")).joinToString(" ")
            }
        }
        write(next)
        return dropped
    }

    private fun read(): Map<String, Mark> = runCatching {
        val o = JSONObject(prefs.getString(marksKey, null) ?: return emptyMap())
        o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { Mark(it.getLong(0), it.getLong(1), it.optLong(2)) } }
    }.getOrDefault(emptyMap())

    private fun write(marks: Map<String, Mark>) {
        val o = JSONObject()
        marks.forEach { (k, m) -> o.put(k, app.sykino.json.JSONArray(listOf(m.left, m.still, m.failed))) }
        prefs.putString(marksKey, o.toString())
    }

    companion object {
        /** No bytes for six hours while the internet works: no one is sharing that copy any more. */
        const val STILL_MINUTES = 6 * 60L
        /** The download program said it failed, and it stayed that way for half an hour. */
        const val FAILED_MINUTES = 30L
        /** Never more than this many dropped in one look. */
        const val MOST = 5
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.client.Prefs
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import app.sykino.sys.nowMs

/**
 * Films that can't come in the usual quality: nothing was found in it, or nobody is sharing the copy that was. Every
 * source is asked for it in any quality, and when there's something, the admins are told ("Yes Man quality choice") and
 * pick one. Asked once per film (and once more for each copy that dies); with nothing anywhere, again the next day.
 */
class QualityChoice(private val prefs: Prefs, serverId: String) {
    data class Choice(val tmdbId: Int, val title: String, val poster: String?, val count: Int, val stamp: String) {
        val heading get() = "$title quality choice"
        val line get() = if (count == 1) "1 copy found. Choose whether to get it." else "$count copies found. Choose which one to get."
        /** What a tap opens: its page, with the copies to choose from. */
        val open get() = app.sykino.client.ui.Arrivals.choose(tmdbId, title)
    }

    private val lookKey = "choice-look:$serverId"
    private val stillKey = "choice-still:$serverId"
    private val doneKey = "choice-done:$serverId"
    private val triedKey = "choice-tried:$serverId"

    private fun read(key: String): JSONObject = runCatching { JSONObject(prefs.getString(key, null) ?: "{}") }.getOrDefault(JSONObject())

    /** One look: the films there's now something to choose for. Not again within five minutes. */
    suspend fun look(board: Board): List<Choice> {
        val now = nowMs()
        if (now - (prefs.getString(lookKey, null)?.toLongOrNull() ?: 0L) < 290_000L) return emptyList()
        prefs.putString(lookKey, now.toString())
        val all = board.downloads()
        // films whose download hasn't moved for a while with nobody to get it from, while the internet works
        val still = all.filter { it.queue?.service == Service.Radarr && it.queue.tmdbId != null && it.queue.downloadId != null && it.transfer?.state == TransferState.Stuck }
        val online = still.isEmpty() || all.any { it.speed > 0 } || board.online() != false
        val was = read(stillKey); val next = JSONObject()
        val dead = still.filter { d ->
            val id = d.queue!!.downloadId!!.lowercase()
            val before = was.optJSONArray(id)
            val since = if (before == null || !online || d.queue.left < before.getLong(0)) now else before.getLong(1)
            next.put(id, JSONArray(listOf(d.queue.left, since)))
            now - since >= STILL_MS
        }
        prefs.putString(stillKey, next.toString())
        val wanting = dead.map { d -> Choice(d.queue!!.tmdbId!!, d.title, d.poster, 0, "$PREFIX${d.queue.tmdbId}:${d.queue.downloadId!!.lowercase().take(12)}") } +
            board.unfound().map { (id, title, poster) -> Choice(id, title, poster, 0, "$PREFIX$id:none") }
        val done = EpisodeCheck.getList(prefs, doneKey)
        val tried = read(triedKey)
        val out = mutableListOf<Choice>()
        // (asking every source takes a while: a few films at a time)
        for (c in wanting.filter { it.stamp !in done && now - tried.optLong(it.stamp) >= AGAIN_MS }.take(2)) {
            val found = runCatching { board.copies(c.tmdbId, tv = false) }.getOrNull() ?: continue
            tried.put(c.stamp, now)
            val good = found.count { !it.cinema }
            if (good > 0) out += c.copy(count = good)
        }
        val fresh = JSONObject()
        tried.keys().asSequence().toList().filter { now - tried.optLong(it) < AGAIN_MS }.forEach { fresh.put(it, tried.optLong(it)) }
        prefs.putString(triedKey, fresh.toString())
        if (out.isNotEmpty()) EpisodeCheck.putList(prefs, doneKey, (done + out.map { it.stamp }).takeLast(300))
        return out
    }

    companion object {
        const val PREFIX = "choice:"
        /** Nobody to get it from for this long. */
        private const val STILL_MS = 15 * 60_000L
        private const val AGAIN_MS = 20 * 60 * 60_000L

        /** One look on an admin's device: new ones are kept in the bell ([inbox]); those none of their devices said yet are returned, to say. */
        suspend fun fresh(api: Jellyfin, ready: Prefs, inbox: Prefs): List<Choice> {
            if (!api.session.isAdmin) return emptyList()
            val board = Board(api.automationKeys() ?: return emptyList())
            val found = QualityChoice(ready, api.session.serverId).look(board)
            if (found.isEmpty()) return found
            val owner = Inbox.owner(api.session.serverId, api.session.userId)
            BellSync.sync(api, inbox, owner)
            found.forEach { c -> Inbox.keep(inbox, owner, Inbox.Kind.Choice, c.stamp,
                if (c.count == 1) "${c.title} quality choice \u00b7 1 copy found" else "${c.title} quality choice \u00b7 ${c.count} copies found", c.open, c.poster) }
            return found.filter { BellSync.state(inbox, owner, listOf(it.stamp)) == null }
        }

        /** A copy of film [tmdbId] was chosen: nothing left to choose, on any of their devices. */
        fun chosen(inbox: Prefs, owner: String, tmdbId: Int) = Inbox.settle(inbox, owner, "$PREFIX$tmdbId:")
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.client.Prefs

/**
 * Requests waiting for an admin's yes that the admin wasn't told of yet: a notification with Yes and No on a phone
 * (from [app.sykino.client.RequestAlerts], also with Sykino closed) or the PC, a card in the app otherwise. Each
 * [channel] ("app", "phone") keeps what it told in [prefs], so nothing is said twice.
 */
class AskCheck(private val prefs: Prefs, serverId: String, userId: String, channel: String = "app") {
    private val toldKey = "$channel-asks:$serverId:$userId"
    private val startedKey = "$channel-asks-started:$serverId:$userId"
    private val hold = NameHold(prefs, "$channel-asks-unnamed:$serverId:$userId")

    /**
     * New requests waiting for a yes, with their names and posters; null when this person isn't an admin, there's no
     * automation, or Seerr didn't answer. The very first look only learns what's waiting already, so nothing floods in.
     */
    suspend fun fresh(api: Jellyfin): List<FilmRequest>? {
        if (!api.session.isAdmin) return null
        val seerr = Board(api.automationKeys() ?: return null).seerr ?: return null
        val waiting = runCatching { seerr.requests("pending") }.getOrNull() ?: return null
        if (!prefs.getBoolean(startedKey, false)) {
            told(waiting)
            prefs.putBoolean(startedKey, true)
            return emptyList()
        }
        val told = prefs.getStringSet(toldKey)
        val fresh = waiting.filter { it.id.toString() !in told }
        if (fresh.isEmpty()) return fresh
        // not on the server yet, so only Seerr can name them; nameless ones wait for a later look
        val named = runCatching { seerr.named(fresh, mutableMapOf()) }.getOrNull() ?: return emptyList()
        return hold.sayNow(named).let { now -> named.filter { it in now } }
    }

    fun told(list: List<FilmRequest>) {
        if (list.isEmpty()) return
        val all = prefs.getStringSet(toldKey) + list.map { it.id.toString() }
        prefs.putStringSet(toldKey, if (all.size <= 300) all else all.sortedByDescending { it.toIntOrNull() ?: 0 }.take(300).toSet())
    }
}

/**
 * Yes or no to request [id], as the admin: a yes sends it to its usual folder (the one Seerr gave it, else one Radarr or
 * Sonarr has), as Server admin → Automation does. Null when it went through, else what went wrong in a few words.
 */
suspend fun Jellyfin.answerRequest(id: Int, yes: Boolean): String? = runCatching {
    val board = Board(automationKeys(everything = true) ?: error("automation isn't set up"))
    val seerr = board.seerr ?: error("Seerr isn't connected")
    if (!yes) { seerr.decline(id); return@runCatching }
    val r = seerr.requests("pending").firstOrNull { it.id == id } ?: return@runCatching   // answered already
    val place = defaultPlace(r, board.places(this, r.tv))
    // never said yes to when it wouldn't fit (with room to spare): the Requests page says so, and checks again
    val room = SpaceNeed.check(board, seerr.more(r.tmdbId, r.tv), r.tv, r.seasons, board.quality()?.first, place, r.rootFolder)
    if (room != null && !room.fits) error("not enough room. ${room.words()} Free up space, then say yes on the Requests page")
    place?.let { board.keep(it, r.tv); seerr.placeIn(r.id, it.arrPath) }
    seerr.approve(r.id)
}.exceptionOrNull()?.let { it.message ?: "Seerr didn't answer" }

/** The folder a request goes to unless the owner picks another: the one Seerr gave it, else one Radarr (Sonarr) has, else the first. */
fun defaultPlace(r: FilmRequest, options: List<Place>): Place? {
    fun same(a: String, b: String) = a.trimEnd('/', '\\') == b.trimEnd('/', '\\')
    return options.firstOrNull { p -> r.rootFolder?.let { same(it, p.arrPath) } == true } ?: options.firstOrNull { it.inArr } ?: options.firstOrNull()
}

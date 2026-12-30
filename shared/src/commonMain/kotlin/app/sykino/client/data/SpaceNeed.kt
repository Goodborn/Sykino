// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

/**
 * Whether a film or show fits on the drive it would go to before anyone says yes: its likely size (the download
 * quality × its length; a show: × the episodes asked for) plus [LEEWAY] to spare, so the computer never fills up.
 * Before a copy is picked nobody knows the exact size, so this leans a little high.
 */
object SpaceNeed {
    /** Always kept free on top of what a download needs. */
    const val LEEWAY = 2 * DiskGuard.GB

    /** [need] bytes it likely takes, [free] bytes free where it goes, [where] that folder's name (null: the films' drive). */
    data class Verdict(val need: Long, val free: Long, val where: String?) {
        val fits get() = need + LEEWAY <= free

        /** "It needs about 9 GB (with 2 GB kept spare), and only 6.1 GB is free in Films." */
        fun words(): String = "It needs about ${sizeWords(need)} (with ${sizeWords(LEEWAY)} kept spare), and only ${sizeWords(free.coerceAtLeast(0))} is free " +
            (where?.let { "in $it" } ?: "on the films' drive") + "."
    }

    /** MB a minute a download of quality [q] usually takes, at the top end (no Sykino quality: its 1080p size cap). */
    private fun mbPerMinute(q: Quality?, tv: Boolean): Double = when (q) {
        Quality.Hevc1080 -> if (tv) 30.0 else 42.0
        Quality.Small720 -> if (tv) 25.0 else 33.0
        Quality.Uhd4k -> if (tv) 250.0 else 500.0
        Quality.Full1080, null -> if (tv) 65.0 else 125.0
    }

    /** The bytes [f] likely takes in [q]: a film's length, else [episodes] picked ones, else every episode of the [seasons] asked for (all when empty). */
    fun bytes(tv: Boolean, seasons: List<Int>, f: More?, q: Quality?, episodes: Int? = null): Long {
        val minutes = if (!tv) (f?.runtime ?: 120).toDouble()
        else {
            val all = f?.seasons.orEmpty()
            val asked = if (seasons.isEmpty()) all else all.filter { it.first in seasons }
            val count = episodes ?: asked.sumOf { it.second.coerceAtLeast(1) }.takeIf { it > 0 } ?: (seasons.size.coerceAtLeast(1) * 10)
            count * (f?.runtime ?: 45).toDouble()
        }
        return (minutes * mbPerMinute(q, tv) * 1_000_000).toLong()
    }

    /**
     * The verdict for [f] (with [seasons]) going to [place] (Jellyfin's folder a yes sends it to), else to the folder
     * Radarr or Sonarr would use ([rootFolder], else the fullest one). Null when the free space can't be had.
     */
    suspend fun check(board: Board, f: More?, tv: Boolean, seasons: List<Int>, quality: Quality?, place: Place?, rootFolder: String? = null, episodes: Int? = null): Verdict? {
        val need = bytes(tv, seasons, f, quality, episodes)
        place?.free?.takeIf { it > 0 }?.let { return Verdict(need, it, place.library.ifBlank { null }) }
        val free = board.freeFor(tv, rootFolder) ?: return null
        return Verdict(need, free, null)
    }
}

/**
 * Admins asking for [tmdbId] themselves (Seerr says yes to them at once): whether it fits, the same way a yes is judged.
 * Null when it can't be judged (no automation keys, a service not answering): then nothing is held back.
 */
suspend fun Jellyfin.roomFor(tmdbId: Int, tv: Boolean, seasons: List<Int>, episodes: Int? = null): SpaceNeed.Verdict? {
    if (!session.isAdmin) return null
    val board = Board(automationKeys(everything = true)?.reachFrom(session.serverUrl) ?: return null)
    val seerr = board.seerr ?: return null
    return SpaceNeed.check(board, seerr.more(tmdbId, tv), tv, seasons, board.quality()?.first, null, episodes = episodes)
}


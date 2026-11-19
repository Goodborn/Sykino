// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import kotlinx.coroutines.sync.Mutex

/**
 * Downloads that keep themselves current ([Settings.keepShows], off unless switched on): every show with an
 * episode on this phone keeps its next [Settings.keepCount] episodes here, and an episode the server says was
 * watched is deleted from the phone to give the space back. Only episodes: a film someone downloaded stays
 * until they delete it. Nothing it didn't download itself is ever removed unless it's been watched.
 */
object DownloadKeeper {
    private val running = Mutex()

    /** [unmetered]: on Wi-Fi (or another connection that isn't metered); [playing]: the episode on screen, never removed. */
    suspend fun run(api: Jellyfin, downloads: Downloads, settings: Settings, unmetered: Boolean, playing: String? = null) {
        if (!settings.keepShows || !api.session.signedIn) return
        if (!running.tryLock()) return
        try {
            if (!api.reachable()) return
            // watched offline first, so the server knows
            downloads.sync(api)
            val episodes = downloads.all().filter { it.item.isEpisode && it.item.seriesId != null }
            if (episodes.isEmpty()) return
            val uid = api.session.userId
            // the server's word on what's been watched (a download keeps the details from the day it was made)
            val fresh = api.itemsOf("/Items?userId=$uid&Ids=${episodes.joinToString(",") { it.item.id }}&Fields=${Jellyfin.FIELDS}")
                .associateBy { it.id }
            if (fresh.isEmpty()) return
            val mayDownload = (unmetered || !settings.keepWifiOnly) && api.canDownload()
            for ((series, have) in episodes.groupBy { it.item.seriesId!! }) {
                // from the first one here that's not been watched, or else the show's next episode
                val first = have.mapNotNull { fresh[it.item.id] }.filter { !it.played }
                    .minWithOrNull(compareBy({ it.parentIndexNumber ?: 0 }, { it.indexNumber ?: 0 }))
                    ?: api.itemsOf("/Shows/NextUp?userId=$uid&seriesId=$series&Limit=1&Fields=${Jellyfin.FIELDS}").firstOrNull()
                val keep = first?.let {
                    api.itemsOf("/Shows/$series/Episodes?userId=$uid&startItemId=${it.id}&Limit=${settings.keepCount}" +
                        "&Fields=${Jellyfin.FIELDS}&EnableImageTypes=Primary,Thumb,Backdrop&ImageTypeLimit=1")
                }.orEmpty().filter { !it.played }
                val keepIds = keep.map { it.id }.toSet()
                for (d in have) {
                    val now = fresh[d.item.id] ?: continue
                    if (d.done && now.played && d.item.id !in keepIds && d.item.id != playing) downloads.remove(d.item.id)
                }
                if (mayDownload) for (e in keep) {
                    if (downloads.get(e.id) != null) continue
                    // no room, or not allowed: stop asking for more
                    if (downloads.start(api, e) != null) return
                }
            }
        } finally { running.unlock() }
    }
}

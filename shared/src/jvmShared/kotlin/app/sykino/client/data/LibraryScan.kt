// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/**
 * Films deleted from this device ([Board.deleteFilm]): [version] goes up each time, and Home and the film lists load
 * again when it's past the one they last showed, so a deleted film is gone from them at once.
 */
object LibraryChanged {
    var version by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    fun bump() { version++ }
}

/**
 * Jellyfin taking films in: how far its library scan is, how many films and shows are in so far,
 * and the newest ones (for their posters). Only admins can see the scan; for anyone else it's never running.
 */
class LibraryScan(private val api: Jellyfin) {
    var running by mutableStateOf(false)
        private set
    /** 0..1 while running. */
    var progress by mutableStateOf(0f)
        private set
    var count by mutableStateOf(0)
        private set
    /** Newest first. */
    var latest by mutableStateOf<List<Item>>(emptyList())
        private set

    /** One look at the server; [withFilms]: also how many films are in and the newest ones. */
    suspend fun check(withFilms: Boolean = true) {
        val task = try {
            api.getArr("/ScheduledTasks?isHidden=false").objects().firstOrNull { it.optString("Key") == "RefreshLibrary" }
        } catch (_: Exception) { null }
        running = task?.optString("State") == "Running"
        progress = if (running) (task?.optDouble("CurrentProgressPercentage", 0.0) ?: 0.0).toFloat().div(100f).coerceIn(0f, 1f) else 0f
        if (withFilms) try {
            val o = api.getObj("/Items?userId=${api.session.userId}&Recursive=true&IncludeItemTypes=Movie,Series" +
                "&SortBy=DateCreated&SortOrder=Descending&Limit=12&EnableImageTypes=Primary,Backdrop&ImageTypeLimit=1")
            count = o.optInt("TotalRecordCount")
            latest = o.optJSONArray("Items").objects().mapNotNull { runCatching { Item.from(it) }.getOrNull() }
        } catch (_: Exception) {}
    }

    /** How many films, shows and episodes the server has (null when it couldn't say): a change means the library changed. */
    suspend fun size(): Int? = try {
        api.getObj("/Items?userId=${api.session.userId}&Recursive=true&IncludeItemTypes=Movie,Series,Episode&Limit=0").optInt("TotalRecordCount")
    } catch (_: Exception) { null }

    /**
     * Keeps looking every [everyMs] until the scan is over: [startGraceMs] for it to begin (Jellyfin
     * starts it a moment after a library is added), then as long as it runs. Calls [onFinished] if it ran.
     */
    suspend fun follow(everyMs: Long = 1500, startGraceMs: Long = 8000, onFinished: () -> Unit = {}) {
        val began = System.currentTimeMillis()
        var seen = false
        while (true) {
            check()
            if (running) seen = true
            else if (seen || System.currentTimeMillis() - began > startGraceMs) break
            delay(everyMs)
        }
        if (seen) onFinished()
    }
}

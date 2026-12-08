// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.time.*
import app.sykino.sys.fmt
import kotlin.concurrent.Volatile
import app.sykino.json.JSONObject

/**
 * A daily watching limit for a profile (a child's, usually): so many minutes a day, on every device together.
 *
 * The limit is an admin's choice, kept as a marker among the profile's blocked tags ("sykino-limit:60"), which only an
 * admin can change and the profile itself can read (as the feature switches, see [Features]); minutes an admin gives
 * on top for one day are a second marker ("sykino-more:2026-11-28:30"). The minutes watched today are kept in the
 * profile's own settings on the server, so a film on the TV and an episode on the phone count together; each device
 * adds what it played (time actually playing, never paused) to what the server has.
 *
 * Jellyfin itself knows nothing of it: Sykino keeps to it. Used up, the player closes (the place kept) and the rest
 * screen says when watching opens again; the day is the device's own day.
 */
internal object DailyLimit {
    const val LIMIT = "sykino-limit:"
    const val MORE = "sykino-more:"
    /** The choices an admin has, in minutes (0: no limit). */
    val CHOICES = listOf(0, 30, 60, 90, 120, 180)

    fun today(): String = kotlinx.datetime.LocalDate.now().toString()

    /** The limit in minutes from a policy's blocked tags; null when there's none. */
    fun of(tags: List<String>): Int? = tags.firstNotNullOfOrNull { t -> if (t.startsWith(LIMIT)) t.removePrefix(LIMIT).toIntOrNull()?.takeIf { it > 0 } else null }

    /** Minutes given on top for [day]. */
    fun more(tags: List<String>, day: String = today()): Int = tags.sumOf { t ->
        if (!t.startsWith(MORE)) 0 else t.removePrefix(MORE).split(':').takeIf { it.size == 2 && it[0] == day }?.get(1)?.toIntOrNull() ?: 0
    }

    /** The blocked tags with [minutes] as the limit (0 takes it off), and minutes given on other days tidied away. */
    fun withLimit(tags: List<String>, minutes: Int): List<String> =
        tags.filterNot { it.startsWith(LIMIT) || (it.startsWith(MORE) && !it.startsWith(MORE + today() + ":")) } +
            (if (minutes > 0) listOf(LIMIT + minutes) else emptyList())

    /** The blocked tags with [minutes] more for today (on top of any given already). */
    fun withMore(tags: List<String>, minutes: Int): List<String> {
        val had = more(tags)
        return tags.filterNot { it.startsWith(MORE) } + (MORE + today() + ":" + (had + minutes))
    }

    private const val PREFS = "/DisplayPreferences/sykino-watched?userId=%s&client=sykino-watched"

    /** Seconds watched on [day] by [userId] (its own profile, or an admin asking), from the server. */
    suspend fun watched(api: Jellyfin, userId: String, day: String = today()): Long {
        val p = api.getObj(PREFS.fmt(userId)).optJSONObject("CustomPrefs") ?: return 0
        return if (p.optString("day") == day) p.optString("seconds").toLongOrNull() ?: 0 else 0
    }

    /** Adds [seconds] to what [userId] watched today on the server; what's there now afterwards. */
    suspend fun add(api: Jellyfin, userId: String, seconds: Long): Long {
        val day = today()
        val now = watched(api, userId, day) + seconds
        api.post(PREFS.fmt(userId), JSONObject().put("Id", "sykino-watched").put("Client", "sykino-watched")
            .put("ShowBackdrop", true).put("ShowSidebar", false).put("ScrollDirection", "Horizontal")
            .put("CustomPrefs", JSONObject().put("day", day).put("seconds", now.toString())))
        return now
    }

    /** "1 h a day", "30 min a day", "No limit", in the app's language (so it can go into a longer line as it is). */
    fun text(minutes: Int?): String = when {
        minutes == null || minutes <= 0 -> app.sykino.client.ui.Words.tr("No limit")
        else -> app.sykino.client.ui.Words.tr(span(minutes) + " a day")
    }

    /** "1 h 30 min", "45 min", in the app's language. */
    fun span(minutes: Int): String = app.sykino.client.ui.Words.tr(when {
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0 -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    })
}

/**
 * The signed-in profile's limit as this device keeps to it: [minutes] a day plus [more] today, [usedSec] watched
 * today as last known (the server's count plus what this device played since).
 */
internal class LimitToday(val minutes: Int, val more: Int, @Volatile var usedSec: Long, val day: String = DailyLimit.today()) {
    val allowedSec get() = (minutes + more) * 60L
    val leftSec get() = allowedSec - usedSec
    @Volatile var warned = false
}

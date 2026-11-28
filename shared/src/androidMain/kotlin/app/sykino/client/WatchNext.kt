// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.provider.BaseColumns
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin

/**
 * A TV's own home screen (Google TV's and Android TV's Continue watching row): what Sykino's Continue watching holds,
 * so a film or the next episode starts from the TV's home with one press. A press opens Sykino and plays it on from
 * where it stopped (its page under the player, so Back lands there).
 *
 * Only the profile signed in now is shown: another profile's films go when they sign in, and a sign-out empties it.
 * Something taken off the row on the TV itself stays off until it leaves Continue watching and comes back.
 * A TV without that row (no TV provider, as on some boxes) just doesn't get it.
 */
internal object WatchNext {
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "tv-home-row").apply { isDaemon = true } }
    @Volatile private var lastKey: String? = null

    /** How many at most: the TV's row shows a handful, and every one costs the TV a picture to fetch. */
    private const val MOST = 12

    fun sync(context: Context, api: Jellyfin, items: List<Item>) {
        val owner = "${api.session.serverId}|${api.session.userId}|"
        val shown = items.filter { it.type == "Movie" || it.isEpisode }.take(MOST)
        val key = owner + shown.joinToString(",") { it.id + ":" + it.positionTicks / 600_000_000 }
        if (key == lastKey) return
        lastKey = key
        val app = context.applicationContext
        val rows = shown.mapIndexed { i, item -> Row(owner + item.id, values(app, api, item, i)) }
        worker.execute { runCatching { write(app, rows) }.onFailure { android.util.Log.w("Sykino", "tv home row: ${it.message}") } }
    }

    /** Signed out: none of their films stay on the TV's home screen. */
    fun clear(context: Context) {
        lastKey = null
        val app = context.applicationContext
        worker.execute { runCatching { write(app, emptyList()) } }
    }

    private class Row(val id: String, val values: ContentValues)

    private fun values(context: Context, api: Jellyfin, item: Item, place: Int) = ContentValues().apply {
        put(TvContract.WatchNextPrograms.COLUMN_TYPE,
            if (item.isEpisode) TvContract.WatchNextPrograms.TYPE_TV_EPISODE else TvContract.WatchNextPrograms.TYPE_MOVIE)
        val started = item.positionTicks > 0 && !item.upNext
        put(TvContract.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
            if (started) TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE
            else if (item.newEpisode) TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_NEW
            else TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_NEXT)
        put(TvContract.WatchNextPrograms.COLUMN_TITLE, item.title)
        if (item.isEpisode) {
            put(TvContract.WatchNextPrograms.COLUMN_EPISODE_TITLE, item.name)
            item.parentIndexNumber?.let { put(TvContract.WatchNextPrograms.COLUMN_SEASON_DISPLAY_NUMBER, it.toString()) }
            item.indexNumber?.let { put(TvContract.WatchNextPrograms.COLUMN_EPISODE_DISPLAY_NUMBER, it.toString()) }
        }
        item.overview?.takeIf { it.isNotBlank() }?.let { put(TvContract.WatchNextPrograms.COLUMN_SHORT_DESCRIPTION, it.take(300)) }
        api.wideImage(item, 640)?.let {
            put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI, it)
            put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, TvContract.WatchNextPrograms.ASPECT_RATIO_16_9)
        }
        val runMs = item.runTimeTicks / 10_000
        if (runMs > 0) put(TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS, runMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        if (started) put(TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS,
            (item.positionTicks / 10_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        // the TV sorts the row by this: Sykino's own order, the first one last touched
        val at = maxOf(item.lastPlayed, item.upNextAt).takeIf { it > 0 } ?: System.currentTimeMillis()
        put(TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, maxOf(at, System.currentTimeMillis() - place * 60_000L) - place)
        open(context, item)?.let { put(TvContract.WatchNextPrograms.COLUMN_INTENT_URI, it) }
    }

    /** What a press on it does: Sykino opens and plays it on (see App's "@play:"). */
    private fun open(context: Context, item: Item): String? {
        val pm = context.packageManager
        val launch = pm.getLeanbackLaunchIntentForPackage(context.packageName) ?: pm.getLaunchIntentForPackage(context.packageName) ?: return null
        return Intent(launch).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(ReadyAlerts.OPEN_ITEM, app.sykino.client.ui.Arrivals.play(item.id))
            .toUri(Intent.URI_INTENT_SCHEME)
    }

    private fun write(context: Context, rows: List<Row>) {
        val cr = context.contentResolver
        // what Sykino put there before: only its own come back from the TV
        val had = HashMap<String, Long>()
        cr.query(TvContract.WatchNextPrograms.CONTENT_URI,
            arrayOf(BaseColumns._ID, TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(1)
                if (id == null || id in had) cr.delete(TvContract.buildWatchNextProgramUri(c.getLong(0)), null, null)
                else had[id] = c.getLong(0)
            }
        }
        val keep = rows.map { it.id }.toSet()
        for ((id, row) in had) if (id !in keep) cr.delete(TvContract.buildWatchNextProgramUri(row), null, null)
        for (r in rows) {
            r.values.put(TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, r.id)
            val row = had[r.id]
            if (row != null) cr.update(TvContract.buildWatchNextProgramUri(row), r.values, null, null)
            else cr.insert(TvContract.WatchNextPrograms.CONTENT_URI, r.values)
        }
        android.util.Log.i("Sykino", "tv home row: ${rows.size} shown")
    }
}

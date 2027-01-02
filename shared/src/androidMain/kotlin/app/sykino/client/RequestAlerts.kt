// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.Context
import android.content.Intent
import app.sykino.client.data.AskCheck
import app.sykino.client.data.FilmRequest
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.answerRequest
import app.sykino.client.data.automationKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Tells an admin's phone that someone asked for a film or show, with Yes and No right on the notification, while
 * Sykino is closed or out of sight; it looks with the phone's other looks ([ReadyAlerts]). While Sykino is open its own
 * card says it. Phones only: a TV shows the app's own card while it's open.
 */
object RequestAlerts {
    private const val CHANNEL = "asks"
    private const val ACCENT = 0xFFE8C27E.toInt()
    internal const val ID = "requestId"
    internal const val YES = "yes"
    internal const val TITLE = "title"

    private fun platform(ctx: Context) = AndroidPlatform(ctx.applicationContext, "", 0)

    private fun session(ctx: Context) = Session(platform(ctx).prefs("session"))

    /** A phone, signed in as an admin. */
    fun enabled(ctx: Context): Boolean = !platform(ctx).isTv && session(ctx).let { it.signedIn && it.isAdmin }

    /** Its looks are part of the phone's one regular look ([ReadyAlerts]): this only makes sure that one is set going. */
    fun sync(ctx: Context) { ReadyAlerts.sync(ctx) }

    /** One look: a notification for each new request. False when this phone can't tell them (not an admin, no permission). */
    internal suspend fun check(ctx: Context): Boolean {
        if (!enabled(ctx) || ReadyAlerts.shown) return false
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        if (!nm.areNotificationsEnabled()) return false
        val p = platform(ctx)
        app.sykino.client.ui.Words.ready(p.prefs("settings"))
        val session = session(ctx)
        val check = AskCheck(p.prefs("ready"), session.serverId, session.userId, "phone")
        val api = Jellyfin(session, p.deviceName)
        // the films' drive: downloads pause when it's nearly full, also with Sykino closed (the app's own card says so
        // once it's opened; no phone notification for it)
        runCatching { app.sykino.client.data.DiskGuard(p.prefs("ready"), session.serverId).look(api) }
        // once a day, also with Sykino closed: Sonarr looks again for episodes that aired this week but never came in
        runCatching { api.automationKeys()?.let { app.sykino.client.data.Board(it).dailyLateSearch(p.prefs("ready"), session.serverId) } }
        // once a day, also with Sykino closed: what had no good copy yet is looked for again
        runCatching { api.automationKeys()?.let { app.sykino.client.data.Board(it) }?.let { b -> b.keepLooking(p.prefs("ready"), session.serverId, b.hasSources()) } }
        // dead downloads, also with Sykino closed: dropped, and Radarr or Sonarr look for another copy
        runCatching { api.automationKeys()?.let { app.sykino.client.data.DeadDownloads(p.prefs("ready"), session.serverId).look(app.sykino.client.data.Board(it)) } }
        val fresh = check.fresh(api) ?: return true
        if (fresh.isNotEmpty()) {
            channel(nm)
            val pictures = Simple.posters(fresh.map { it.poster })
            fresh.take(8).forEachIndexed { i, r -> post(ctx, nm, r, pictures.getOrNull(i)) }
            Simple.summary(ctx, nm, CHANNEL, TAG) { kinds -> t("${kinds.size} requests waiting") }
        }
        check.told(fresh)
        // every new request tries the sources that aren't answering again
        runCatching { api.automationKeys()?.let { app.sykino.client.data.Board(it).sourcesForNewRequests(p.prefs("ready"), session.serverId) } }
        // films that can't come in the usual quality: which of the others to get (last: asking every source takes a while)
        val inbox = p.prefs("inbox"); val owner = app.sykino.client.data.Inbox.owner(session.serverId, session.userId)
        val choices = runCatching { app.sykino.client.data.QualityChoice.fresh(api, p.prefs("ready"), inbox) }.getOrDefault(emptyList())
        if (choices.isNotEmpty() && !ReadyAlerts.shown) {
            channel(nm)
            Simple.post(ctx, nm, CHANNEL, "choices", choices.map { c -> Simple.Entry(c.stamp, t(c.heading), t(c.line), c.open, c.poster, "choice", owner, listOf(c.stamp)) }) { t("Quality choices") }
            app.sykino.client.data.Inbox.seen(inbox, owner, choices.map { it.stamp }, app.sykino.client.data.BellSync.Seen.Said)
            app.sykino.client.data.BellSync.sync(api, inbox, owner)
        }
        return true
    }

    private fun channel(nm: NotificationManager) = nm.createNotificationChannel(
        NotificationChannel(CHANNEL, t("Requests waiting"), NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = t("When someone asks for a film or show (admins)") })

    private fun icon(ctx: Context) =
        ctx.resources.getIdentifier("ic_launcher_monochrome", "drawable", ctx.packageName).takeIf { it != 0 } ?: android.R.drawable.stat_notify_more

    /** "Mia asked for Dune", its poster, Yes and No under it; a tap opens the Requests page. */
    private fun post(ctx: Context, nm: NotificationManager, r: FilmRequest, poster: android.graphics.Bitmap?) {
        fun answer(yes: Boolean) = PendingIntent.getBroadcast(ctx, r.id * 2 + (if (yes) 1 else 0),
            Intent(ctx, RequestAnswer::class.java).putExtra(ID, r.id).putExtra(YES, yes).putExtra(TITLE, r.title),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val title = r.title.ifBlank { t(if (r.tv) "A show" else "A film") }
        val b = Notification.Builder(ctx, CHANNEL).setSmallIcon(icon(ctx)).setColor(ACCENT).setGroup(TAG)
            .setContentTitle(t("${r.who.ifBlank { t("Someone") }} asked for $title"))
            .setContentText(t(if (r.tv) "A show · Yes gets it" else "A film · Yes gets it"))
            .setContentIntent(Simple.open(ctx, r.id, app.sykino.client.ui.Arrivals.REQUESTS)).setAutoCancel(true).setCategory(Notification.CATEGORY_EVENT)
            .addAction(Notification.Action.Builder(null, t("Yes"), answer(true)).build())
            .addAction(Notification.Action.Builder(null, t("No"), answer(false)).build())
            .addExtras(android.os.Bundle().apply { putString("app.sykino.kind", "ask") })
        poster?.let { b.setLargeIcon(it) }
        nm.notify(TAG, idOf(r.id), b.build())
    }

    /** Never 0: that's the group's heading. */
    private fun idOf(requestId: Int) = if (requestId == 0) Int.MIN_VALUE else requestId

    /** After Yes or No: the notification says how it went, then goes by itself. */
    internal fun answered(ctx: Context, id: Int, title: String, yes: Boolean, problem: String?) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        channel(nm)
        nm.notify(TAG, idOf(id), Notification.Builder(ctx, CHANNEL).setSmallIcon(icon(ctx)).setColor(ACCENT).setGroup(TAG)
            .setContentTitle(title.ifBlank { t("The request") })
            .setContentText(problem?.let {
                t(if (app.sykino.client.data.Edition.downloadTools) "Couldn't: $it. Answer it in Server admin → Automation." else "Couldn't: $it. Answer it in Server admin → Requests.") } ?: t(if (yes) "Yes · on its way" else "Said no"))
            .setOnlyAlertOnce(true).setTimeoutAfter(if (problem == null) 6_000 else 60_000).build())
    }

    /** The group (and tag) of the requests waiting; its heading shows while two or more are. */
    private const val TAG = "asks"

    private fun t(en: String) = app.sykino.client.ui.Words.tr(en)
}

/** Yes or No pressed on a request's notification: answers it as the admin, with the network, in the few seconds Android allows. */
class RequestAnswer : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        val id = intent.getIntExtra(RequestAlerts.ID, -1).takeIf { it >= 0 } ?: return
        val yes = intent.getBooleanExtra(RequestAlerts.YES, false)
        val title = intent.getStringExtra(RequestAlerts.TITLE).orEmpty()
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val p = AndroidPlatform(ctx, "", 0)
                runCatching { app.sykino.client.ui.Words.ready(p.prefs("settings")) }
                // (a list: null inside means it went through, no list means the time ran out)
                val answer = kotlinx.coroutines.withTimeoutOrNull(9_000) {
                    // something unexpected says so on the notification, instead of closing the app in the background
                    listOf(runCatching { Jellyfin(Session(p.prefs("session")), p.deviceName).answerRequest(id, yes) }.getOrElse { "something went wrong" })
                }
                runCatching { RequestAlerts.answered(ctx, id, title, yes, if (answer == null) "no answer from the server" else answer[0]) }
            } finally { runCatching { pending.finish() } }
        }
    }
}

/** A job of older versions (Android may still hold one): now one look like the alarm's. */
class RequestJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val ctx = applicationContext
        work = CoroutineScope(Dispatchers.IO).launch {
            runCatching { ReadyAlerts.checkAll(ctx) }
            runCatching { jobFinished(params, false) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return false }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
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
 * Tells an admin's phone that someone asked for a film or show, with Yes and No right on the notification. Android
 * looks about every 15 minutes in the background (no Google push), and the open app looks every minute itself
 * ([AndroidPlatform.tellAsks]). Phones only: a TV shows the app's own card while it's open.
 */
object RequestAlerts {
    private const val EVERY = 7110
    private const val EVERY_MS = 15 * 60_000L
    private const val CHANNEL = "asks"
    private const val ACCENT = 0xFFE8C27E.toInt()
    internal const val ID = "requestId"
    internal const val YES = "yes"
    internal const val TITLE = "title"

    private fun platform(ctx: Context) = AndroidPlatform(ctx.applicationContext, "", 0)

    private fun session(ctx: Context) = Session(platform(ctx).prefs("session"))

    /** A phone, signed in as an admin. */
    fun enabled(ctx: Context): Boolean = !platform(ctx).isTv && session(ctx).let { it.signedIn && it.isAdmin }

    /** Starts or stops the look every 15 minutes to match who's signed in. Cheap to call. */
    fun sync(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        if (!enabled(ctx)) { js.cancel(EVERY); return }
        if (js.getPendingJob(EVERY) == null) js.schedule(
            JobInfo.Builder(EVERY, ComponentName(ctx, RequestJob::class.java))
                .setPeriodic(EVERY_MS).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
    }

    /** One look: a notification for each new request. False when this phone can't tell them (not an admin, no permission). */
    internal suspend fun check(ctx: Context): Boolean {
        if (!enabled(ctx)) return false
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        if (!nm.areNotificationsEnabled()) return false
        val p = platform(ctx)
        app.sykino.client.ui.Words.ready(p.prefs("settings"))
        val session = session(ctx)
        val check = AskCheck(p.prefs("ready"), session.serverId, session.userId, "phone")
        val api = Jellyfin(session, p.deviceName)
        // the films' drive: downloads pause when it's nearly full (also with Sykino closed), and once a day it says so
        val drive = runCatching { app.sykino.client.data.DiskGuard(p.prefs("ready"), session.serverId).look(api) }.getOrNull()
        drive?.let { disk ->
            val prefs = p.prefs("ready")
            val last = prefs.getString("disk-told", null)?.toLongOrNull() ?: 0L
            if (disk.low && System.currentTimeMillis() - last > 24 * 60 * 60_000L) {
                prefs.putString("disk-told", System.currentTimeMillis().toString())
                diskNote(ctx, nm, disk)
            }
        }
        // once a day, also with Sykino closed: Sonarr looks again for episodes that aired this week but never came in
        runCatching { api.automationKeys()?.let { app.sykino.client.data.Board(it).dailyLateSearch(p.prefs("ready"), session.serverId) } }
        val fresh = check.fresh(api) ?: return true
        // still showing from before (not answered yet): joined with the new ones when there are two or more in all
        val before = runCatching { nm.activeNotifications.filter { it.tag == TAG || it.tag == PILE } }.getOrDefault(emptyList())
        if (fresh.isNotEmpty() && fresh.size + before.count { it.tag == TAG } + (if (before.any { it.tag == PILE }) 2 else 0) >= 2)
            pile(ctx, nm, fresh, before, drive?.takeIf { d -> d.low }?.free)
        else fresh.take(5).forEach { post(ctx, nm, it, drive?.takeIf { d -> d.low }?.free) }
        check.told(fresh)
        return true
    }

    /**
     * Two or more requests waiting: one notification for them all, "3 new requests", who asked for what in a line, the
     * posters side by side when it's opened out; a tap opens the Requests page, where each gets its own yes. Ones shown
     * before ([before]) fold into it and go.
     */
    private suspend fun pile(ctx: Context, nm: NotificationManager, fresh: List<FilmRequest>, before: List<android.service.notification.StatusBarNotification>, lowSpace: Long?) {
        channel(nm)
        fun line(r: FilmRequest) = t("${r.who.ifBlank { t("Someone") }} asked for ${r.title.ifBlank { t(if (r.tv) "a show" else "a film") }}")
        // what the earlier ones said: each single one's title, and the earlier pile's own lines
        val earlier = before.flatMap { sb ->
            val x = sb.notification.extras
            if (sb.tag == PILE) x.getCharSequenceArray(LINES)?.map { it.toString() }.orEmpty()
            else listOfNotNull(x.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        }
        val lines = (fresh.map(::line) + earlier).distinct()
        val names = fresh.map { it.title.ifBlank { t(if (it.tv) "A show" else "A film") } }
        val posters = PosterStrip.posters(fresh.map { it.poster })
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            ?.putExtra(ReadyAlerts.OPEN_ITEM, app.sykino.client.ui.Arrivals.REQUESTS)
            ?.let { PendingIntent.getActivity(ctx, 7112, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val text = app.sykino.client.ui.namesInWords(names) + (if (lines.size > fresh.size) t(" and ${lines.size - fresh.size} from before") else "") +
            (lowSpace?.let { " · " + t("Only ${app.sykino.client.data.sizeWords(it)} left on the films' drive") } ?: "")
        val b = Notification.Builder(ctx, CHANNEL).setSmallIcon(icon(ctx)).setColor(ACCENT)
            .setContentTitle(t("${lines.size} requests waiting for your yes"))
            .setContentText(text)
            .setContentIntent(open).setAutoCancel(true).setCategory(Notification.CATEGORY_EVENT)
            .addAction(Notification.Action.Builder(null, t("See them"), open).build())
            .addExtras(android.os.Bundle().apply { putCharSequenceArray(LINES, lines.toTypedArray()) })
        posters.firstOrNull()?.let { b.setLargeIcon(it) }
        val strip = PosterStrip.strip(posters)
        if (strip != null) b.setStyle(Notification.BigPictureStyle().bigPicture(strip).setSummaryText(text).bigLargeIcon(null as android.graphics.Bitmap?))
        else b.setStyle(Notification.InboxStyle().also { st -> lines.take(6).forEach { st.addLine(it) } })
        before.filter { it.tag == TAG }.forEach { nm.cancel(TAG, it.id) }
        nm.notify(PILE, 0, b.build())
    }

    /** "Drive nearly full · 42 GB left"; a tap opens Sykino, where its card offers to free up space. */
    private fun diskNote(ctx: Context, nm: NotificationManager, disk: app.sykino.client.data.DiskGuard.State) {
        channel(nm)
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?.let { PendingIntent.getActivity(ctx, 7111, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        nm.notify("disk", 1, Notification.Builder(ctx, CHANNEL).setSmallIcon(icon(ctx)).setColor(ACCENT)
            .setContentTitle(t("Drive nearly full · ${app.sykino.client.data.sizeWords(disk.free)} left"))
            .setContentText(t(if (disk.paused) "New downloads are paused. Open Sykino to free up space." else "Open Sykino to free up space. Nothing is deleted by itself."))
            .setContentIntent(open).setAutoCancel(true).build())
    }

    private fun channel(nm: NotificationManager) = nm.createNotificationChannel(
        NotificationChannel(CHANNEL, t("Requests waiting"), NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = t("When someone asks for a film or show, or the films' drive fills up (admins)") })

    private fun icon(ctx: Context) =
        ctx.resources.getIdentifier("ic_launcher_monochrome", "drawable", ctx.packageName).takeIf { it != 0 } ?: android.R.drawable.stat_notify_more

    /** "Mia asked for Dune (2021)", Yes and No under it; a tap opens Sykino. */
    private fun post(ctx: Context, nm: NotificationManager, r: FilmRequest, lowSpace: Long?) {
        channel(nm)
        fun answer(yes: Boolean) = PendingIntent.getBroadcast(ctx, r.id * 2 + (if (yes) 1 else 0),
            Intent(ctx, RequestAnswer::class.java).putExtra(ID, r.id).putExtra(YES, yes).putExtra(TITLE, r.title),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?.let { PendingIntent.getActivity(ctx, r.id, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val title = r.title.ifBlank { t(if (r.tv) "A show" else "A film") }
        nm.notify(TAG, r.id, Notification.Builder(ctx, CHANNEL).setSmallIcon(icon(ctx)).setColor(ACCENT)
            .setContentTitle(t("${r.who.ifBlank { t("Someone") }} asked for $title"))
            .setContentText(t(if (r.tv) "A show · Yes downloads it" else "A film · Yes downloads it") +
                (lowSpace?.let { "\n" + t("Only ${app.sykino.client.data.sizeWords(it)} left on the films' drive") } ?: ""))
            .setStyle(Notification.BigTextStyle())
            .setContentIntent(open).setAutoCancel(true).setCategory(Notification.CATEGORY_EVENT)
            .addAction(Notification.Action.Builder(null, t("Yes"), answer(true)).build())
            .addAction(Notification.Action.Builder(null, t("No"), answer(false)).build())
            .build())
    }

    /** After Yes or No: the notification says how it went, then goes by itself. */
    internal fun answered(ctx: Context, id: Int, title: String, yes: Boolean, problem: String?) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        channel(nm)
        nm.notify(TAG, id, Notification.Builder(ctx, CHANNEL).setSmallIcon(icon(ctx)).setColor(ACCENT)
            .setContentTitle(title.ifBlank { t("The request") })
            .setContentText(problem?.let { t("Couldn't: $it. Answer it in Server admin → Automation.") } ?: t(if (yes) "Yes · on its way" else "Said no"))
            .setOnlyAlertOnce(true).setTimeoutAfter(if (problem == null) 6_000 else 60_000).build())
    }

    private const val TAG = "ask"
    /** The one notification for several requests, and its extra with who asked for what (to fold more into it later). */
    private const val PILE = "asks"
    private const val LINES = "app.sykino.asks.lines"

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

/** Runs one look for [RequestAlerts]. */
class RequestJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val ctx = applicationContext
        work = CoroutineScope(Dispatchers.IO).launch {
            runCatching { RequestAlerts.check(ctx) }
            runCatching { jobFinished(params, false) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return false }
}

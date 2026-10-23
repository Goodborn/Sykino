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
import app.sykino.client.data.FilmRequest
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.ReadyCheck
import app.sykino.client.data.Requests
import app.sykino.client.data.Session
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Tells a phone's owner that a film they asked for is ready to watch, even with Sykino closed. Android runs the
 * look about every 15 minutes (its shortest repeat); after they leave the app it also looks every few minutes
 * for an hour while something of theirs is still on its way. While the app is open it does the telling itself.
 */
object ReadyAlerts {
    private const val EVERY = 7101
    private const val SOON_A = 7102
    private const val SOON_B = 7103
    private const val CHANNEL = "ready"
    private const val SOON_MS = 3 * 60_000L
    private const val WATCH_MS = 60 * 60_000L

    /** Sykino is on screen (set by the activity); a look then leaves the telling to the app. */
    @Volatile var shown = false

    private fun platform(ctx: Context) = AndroidPlatform(ctx.applicationContext, "", 0)

    /** Switched on in Settings (it is, until they turn it off) and someone is signed in. */
    fun enabled(ctx: Context): Boolean {
        val p = platform(ctx)
        // a TV only says it while Sykino is open
        if (p.isTv) return false
        return p.prefs("settings").getBoolean("readyAlerts", true) && Session(p.prefs("session")).signedIn
    }

    /** Starts or stops the repeating look to match the setting. Cheap to call; it keeps the timer it has. */
    fun sync(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        if (!enabled(ctx)) { js.cancel(EVERY); js.cancel(SOON_A); js.cancel(SOON_B); return }
        if (js.getPendingJob(EVERY) == null) js.schedule(
            JobInfo.Builder(EVERY, ComponentName(ctx, ReadyJob::class.java))
                .setPeriodic(15 * 60_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
    }

    /** The app was just left: for the next hour look every few minutes while something is still on its way. */
    fun leftApp(ctx: Context) {
        if (!enabled(ctx)) return
        platform(ctx).prefs("ready").putString("watchUntil", (System.currentTimeMillis() + WATCH_MS).toString())
        soon(ctx, SOON_A)
    }

    private fun soon(ctx: Context, id: Int) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        js.schedule(JobInfo.Builder(id, ComponentName(ctx, ReadyJob::class.java))
            .setMinimumLatency(SOON_MS).setOverrideDeadline(SOON_MS * 3).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build())
    }

    /** After a look that found more still on its way: the next quick look, while the hour since leaving lasts. */
    internal fun again(ctx: Context, jobId: Int, waiting: Boolean) {
        if (!waiting || jobId == EVERY) return
        val until = platform(ctx).prefs("ready").getString("watchUntil", null)?.toLongOrNull() ?: return
        if (System.currentTimeMillis() < until && !shown) soon(ctx, if (jobId == SOON_A) SOON_B else SOON_A)
    }

    /** One look: posts a notification for each film that became ready. True while something of theirs is still on its way. */
    internal suspend fun check(ctx: Context): Boolean {
        if (shown || !enabled(ctx)) return false
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        // without permission nothing is marked as told, so the app still says it when it is opened
        if (!nm.areNotificationsEnabled()) return false
        val p = platform(ctx)
        val session = Session(p.prefs("session"))
        val check = ReadyCheck(p.prefs("ready"), session.serverId, session.userId)
        val requests = Requests(Jellyfin(session, p.deviceName))
        val look = check.look(requests.seerr(), requests.known) ?: return false
        if (look.fresh.isNotEmpty()) { post(ctx, nm, look.fresh); check.told(look.fresh) }
        return look.waiting
    }

    /** Called by the open app when it finds films ready: the same notification the background look posts. */
    fun notifyNow(ctx: Context, list: List<FilmRequest>) {
        if (!enabled(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.areNotificationsEnabled() && list.isNotEmpty()) post(ctx, nm, list)
    }

    private fun post(ctx: Context, nm: NotificationManager, list: List<FilmRequest>) {
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Ready to watch", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "When a film or show you asked for is ready to watch" })
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            ?.let { PendingIntent.getActivity(ctx, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val icon = ctx.resources.getIdentifier("ic_launcher_monochrome", "drawable", ctx.packageName).takeIf { it != 0 } ?: android.R.drawable.stat_notify_more
        fun note(id: Int, title: String, text: String) = nm.notify(id, Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(icon).setContentTitle(title).setContentText(text).setContentIntent(open).setAutoCancel(true).build())
        if (list.size <= 3) list.forEach { note(it.id, it.title.ifBlank { "Your request" } + " is ready", "Tap to open Sykino and watch it") }
        else note(0, "${list.size} of your requests are ready", list.joinToString(", ") { it.title }.take(120))
    }
}

/** Runs one look for [ReadyAlerts]. */
class ReadyJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val ctx = applicationContext
        work = CoroutineScope(Dispatchers.IO).launch {
            val waiting = runCatching { ReadyAlerts.check(ctx) }.getOrDefault(false)
            ReadyAlerts.again(ctx, params.jobId, waiting)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return false }
}

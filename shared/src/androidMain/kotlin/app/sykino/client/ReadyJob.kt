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
import kotlinx.coroutines.withContext

/**
 * Tells a phone's owner that a film they asked for was approved or is ready to watch, even with Sykino closed. Android runs the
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
    private const val ACCENT = 0xFFE8C27E.toInt()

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
        val check = ReadyCheck(p.prefs("ready"), session.serverId, session.userId, "phone")
        val requests = Requests(Jellyfin(session, p.deviceName))
        val look = check.look(requests.seerr(), requests.known) ?: return false
        val readyIds = look.fresh.map { it.id }.toSet()
        val approved = look.approved.filter { it.id !in readyIds }
        if (look.fresh.isNotEmpty() || approved.isNotEmpty()) post(ctx, nm, look.fresh, approved)
        check.told(look.fresh); check.told(look.approved, approved = true)
        return look.waiting
    }

    /** The open app shows its own card instead (SykinoApp); kept for the platform hook. */
    fun notifyNow(ctx: Context, list: List<FilmRequest>) {}

    /**
     * One quiet card per film: its name, one short line ("Ready to watch", "Approved · downloading") and its
     * poster; a tap opens its page. Several ready at once fold into one.
     */
    private suspend fun post(ctx: Context, nm: NotificationManager, ready: List<FilmRequest>, approved: List<FilmRequest>) {
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Your requests", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "When a film or show you asked for is approved or ready to watch" })
        val icon = ctx.resources.getIdentifier("ic_launcher_monochrome", "drawable", ctx.packageName).takeIf { it != 0 } ?: android.R.drawable.stat_notify_more
        fun open(code: Int, item: String?) = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)?.apply { item?.let { putExtra(OPEN_ITEM, it) } }
            ?.let { PendingIntent.getActivity(ctx, code, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        fun base(code: Int, item: String?) = Notification.Builder(ctx, CHANNEL).setSmallIcon(icon).setColor(ACCENT)
            .setContentIntent(open(code, item)).setAutoCancel(true).setCategory(Notification.CATEGORY_RECOMMENDATION)
        suspend fun note(r: FilmRequest, line: String) = nm.notify(r.id, base(r.id, r.jellyfinId)
            .setContentTitle(r.title.ifBlank { "Your request" }).setContentText(line)
            .apply { poster(r.poster)?.let { setLargeIcon(it) } }.build())
        if (ready.size <= 3) ready.forEach { note(it, "Ready to watch") }
        else nm.notify(0, base(0, null).setContentTitle("${ready.size} films ready to watch")
            .setContentText(ready.joinToString(" · ") { it.title })
            .setStyle(Notification.InboxStyle().also { s -> ready.take(6).forEach { s.addLine(it.title) } }).build())
        approved.take(3).forEach { note(it, "Approved \u00b7 downloading") }
    }

    /** The poster as a small picture for the notification, or null when it can't be had quickly. */
    private suspend fun poster(url: String?): android.graphics.Bitmap? = if (url == null) null else withContext(Dispatchers.IO) {
        runCatching {
            okhttp3.OkHttpClient.Builder().callTimeout(6, java.util.concurrent.TimeUnit.SECONDS).build()
                .newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r -> r.body.bytes() }
                .let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
        }.getOrNull()
    }

    /** The intent extra with the Jellyfin id of the film a notification opens. */
    const val OPEN_ITEM = "openItem"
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

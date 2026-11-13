// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.muted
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
 * Tells a phone's owner that a film they asked for was approved or is ready to watch, even with Sykino closed and the
 * phone locked. It's low priority and kind to the battery: it comes while they're doing something else, not the
 * minute it happens. While something of theirs is on its way, an alarm Android lets through even when the phone
 * sleeps (Doze holds jobs back for hours) looks half an hour after they leave the app, then hourly, for at most half a
 * day, and stops as soon as nothing is on its way ([ReadyAlarm]). Away from the internet nothing wakes the phone: the
 * next look waits for the network (a job), and goes on from there. A job every few hours is the backstop ([ReadyJob]).
 * While the app is open it does the telling itself.
 */
object ReadyAlerts {
    private const val EVERY = 7101
    // every 2 hours, or every hour when picked in Settings: new episodes are told from here when the app is closed
    // (Android may run it a little later)
    private fun everyMs(ctx: Context) = platform(ctx).prefs("settings").getInt("checkHours", 2).coerceIn(1, 2) * 60 * 60_000L
    private const val FIRST_MS = 30 * 60_000L
    private const val LATER_MS = 60 * 60_000L
    // how long after leaving the app the alarm keeps looking; the job every few hours does the rest
    private const val FOR_MS = 12 * 60 * 60_000L
    private const val CHANNEL = "ready"
    private const val ACCENT = 0xFFE8C27E.toInt()

    /** Sykino is on screen (set by the activity); a look then leaves the telling to the app. */
    @Volatile var shown = false

    private fun platform(ctx: Context) = AndroidPlatform(ctx.applicationContext, "", 0)

    /**
     * Someone is signed in (on a phone): ready notices are switched per title on its page, new episodes in Settings
     * (the old Ready alerts setting is gone from Settings and no longer counts).
     */
    fun enabled(ctx: Context): Boolean {
        val p = platform(ctx)
        // a TV only says it while Sykino is open
        if (p.isTv) return false
        return Session(p.prefs("session")).signedIn
    }

    /** Starts or stops the repeating look to match the setting. Cheap to call; it keeps the timer it has. */
    fun sync(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        // (7102 and 7103 were the quick looks of older versions)
        if (!enabled(ctx)) { js.cancel(EVERY); js.cancel(7102); js.cancel(7103); js.cancel(ONLINE); alarm(ctx, null); return }
        // (a different interval, picked in Settings or from an older version, replaces the one there)
        val every = everyMs(ctx)
        if (js.getPendingJob(EVERY)?.intervalMillis != every) js.schedule(
            JobInfo.Builder(EVERY, ComponentName(ctx, ReadyJob::class.java))
                .setPeriodic(every).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
    }

    /** The app was just left: look in half an hour, and on from there while something is still on its way. */
    fun leftApp(ctx: Context) {
        if (!enabled(ctx)) return
        platform(ctx).prefs("ready").putString("phone-left", System.currentTimeMillis().toString())
        ctx.getSystemService(JobScheduler::class.java)?.cancel(ONLINE)
        alarm(ctx, FIRST_MS)
    }

    /**
     * The next look in [inMs] (null: none), by an alarm Android lets through while the phone sleeps (at most one every
     * nine minutes or so, and it needs no special permission). One alarm at a time: a new one replaces the last.
     */
    internal fun alarm(ctx: Context, inMs: Long?) {
        val am = ctx.getSystemService(android.app.AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(ctx, 0, Intent(ctx, ReadyAlarm::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (inMs == null) { am.cancel(pi); return }
        am.setAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, android.os.SystemClock.elapsedRealtime() + inMs, pi)
    }

    /**
     * After an alarm's look: the next one in an hour while something is on its way ([waiting]), none once nothing is or
     * half a day has passed since they left the app. [waiting] null: the server couldn't be reached (no internet, away
     * from home), so no alarm; the next look waits until the phone is online again.
     */
    internal fun next(ctx: Context, waiting: Boolean?) {
        val left = platform(ctx).prefs("ready").getString("phone-left", null)?.toLongOrNull() ?: 0L
        if (waiting == false || shown || !enabled(ctx) || System.currentTimeMillis() - left > FOR_MS) { alarm(ctx, null); return }
        if (waiting == true) { alarm(ctx, LATER_MS); return }
        alarm(ctx, null)
        ctx.getSystemService(JobScheduler::class.java)?.schedule(JobInfo.Builder(ONLINE, ComponentName(ctx, ReadyJob::class.java))
            .setMinimumLatency(FIRST_MS).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build())
    }

    /**
     * One look: posts a notification for each film that became ready. True while something of theirs is still on its
     * way, false once nothing is, null when the server couldn't be reached.
     */
    internal suspend fun check(ctx: Context): Boolean? {
        if (shown || !enabled(ctx)) return false
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        // without permission nothing is marked as told, so the app still says it when it is opened
        if (!nm.areNotificationsEnabled()) return false
        val p = platform(ctx)
        app.sykino.client.ui.Words.ready(p.prefs("settings"))
        val session = Session(p.prefs("session"))
        val check = ReadyCheck(p.prefs("ready"), session.serverId, session.userId, "phone")
        val requests = Requests(Jellyfin(session, p.deviceName))
        // new episodes of the shows they follow, whether or not Seerr answers
        if (p.prefs("settings").getBoolean("episodeAlerts", true)) runCatching { episodes(ctx, nm, p, session, requests) }
        val api = Jellyfin(session, p.deviceName)
        val look = check.look(requests.seerr(), requests.known, api.muted(app.sykino.client.data.READY_MUTED)) ?: return null
        val readyIds = look.fresh.map { it.id }.toSet()
        val approved = look.approved.filter { it.id !in readyIds }
        // the bell keeps them for when the app is opened
        val inbox = p.prefs("inbox"); val owner = app.sykino.client.data.Inbox.owner(session.serverId, session.userId)
        ReadyCheck.together(look.fresh).forEach { app.sykino.client.data.Inbox.keepRequest(inbox, owner, it, ready = true) }
        ReadyCheck.together(approved).forEach { app.sykino.client.data.Inbox.keepRequest(inbox, owner, it, ready = false) }
        if (look.fresh.isNotEmpty() || approved.isNotEmpty()) post(ctx, nm, ReadyCheck.together(look.fresh), ReadyCheck.together(approved))
        check.told(look.fresh); check.told(look.approved, approved = true)
        // said once: the app doesn't show it again as a card when it's opened
        if (look.fresh.isNotEmpty() || approved.isNotEmpty()) ReadyCheck(p.prefs("ready"), session.serverId, session.userId)
            .run { told(look.fresh); told(approved, approved = true) }
        return look.waiting
    }

    /**
     * New episodes of the shows they follow (see [app.sykino.client.data.EpisodeCheck]): "MobLand · S2:E3 · Its name",
     * the show's poster, a tap opens the episode; several shows at once fold into one. Kept in the bell too.
     */
    private suspend fun episodes(ctx: Context, nm: NotificationManager, p: AndroidPlatform, session: Session, requests: Requests) {
        val api = Jellyfin(session, p.deviceName)
        val ep = app.sykino.client.data.EpisodeCheck(p.prefs("ready"), session.serverId, session.userId)
        val news = ep.look(api, runCatching { requests.seerr() }.getOrNull()) ?: return
        if (news.isEmpty()) return
        val inbox = p.prefs("inbox"); val owner = app.sykino.client.data.Inbox.owner(session.serverId, session.userId)
        news.forEach { n -> app.sykino.client.data.Inbox.keep(inbox, owner, app.sykino.client.data.Inbox.Kind.Episodes, n.stamp,
            app.sykino.client.data.EpisodeCheck.sentence(n), n.link, n.poster) }
        nm.createNotificationChannel(NotificationChannel(EPISODES, t("New episodes"), NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = t("When a show or film series you watch has something new ready to watch") })
        val icon = ctx.resources.getIdentifier("ic_launcher_monochrome", "drawable", ctx.packageName).takeIf { it != 0 } ?: android.R.drawable.stat_notify_more
        fun open(code: Int, item: String) = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)?.putExtra(OPEN_ITEM, item)
            ?.let { PendingIntent.getActivity(ctx, code, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        fun base(code: Int, item: String) = Notification.Builder(ctx, EPISODES).setSmallIcon(icon).setColor(ACCENT)
            .setContentIntent(open(code, item)).setAutoCancel(true).setCategory(Notification.CATEGORY_RECOMMENDATION)
        if (news.size == 1) {
            val n = news[0]
            nm.notify("ep", n.seriesId.hashCode(), base(n.seriesId.hashCode(), n.link)
                .setContentTitle(n.series).setContentText(if (n.count == 1 && n.newSeason == null) n.line else t(n.line))
                .apply { poster(n.poster)?.let { setLargeIcon(it) } }.build())
        } else {
            val posters = PosterStrip.posters(news.map { it.poster })
            val names = app.sykino.client.ui.namesInWords(news.map { it.series })
            val b = base(7105, news[0].link).setContentTitle(t(if (news.any { it.film }) "New for you" else "New episodes")).setContentText(names)
            posters.firstOrNull()?.let { b.setLargeIcon(it) }
            val strip = PosterStrip.strip(posters)
            if (strip != null) b.setStyle(Notification.BigPictureStyle().bigPicture(strip).setSummaryText(names).bigLargeIcon(null as android.graphics.Bitmap?))
            else b.setStyle(Notification.InboxStyle().also { st -> news.take(6).forEach { st.addLine(app.sykino.client.data.EpisodeCheck.sentence(it)) } })
            nm.notify("ep", 0, b.build())
        }
        ep.told(news)
    }

    private const val EPISODES = "episodes"

    /** The open app shows its own card instead (SykinoApp); kept for the platform hook. */
    fun notifyNow(ctx: Context, list: List<FilmRequest>) {}

    /**
     * One quiet card per film: its name, one short line ("Ready to watch", "Approved · downloading") and its
     * poster; a tap opens its page. Several ready at once fold into one.
     */
    private suspend fun post(ctx: Context, nm: NotificationManager, ready: List<FilmRequest>, approved: List<FilmRequest>) {
        nm.createNotificationChannel(NotificationChannel(CHANNEL, t("Your requests"), NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = t("When a film or show you asked for is approved or ready to watch") })
        val icon = ctx.resources.getIdentifier("ic_launcher_monochrome", "drawable", ctx.packageName).takeIf { it != 0 } ?: android.R.drawable.stat_notify_more
        fun open(code: Int, item: String?) = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)?.apply { item?.let { putExtra(OPEN_ITEM, it) } }
            ?.let { PendingIntent.getActivity(ctx, code, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        fun base(code: Int, item: String?) = Notification.Builder(ctx, CHANNEL).setSmallIcon(icon).setColor(ACCENT)
            .setContentIntent(open(code, item)).setAutoCancel(true).setCategory(Notification.CATEGORY_RECOMMENDATION)
        suspend fun note(r: FilmRequest, line: String) = nm.notify(r.id, base(r.id, app.sykino.client.data.Inbox.Find.of(r.tv, r.title.ifBlank { "Your request" }, r.jellyfinId))
            .setContentTitle(r.title.ifBlank { t("Your request") }).setContentText(t(line))
            .apply { poster(r.poster)?.let { setLargeIcon(it) } }.build())
        // two or more of a kind: one notification with their posters side by side, not one each
        suspend fun pile(list: List<FilmRequest>, id: Int, title: String, line: String) {
            val posters = PosterStrip.posters(list.map { it.poster })
            val names = app.sykino.client.ui.namesInWords(list.map { it.title.ifBlank { t("Your request") } })
            val b = base(id, null).setContentTitle(t(title)).setContentText(names)
            posters.firstOrNull()?.let { b.setLargeIcon(it) }
            val strip = PosterStrip.strip(posters)
            if (strip != null) b.setStyle(Notification.BigPictureStyle().bigPicture(strip).setSummaryText(t(line)).bigLargeIcon(null as android.graphics.Bitmap?))
            else b.setStyle(Notification.InboxStyle().also { s -> list.take(6).forEach { s.addLine(it.title) } })
            nm.notify(id, b.build())
        }
        if (ready.size == 1) note(ready[0], "Ready to watch")
        else if (ready.size >= 2) pile(ready, 0, "${ready.size} of your requests are ready to watch", "In your library now")
        if (approved.size == 1) note(approved[0], "Approved \u00b7 downloading")
        else if (approved.size >= 2) pile(approved, -1, "${approved.size} of your requests were approved", "Downloading · you'll hear when they're ready")
    }

    /** The poster as a small picture for the notification, or null when it can't be had quickly. */
    private suspend fun poster(url: String?): android.graphics.Bitmap? = if (url == null) null else withContext(Dispatchers.IO) {
        runCatching {
            okhttp3.OkHttpClient.Builder().callTimeout(6, java.util.concurrent.TimeUnit.SECONDS).build()
                .newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r -> r.body.bytes() }
                .let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
        }.getOrNull()
    }

    private fun t(en: String) = app.sykino.client.ui.Words.tr(en)

    /** The intent extra with the Jellyfin id of the film a notification opens. */
    const val OPEN_ITEM = "openItem"
}

/**
 * One look for [ReadyAlerts] when its alarm goes off, then the next alarm. Android gives a woken app about ten seconds
 * (with the network) here; a look that takes longer, or finds no server, is left to a job once the phone is online.
 */
class ReadyAlarm : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            // (nothing here may bring the app down in the background: a look that fails is simply left for the next one)
            try {
                val waiting = kotlinx.coroutines.withTimeoutOrNull(9_000) { runCatching { ReadyAlerts.check(ctx) }.getOrNull() }
                runCatching { ReadyAlerts.next(ctx, waiting) }
            } finally { runCatching { pending.finish() } }
        }
    }
}

/** The job that looks once the phone is online again, after an alarm's look couldn't reach the server. */
private const val ONLINE = 7104

/** Runs one look for [ReadyAlerts]. */
class ReadyJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val ctx = applicationContext
        work = CoroutineScope(Dispatchers.IO).launch {
            val waiting = runCatching { ReadyAlerts.check(ctx) }.getOrNull()
            if (params.jobId == ONLINE) runCatching { ReadyAlerts.next(ctx, waiting) }
            runCatching { jobFinished(params, false) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return false }
}

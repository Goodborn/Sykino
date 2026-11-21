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

/**
 * Tells a phone's owner what came in while Sykino is closed, the phone is locked or another app is in front: a film or
 * show they asked for approved or ready, new episodes of shows they watch, and (admins) someone asking for a film.
 *
 * Jellyfin can't push to a phone (Netflix's notices come over Google's push service, which costs a phone nothing), so
 * the phone looks itself, as lightly as the polite apps that have to: once an hour (Settings' Look while closed: every
 * 30 or 15 minutes for those who want it sooner), every 15 minutes only while something they asked for is on its way,
 * nothing at night (23:00 to 08:00: the night's news comes in one notice in the morning), and with battery saver on
 * it never wakes the phone for it (it looks the next time the phone is woken anyway). Each look is a few small
 * questions to the server, done in seconds. Set again after a restart or an update ([ReadyBoot]); a job every couple
 * of hours is only the backstop. (The looks used to run on that job alone once half a day had passed, or nothing was on its way,
 * and Android holds such jobs back for hours on a phone left alone: notices came late, or all at once as the app was
 * opened, which made them useless.) While Sykino is in front it says it with its own cards instead.
 */
object ReadyAlerts {
    private const val EVERY = 7101
    private const val BACKSTOP_MS = 2 * 60 * 60_000L
    /** the first look after leaving the app */
    private const val FIRST_MS = 10 * 60_000L
    /** while something asked for is on its way */
    private const val SOON_MS = 15 * 60_000L
    private const val CHANNEL = "ready"
    private const val ACCENT = 0xFFE8C27E.toInt()

    /** Sykino is on screen (set by the activity); a look then leaves the telling to the app. */
    @Volatile var shown = false

    private fun platform(ctx: Context) = AndroidPlatform(ctx.applicationContext, "", 0)

    /** How often it looks while nothing's on its way: Settings' Look while closed (15, 30 or 60 minutes). */
    private fun minutes(ctx: Context) = platform(ctx).prefs("settings").getInt("checkMinutes", 60).let { if (it in listOf(15, 30, 60)) it else 60 }

    /** Night: no looks and no notices, from 23:00 until 08:00 on the phone's clock. */
    private fun night(at: java.time.LocalDateTime = java.time.LocalDateTime.now()) = at.hour >= 23 || at.hour < 8

    /** [inMs] from now, or, when that falls in the night, a few minutes after 08:00 (not all phones on the stroke of eight). */
    private fun skipNight(inMs: Long): Long {
        val at = java.time.LocalDateTime.now().plusNanos(inMs * 1_000_000)
        if (!night(at)) return inMs
        val morning = (if (at.hour >= 23) at.toLocalDate().plusDays(1) else at.toLocalDate()).atTime(8, (0..14).random())
        return java.time.Duration.between(java.time.LocalDateTime.now(), morning).toMillis().coerceAtLeast(inMs)
    }

    /** Someone is signed in on a phone (a TV only says things while Sykino is open). */
    fun enabled(ctx: Context): Boolean {
        val p = platform(ctx)
        if (p.isTv) return false
        return Session(p.prefs("session")).signedIn
    }

    /**
     * Sets the looks going (or stops them) to match who's signed in. Cheap to call; a look already set keeps its time.
     * [force]: set again whatever was set (a restart or an update cleared Android's alarms).
     */
    fun sync(ctx: Context, force: Boolean = false) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        // (7102 and 7103 were the quick looks of older versions; 7110 the admins' own job, now part of this look)
        js.cancel(7102); js.cancel(7103); js.cancel(7110)
        if (!enabled(ctx)) { js.cancel(EVERY); js.cancel(ONLINE); alarm(ctx, null); return }
        if (js.getPendingJob(EVERY)?.intervalMillis != BACKSTOP_MS) js.schedule(
            JobInfo.Builder(EVERY, ComponentName(ctx, ReadyJob::class.java))
                .setPeriodic(BACKSTOP_MS).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
        // (when the last one was set for is kept: Android can't be asked whether an alarm is still waiting, and one lost
        // with the app stopped would leave the phone silent until Sykino was opened again)
        val at = platform(ctx).prefs("ready").getString("alarm-at", null)?.toLongOrNull() ?: 0L
        val now = System.currentTimeMillis()
        if (force || at < now - 60_000L || (at > now + 70 * 60_000L && !night(java.time.LocalDateTime.now().plusMinutes(70)))) alarm(ctx, minutes(ctx) * 60_000L)
    }

    /** The app was just left: the first look soon, then on from there. */
    fun leftApp(ctx: Context) {
        if (!enabled(ctx)) return
        alarm(ctx, FIRST_MS)
    }

    private fun alarmIntent(ctx: Context, flags: Int) =
        PendingIntent.getBroadcast(ctx, 0, Intent(ctx, ReadyAlarm::class.java), PendingIntent.FLAG_IMMUTABLE or flags)

    /**
     * The next look in [inMs] (null: none), by an alarm Android lets through while the phone sleeps (at most one every
     * nine minutes or so, and it needs no special permission). One alarm at a time: a new one replaces the last.
     */
    internal fun alarm(ctx: Context, inMs: Long?) {
        val am = ctx.getSystemService(android.app.AlarmManager::class.java) ?: return
        val prefs = platform(ctx).prefs("ready")
        if (inMs == null) { alarmIntent(ctx, PendingIntent.FLAG_NO_CREATE)?.let { am.cancel(it); it.cancel() }; prefs.putString("alarm-at", null); return }
        val wait = skipNight(inMs)
        prefs.putString("alarm-at", (System.currentTimeMillis() + wait).toString())
        // battery saver on (and not charging): it doesn't wake the phone, it goes off the next time the phone is woken
        val power = ctx.getSystemService(android.os.PowerManager::class.java)
        val charging = ctx.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0)?.let { it != 0 } ?: false
        val type = if (power?.isPowerSaveMode == true && !charging) android.app.AlarmManager.ELAPSED_REALTIME else android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP
        am.setAndAllowWhileIdle(type, android.os.SystemClock.elapsedRealtime() + wait, alarmIntent(ctx, PendingIntent.FLAG_UPDATE_CURRENT))
    }

    /** After a look: the next one, sooner while something asked for is on its way ([waiting]). */
    internal fun next(ctx: Context, waiting: Boolean?) {
        if (!enabled(ctx)) { alarm(ctx, null); return }
        alarm(ctx, if (waiting == true) minOf(SOON_MS, minutes(ctx) * 60_000L) else minutes(ctx) * 60_000L)
    }

    /**
     * Whether Sykino is on screen right now. [shown] is set by the activity; this also catches the moment the app is
     * being opened, before the activity says so (a look that ran then posted notices just as the app came up).
     */
    private fun inFront(ctx: Context): Boolean = shown || runCatching {
        val info = android.app.ActivityManager.RunningAppProcessInfo()
        android.app.ActivityManager.getMyMemoryState(info)
        info.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }.getOrDefault(false)

    /**
     * One look at everything: new episodes, requests approved or ready, and (admins) requests waiting. True while
     * something asked for is still on its way, false once nothing is, null when the server couldn't be reached.
     */
    internal suspend fun checkAll(ctx: Context): Boolean? {
        if (inFront(ctx) || night()) return false
        val waiting = runCatching { check(ctx) }.getOrNull()
        runCatching { RequestAlerts.check(ctx) }
        return waiting
    }

    /**
     * One look: posts a notification for each film that became ready. True while something of theirs is still on its
     * way, false once nothing is, null when the server couldn't be reached.
     */
    internal suspend fun check(ctx: Context): Boolean? {
        if (inFront(ctx) || !enabled(ctx)) return false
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
        // opened meanwhile: the app's cards say it
        if (inFront(ctx)) return look.waiting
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

    /** New episodes of the shows they follow (see [app.sykino.client.data.EpisodeCheck]). Kept in the bell too. */
    private suspend fun episodes(ctx: Context, nm: NotificationManager, p: AndroidPlatform, session: Session, requests: Requests) {
        val api = Jellyfin(session, p.deviceName)
        val ep = app.sykino.client.data.EpisodeCheck(p.prefs("ready"), session.serverId, session.userId)
        val news = ep.look(api, runCatching { requests.seerr() }.getOrNull()) ?: return
        if (news.isEmpty() || inFront(ctx)) return
        val inbox = p.prefs("inbox"); val owner = app.sykino.client.data.Inbox.owner(session.serverId, session.userId)
        news.forEach { n -> app.sykino.client.data.Inbox.keep(inbox, owner, app.sykino.client.data.Inbox.Kind.Episodes, n.stamp,
            app.sykino.client.data.EpisodeCheck.sentence(n), n.link, n.poster) }
        nm.createNotificationChannel(NotificationChannel(EPISODES, t("New episodes"), NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = t("When a show or film series you watch has something new ready to watch") })
        Simple.post(ctx, nm, EPISODES, "ep",
            news.map { n -> Simple.Entry(n.series, if (n.count == 1 && n.newSeason == null) n.line else t(n.line), n.link) },
            many = { t(if (news.any { it.film }) "New for you" else "New episodes") })
        ep.told(news)
    }

    private const val EPISODES = "episodes"

    /** The open app shows its own card instead (SykinoApp); kept for the platform hook. */
    fun notifyNow(ctx: Context, list: List<FilmRequest>) {}

    /** "Dune · Ready to watch", "Alien · Request approved"; several of a kind fold into one. */
    private fun post(ctx: Context, nm: NotificationManager, ready: List<FilmRequest>, approved: List<FilmRequest>) {
        nm.createNotificationChannel(NotificationChannel(CHANNEL, t("Your requests"), NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = t("When a film or show you asked for is approved or ready to watch") })
        fun entry(r: FilmRequest, line: String) = Simple.Entry(r.title.ifBlank { t("Your request") }, t(line),
            app.sykino.client.data.Inbox.Find.of(r.tv, r.title.ifBlank { "Your request" }, r.jellyfinId))
        if (ready.isNotEmpty()) Simple.post(ctx, nm, CHANNEL, "ready", ready.map { entry(it, "Ready to watch") }, many = { t("Ready to watch") })
        if (approved.isNotEmpty()) Simple.post(ctx, nm, CHANNEL, "approved", approved.map { entry(it, "Request approved") }, many = { t("Requests approved") })
    }

    private fun t(en: String) = app.sykino.client.ui.Words.tr(en)

    /** The intent extra with the Jellyfin id of the film a notification opens. */
    const val OPEN_ITEM = "openItem"
}

/**
 * Sykino's notifications on a phone, kept plain: the app's name and icon (Android's own), a title and one short line,
 * nothing else. One of a kind ([tag]) at a time: a second while the first is still there folds both into one
 * ("New episodes · MobLand, The Bear"), its lines listed when it's pulled open, instead of a pile of notifications.
 */
internal object Simple {
    private const val ACCENT = 0xFFE8C27E.toInt()
    private const val LINES = "app.sykino.lines"

    /** One thing to tell: its name, a short line, and what a tap opens (null: just the app). */
    data class Entry(val title: String, val line: String, val open: String?)

    fun icon(ctx: Context) =
        ctx.resources.getIdentifier("ic_launcher_monochrome", "drawable", ctx.packageName).takeIf { it != 0 } ?: android.R.drawable.stat_notify_more

    fun open(ctx: Context, code: Int, item: String?): PendingIntent? = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)?.apply { item?.let { putExtra(ReadyAlerts.OPEN_ITEM, it) } }
        ?.let { PendingIntent.getActivity(ctx, code, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }

    fun post(ctx: Context, nm: NotificationManager, channel: String, tag: String, fresh: List<Entry>, many: () -> String) {
        if (fresh.isEmpty()) return
        // what the one still showing said (each line "Name · line"), so nothing told earlier is lost by folding
        val before = runCatching { nm.activeNotifications.firstOrNull { it.tag == tag }?.notification?.extras?.getCharSequenceArray(LINES) }
            .getOrNull()?.map { it.toString() }.orEmpty()
        val lines = (fresh.map { "${it.title} · ${it.line}" } + before).distinct()
        val names = (fresh.map { it.title } + before.map { it.substringBefore(" · ") }).distinct()
        val b = Notification.Builder(ctx, channel).setSmallIcon(icon(ctx)).setColor(ACCENT).setAutoCancel(true)
            .setCategory(Notification.CATEGORY_RECOMMENDATION).setShowWhen(true)
            .addExtras(android.os.Bundle().apply { putCharSequenceArray(LINES, lines.toTypedArray()) })
        if (lines.size == 1) {
            val e = fresh[0]
            b.setContentTitle(e.title).setContentText(e.line).setContentIntent(open(ctx, tag.hashCode(), e.open))
        } else {
            b.setContentTitle(many()).setContentText(app.sykino.client.ui.namesInWords(names))
                .setStyle(Notification.InboxStyle().also { st -> lines.take(6).forEach { st.addLine(it) }; if (lines.size > 6) st.setSummaryText("+${lines.size - 6}") })
                .setContentIntent(open(ctx, tag.hashCode(), null))
        }
        nm.notify(tag, 0, b.build())
    }
}

/**
 * One look when [ReadyAlerts]' alarm goes off, then the next alarm. Android gives a woken app about ten seconds (with
 * the network) here; a look that takes longer is finished by a job that runs straight away (an expedited one, which
 * Android lets run even while the phone sleeps).
 */
class ReadyAlarm : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            // (nothing here may bring the app down in the background: a look that fails is simply left for the next one)
            try {
                val done = kotlinx.coroutines.withTimeoutOrNull(9_000) { listOf(ReadyAlerts.checkAll(ctx)) }
                if (done == null) runCatching { finishLater(ctx) }
                runCatching { ReadyAlerts.next(ctx, done?.get(0)) }
            } finally { runCatching { pending.finish() } }
        }
    }

    /** The look ran out of the alarm's few seconds (a slow link, a sleepy Wi-Fi): a job does it again, with more time. */
    private fun finishLater(ctx: Context) {
        val b = JobInfo.Builder(ONLINE, ComponentName(ctx, ReadyJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        if (android.os.Build.VERSION.SDK_INT >= 31) b.setExpedited(true)
        ctx.getSystemService(JobScheduler::class.java)?.schedule(b.build())
    }
}

/** After a restart or an update (both clear Android's alarms): the looks set going again. */
class ReadyBoot : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            intent.action != "android.intent.action.QUICKBOOT_POWERON") return
        val ctx = context.applicationContext
        val pending = goAsync()
        Thread({ try { runCatching { ReadyAlerts.sync(ctx, force = true) } } finally { runCatching { pending.finish() } } }, "alerts").start()
    }
}

/** The job that finishes a look the alarm's few seconds couldn't. */
private const val ONLINE = 7104

/** Runs one look for [ReadyAlerts] (the backstop every couple of hours, or a look the alarm couldn't finish). */
class ReadyJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val ctx = applicationContext
        work = CoroutineScope(Dispatchers.IO).launch {
            runCatching { ReadyAlerts.checkAll(ctx) }
            // (an alarm is always set while someone's signed in: one lost, after a force stop say, is set again here)
            runCatching { ReadyAlerts.sync(ctx) }
            runCatching { jobFinished(params, false) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return false }
}

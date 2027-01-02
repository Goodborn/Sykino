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
 * the phone looks itself, as lightly as the polite apps that have to: once an hour, every 15 minutes only while
 * something they asked for is on its way,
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

    /** How often it looks while nothing's on its way: once an hour. */
    @Suppress("UNUSED_PARAMETER") private fun minutes(ctx: Context) = 60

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
        val look = check.look(requests.seerr(), requests.known, api.muted(app.sykino.client.data.READY_MUTED), api.onServer) ?: return null
        // opened meanwhile: the app's cards say it
        if (inFront(ctx)) return look.waiting
        val readyIds = look.fresh.map { it.id }.toSet()
        val approved = look.approved.filter { it.id !in readyIds }
        // the bell keeps them for when the app is opened
        val inbox = p.prefs("inbox"); val owner = app.sykino.client.data.Inbox.owner(session.serverId, session.userId)
        // (known first: what another of their devices said, read or cleared isn't said here again)
        app.sykino.client.data.BellSync.sync(api, inbox, owner)
        val say = look.unsaid(inbox, owner)
        ReadyCheck.together(look.fresh).forEach { app.sykino.client.data.Inbox.keepRequest(inbox, owner, it, ready = true) }
        ReadyCheck.together(approved).forEach { app.sykino.client.data.Inbox.keepRequest(inbox, owner, it, ready = false) }
        look.stuck.forEach { app.sykino.client.data.Inbox.keepRequest(inbox, owner, it, ready = false, stuck = true, notOut = it.id in look.notOut) }
        val sayYes = ReadyCheck.together(say.approved.filter { it.id !in readyIds }); val sayReady = ReadyCheck.together(say.fresh)
        if (sayReady.isNotEmpty() || sayYes.isNotEmpty() || say.stuck.isNotEmpty()) {
            post(ctx, nm, owner, sayReady, sayYes, say.stuck, look.notOut)
            app.sykino.client.data.Inbox.seen(inbox, owner, sayReady.flatMap { r -> r.ids.map { "ready:$it" } } + sayYes.flatMap { r -> r.ids.map { "yes:$it" } } +
                say.stuck.map { "stuck:${it.id}" }, app.sykino.client.data.BellSync.Seen.Said)
            app.sykino.client.data.BellSync.sync(api, inbox, owner)
        }
        check.told(look.fresh); check.told(look.approved, approved = true); check.told(look.stuck, stuck = true)
        // said once: the app doesn't show it again as a card when it's opened
        if (look.fresh.isNotEmpty() || approved.isNotEmpty() || look.stuck.isNotEmpty()) ReadyCheck(p.prefs("ready"), session.serverId, session.userId)
            .run { told(look.fresh); told(approved, approved = true); told(look.stuck, stuck = true) }
        return look.waiting
    }

    /** New episodes of the shows they follow (see [app.sykino.client.data.EpisodeCheck]). Kept in the bell too. */
    private suspend fun episodes(ctx: Context, nm: NotificationManager, p: AndroidPlatform, session: Session, requests: Requests) {
        val api = Jellyfin(session, p.deviceName)
        val ep = app.sykino.client.data.EpisodeCheck(p.prefs("ready"), session.serverId, session.userId)
        val all = ep.look(api, runCatching { requests.seerr() }.getOrNull()) ?: return
        if (all.isEmpty() || inFront(ctx)) return
        val inbox = p.prefs("inbox"); val owner = app.sykino.client.data.Inbox.owner(session.serverId, session.userId)
        app.sykino.client.data.BellSync.sync(api, inbox, owner)
        val news = all.mapNotNull { it.unsaid(inbox, owner) }
        all.map { it.unsaid(inbox, owner) ?: it }.forEach { n -> app.sykino.client.data.Inbox.keep(inbox, owner, app.sykino.client.data.Inbox.Kind.Episodes, n.stamp,
            app.sykino.client.data.EpisodeCheck.sentence(n), n.link, n.poster, n.stamps) }
        if (news.isEmpty()) { ep.told(all); return }
        nm.createNotificationChannel(NotificationChannel(EPISODES, t("New episodes"), NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = t("When a show or film series you watch has something new ready to watch") })
        Simple.post(ctx, nm, EPISODES, "episodes",
            news.map { n -> Simple.Entry(n.stamp, n.series, if (n.count == 1 && n.newSeason == null) n.line else t(n.line), n.link, n.poster, if (n.film) "film" else "episode", owner, n.stamps) }
        ) { kinds -> t(if ("film" in kinds) "New for you" else "New episodes") }
        ep.told(all)
        app.sykino.client.data.Inbox.seen(inbox, owner, news.flatMap { it.stamps }, app.sykino.client.data.BellSync.Seen.Said)
        app.sykino.client.data.BellSync.sync(api, inbox, owner)
    }

    private const val EPISODES = "episodes"

    /** The open app shows its own card instead (SykinoApp); kept for the platform hook. */
    fun notifyNow(ctx: Context, list: List<FilmRequest>) {}

    /**
     * "Dune · Ready to watch", "Alien · Request approved", each with its poster; a tap opens its page (one approved
     * that isn't on the server yet: its request's page). Ready and approved ones are one group.
     */
    private suspend fun post(ctx: Context, nm: NotificationManager, owner: String, ready: List<FilmRequest>, approved: List<FilmRequest>,
                             stuck: List<FilmRequest> = emptyList(), notOut: Set<Int> = emptySet()) {
        nm.createNotificationChannel(NotificationChannel(CHANNEL, t("Your requests"), NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = t("When a film or show you asked for is approved or ready to watch") })
        fun name(r: FilmRequest) = r.title.ifBlank { t("Your request") }
        fun page(r: FilmRequest) = if (r.jellyfinId == null && r.tmdbId > 0) app.sykino.client.ui.Arrivals.wanted(r.tv, r.tmdbId, name(r))
            else app.sykino.client.data.Inbox.Find.of(r.tv, r.title.ifBlank { "Your request" }, r.jellyfinId)
        Simple.post(ctx, nm, CHANNEL, "requests",
            ready.map { Simple.Entry("ready:${it.id}", name(it), t("Ready to watch"), page(it), it.poster, "ready", owner, it.ids.map { id -> "ready:$id" }) } +
                approved.map { Simple.Entry("approved:${it.id}", name(it), t("Request approved"), page(it), it.poster, "approved", owner, it.ids.map { id -> "yes:$id" }) } +
                stuck.map { Simple.Entry("stuck:${it.id}", name(it), t(ReadyCheck.stuckLine(it.id in notOut)), page(it), it.poster, "stuck", owner, listOf("stuck:${it.id}")) }
        ) { kinds -> when {
            kinds.all { it == "ready" } -> t("Ready to watch")
            kinds.all { it == "approved" } -> t("Requests approved")
            else -> t("Your requests")
        } }
    }

    private fun t(en: String) = app.sykino.client.ui.Words.tr(en)

    /**
     * Debug builds only (the "notifytest" launch extra): sample notifications of every kind, to see how they look.
     * [stage] "1": one of each; "2": a second of each, so they group. [server]: where the sample posters come from.
     */
    suspend fun samples(ctx: Context, stage: String, server: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        fun pic(id: String) = "$server/Items/$id/Images/Primary?maxWidth=200"
        nm.createNotificationChannel(NotificationChannel(CHANNEL, t("Your requests"), NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(EPISODES, t("New episodes"), NotificationManager.IMPORTANCE_DEFAULT))
        val requests = { k: List<String> -> when { k.all { it == "ready" } -> "Ready to watch"; k.all { it == "approved" } -> "Requests approved"; else -> "Your requests" } }
        if (stage == "all") { samples(ctx, "1", server); samples(ctx, "2", server); return }
        if (stage == "1") {
            Simple.post(ctx, nm, CHANNEL, "requests", listOf(Simple.Entry("ready:1", "Big Buck Bunny", "Ready to watch", null, pic("3fd07fff9796e0d0256ae49f3ec1fdc6"), "ready")), requests)
            Simple.post(ctx, nm, EPISODES, "episodes", listOf(Simple.Entry("ep:1", "Charge", "S1:E2 · The Chase", null, pic("b186203619e4c1aec4642acf5e91b69a"), "episode"))) { "New episodes" }
        } else {
            Simple.post(ctx, nm, CHANNEL, "requests", listOf(Simple.Entry("approved:2", "Cosmos Laundromat", "Request approved", null, pic("9bf7911e7e61ccb5e0ac16cef8127d7f"), "approved")), requests)
            Simple.post(ctx, nm, EPISODES, "episodes", listOf(Simple.Entry("ep:2", "Coffee Run", "3 new episodes", null, pic("cb59a41a739d9df808e21ee4a1ba50ae"), "episode"))) { "New episodes" }
        }
    }

    /** The intent extra with the Jellyfin id of the film a notification opens. */
    const val OPEN_ITEM = "openItem"
    /** The intent extras saying which of the bell's notices ([STAMPS]) of whose bell ([OWNER]) a notification was. */
    const val STAMPS = "bellStamps"
    const val OWNER = "bellOwner"

    /** A notification was tapped or swiped away ([intent] is its own): read, so the bell doesn't call it new. */
    fun noticeSeen(ctx: Context, intent: Intent?): String? {
        val owner = intent?.getStringExtra(OWNER) ?: return null
        val stamps = intent.getStringArrayExtra(STAMPS)?.toList().orEmpty()
        intent.removeExtra(OWNER); intent.removeExtra(STAMPS)
        app.sykino.client.data.Inbox.seen(platform(ctx).prefs("inbox"), owner, stamps, app.sykino.client.data.BellSync.Seen.Read)
        return owner
    }

    /** What was read on this phone, on their other devices too. */
    internal suspend fun shareSeen(ctx: Context, owner: String) {
        val p = platform(ctx)
        val session = Session(p.prefs("session"))
        if (session.signedIn && app.sykino.client.data.Inbox.owner(session.serverId, session.userId) == owner)
            app.sykino.client.data.BellSync.sync(Jellyfin(session, p.deviceName), p.prefs("inbox"), owner)
    }
}

/** A notification was swiped away (or cleared with all the others): read in the bell, on all their devices. */
class NoticeGone : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        val owner = runCatching { ReadyAlerts.noticeSeen(ctx, intent) }.getOrNull() ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            // (one that doesn't get through goes along with the next look)
            try { runCatching { kotlinx.coroutines.withTimeoutOrNull(8_000) { ReadyAlerts.shareSeen(ctx, owner) } } }
            finally { runCatching { pending.finish() } }
        }
    }
}

/**
 * Sykino's notifications on a phone, kept plain: Sykino's logo (Android puts the app's name beside it), a title, one
 * short line and a small poster. A tap opens that film's, show's or request's page. Two or more of a kind sit together
 * as one group Android folds up ("Ready to watch · Dune and Alien"), each still opening its own page when pulled open.
 */
internal object Simple {
    private const val ACCENT = 0xFFE8C27E.toInt()
    private const val KIND = "app.sykino.kind"

    /**
     * One thing to tell: [key] (the same one again replaces it), its name, a short line, what a tap opens (null: just
     * the app), its poster, and its [kind] (for the group's heading). [owner] and [stamps]: whose bell has it, and as what.
     */
    data class Entry(val key: String, val title: String, val line: String, val open: String?, val poster: String?, val kind: String,
                     val owner: String? = null, val stamps: List<String> = emptyList())

    fun icon(ctx: Context) =
        ctx.resources.getIdentifier("ic_launcher_monochrome", "drawable", ctx.packageName).takeIf { it != 0 } ?: android.R.drawable.stat_notify_more

    private fun Intent.about(e: Entry?) = apply {
        if (e?.owner != null) putExtra(ReadyAlerts.OWNER, e.owner).putExtra(ReadyAlerts.STAMPS, e.stamps.toTypedArray())
    }

    fun open(ctx: Context, code: Int, item: String?, about: Entry? = null): PendingIntent? = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)?.apply { item?.let { putExtra(ReadyAlerts.OPEN_ITEM, it) }; about(about) }
        ?.let { PendingIntent.getActivity(ctx, code, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }

    /** Small posters for the notifications, fetched side by side, never holding the look up for more than a few seconds. */
    suspend fun posters(urls: List<String?>): List<android.graphics.Bitmap?> {
        val out = arrayOfNulls<android.graphics.Bitmap>(urls.size)
        kotlinx.coroutines.withTimeoutOrNull(3_500) {
            kotlinx.coroutines.coroutineScope {
                urls.forEachIndexed { i, u -> if (u != null) launch(Dispatchers.IO) { out[i] = runCatching {
                    CLIENT.newCall(okhttp3.Request.Builder().url(u).build()).execute().use { r -> if (!r.isSuccessful) null else r.body.bytes() }
                        ?.let { b -> android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }) }
                }.getOrNull() } }
            }
        }
        return out.toList()
    }
    private val CLIENT by lazy { okhttp3.OkHttpClient.Builder().callTimeout(3, java.util.concurrent.TimeUnit.SECONDS).build() }

    /**
     * Posts [fresh] into [group] (on [channel]), then the group's own heading once two or more are showing ([heading]:
     * from the kinds showing, e.g. "Ready to watch", or "Requests approved" only when there are several).
     */
    suspend fun post(ctx: Context, nm: NotificationManager, channel: String, group: String, fresh: List<Entry>, heading: (List<String>) -> String) {
        if (fresh.isEmpty()) return
        val pictures = posters(fresh.map { it.poster })
        fresh.forEachIndexed { i, e ->
            val id = (group + e.key).hashCode().let { if (it == 0) 1 else it }
            val b = Notification.Builder(ctx, channel).setSmallIcon(icon(ctx)).setColor(ACCENT).setAutoCancel(true)
                .setCategory(Notification.CATEGORY_RECOMMENDATION).setShowWhen(true).setGroup(group)
                .setContentTitle(e.title).setContentText(e.line).setContentIntent(open(ctx, id, e.open, e))
                .addExtras(android.os.Bundle().apply { putString(KIND, e.kind) })
            pictures.getOrNull(i)?.let { b.setLargeIcon(it) }
            if (e.owner != null) b.setDeleteIntent(PendingIntent.getBroadcast(ctx, id, Intent(ctx, NoticeGone::class.java).about(e),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            nm.notify(group, id, b.build())
        }
        summary(ctx, nm, channel, group, heading)
    }

    /** The group's heading while two or more of it are showing; gone once one or none is left. */
    fun summary(ctx: Context, nm: NotificationManager, channel: String, group: String, heading: (List<String>) -> String) {
        val showing = runCatching { nm.activeNotifications.filter { it.tag == group && it.id != 0 && it.notification.group == group } }.getOrDefault(emptyList())
        if (showing.size < 2) { nm.cancel(group, 0); return }
        val names = showing.mapNotNull { it.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() }
        val kinds = showing.mapNotNull { it.notification.extras.getString(KIND) }
        nm.notify(group, 0, Notification.Builder(ctx, channel).setSmallIcon(icon(ctx)).setColor(ACCENT).setAutoCancel(true)
            .setGroup(group).setGroupSummary(true).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
            .setContentTitle(heading(kinds)).setContentText(app.sykino.client.ui.namesInWords(names))
            .setStyle(Notification.InboxStyle().also { st -> showing.take(6).forEach { sb ->
                val x = sb.notification.extras
                st.addLine("${x.getCharSequence(Notification.EXTRA_TITLE)} · ${x.getCharSequence(Notification.EXTRA_TEXT)}") } })
            .setContentIntent(open(ctx, group.hashCode(), if (group == "asks") app.sykino.client.ui.Arrivals.REQUESTS else null)).build())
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

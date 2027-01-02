// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.AskCheck
import app.sykino.client.data.BellSync
import app.sykino.client.data.EpisodeCheck
import app.sykino.client.data.FilmRequest
import app.sykino.client.data.Inbox
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.ReadyCheck
import app.sykino.client.data.Requests
import app.sykino.client.data.Session
import app.sykino.client.data.answerRequest
import app.sykino.client.data.automationKeys
import app.sykino.client.data.muted
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import platform.BackgroundTasks.BGAppRefreshTask
import platform.BackgroundTasks.BGAppRefreshTaskRequest
import platform.BackgroundTasks.BGTaskScheduler
import platform.Foundation.NSDate
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.writeToFile
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionBadge
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusDenied
import platform.UserNotifications.UNAuthorizationStatusEphemeral
import platform.UserNotifications.UNAuthorizationStatusProvisional
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationAction
import platform.UserNotifications.UNNotificationAttachment
import platform.UserNotifications.UNNotificationCategory
import platform.UserNotifications.UNNotificationCategoryOptionCustomDismissAction
import platform.UserNotifications.UNNotificationDefaultActionIdentifier
import platform.UserNotifications.UNNotificationDismissActionIdentifier
import platform.UserNotifications.UNNotificationPresentationOptionBanner
import platform.UserNotifications.UNNotificationPresentationOptionList
import platform.UserNotifications.UNNotificationPresentationOptionSound
import platform.UserNotifications.UNNotificationPresentationOptions
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationResponse
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter
import platform.UserNotifications.UNUserNotificationCenterDelegateProtocol
import platform.darwin.NSObject

/**
 * The iPhone's notifications: a film they asked for is ready or approved, new episodes of what they watch, and (admins)
 * requests waiting, with Yes and No right on the notification. While Sykino is open its own cards say it. With Sykino
 * closed iOS wakes it now and then for a look (Background App Refresh): how often is iOS's choice, usually a few
 * times a day, and never if it's switched off for Sykino.
 */
@OptIn(ExperimentalForeignApi::class)
object IosAlerts {
    /** The background look's name, as Info.plist lists it (BGTaskSchedulerPermittedIdentifiers). */
    const val TASK = "app.sykino.refresh"
    private const val ASK = "ask"
    private const val NEWS = "news"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val center get() = UNUserNotificationCenter.currentNotificationCenter()
    private val platform get() = iosPlatform

    /** Notifications may not be shown (not asked yet, or turned off), as last seen. */
    var blocked = true
        private set

    /** At start (before the app finishes launching: iOS takes the background look's handler only then). */
    fun start() {
        center.delegate = delegate
        center.setNotificationCategories(setOf(UNNotificationCategory.categoryWithIdentifier(ASK,
            actions = listOf(
                UNNotificationAction.actionWithIdentifier("yes", title = t("Yes"), options = 0u),
                UNNotificationAction.actionWithIdentifier("no", title = t("No"), options = 0u)),
            intentIdentifiers = emptyList<String>(), options = 0u),
            // (iOS only says a notice was swiped away when its kind asks for it)
            UNNotificationCategory.categoryWithIdentifier(NEWS, actions = emptyList<UNNotificationAction>(),
                intentIdentifiers = emptyList<String>(), options = UNNotificationCategoryOptionCustomDismissAction)))
        refresh()
        runCatching {
            BGTaskScheduler.sharedScheduler.registerForTaskWithIdentifier(TASK, usingQueue = null) { task ->
                (task as? BGAppRefreshTask)?.let(::run)
            }
        }
    }

    /** Looks again whether notifications may be shown (they can be turned off in Settings meanwhile). */
    fun refresh() = center.getNotificationSettingsWithCompletionHandler { s ->
        val st = s?.authorizationStatus
        blocked = !(st == UNAuthorizationStatusAuthorized || st == UNAuthorizationStatusProvisional || st == UNAuthorizationStatusEphemeral)
        denied = st == UNAuthorizationStatusDenied
    }
    private var denied = false

    /** iOS's own question; once said no to, only Settings can turn them on, so that opens instead. */
    fun ask() {
        if (denied) { platform.openUrl(UIApplicationOpenSettingsURLString); return }
        center.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound or UNAuthorizationOptionBadge) { _, _ -> refresh() }
    }

    /** Asks iOS for the next look with Sykino closed, in a quarter of an hour at the soonest (iOS picks when). */
    fun schedule() {
        if (!Session(platform.prefs("session")).signedIn) return
        runCatching {
            val r = BGAppRefreshTaskRequest(TASK)
            r.earliestBeginDate = NSDate.dateWithTimeIntervalSinceNow(15 * 60.0)
            BGTaskScheduler.sharedScheduler.submitTaskRequest(r, null)
        }
    }

    private fun run(task: BGAppRefreshTask) {
        schedule()
        val job = scope.launch {
            runCatching { checkAll() }
            task.setTaskCompletedWithSuccess(true)
        }
        task.expirationHandler = { job.cancel(); task.setTaskCompletedWithSuccess(false) }
    }

    /** Night: no looks and no notices, from 23:00 until 08:00 on the phone's clock. */
    private fun night(): Boolean {
        val h = kotlin.time.Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).hour
        return h >= 23 || h < 8
    }

    /** One look at everything: new episodes, requests approved or ready, and (admins) requests waiting. */
    suspend fun checkAll() {
        if (AppVisibility.visible || night() || blocked) return
        val p = platform
        app.sykino.client.ui.Words.ready(p.prefs("settings"))
        val session = Session(p.prefs("session"))
        if (!session.signedIn) return
        val api = Jellyfin(session, p.deviceName)
        val requests = Requests(api)
        if (p.prefs("settings").getBoolean("episodeAlerts", true)) runCatching { episodes(p, session, api, requests) }
        runCatching { ready(p, session, api, requests) }
        if (session.isAdmin) runCatching { asks(p, session, api) }
    }

    private suspend fun ready(p: IosPlatform, session: Session, api: Jellyfin, requests: Requests) {
        val check = ReadyCheck(p.prefs("ready"), session.serverId, session.userId, "phone")
        val look = check.look(requests.seerr(), requests.known, api.muted(app.sykino.client.data.READY_MUTED), api.onServer) ?: return
        if (AppVisibility.visible) return
        val readyIds = look.fresh.map { it.id }.toSet()
        val approved = look.approved.filter { it.id !in readyIds }
        val inbox = p.prefs("inbox"); val owner = Inbox.owner(session.serverId, session.userId)
        // (known first: what another of their devices said, read or cleared isn't said here again)
        BellSync.sync(api, inbox, owner)
        val say = look.unsaid(inbox, owner)
        ReadyCheck.together(look.fresh).forEach { Inbox.keepRequest(inbox, owner, it, ready = true) }
        ReadyCheck.together(approved).forEach { Inbox.keepRequest(inbox, owner, it, ready = false) }
        look.stuck.forEach { Inbox.keepRequest(inbox, owner, it, ready = false, stuck = true, notOut = it.id in look.notOut) }
        fun name(r: FilmRequest) = r.title.ifBlank { t("Your request") }
        fun page(r: FilmRequest) = if (r.jellyfinId == null && r.tmdbId > 0) app.sykino.client.ui.Arrivals.wanted(r.tv, r.tmdbId, name(r))
            else Inbox.Find.of(r.tv, r.title.ifBlank { "Your request" }, r.jellyfinId)
        ReadyCheck.together(say.fresh).forEach { tell(api, inbox, owner, it.ids.map { id -> "ready:$id" }, "ready:${it.id}", name(it), t("Ready to watch"), page(it), it.poster, "requests") }
        ReadyCheck.together(say.approved.filter { it.id !in readyIds }).forEach { tell(api, inbox, owner, it.ids.map { id -> "yes:$id" }, "approved:${it.id}", name(it), t("Request approved"), page(it), it.poster, "requests") }
        say.stuck.forEach { tell(api, inbox, owner, listOf("stuck:${it.id}"), "stuck:${it.id}", name(it), t(ReadyCheck.stuckLine(it.id in look.notOut)), page(it), it.poster, "requests") }
        check.told(look.fresh); check.told(look.approved, approved = true); check.told(look.stuck, stuck = true)
        if (look.fresh.isNotEmpty() || approved.isNotEmpty() || look.stuck.isNotEmpty())
            ReadyCheck(p.prefs("ready"), session.serverId, session.userId).run { told(look.fresh); told(approved, approved = true); told(look.stuck, stuck = true) }
    }

    private suspend fun episodes(p: IosPlatform, session: Session, api: Jellyfin, requests: Requests) {
        val ep = EpisodeCheck(p.prefs("ready"), session.serverId, session.userId)
        val all = ep.look(api, runCatching { requests.seerr() }.getOrNull()) ?: return
        if (all.isEmpty() || AppVisibility.visible) return
        val inbox = p.prefs("inbox"); val owner = Inbox.owner(session.serverId, session.userId)
        BellSync.sync(api, inbox, owner)
        val news = all.mapNotNull { it.unsaid(inbox, owner) }
        all.map { it.unsaid(inbox, owner) ?: it }.forEach { n -> Inbox.keep(inbox, owner, Inbox.Kind.Episodes, n.stamp, EpisodeCheck.sentence(n), n.link, n.poster, n.stamps) }
        news.forEach { n -> tell(api, inbox, owner, n.stamps, n.stamp, n.series, if (n.count == 1 && n.newSeason == null) n.line else t(n.line), n.link, n.poster, "episodes") }
        ep.told(all)
    }

    /** Admins: "Mia asked for Dune" with Yes and No, plus the drive and download checks the phone's look does too. */
    private suspend fun asks(p: IosPlatform, session: Session, api: Jellyfin) {
        runCatching { app.sykino.client.data.DiskGuard(p.prefs("ready"), session.serverId).look(api) }
        runCatching { api.automationKeys()?.let { app.sykino.client.data.Board(it).dailyLateSearch(p.prefs("ready"), session.serverId) } }
        runCatching { api.automationKeys()?.let { app.sykino.client.data.DeadDownloads(p.prefs("ready"), session.serverId).look(app.sykino.client.data.Board(it)) } }
        val check = AskCheck(p.prefs("ready"), session.serverId, session.userId, "phone")
        val fresh = check.fresh(api) ?: return
        fresh.take(8).forEach { r ->
            val title = r.title.ifBlank { t(if (r.tv) "A show" else "A film") }
            post("ask:${r.id}", t("${r.who.ifBlank { t("Someone") }} asked for $title"), t(if (r.tv) "A show · Yes gets it" else "A film · Yes gets it"),
                app.sykino.client.ui.Arrivals.REQUESTS, r.poster, "asks", category = ASK, extra = mapOf("requestId" to r.id.toString(), "title" to r.title))
        }
        check.told(fresh)
        // films that can't come in the usual quality: which of the others to get
        val inbox = p.prefs("inbox"); val owner = Inbox.owner(session.serverId, session.userId)
        runCatching { app.sykino.client.data.QualityChoice.fresh(api, p.prefs("ready"), inbox) }.getOrNull()?.forEach { c ->
            tell(api, inbox, owner, listOf(c.stamp), c.stamp, t(c.heading), t(c.line), c.open, c.poster, "choices")
        }
    }

    /** One the bell has too, as [stamps]: said here, so none of their other devices says it again. */
    private suspend fun tell(api: Jellyfin, inbox: Prefs, owner: String, stamps: List<String>, id: String, title: String, body: String,
                             open: String?, poster: String?, thread: String) {
        post(id, title, body, open, poster, thread, category = NEWS, extra = mapOf("owner" to owner, "stamps" to stamps.joinToString("|")))
        Inbox.seen(inbox, owner, stamps, BellSync.Seen.Said)
        BellSync.sync(api, inbox, owner)
    }

    /** A notice was tapped or swiped away: read in the bell, on all their devices. */
    private suspend fun read(owner: String, stamps: List<String>) {
        val session = Session(platform.prefs("session"))
        val inbox = platform.prefs("inbox")
        Inbox.seen(inbox, owner, stamps, BellSync.Seen.Read)
        if (session.signedIn && Inbox.owner(session.serverId, session.userId) == owner) BellSync.sync(Jellyfin(session, platform.deviceName), inbox, owner)
    }

    /** One notification; [open] is what a tap opens (as [app.sykino.client.ui.Arrivals.open] takes it). */
    suspend fun post(id: String, title: String, body: String, open: String?, poster: String?, thread: String,
                     category: String? = null, extra: Map<String, String> = emptyMap()) {
        val content = UNMutableNotificationContent()
        content.setTitle(title)
        content.setBody(body)
        content.setSound(UNNotificationSound.defaultSound)
        content.setThreadIdentifier(thread)
        category?.let { content.setCategoryIdentifier(it) }
        content.setUserInfo(extra + (if (open != null) mapOf("open" to open) else emptyMap()))
        picture(id, poster)?.let { content.setAttachments(listOf(it)) }
        center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier(id, content, null), null)
    }

    /** The poster, saved where a notification can show it from. */
    private suspend fun picture(id: String, url: String?): UNNotificationAttachment? = runCatching {
        if (url == null) return null
        val res = withTimeoutOrNull(8_000) { app.sykino.sys.Http(4_000, 6_000).get(url) } ?: return null
        if (!res.isSuccessful || res.bytes.isEmpty()) return null
        val path = NSTemporaryDirectory() + "/note-" + id.replace(Regex("[^A-Za-z0-9]"), "_") + ".jpg"
        if (!res.bytes.toNSData().writeToFile(path, true)) return null
        UNNotificationAttachment.attachmentWithIdentifier(id, NSURL.fileURLWithPath(path), null, null)
    }.getOrNull()

    /** After Yes or No on a request: how it went. */
    private suspend fun answered(id: Int, title: String, yes: Boolean, problem: String?) =
        post("ask:$id", title.ifBlank { t("The request") },
            problem?.let { t("Couldn't: $it. Answer it in Server admin → Automation.") } ?: t(if (yes) "Yes · on its way" else "Said no"), null, null, "asks")

    // (one, kept here: the notification centre doesn't hold on to it; a class, as Kotlin can't make an iOS object a singleton)
    private val delegate by lazy { Delegate() }

    private class Delegate : NSObject(), UNUserNotificationCenterDelegateProtocol {
        // shown while Sykino is open too (it's what a "ready" alert asked for)
        override fun userNotificationCenter(center: UNUserNotificationCenter, willPresentNotification: UNNotification,
                                            withCompletionHandler: (UNNotificationPresentationOptions) -> Unit) {
            withCompletionHandler(UNNotificationPresentationOptionBanner or UNNotificationPresentationOptionList or UNNotificationPresentationOptionSound)
        }

        override fun userNotificationCenter(center: UNUserNotificationCenter, didReceiveNotificationResponse: UNNotificationResponse,
                                            withCompletionHandler: () -> Unit) {
            val info = didReceiveNotificationResponse.notification.request.content.userInfo
            val action = didReceiveNotificationResponse.actionIdentifier
            if (action == "yes" || action == "no") {
                val id = (info["requestId"] as? String)?.toIntOrNull()
                val title = info["title"] as? String ?: ""
                if (id == null) { withCompletionHandler(); return }
                scope.launch {
                    val answer = withTimeoutOrNull(9_000) {
                        listOf(runCatching { Jellyfin(Session(platform.prefs("session")), platform.deviceName).answerRequest(id, action == "yes") }
                            .getOrElse { "something went wrong" })
                    }
                    runCatching { answered(id, title, action == "yes", if (answer == null) "no answer from the server" else answer[0]) }
                    withCompletionHandler()
                }
                return
            }
            if (action == UNNotificationDefaultActionIdentifier) (info["open"] as? String)?.let { open ->
                scope.launch(Dispatchers.Main) { app.sykino.client.ui.Arrivals.open = open }
            }
            val owner = info["owner"] as? String
            if (owner != null && (action == UNNotificationDefaultActionIdentifier || action == UNNotificationDismissActionIdentifier)) scope.launch {
                withTimeoutOrNull(8_000) { runCatching { read(owner, (info["stamps"] as? String).orEmpty().split('|').filter { it.isNotBlank() }) } }
                withCompletionHandler()
            } else withCompletionHandler()
        }
    }

    private fun t(en: String) = app.sykino.client.ui.Words.tr(en)
}

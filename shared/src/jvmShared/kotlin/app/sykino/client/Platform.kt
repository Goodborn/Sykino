// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.first
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Settings
import app.sykino.client.data.Updater

/** Small key/value store (SharedPreferences on Android, a file on the PC). */
interface Prefs {
    fun getString(key: String, def: String?): String?
    fun putString(key: String, value: String?)
    fun getBoolean(key: String, def: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
    fun getInt(key: String, def: Int): Int
    fun putInt(key: String, value: Int)
    fun getStringSet(key: String): Set<String>
    fun putStringSet(key: String, value: Set<String>)
}

/** What differs between the phone/TV app and the PC app. */
interface Platform {
    val deviceName: String
    val versionName: String
    val versionCode: Long
    val isTv: Boolean
    /** The app has its own volume (the PC player); phones and TVs use the device's. */
    val hasOwnVolume: Boolean get() = false
    /** Which entry of the server's version.json this app updates from ("android", "linux" or "windows"). */
    val updateChannel: String
    /** The PC app (Linux or Windows): a mouse, a keyboard and a big screen. */
    /** Sykino Beta: its own app beside the stable one, with its own settings, updated from the beta releases only. */
    val beta: Boolean get() = false
    // (every PC edition: the any-distro Linux install, "linux-portable", was left out, so it got the phone's
    // settings page and player buttons, no phone sign-in, and "this phone" in its words)
    val isPc: Boolean get() = updateChannel == "linux" || updateChannel == "linux-portable" || updateChannel == "windows"

    /** Set by the app: runs whenever the app comes back to the front (to re-check the server address). */
    var onForeground: (() -> Unit)?

    /** The device's own volume, 0..100 (a TV turned up and down from a phone casting to it); null when it has none. */
    val deviceVolume: DeviceVolume? get() = null

    /** What this device plays itself (picture, HDR, sound, its screen), for the "This device" page; null when it can't tell. */
    fun deviceAbilities(): app.sykino.client.data.DeviceAbilities? = null

    /** The on-screen keyboard is up (a TV's keyboard may float over the page without saying how much it covers). */
    @androidx.compose.runtime.Composable
    fun keyboardShown(): Boolean = false

    fun prefs(name: String): Prefs
    /** The device's own recent log lines for this app, for a problem report (Android: logcat). */
    fun recentLog(): String = ""
    fun openUrl(url: String)

    /** The whole screen for this window (bars and frame hidden), or back as it was: the 3D office's full view. */
    fun wholeScreen(on: Boolean) {}

    /** The app on this PC that shows Docker's containers ("Docker Desktop"), if there is one, found once. */
    val dockerApp: String? get() = null

    /** Brings [dockerApp] up (out of the tray too); false when it couldn't. */
    fun openDocker(): Boolean = false
    /** Choosing a picture file from this computer (the PC app): its bytes and type, null if none was chosen. */
    val canPickPicture: Boolean get() = false
    suspend fun pickPicture(): Pair<ByteArray, String>? = null
    /** Lets UDP broadcast replies in while searching for servers (Wi-Fi on Android). */
    fun multicastLock(): AutoCloseable?

    /** Updates itself from Sykino's releases (not the Google Play version, which Play updates). */
    val canUpdate: Boolean get() = true

    /** Installs Jellyfin itself on this computer (the PC app; phones and TVs only explain how). */
    val serverInstaller: app.sykino.client.data.ServerInstaller? get() = null
    /** Puts Seerr, Radarr and the rest on this PC (the Linux PC app only). */
    val automationInstaller: app.sykino.client.data.AutomationInstaller? get() = null

    /** Films kept for offline viewing (phones only). */
    val downloads: app.sykino.client.data.Downloads? get() = null
    /** On Wi-Fi or another connection that isn't metered (no mobile data to spend). */
    val unmetered: Boolean get() = true

    /** Phones: the "ready" alerts were switched on or off, so the background check starts or stops (and Android is asked to allow notifications). */
    fun readyAlertsChanged(on: Boolean) {}

    /** The phone holds Sykino back while it's closed (battery settings), so its notifications may come late or not at all. */
    val backgroundLimited: Boolean get() = false

    /** A Xiaomi phone with Sykino's Autostart off: swiping it away from recent apps also drops its background looks. */
    val autostartOff: Boolean get() = false

    /** Sykino's page in the phone's settings, where its battery use can be let be (on a Xiaomi with [autostartOff], its Autostart). */
    fun openBackgroundSettings() {}

    /** Phones: a system notification that these films are ready, also while the app is open. */
    fun notifyReady(films: List<app.sykino.client.data.FilmRequest>) {}

    /**
     * Admins: tells of requests waiting for a yes with the device's own notifications (Yes and No buttons), and
     * looks for them in the background where it can. False when the app should also show its own card while it's
     * open (no such notifications here, or no way to know they showed).
     */
    suspend fun tellAsks(api: Jellyfin): Boolean = false

    /**
     * The PC: tells what came in (a request ready or approved, new episodes) with the desktop's own notifications
     * while the window is minimised, where the app's cards can't be seen. [open] is what a click on it opens (a
     * Jellyfin id, or as [app.sykino.client.ui.Arrivals.open] takes it); null opens just the app.
     */
    val notifiesWhenAway: Boolean get() = false
    fun notifyAway(title: String, text: String, open: String?) {}

    /** This device may not show notifications yet (Android 13 and later ask once). */
    val notificationsBlocked: Boolean get() = false
    /** A picture loaded so the app can paint with it itself (Android otherwise keeps pictures on the graphics chip, out of reach). */
    fun paintable(b: coil3.request.ImageRequest.Builder): coil3.request.ImageRequest.Builder = b
    /** The device's own question: may Sykino show notifications? Asked after Sykino's explainer ([app.sykino.client.ui.NotifyAsk]). */
    fun askNotifications() {}

    /** TV and PC sign-in screens: says [ask] on the Wi-Fi, so that profile's phones pop up. Null when it can't; close() stops it. */
    fun announceSignIn(ask: app.sykino.client.data.TvAsk): AutoCloseable? = null

    /** Phones: listens on the Wi-Fi for TVs asking to be signed in ([onAsk] for each), until cancelled. */
    suspend fun listenForTvs(onAsk: (app.sykino.client.data.TvAsk) -> Unit) {}

    /** Phones: Sykino's own QR scanner (Scan a TV). */
    val canScan: Boolean get() = false

    /** Opens the scanner; the text of the QR code it read, or null when it was closed. */
    suspend fun scanQr(): String? = null


    fun canInstallUpdates(): Boolean
    fun requestInstallPermission()
    /** Downloads, checks and installs [update] (it never restarts the app). Null when done, else a message. */
    suspend fun installUpdate(api: Jellyfin, update: Updater.Update, onProgress: (Float) -> Unit): String?
    /** Restarts the app, when they tap Restart now after an update. */
    /**
     * A TV: what Continue watching holds now, also on the TV's own home screen (its Continue watching row); an empty
     * list takes it all off (signed out). Elsewhere nothing.
     */
    fun continueWatching(api: Jellyfin, items: List<Item>) {}

    /** A phone or PC: a picture (their year in films) can be saved where the device keeps pictures. */
    val canSavePicture: Boolean get() = false
    /** Saves [image] as a PNG named [name]; where it went, in a few words ("Pictures/Sykino"), or null when it couldn't. */
    suspend fun savePicture(image: androidx.compose.ui.graphics.ImageBitmap, name: String): String? = null

    /** A phone: the share menu (Instagram, Facebook, WhatsApp…); a PC: the clipboard. */
    val canSharePicture: Boolean get() = false
    /** Shares [image] (a phone's share menu) or copies it (a PC); what happened in a few words, null when it couldn't. */
    suspend fun sharePicture(image: androidx.compose.ui.graphics.ImageBitmap, name: String, text: String): String? = null

    fun restart() {}
    /** Closes the app completely, from the profile menu. */
    fun quit() {}

    @Composable fun BackHandler(enabled: Boolean, onBack: () -> Unit)
    @Composable fun Player(api: Jellyfin, settings: Settings, item: Item, fromStart: Boolean, sourceId: String?, onClose: () -> Unit)
}

interface DeviceVolume {
    var level: Int
    var muted: Boolean
}

val LocalPlatform = staticCompositionLocalOf<Platform> { error("no platform") }

/**
 * Whether the app is on screen (set by the phone/TV app as it comes and goes, and by the PC app's
 * window). Looking things up over and over only for what's shown (open watch parties, who's online,
 * the server taking films in) waits while it isn't, instead of using the network and battery in the
 * background.
 */
object AppVisibility {
    var visible by androidx.compose.runtime.mutableStateOf(true)

    /** Returns at once while the app is on screen; otherwise once it's back. */
    suspend fun awaitVisible() {
        if (!visible) androidx.compose.runtime.snapshotFlow { visible }.first { it }
    }

    /** A film is playing in the player (set by the app as the player opens and closes). */
    var playing by androidx.compose.runtime.mutableStateOf(false)

    /**
     * [awaitVisible], and not while a film plays: the pages under the player stay built, and what they look up over
     * and over (lists, counts, who's online) would share the network and the device with the film for nothing seen.
     * Returns at once otherwise, and as soon as the player closes, so a page is fresh when it shows again.
     */
    suspend fun awaitQuiet() {
        if (!visible || playing) androidx.compose.runtime.snapshotFlow { visible && !playing }.first { it }
    }

    /**
     * [awaitQuiet], and [page] (a page's [app.sykino.client.ui.LocalPageTop]) on top as well: a page under another stays
     * built for an instant Back (see SykinoApp), and its repeating lookups (who's watching, the server lists, the
     * requests) asked the server every few seconds for a page nobody could see. Returns at once when all is shown, and
     * as soon as the page is back on top, so it's fresh when it shows.
     */
    suspend fun awaitShown(page: androidx.compose.runtime.State<Boolean>) {
        while (true) {
            awaitQuiet()
            if (page.value) return
            androidx.compose.runtime.snapshotFlow { page.value }.first { it }
        }
    }
}

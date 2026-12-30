// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Settings
import app.sykino.client.data.Updater
import kotlin.coroutines.resume
import app.sykino.sys.locked
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.Foundation.NSBundle
import platform.Foundation.NSURL
import platform.Network.nw_path_get_status
import platform.Network.nw_path_is_constrained
import platform.Network.nw_path_is_expensive
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIBackgroundRefreshStatus
import platform.UIKit.UIDevice
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIImageWriteToSavedPhotosAlbum
import platform.UIKit.popoverPresentationController
import platform.darwin.NSObject
import platform.darwin.dispatch_get_main_queue

/** The iPhone (and iPad) app. */
@OptIn(ExperimentalForeignApi::class)
class IosPlatform : Platform {
    private val bundle = NSBundle.mainBundle
    override val deviceName: String = UIDevice.currentDevice.name.ifBlank { UIDevice.currentDevice.model }
    override val versionName: String = bundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: "0"
    override val versionCode: Long = (bundle.objectForInfoDictionaryKey("CFBundleVersion") as? String)?.toLongOrNull() ?: 0L
    override val isTv: Boolean = false
    override val updateChannel = "ios"
    // from TestFlight or the App Store (the store build says so in its Info.plist): Apple brings the new versions,
    // so no "new version" offer and no download page
    override val canUpdate: Boolean = (bundle.objectForInfoDictionaryKey("SykinoStore") as? String) != "YES"
    // Sykino Beta is app.sykino.beta, beside the stable app.sykino
    override val beta: Boolean = bundle.bundleIdentifier?.endsWith(".beta") == true
    override var onForeground: (() -> Unit)? = null

    init {
        // Chromecasts: also the iPhone's own search (Bonjour), which works without the multicast permission
        app.sykino.client.cast.CastFinder.systemSearch = { type, ms -> bonjourSearch(type, ms) }
        watchNetwork()
    }

    override val downloads: app.sykino.client.data.Downloads? by lazy { IosDownloads(prefs("downloads")) }

    private var expensive = false
    private var online = true
    private fun watchNetwork() = runCatching {
        val m = nw_path_monitor_create()
        nw_path_monitor_set_update_handler(m) { path ->
            expensive = nw_path_is_expensive(path) || nw_path_is_constrained(path)
            online = nw_path_get_status(path) == nw_path_status_satisfied
        }
        nw_path_monitor_set_queue(m, dispatch_get_main_queue())
        nw_path_monitor_start(m)
    }
    override val unmetered: Boolean get() = !expensive
    override val connected: Boolean get() = online

    override fun prefs(name: String): Prefs = IosPrefs(name)
    override fun recentLog(): String = IosLog.recent()

    override fun openUrl(url: String) {
        val u = NSURL.URLWithString(url) ?: return
        UIApplication.sharedApplication.openURL(u, emptyMap<Any?, Any>(), null)
    }

    @Composable
    override fun keyboardShown(): Boolean =
        androidx.compose.foundation.layout.WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0

    override fun multicastLock(): AutoCloseable? = null

    // pictures: saved to Photos, or shared with the iPhone's share sheet
    override val canSavePicture: Boolean get() = true
    override suspend fun savePicture(image: androidx.compose.ui.graphics.ImageBitmap, name: String): String? = withContext(Dispatchers.Main) {
        val png = image.pngBytes() ?: return@withContext null
        val ui = UIImage.imageWithData(png.toNSData()) ?: return@withContext null
        UIImageWriteToSavedPhotosAlbum(ui, null, null, null)
        "Photos"
    }

    override val canSharePicture: Boolean get() = true
    override suspend fun sharePicture(image: androidx.compose.ui.graphics.ImageBitmap, name: String, text: String): String? = withContext(Dispatchers.Main) {
        val png = image.pngBytes() ?: return@withContext null
        val ui = UIImage.imageWithData(png.toNSData()) ?: return@withContext null
        val top = IosScreen.top() ?: return@withContext null
        val sheet = UIActivityViewController(listOf(ui, text), null)
        // an iPad shows it as a bubble, which needs somewhere to point
        sheet.popoverPresentationController?.sourceView = top.view
        top.presentViewController(sheet, true, null)
        "shared"
    }

    override val canPickPicture: Boolean get() = true
    override suspend fun pickPicture(): Pair<ByteArray, String>? = withContext(Dispatchers.Main) {
        val top = IosScreen.top() ?: return@withContext null
        suspendCancellableCoroutine { cont ->
            val config = PHPickerConfiguration().apply { filter = PHPickerFilter.imagesFilter; selectionLimit = 1 }
            val picker = PHPickerViewController(config)
            val delegate = object : NSObject(), PHPickerViewControllerDelegateProtocol {
                override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
                    picker.dismissViewControllerAnimated(true, null)
                    val result = didFinishPicking.firstOrNull() as? PHPickerResult
                    if (result == null) { if (cont.isActive) cont.resume(null); return }
                    result.itemProvider.loadDataRepresentationForTypeIdentifier("public.image") { data, _ ->
                        // as JPEG whatever it was (HEIC photos too): what the server takes for a profile picture
                        val jpeg = data?.let { UIImage.imageWithData(it) }?.let { UIImageJPEGRepresentation(it, 0.9) }
                        if (cont.isActive) cont.resume(jpeg?.toBytes()?.let { it to "image/jpeg" })
                    }
                }
            }
            pickerDelegate = delegate
            picker.delegate = delegate
            top.presentViewController(picker, true, null)
        }
    }
    // (the picker holds its delegate weakly)
    private var pickerDelegate: Any? = null

    // notifications: the iPhone's own, also for requests waiting (admins), with background looks where iOS allows
    override val notificationsBlocked: Boolean get() = IosAlerts.blocked
    override fun askNotifications() = IosAlerts.ask()
    override fun readyAlertsChanged(on: Boolean) {
        if (on && notificationsBlocked) app.sykino.client.ui.NotifyAsk.ask("When a film you asked for is ready, this phone tells you.")
        IosAlerts.schedule()
    }
    override fun notifyReady(films: List<app.sykino.client.data.FilmRequest>) {}
    override suspend fun tellAsks(api: Jellyfin): Boolean { IosAlerts.schedule(); return false }

    // Background App Refresh switched off for Sykino: its looks with the app closed don't happen
    override val backgroundLimited: Boolean
        get() = UIApplication.sharedApplication.backgroundRefreshStatus != UIBackgroundRefreshStatus.UIBackgroundRefreshStatusAvailable
    override fun openBackgroundSettings() = openUrl(UIApplicationOpenSettingsURLString)

    // Scan a TV: the camera reads its QR code
    override val canScan: Boolean get() = true
    override suspend fun scanQr(): String? = IosScanner.scan()

    // updates: an iPhone app can't install itself; the card opens the release page, where the new one is
    override fun canInstallUpdates() = true
    override fun requestInstallPermission() {}
    override suspend fun installUpdate(api: Jellyfin, update: Updater.Update, onProgress: (Float) -> Unit): String? {
        withContext(Dispatchers.Main) {
            openUrl(if (beta) "https://github.com/Goodborn/Sykino/releases/tag/beta" else "https://github.com/Goodborn/Sykino/releases/latest")
        }
        return "The download page is open. Install the new version from there."
    }

    @Composable
    override fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
        val current by rememberUpdatedState(onBack)
        val entry = remember { IosBack.Entry() }
        entry.enabled = enabled
        entry.onBack = { current() }
        DisposableEffect(entry) {
            IosBack.add(entry)
            onDispose { IosBack.remove(entry) }
        }
    }

    @Composable
    override fun Player(api: Jellyfin, settings: Settings, item: Item, fromStart: Boolean, sourceId: String?, onClose: () -> Unit) =
        IosPlayerScreen(api, settings, item, fromStart, sourceId, onClose)
}

/**
 * Back on the iPhone: a swipe in from the left edge (see MainViewController) goes to the newest Back handler that's on,
 * as Android's back gesture does. With none on, nothing happens (an iPhone app has nowhere to go back to).
 */
internal object IosBack {
    class Entry { var enabled = true; var onBack: () -> Unit = {} }
    private val entries = mutableListOf<Entry>()
    fun add(e: Entry) { entries += e }
    fun remove(e: Entry) { entries.remove(e) }
    /** True when something took it. */
    fun back(): Boolean {
        val e = entries.lastOrNull { it.enabled } ?: return false
        e.onBack()
        return true
    }
}

/** The app's own last lines (it has no system log to read), for a problem report. */
internal object IosLog {
    private val lines = ArrayDeque<String>()
    private val lock = app.sykino.sys.Lock()
    fun add(line: String) = lock.locked {
        lines.addLast(line)
        while (lines.size > 1500) lines.removeFirst()
    }
    fun recent(): String = lock.locked { lines.joinToString("\n") }
}

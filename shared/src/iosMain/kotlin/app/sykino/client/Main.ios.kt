// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.window.ComposeUIViewController
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.SykinoTheme
import app.sykino.sys.sysEnv
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCAction
import kotlinx.cinterop.useContents
import okio.Path.Companion.toPath
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIGestureRecognizerStateEnded
import platform.UIKit.UIRectEdgeLeft
import platform.UIKit.UIScreenEdgePanGestureRecognizer
import platform.UIKit.UIStatusBarStyle
import platform.UIKit.UIStatusBarStyleLightContent
import platform.UIKit.UIViewController
import platform.darwin.NSObject
import platform.objc.sel_registerName

/** The one platform object of the iPhone app. */
internal val iosPlatform by lazy { IosPlatform() }

/**
 * What the Swift host calls: [start] once as the app launches (before it finishes, for the background look), then
 * [MainViewController] for the screen; [opened] with a link the app was opened with, [visible] as it comes and goes.
 */
object IosApp {
    private var started = false

    fun start() {
        if (started) return
        started = true
        testSetUp()
        app.sykino.sys.onUncaughtCrash { thread, e -> println("crash in $thread: ${e.stackTraceToString()}") }
        // what this iPhone has to work with, before anything is sized by it (see DeviceClass)
        val ram = NSProcessInfo.processInfo.physicalMemory.toLong()
        app.sykino.client.data.DeviceClass.learn(ram, ram / 3, NSProcessInfo.processInfo.activeProcessorCount.toInt())
        println("device: ${app.sykino.client.data.DeviceClass}")
        IosAlerts.start()
    }

    /**
     * Simulator UI tests only: JB_TEST_LOG writes everything the app prints to that file (the Mac run collects it),
     * JB_TEST_RESET=1 starts as a fresh install (no server, nobody signed in).
     */
    @OptIn(ExperimentalForeignApi::class)
    private fun testSetUp() {
        sysEnv("JB_TEST_LOG")?.takeIf { it.isNotBlank() }?.let { path ->
            val fd = platform.posix.open(path, platform.posix.O_WRONLY or platform.posix.O_CREAT or platform.posix.O_APPEND, 420)
            if (fd >= 0) { platform.posix.dup2(fd, 1); platform.posix.dup2(fd, 2); platform.posix.close(fd) }
            platform.posix.setvbuf(platform.posix.stdout, null, platform.posix._IOLBF, 0u)
        }
        if (sysEnv("JB_TEST_RESET") == "1") {
            val d = platform.Foundation.NSUserDefaults.standardUserDefaults
            platform.Foundation.NSBundle.mainBundle.bundleIdentifier?.let { d.removePersistentDomainForName(it) }
            IosPrefs.SECRET.forEach { Keychain.remove("session.$it") }
            println("jb-test: started fresh")
        }
    }

    /** A link the app was opened with: a TV's sign-in QR code, or a notification's page. */
    fun opened(url: String) {
        println("opened with a link")
        app.sykino.client.data.TvAsk.parse(url)?.let { app.sykino.client.data.TvAsks.heard(it); return }
        // sykino://open/<what>: a film or show's page (as a notification opens it)
        if (url.startsWith("sykino://open/")) app.sykino.client.ui.Arrivals.open = url.removePrefix("sykino://open/").ifBlank { null }
    }

    /** Sykino's screen, for the window. */
    fun makeScreen(): UIViewController = MainViewController()

    /** Only sideways for now (a film playing): what the app delegate allows the screen to turn to. */
    fun landscapeOnly(): Boolean = IosScreen.landscapeOnly

    /** The app came to the front ([on]) or went away. */
    fun visible(on: Boolean) {
        if (AppVisibility.visible == on) return
        AppVisibility.visible = on
        if (on) { IosAlerts.refresh(); iosPlatform.onForeground?.invoke() }
        // a film they asked for may be ready soon: iOS is asked for a look with the app closed
        else IosAlerts.schedule()
    }
}

/** Sykino's screen. */
@OptIn(ExperimentalForeignApi::class)
fun MainViewController(): UIViewController {
    IosApp.start()
    val platform = iosPlatform
    val api = Jellyfin(Session(platform.prefs("session")), platform.deviceName)
    val settings = Settings(platform.prefs("settings"), tv = false)
    // automated test runs (the Simulator's UI tests): JB_TEST_SERVER / JB_TEST_USER / JB_TEST_PASS, as on the PC
    val test = sysEnv("JB_TEST_SERVER")?.let {
        TestRun(it, sysEnv("JB_TEST_USER").orEmpty(), sysEnv("JB_TEST_PASS").orEmpty(), sysEnv("JB_TEST_PLAY") == "1", sysEnv("JB_TEST_OPEN"))
    }
    val caches = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).firstOrNull() as? String
    app.sykino.client.data.Pictures.install(caches?.let { "$it/pictures".toPath() }, (NSProcessInfo.processInfo.physicalMemory.toLong() / 16).coerceIn(64L shl 20, 384L shl 20))
    val vc = ComposeUIViewController({
        delegate = object : androidx.compose.ui.uikit.ComposeUIViewControllerDelegate {
            override val prefersStatusBarHidden: Boolean? get() = IosScreen.barsHidden
            override val preferredStatusBarStyle: UIStatusBarStyle? get() = UIStatusBarStyleLightContent
        }
    }) {
        CompositionLocalProvider(LocalPlatform provides platform) {
            SykinoTheme { SykinoApp(api, settings, test) }
        }
    }
    IosScreen.root = vc
    // Back: a swipe in from the left edge, as iPhone apps go back
    val edge = UIScreenEdgePanGestureRecognizer(target = edgeSwipe, action = sel_registerName("swiped:"))
    edge.edges = UIRectEdgeLeft
    vc.view.addGestureRecognizer(edge)
    return vc
}

private val edgeSwipe by lazy { EdgeSwipe() }  // kept: a gesture doesn't hold on to its target

/** Takes a finished swipe from the left edge as Back. */
@OptIn(ExperimentalForeignApi::class)
private class EdgeSwipe : NSObject() {
    @ObjCAction
    fun swiped(g: UIScreenEdgePanGestureRecognizer) {
        if (g.state != UIGestureRecognizerStateEnded) return
        val moved = g.translationInView(g.view).useContents { x }
        if (moved > 60.0) IosBack.back()
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.sykino.client.SykinoApp
import app.sykino.client.LocalPlatform
import app.sykino.client.TestRun
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.res.Res
import app.sykino.client.res.logo
import app.sykino.client.res.logo_beta
import app.sykino.client.ui.SykinoTheme
import org.jetbrains.compose.resources.painterResource
import java.util.Properties

fun main(args: Array<String>) {
    // the window's class name, so the desktop matches it to sykino.desktop (icon, taskbar)
    runCatching {
        val tk = java.awt.Toolkit.getDefaultToolkit()
        tk.javaClass.getDeclaredField("awtAppClassName").apply { isAccessible = true }.set(tk, Os.id)
    }
    val version = Properties().apply {
        Thread.currentThread().contextClassLoader.getResourceAsStream("sykino-version.properties")?.use { load(it) }
    }
    // open already: that window comes to the front instead of a second Sykino (not for test runs and the search tool)
    if (System.getenv("JB_TEST_SERVER") == null && System.getenv("JB_TEST_SIZE") == null && "--find-servers" !in args && !OneCopy.first()) return
    // Windows: where the person's Videos, Pictures and Downloads really are (OneDrive often moves them)
    if (Os.windows) app.sykino.client.data.LocalFolders.knownFolder = { key ->
        when (key) {
            "VIDEOS" -> com.sun.jna.platform.win32.KnownFolders.FOLDERID_Videos
            "PICTURES" -> com.sun.jna.platform.win32.KnownFolders.FOLDERID_Pictures
            "DOWNLOAD" -> com.sun.jna.platform.win32.KnownFolders.FOLDERID_Downloads
            "DESKTOP" -> com.sun.jna.platform.win32.KnownFolders.FOLDERID_Desktop
            else -> null
        }?.let { java.io.File(com.sun.jna.platform.win32.Shell32Util.getKnownFolderPath(it)) }
    }
    val platform = DesktopPlatform(version.getProperty("versionName", "dev"), version.getProperty("versionCode", "0").toLong())
    // Windows: an update that waited for Sykino to close goes in now
    if (Os.windows) Runtime.getRuntime().addShutdownHook(Thread(WindowsUpdate::onQuit, "update-on-quit"))
    // Linux: the C library is opened now, so closing can end through it (it can't be opened once closing has begun)
    else runCatching { LibC.lib }
    // Keep server awake is gone: a PC that still has its helper loses it (in the background, once)
    Thread({ KeepAwake.removeOld() }, "old-helper").apply { isDaemon = true }.start()
    // automation on this PC: what keeps it running is put right, and started after a restart (in the background), unless
    // it was stopped on purpose (Health's Stop everything)
    Thread({ runCatching { kotlinx.coroutines.runBlocking { if (platform.thisPc?.off != true) platform.automationInstaller?.keepRunning() } } }, "keep-automation").apply { isDaemon = true }.start()
    val api = Jellyfin(Session(platform.prefs("session")), platform.deviceName)
    // what this PC has to work with, before anything is sized by it (see DeviceClass)
    runCatching {
        val os = java.lang.management.ManagementFactory.getOperatingSystemMXBean()
        val ram = (os as? com.sun.management.OperatingSystemMXBean)?.totalMemorySize ?: 0L
        app.sykino.client.data.DeviceClass.learn(ram, Runtime.getRuntime().maxMemory().takeIf { it != Long.MAX_VALUE } ?: 0L,
            Runtime.getRuntime().availableProcessors(), pc = true)
        PlayerLog.write("device: ${app.sykino.client.data.DeviceClass}")
    }
    val settings = Settings(platform.prefs("settings"))
    // sykino --find-servers: prints what the server search sees, then quits
    if ("--find-servers" in args) {
        kotlinx.coroutines.runBlocking {
            api.findServers { null }.forEach { println("${it.where}\t${it.address}\t${it.name}\t${it.id.take(8)}") }
        }
        return
    }
    // automated test run: JB_TEST_SERVER / JB_TEST_USER / JB_TEST_PASS (and JB_TEST_PLAY=1)
    val test = System.getenv("JB_TEST_SERVER")?.let {
        TestRun(it, System.getenv("JB_TEST_USER").orEmpty(), System.getenv("JB_TEST_PASS").orEmpty(), System.getenv("JB_TEST_PLAY") == "1", System.getenv("JB_TEST_OPEN"), System.getenv("JB_TEST_REPLAYS")?.toIntOrNull() ?: 0,
            System.getenv("JB_TEST_ROOM"))
    }

    softHeap()
    // posters and backdrops: more at once from the server, and kept in Sykino's own cache folder (see Pictures)
    app.sykino.client.data.Pictures.install(okio.Path.Companion.run { java.io.File(Os.cache, "pictures").toOkioPath() }, pictureMemoryBytes())

    // a film's keys work whichever of the app's windows has the keyboard (see PlayerKeys)
    java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(PlayerKeys(platform))

    application {
        // test runs: JB_TEST_SIZE=430x932 gives a phone-sized window (for screenshots of the phone layout)
        val testSize = System.getenv("JB_TEST_SIZE")?.split("x")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 }
        val state = rememberWindowState(placement = WindowPlacement.Maximized, width = 1400.dp, height = 860.dp)
        // full screen (Esc, F, F11, double-click, the player's button) is asked of the window manager
        // (_NET_WM_STATE_FULLSCREEN, which every Linux desktop honours): Compose's own full screen went in
        // but never came back out, and the window manager puts the window back the way it was
        val full = platform.fullscreen.value
        if (testSize != null) { state.placement = WindowPlacement.Floating; state.size = androidx.compose.ui.unit.DpSize(testSize[0].dp, testSize[1].dp) }
        else androidx.compose.runtime.LaunchedEffect(full, platform.window) {
            Layers.fullscreen = full
            val id = platform.window?.let { runCatching { com.sun.jna.Native.getWindowID(it) }.getOrNull() }
            val how = when {
                Os.windows && platform.window != null -> { Win32.fullscreen(platform.window!!, full); "Windows" }
                id != null && !System.getenv("DISPLAY").isNullOrEmpty() -> { XWmState.fullscreen(id, full); "window manager" }
                else -> { state.placement = if (full) WindowPlacement.Fullscreen else WindowPlacement.Maximized; "Compose" }
            }
            PlayerLog.write("window: full screen $full ($how)")
        }
        // the player's small window: the app window shrinks into a corner of its screen and stays over the other
        // windows; back to how it was (place, size, maximised) when it grows again
        val small = platform.smallWindow.value
        val before = remember { arrayOfNulls<Any>(2) }
        if (testSize == null) androidx.compose.runtime.LaunchedEffect(small, platform.window) {
            val w = platform.window ?: return@LaunchedEffect
            if (small) {
                if (platform.fullscreen.value) { platform.fullscreen.value = false; kotlinx.coroutines.delay(350) }
                before[0] = state.placement; before[1] = w.bounds
                state.placement = WindowPlacement.Floating
                kotlinx.coroutines.delay(150)
                val gc = w.graphicsConfiguration
                val screen = gc.bounds
                val ins = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(gc)
                val width = (screen.width * 0.28).toInt().coerceIn(400, 760)
                val content = (w as? javax.swing.RootPaneContainer)?.contentPane
                val frameExtra = if (content != null && content.height > 0) (w.height - content.height).coerceIn(0, 80) else 32
                val height = width * 9 / 16 + frameExtra
                val margin = 24
                w.minimumSize = java.awt.Dimension(320, 180)
                w.setBounds(screen.x + screen.width - ins.right - width - margin, screen.y + screen.height - ins.bottom - height - margin, width, height)
                w.isAlwaysOnTop = true
                Layers.keepAbove(true)
                PlayerLog.write("window: small window ${w.bounds}")
            } else if (before[0] != null) {
                w.isAlwaysOnTop = false
                Layers.keepAbove(false)
                w.minimumSize = java.awt.Dimension(900, 600)
                (before[1] as? java.awt.Rectangle)?.let { w.bounds = it }
                state.placement = before[0] as WindowPlacement
                before[0] = null
                PlayerLog.write("window: small window closed")
            }
        }
        // closing the window quits the app at once (no tray, no goodbye screen)
        var leaving by remember { mutableStateOf(false) }
        platform.onQuit = { if (!leaving) { platform.closePlayer?.invoke(); leaving = true } }
        Window(
            onCloseRequest = { if (!leaving) { platform.closePlayer?.invoke(); leaving = true } }, state = state, title = Os.appName, icon = painterResource(if (Os.beta) Res.drawable.logo_beta else Res.drawable.logo),
            onPreviewKeyEvent = { e ->
                if (e.type != KeyEventType.KeyDown) false
                else if (platform.playerKeys?.invoke(e.key) == true) true
                else when (e.key) {
                    Key.Escape -> platform.back()
                    Key.F11 -> { platform.fullscreen.value = !platform.fullscreen.value; true }
                    Key.F5 -> { app.sykino.client.data.LibraryChanged.ask(); true }
                    else -> false
                }
            },
        ) {
            window.minimumSize = if (testSize != null) java.awt.Dimension(320, 480) else if (platform.smallWindow.value) java.awt.Dimension(320, 180) else java.awt.Dimension(900, 600)
            // test runs: JB_TEST_QUIT=<seconds> closes the app like the window's close button
            System.getenv("JB_TEST_QUIT")?.toLongOrNull()?.let { s ->
                androidx.compose.runtime.LaunchedEffect(Unit) { kotlinx.coroutines.delay(s * 1000); platform.closePlayer?.invoke(); leaving = true }
            }
            platform.window = window
            // Sykino opened again while it's open: this window comes up
            androidx.compose.runtime.DisposableEffect(window) {
                OneCopy.show = {
                    java.awt.EventQueue.invokeLater {
                        window.extendedState = window.extendedState and java.awt.Frame.ICONIFIED.inv()
                        // on top for a moment: a desktop that guards against windows pushing in only takes it this way
                        val top = window.isAlwaysOnTop
                        window.isAlwaysOnTop = true; window.toFront(); window.requestFocus(); window.isAlwaysOnTop = top
                    }
                }
                onDispose { OneCopy.show = null }
            }
            // a PC drawing without its graphics chip (no driver, a bare VM, remote desktop) gets the lighter drawing a
            // slow phone or TV gets: blurs and soft shadows drawn in software cost tens of ms a frame
            androidx.compose.runtime.LaunchedEffect(window) {
                val api = runCatching { window.renderApi.name }.getOrNull()
                if (api != null && api.startsWith("SOFTWARE")) app.sykino.client.ui.DrawSpeed.start(true)
                // otherwise the PC learns from its own frames whether it keeps up (see FrameWatch)
                else FrameWatch.install(window)
            }
            SubtitleDrop.install(window)
            if (Os.windows) androidx.compose.runtime.LaunchedEffect(window) { Win32.darkTitleBar(window) }
            // minimised: lookups that only feed the screen wait (see AppVisibility)
            androidx.compose.runtime.DisposableEffect(window) {
                val watch = object : java.awt.event.WindowAdapter() {
                    override fun windowIconified(e: java.awt.event.WindowEvent) { app.sykino.client.AppVisibility.visible = false }
                    override fun windowDeiconified(e: java.awt.event.WindowEvent) { app.sykino.client.AppVisibility.visible = true }
                }
                window.addWindowListener(watch)
                onDispose { window.removeWindowListener(watch) }
            }
            CompositionLocalProvider(LocalPlatform provides platform) {
                SykinoTheme {
                    SykinoApp(api, settings, test)
                    if (leaving) androidx.compose.runtime.LaunchedEffect(Unit) { OneCopy.release(); exitApplication() }
                }
            }
        }
    }
}

/**
 * How much a PC keeps of decoded pictures in memory. The picture library sizes it at 15% of Java's largest heap,
 * which is a quarter of the PC's memory: on a 32 GB PC that let 1.2 GB of posters pile up outside Java's own
 * memory (the pictures live in Skia's), far more than a few screenfuls need. Now a 32nd of the PC's memory,
 * between 96 and 256 MB: that holds every poster of a long Home and its film pages, and a weak PC keeps less.
 */
private fun pictureMemoryBytes(): Long {
    // Java's largest heap is a quarter of the PC's memory unless told otherwise (no extra Java modules needed to ask)
    val heap = Runtime.getRuntime().maxMemory().takeIf { it != Long.MAX_VALUE } ?: (2L shl 30)
    return minOf((heap * 0.15).toLong(), (heap / 8).coerceIn(96L shl 20, 256L shl 20))
}

/**
 * Java aims to keep its memory near 256 MB, and still takes more when it truly needs it: left alone, on a big PC its
 * heap grew towards gigabytes before it tidied up (peak memory on a Home, film, Settings tour 696 -> 625 MB). Set here
 * rather than on the command line, where a PC with under 1 GB for Java would refuse to start at all; never above
 * Java's own ceiling, and nothing happens where it can't be set.
 */
private fun softHeap() = runCatching {
    val max = Runtime.getRuntime().maxMemory().takeIf { it != Long.MAX_VALUE } ?: return@runCatching
    java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean::class.java)
        .setVMOption("SoftMaxHeapSize", minOf(256L shl 20, max).toString())
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.SykinoTheme

class MainActivity : ComponentActivity() {
    private var platform: AndroidPlatform? = null

    // back in front: home Wi-Fi or away, the server may now answer on its other address
    override fun onStart() {
        super.onStart()
        AppVisibility.visible = true
        ReadyAlerts.shown = true
        platform?.onForeground?.invoke()
    }

    // in the background: lookups that only feed the screen wait (see AppVisibility)
    override fun onStop() {
        AppVisibility.visible = false
        ReadyAlerts.shown = false
        // a film they asked for may be ready soon: look every few minutes for a while, even with the app closed
        ReadyAlerts.leftApp(this)
        super.onStop()
    }


    /** A tap on a "ready to watch" notification: that film's page. */
    private fun openFrom(intent: Intent?) {
        intent?.getStringExtra(ReadyAlerts.OPEN_ITEM)?.let { app.sykino.client.ui.Arrivals.open = it }
        intent?.removeExtra(ReadyAlerts.OPEN_ITEM)
        // read by that tap (the open app tells their other devices)
        runCatching { ReadyAlerts.noticeSeen(applicationContext, intent) }
        // a TV's sign-in QR code, opened from the phone's camera app
        intent?.data?.toString()?.let { app.sykino.client.data.TvAsk.parse(it) }?.let { app.sykino.client.data.TvAsks.heard(it) }
    }

    // Home while a film plays on a phone: the film carries on in a small window (Android 12 on does this by itself)
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (android.os.Build.VERSION.SDK_INT < 31 && SmallWindow.wanted)
            SmallWindow.params?.let { runCatching { enterPictureInPictureMode(it) } }
    }

    // the TV's screensaver takes the press that ends it (and that key's letting go), before the app sees either
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (platform?.isTv == true && event.action != android.view.KeyEvent.ACTION_MULTIPLE &&
            app.sykino.client.ui.Screensaver.key(event.action == android.view.KeyEvent.ACTION_DOWN)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // what this phone or TV has to work with, before anything is sized by it (see DeviceClass)
        runCatching {
            val am = getSystemService(android.app.ActivityManager::class.java)
            val mem = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            app.sykino.client.data.DeviceClass.learn(mem.totalMem, am.memoryClass.toLong() shl 20, Runtime.getRuntime().availableProcessors(), am.isLowRamDevice)
            android.util.Log.i("Sykino", "device: ${app.sykino.client.data.DeviceClass}")
        }
        val platform = AndroidPlatform(this, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong(), canUpdate = BuildConfig.UPDATES).also { platform = it }
        val api = Jellyfin(Session(platform.prefs("session")), platform.deviceName)
        val settings = Settings(platform.prefs("settings"), tv = platform.isTv)
        // the background looks follow who's signed in; set up beside the start, not before the first picture (they
        // read the saved sign-in again and talk to Android's job service)
        applicationContext.let { app -> Thread({ runCatching { ReadyAlerts.sync(app); RequestAlerts.sync(app) } }, "alerts").start() }
        openFrom(intent)
        // automated test run (debug builds only): am start ... --es server URL --es user NAME --es pass PW --ez play true
        if (BuildConfig.DEBUG) intent.getStringExtra("banner")?.let { System.setProperty("jb.test.banner", it) }
        if (BuildConfig.DEBUG && intent.getBooleanExtra("noresume", false)) System.setProperty("jb.test.noresume", "1")
        if (BuildConfig.DEBUG && intent.getBooleanExtra("tour", false)) System.setProperty("jb.test.tour", "1")
        // sample notifications of every kind (debug builds), posted a moment after the app is left
        if (BuildConfig.DEBUG) intent.getStringExtra("notifytest")?.let { stage ->
            val server = intent.getStringExtra("posters").orEmpty()
            Thread { Thread.sleep(3000); kotlinx.coroutines.runBlocking { ReadyAlerts.samples(applicationContext, stage, server) } }.start()
        }
        if (BuildConfig.DEBUG && (intent.hasExtra("room") || intent.getBooleanExtra("debug", false))) System.setProperty("jb.debug", "1")
        val test = intent.takeIf { BuildConfig.DEBUG }?.getStringExtra("server")?.let {
            TestRun(it, intent.getStringExtra("user").orEmpty(), intent.getStringExtra("pass").orEmpty(),
                intent.getBooleanExtra("play", false), intent.getStringExtra("open"), room = intent.getStringExtra("room"))
        }
        // posters and backdrops: more at once from the server (see Pictures); kept where Android keeps them
        app.sykino.client.data.Pictures.install(null)
        setContent {
            CompositionLocalProvider(LocalPlatform provides platform, androidx.compose.ui.platform.LocalDensity provides steadyDensity(platform.isTv, settings.tvScale)) {
                SykinoTheme { SykinoApp(api, settings, test) }
            }
        }
        // The window's own background shows only until the app's first frame: after that the app paints the whole
        // screen itself, and a TV's graphics chip was filling the screen with that same colour once more on every frame
        window.decorView.post { window.decorView.post { window.setBackgroundDrawable(null) } }
        watchDrawSpeed()
    }

    /**
     * The phone's own text size and display size, kept within what Sykino's screens are laid out for. Text follows a
     * bigger font setting up to [MAX_FONT_SCALE] (a little larger, never so big that buttons, rows and posters spill over),
     * and a large display size still leaves the screen at least [MIN_WIDTH_DP] wide. Everything stays sharp: only the
     * scale changes. A TV keeps its own (its layout is set for 960 x 540), times Settings → Interface size.
     */
    @androidx.compose.runtime.Composable
    private fun steadyDensity(tv: Boolean, tvScale: Int): androidx.compose.ui.unit.Density {
        val d = androidx.compose.ui.platform.LocalDensity.current
        val conf = androidx.compose.ui.platform.LocalConfiguration.current
        return androidx.compose.runtime.remember(d.density, d.fontScale, conf.smallestScreenWidthDp, tv, tvScale) {
            // a TV: Settings → Interface size scales everything (text, posters, buttons) from the size it's laid out for
            if (tv) (if (tvScale == 100) d else androidx.compose.ui.unit.Density(d.density * tvScale / 100f, d.fontScale)) else {
                val narrowPx = conf.smallestScreenWidthDp * d.density
                val density = if (conf.smallestScreenWidthDp in 1 until MIN_WIDTH_DP) narrowPx / MIN_WIDTH_DP else d.density
                androidx.compose.ui.unit.Density(density, d.fontScale.coerceIn(0.85f, MAX_FONT_SCALE))
            }
        }
    }

    private companion object {
        const val MAX_FONT_SCALE = 1.15f
        const val MIN_WIDTH_DP = 360
    }

    /** Each drawn frame's time on the graphics chip goes to [app.sykino.client.ui.DrawSpeed], which lightens the drawing on a slow device. */
    private var budgetLogged = false
    private var frames: android.os.HandlerThread? = null
    private var framesListener: android.view.Window.OnFrameMetricsAvailableListener? = null

    // the frame watcher goes with the screen it watched (Android can build the screen anew: each kept its own thread)
    override fun onDestroy() {
        framesListener?.let { runCatching { window.removeOnFrameMetricsAvailableListener(it) } }
        frames?.quitSafely()
        framesListener = null; frames = null
        super.onDestroy()
    }

    private fun watchDrawSpeed() {
        val prefs = getSharedPreferences("device", MODE_PRIVATE)
        // the first start on a low-memory device begins with the lighter drawing (such a device nearly always has a weak
        // graphics chip too); its own frames then say whether it can take the full one
        app.sykino.client.ui.DrawSpeed.start(prefs.getBoolean("slowDrawing", app.sykino.client.data.DeviceClass.low))
        android.util.Log.i("Sykino", "drawing at start: " + if (app.sykino.client.ui.DrawSpeed.slow) "lighter (slow device)" else "full")
        val thread = android.os.HandlerThread("frames").apply { start() }.also { frames = it }
        val listener = android.view.Window.OnFrameMetricsAvailableListener { _, m, _ ->
            if (m.getMetric(android.view.FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
            // handing the frame to the chip and waiting for it, plus what the chip still did after that (12+): a busy chip
            // shows up as the wait while handing over (on a TV that was 30 ms, with only 1–2 ms counted as the chip's own)
            val ns = m.getMetric(android.view.FrameMetrics.COMMAND_ISSUE_DURATION) + m.getMetric(android.view.FrameMetrics.SWAP_BUFFERS_DURATION) +
                (if (android.os.Build.VERSION.SDK_INT >= 31) m.getMetric(android.view.FrameMetrics.GPU_DURATION) else 0L)
            // the time this frame had, from the screen's refresh (a 120 Hz phone gives each frame half a 60 Hz one's)
            val budget = if (android.os.Build.VERSION.SDK_INT >= 31) m.getMetric(android.view.FrameMetrics.DEADLINE) / 1_000_000f
                else 1000f / (window.decorView.display?.refreshRate?.takeIf { it > 1f } ?: 60f)
            if (!budgetLogged) { budgetLogged = true; android.util.Log.i("Sykino", "drawing: a frame's time here is %.1f ms".format(budget)) }
            app.sykino.client.ui.DrawSpeed.frame(ns / 1_000_000f, budget)?.let {
                prefs.edit().putBoolean("slowDrawing", it).apply()
                android.util.Log.i("Sykino", if (it) "drawing: slow device, lighter drawing on" else "drawing: fast enough, full drawing")
            }
        }
        framesListener = listener
        window.addOnFrameMetricsAvailableListener(listener, android.os.Handler(thread.looper))
    }
}

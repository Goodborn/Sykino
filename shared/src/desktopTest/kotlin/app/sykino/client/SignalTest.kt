// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Offline
import app.sykino.client.data.Pace
import app.sykino.client.data.Session
import app.sykino.client.ui.BeamLight
import app.sykino.client.ui.Jb
import app.sykino.client.ui.KeepBeamLight
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalPerformance
import app.sykino.client.ui.NavBar
import app.sykino.client.ui.Section
import app.sykino.client.ui.Signal
import app.sykino.client.ui.SykinoTheme
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The logo's beam says how the connection is: low when it's very slow, out when the server can't be reached. */
class SignalTest {
    @BeforeTest @AfterTest
    fun allWell() { Offline.clear(); runBlocking { BeamLight.beam.snapTo(1f); BeamLight.lamp.snapTo(1f) } }

    @Test
    fun aHiccupIsNotASlowConnection() {
        val pace = Pace()
        fun after(vararg ms: Long): Boolean { ms.forEach { pace.answered(it) }; return pace.slow }
        assertFalse(after(40, 60, 4000), "one slow answer"); assertTrue(pace.unsure, "but it's looked into")
        assertFalse(after(3000, 50), "two, then a quick one"); assertFalse(pace.unsure)
        assertFalse(after(1499, 1400, 1499, 1450), "an ordinary slow line")
        assertTrue(after(1600, 2500, Long.MAX_VALUE), "three in a row")
        assertTrue(after(50, 1800, 50), "a quick one now and then doesn't make it fine")
        assertFalse(after(60), "two quick ones do")
    }

    /** Against a server on this computer: quick, then slow to answer, then gone, then back. */
    @Test
    fun theServerSlowThenGoneThenBack() {
        var wait = 0L
        fun start(port: Int) = HttpServer.create(InetSocketAddress("127.0.0.1", port), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { ex -> Thread.sleep(wait); ex.sendResponseHeaders(200, 2); ex.responseBody.use { it.write("ok".toByteArray()) } }
            start()
        }
        var server = start(0)
        val port = server.address.port
        try {
            val prefs = ScreensTest.MemoryPrefs().apply { putString("serverUrl", "http://127.0.0.1:$port"); putString("serverId", "s"); putString("token", "t") }
            val api = Jellyfin(Session(prefs), "Test"); val platform = ScreensTest.FakePlatform(false)
            fun look(times: Int = 1): Signal { runBlocking { repeat(times) { Offline.look(api, platform) } }; return Signal.now }
            assertEquals(Signal.Good, look())
            wait = Pace.SLOW_MS + 100
            assertEquals(Signal.Good, look(2), "not yet: it may be a hiccup")
            assertEquals(Signal.Slow, look())
            server.stop(0)
            assertEquals(Signal.Lost, look(), "gone is gone, not slow")
            wait = 0
            server = start(port)
            assertEquals(Signal.Good, look(), "back, and quick")
        } finally { server.stop(0) }
    }

    /** Draws the real bar at [signal] and gives how brightly the beam lights the logo, moment by moment (ms). */
    private class Bar(performance: Boolean = false) {
        val signal = mutableStateOf(Signal.Good)
        private var t = 0L
        val scene = ImageComposeScene(1280, 120, Density(1f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false), LocalPerformance provides performance,
                LocalApi provides Jellyfin(Session(ScreensTest.MemoryPrefs()), "Test")) {
                SykinoTheme {
                    KeepBeamLight(signal.value)
                    Box(Modifier.fillMaxSize().background(Jb.bg)) { NavBar(Section.Home, { 0f }, false, 40.dp, {}, {}, {}) }
                }
            }
        }
        fun after(ms: Int): Float { repeat(ms / 10) { scene.render(t).close(); t += 10_000_000L }; return light() }
        /** The warm light in the logo's top right corner, where the beam falls (0 = night blue only). */
        fun light(): Float {
            val image = org.jetbrains.skia.Bitmap.makeFromImage(scene.render(t))
            var warm = 0; var n = 0
            for (x in 40 until 104) for (y in 10 until 60) { val c = image.getColor(x, y); val r = c shr 16 and 255; val b = c and 255; if (r > b + 12) warm += r - b; n++ }
            return warm.toFloat() / n
        }
        fun save(name: String) = System.getenv("JB_SIGNAL_DIR")?.let { dir ->
            File(dir).mkdirs(); scene.render(t).encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
        }
    }

    @Test
    fun theBarsLogoBreaksAndComesBack() {
        val bar = Bar()
        val good = bar.after(200); bar.save("good")
        bar.signal.value = Signal.Lost
        val flicker = (1..14).map { bar.after(100); BeamLight.beam.value }
        assertTrue(flicker.zipWithNext().count { (a, b) -> b > a + 0.1f } in 2..4, "a few flickers: $flicker")
        bar.after(600); bar.save("lost")
        assertEquals(0f, BeamLight.beam.value); assertEquals(0f, BeamLight.lamp.value)
        val lost = bar.light()
        assertEquals(lost, bar.after(3000), "out, and it stays out")
        bar.signal.value = Signal.Slow
        val slow = bar.after(1200); bar.save("slow")
        bar.signal.value = Signal.Good
        val back = bar.after(1000)
        assertTrue(lost < slow && slow < good * 0.9f, "out $lost, low $slow, full $good")
        assertEquals(good, back, "just as it was")
        bar.scene.close()
    }

    @Test
    fun inPerformanceModeItNeverFlickers() {
        val bar = Bar(performance = true)
        bar.after(100)
        bar.signal.value = Signal.Lost
        repeat(20) { bar.after(20); assertTrue(BeamLight.beam.value == 0f || (it == 0 && BeamLight.beam.value == 1f), "at once, no flicker") }
        bar.scene.close()
    }
}

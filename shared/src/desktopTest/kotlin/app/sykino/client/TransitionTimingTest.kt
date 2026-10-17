// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.Section
import app.sykino.client.ui.SykinoTheme
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

/**
 * How long each frame takes while going from page to page (Home to a film, Settings, Profile, Movies
 * and back), on a TV, a PC and a phone sized window. Desktop tests draw in software, so this shows the
 * app's own work (compose, layout) on each frame of a move, not a TV's graphics chip.
 * Only with JB_TIMING=1 and a test server (JB_TEST_SERVER, JB_TEST_ADMIN, JB_TEST_ADMIN_PASS);
 * JB_TIMING_DEVICE=tv|pc|phone runs just one.
 */
@OptIn(ExperimentalTestApi::class)
class TransitionTimingTest {
    private enum class Device(val w: Int, val h: Int, val tv: Boolean) { TV(960, 540, true), PC(1440, 900, false), PHONE(412, 900, false) }

    @Test
    fun framesWhileMovingBetweenPages() {
        val server = System.getenv("JB_TEST_SERVER") ?: return
        if (System.getenv("JB_TIMING") == null) return
        val only = System.getenv("JB_TIMING_DEVICE")?.uppercase()
        Device.entries.filter { only == null || it.name == only }.forEach { run(it, server) }
    }

    private fun run(device: Device, server: String) = runDesktopComposeUiTest(device.w, device.h, testTimeout = kotlin.time.Duration.parse("5m")) {
        val prefs = ScreensTestPrefs()
        val api = Jellyfin(Session(prefs).apply { setServer(server, "test") }, "test")
        runBlocking { api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS")) }
        val film = runBlocking { api.homeRows().flatMap { it.items }.first { it.type == "Movie" } }
        val platform = ScreensTest.FakePlatform(device.tv)
        setContent {
            CompositionLocalProvider(LocalPlatform provides platform, LocalIsTv provides device.tv) {
                SykinoTheme { SykinoApp(api, Settings(ScreensTestPrefs()), null) }
            }
        }
        mainClock.autoAdvance = false
        // what the UI thread does in the first frames of each move (JB_TIMING=sample)
        val ui = Thread.getAllStackTraces().keys.firstOrNull { "AWT-EventQueue" in it.name } ?: Thread.currentThread()
        val samples = java.util.concurrent.ConcurrentLinkedQueue<Array<StackTraceElement>>()
        val sampleNow = java.util.concurrent.atomic.AtomicBoolean(false)
        val main = Thread.currentThread()
        if (System.getenv("JB_TIMING") == "sample") Thread {
            while (true) { if (sampleNow.get()) samples += main.stackTrace; try { Thread.sleep(1) } catch (e: InterruptedException) { break } }
        }.apply { isDaemon = true; start() }
        /** Runs [n] frames, a frame's worth of real time apart (so pictures and answers arrive); their times in ms. */
        fun frames(n: Int): List<Long> = List(n) {
            val a = System.nanoTime(); mainClock.advanceTimeByFrame(); val ms = (System.nanoTime() - a) / 1_000_000
            Thread.sleep(16); ms
        }
        val totals = mutableListOf<Long>()
        fun report(what: String, f: List<Long>) {
            totals += f.sum()
            println("jb-move ${device.name.lowercase()} $what: worst ${f.max()} ms, first ${f.first()} ms, over 16: ${f.count { it > 16 }}, " +
                "over 33: ${f.count { it > 33 }}, work ${f.take(30).sum()} ms | ${f.take(30).joinToString(" ")}")
        }
        frames(320)   // splash, Home, posters
        val moves: List<Pair<String, () -> Unit>> = listOf(
            "film" to { TestNav.go!!(Screen.Details(film)) },
            "settings" to { TestNav.go!!(Screen.Settings) },
            "profile" to { TestNav.go!!(Screen.Profile) },
            "movies" to { TestNav.section!!(Section.Movies) },
        )
        repeat(2) { round ->
            for ((name, open) in moves) {
                open()
                sampleNow.set(round == 1)
                val first = frames(4)
                sampleNow.set(false)
                report("open $name $round", first + frames(41))
                frames(60)
                if (name == "movies") TestNav.section!!(Section.Home) else TestNav.back!!()
                report("back from $name $round", frames(45))
                frames(60)
            }
        }
        println("jb-move ${device.name.lowercase()} total work ${totals.sum()} ms")
        samples.flatMap { st -> st.filter { it.className.startsWith("app.sykino") && !it.className.contains("Test") }
            .map { "${it.className.substringAfterLast('.').substringBefore('$')}.${it.methodName.substringBefore('$')}:${it.lineNumber}" }.distinct() }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(45).forEach { println("jb-move sample ${it.value} ${it.key}") }
        println("jb-move samples ${samples.size}")
    }
}

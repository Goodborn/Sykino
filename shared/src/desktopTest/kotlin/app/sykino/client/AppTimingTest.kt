// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.LocalIsTv
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

/**
 * How long each frame takes on a TV while opening a film and while switching tabs in the top bar,
 * in the whole app. Only with JB_TIMING=1 and a test server (JB_TEST_SERVER, JB_TEST_ADMIN, JB_TEST_ADMIN_PASS).
 */
@OptIn(ExperimentalTestApi::class)
class AppTimingTest {
    @Test
    fun framesWhileMovingAround() {
        val server = System.getenv("JB_TEST_SERVER") ?: return
        if (System.getenv("JB_TIMING") == null) return
        // a TV: 960 × 540 dp
        runDesktopComposeUiTest(960, 540) {
            val prefs = ScreensTestPrefs()
            val api = Jellyfin(Session(prefs).apply { setServer(server, "test") }, "test")
            runBlocking { api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS")) }
            val platform = ScreensTest.FakePlatform(true)
            setContent {
                CompositionLocalProvider(LocalPlatform provides platform, LocalIsTv provides true) {
                    SykinoTheme { SykinoApp(api, Settings(ScreensTestPrefs()), null) }
                }
            }
            mainClock.autoAdvance = false
            // with JB_TIMING=sample, what the UI thread is doing during slow frames: compose, layout or draw, and in which of our functions
            val ui = Thread.getAllStackTraces().keys.firstOrNull { "AWT-EventQueue" in it.name }
            val samples = java.util.concurrent.ConcurrentLinkedQueue<Pair<Long, Array<StackTraceElement>>>()
            val sampler = if (System.getenv("JB_TIMING") == "sample" && ui != null) Thread {
                while (true) { samples += System.nanoTime() to ui.stackTrace; try { Thread.sleep(1) } catch (e: InterruptedException) { break } }
            }.apply { isDaemon = true; start() } else null
            val slow = mutableListOf<LongRange>()
            /** Runs [n] frames, a frame's worth of real time apart (so pictures and answers arrive); their times in ms. */
            fun frames(n: Int): List<Long> = List(n) {
                val a = System.nanoTime(); mainClock.advanceTimeByFrame(); val b = System.nanoTime(); val ms = (b - a) / 1_000_000
                if (ms > (System.getenv("JB_TIMING_SLOW")?.toLong() ?: 25)) slow += a..b
                Thread.sleep(16); ms
            }
            fun report(what: String, f: List<Long>) =
                println("jb-timing $what: worst ${f.max()} ms, over 16 ms: ${f.count { it > 16 }}, over 33 ms: ${f.count { it > 33 }} | ${f.joinToString(" ")}")
            frames(300)   // splash, Home, posters
            fun key(k: Key) { Thread.sleep(120); onRoot().performKeyInput { pressKey(k) } }
            repeat(2) { round ->
                // the remote on a film's poster: OK opens it
                onAllNodes(hasClickAction() and hasText("Later")).fetchSemanticsNodes().takeIf { it.isNotEmpty() }?.let { onAllNodes(hasClickAction() and hasText("Later")).onFirst().performClick(); frames(30) }
                val films = listOf("Inception", "Interstellar", "Arrival", "Gladiator", "Heat", "Alien", "Coco", "Up")
                onAllNodes(hasClickAction() and films.map { hasContentDescription(it, substring = true) or hasText(it, substring = true) }.reduce { a, b -> a or b }).onFirst().requestFocus()
                frames(30)
                println("jb-timing on: " + onAllNodes(isFocused()).fetchSemanticsNodes().map { it.config.toString().takeLast(120) })
                key(Key.Enter)
                report("open film $round", frames(60))
                frames(60)
                platform.pressBack()
                report("back to Home $round", frames(60))
                frames(60)
            }
            repeat(2) { round ->
                onAllNodes(hasClickAction() and hasText("Home", ignoreCase = true)).onFirst().requestFocus()
                frames(30)
                key(Key.DirectionRight)
                report("Home to Movies $round", frames(60))
                frames(60)
                key(Key.DirectionRight)
                report("Movies to Shows $round", frames(60))
                frames(60)
                key(Key.DirectionLeft); key(Key.DirectionLeft)
                report("back to Home $round", frames(80))
                frames(60)
                println("jb-timing focused: " + onAllNodes(isFocused()).fetchSemanticsNodes().size)
            }
            sampler?.interrupt()
            val inSlow = samples.filter { (t, _) -> slow.any { t in it } }.map { it.second }
            fun phase(st: Array<StackTraceElement>) = when {
                st.any { it.methodName.startsWith("recompose") || it.className.endsWith("Recomposer") || it.methodName == "composeContent" } -> "compose"
                st.any { it.methodName == "measureAndLayout" } -> "layout"
                st.any { it.methodName.startsWith("draw") || it.methodName.contains("Draw") } -> "draw"
                else -> "other"
            }
            inSlow.groupingBy(::phase).eachCount().forEach { (k, v) -> println("jb-sample phase $k $v") }
            inSlow.flatMap { st -> st.filter { it.className.startsWith("app.sykino") && !it.className.contains("Test") }
                .map { "${it.className.substringAfterLast('.').substringBefore('$')}.${it.methodName.substringBefore('$')}:${it.lineNumber}" }.distinct() }
                .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(40).forEach { println("jb-sample ${it.value} ${it.key}") }
        }
    }
}

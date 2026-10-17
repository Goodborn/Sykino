// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.UpdateState
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.SettingsScreen
import app.sykino.client.ui.SykinoTheme
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

/**
 * How long each frame takes while moving from setting to setting in Settings (the dock), on a PC sized
 * window. Software drawing, so it shows the app's own work per frame. Only with JB_TIMING=1 and a test
 * server (JB_TEST_SERVER, JB_TEST_ADMIN, JB_TEST_ADMIN_PASS); JB_TIMING=sample also prints where the
 * first frames of a move spend their time.
 */
@OptIn(ExperimentalTestApi::class)
class SettingsSwitchTimingTest {
    private val names = listOf("Quality labels", "Director and writers", "Film names", "Home rows",
        "Smooth animations", "Play buttons", "Player buttons", "Party cards")

    @Test
    fun framesWhileSwitchingSettings() = runDesktopComposeUiTest(1440, 900, testTimeout = kotlin.time.Duration.parse("5m")) {
        val server = System.getenv("JB_TEST_SERVER") ?: return@runDesktopComposeUiTest
        if (System.getenv("JB_TIMING") == null) return@runDesktopComposeUiTest
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        runBlocking { api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS")) }
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false), LocalIsTv provides false, LocalApi provides api) {
                SykinoTheme { SettingsScreen(api, Settings(ScreensTest.MemoryPrefs()), UpdateState(), {}, {}) }
            }
        }
        // the UI thread: where composing, layout and drawing happen
        val main = Thread.getAllStackTraces().keys.firstOrNull { "AWT-EventQueue" in it.name } ?: Thread.currentThread()
        val samples = java.util.concurrent.ConcurrentLinkedQueue<Array<StackTraceElement>>()
        val sampleNow = java.util.concurrent.atomic.AtomicBoolean(false)
        if (System.getenv("JB_TIMING") == "sample") Thread {
            while (true) { if (sampleNow.get()) samples += main.stackTrace; try { Thread.sleep(1) } catch (e: InterruptedException) { break } }
        }.apply { isDaemon = true; start() }
        fun frames(n: Int): List<Long> = List(n) {
            val a = System.nanoTime(); mainClock.advanceTimeByFrame(); val ms = (System.nanoTime() - a) / 1_000_000
            Thread.sleep(16); ms
        }
        frames(240)   // the user's own film loads in
        val totals = mutableListOf<Long>()
        repeat(2) { round ->
            for (name in names.drop(1) + names.first()) {
                val a = System.nanoTime()
                sampleNow.set(round == 1)
                onAllNodesWithContentDescription(name).onFirst().performMouseInput { click() }
                val click = (System.nanoTime() - a) / 1_000_000
                val f = frames(6)
                sampleNow.set(false)
                val all = f + frames(24)
                totals += all.sum() + click
                println("jb-switch $round $name: click $click ms, worst ${all.max()} ms, over 16: ${all.count { it > 16 }} | ${all.joinToString(" ")}")
            }
        }
        println("jb-switch total ${totals.sum()} ms")
        if (samples.isNotEmpty()) {
            // the app's own frames that show up most while a move starts
            samples.flatMap { st -> st.filter { it.className.startsWith("app.sykino") }.map { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }.distinct() }
                .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(25)
                .forEach { println("jb-sample ${it.value} ${it.key}") }
            samples.flatMap { st -> st.take(6).map { "${it.className.substringAfterLast('.')}.${it.methodName}" }.distinct() }
                .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(20)
                .forEach { println("jb-top ${it.value} ${it.key}") }
        }
    }
}

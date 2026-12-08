// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.sys.nanoTime
import app.sykino.sys.sysEnv
import app.sykino.sys.sysProp
import kotlin.concurrent.Volatile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos

/**
 * Test runs with JB_TEST_TOUR (PC) or the "tour" launch extra (debug phone/TV builds): how long each
 * frame of the intro and of a move between pages takes on the real device, and what the UI thread is
 * busy with in a move's first frames (prints "jb-tour …").
 */
internal actual object TourProbe {
    actual val on: Boolean = sysEnv("JB_TEST_TOUR") != null || sysProp("jb.test.tour") != null
    /** JB_TEST_TOUR=settings: only Settings, setting by setting. */
    actual val settingsOnly: Boolean = sysEnv("JB_TEST_TOUR") == "settings"
    /** Set by Settings while it's open: opens the setting at that place in the dock. */
    actual var showSetting: ((Int) -> Unit)? = null
    private var ui: Thread? = null
    private val frames = java.util.concurrent.ConcurrentLinkedQueue<Long>()
    private val samples = java.util.concurrent.ConcurrentLinkedQueue<Array<StackTraceElement>>()
    @Volatile private var sampleUntil = 0L

    /** Watches every frame (only while touring). */
    @Composable
    actual fun Frames() {
        if (!on) return
        LaunchedEffect(Unit) {
            ui = Thread.currentThread()
            // the intro: every frame from the first, and (JB_TOUR_SAMPLE) what the UI thread was doing
            if (sysEnv("JB_TOUR_SAMPLE") != null) sampleUntil = nanoTime() + 8_000_000_000
            Thread({
                while (true) {
                    val t = ui
                    if (t != null && nanoTime() < sampleUntil) samples += t.stackTrace
                    Thread.sleep(1)
                }
            }, "tour-sampler").apply { isDaemon = true; start() }
            var last = 0L
            while (true) withFrameNanos { now -> if (last != 0L) frames += (now - last) / 1_000_000; last = now }
        }
    }

    /** Prints how far into the counted frames (ms) [what] happened. */
    actual fun mark(what: String) { if (on) println("jb-tour mark $what at ${frames.sum()} ms") }

    /** A move starts: frames from now on count for it, and the first 250 ms are sampled. */
    actual fun move() { frames.clear(); samples.clear(); sampleUntil = nanoTime() + 250_000_000 }

    /** The move's frames (the first [count]) and where the UI thread spent its first frames. */
    actual fun report(what: String, count: Int) {
        val f = frames.toList().take(count)
        println("jb-tour frames $what: worst ${f.maxOrNull()}, over 20: ${f.count { it > 20 }}, over 34: ${f.count { it > 34 }} | ${f.joinToString(" ")}")
        samples.toList().flatMap { st ->
            st.filter { it.className.startsWith("app.sykino") && "TourProbe" !in it.className }
                .map { "${it.className.substringAfterLast('.').substringBefore('$')}.${it.methodName.substringBefore('$')}:${it.lineNumber}" }.distinct()
        }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(12)
            .forEach { println("jb-tour sample $what ${it.value} ${it.key}") }
        val phases = samples.toList().groupingBy { st ->
            when {
                st.any { it.methodName.startsWith("recompose") || it.className.endsWith("Recomposer") } -> "compose"
                st.any { it.methodName == "measureAndLayout" || it.methodName == "remeasure" } -> "layout"
                st.any { it.methodName.startsWith("draw") || it.methodName.contains("Draw") || it.methodName == "render" } -> "draw"
                st.any { it.methodName == "sleep" || it.methodName == "park" || it.methodName == "wait" || it.className.contains("EventQueue") && it.methodName == "getNextEvent" } -> "idle"
                else -> "other"
            }
        }.eachCount()
        println("jb-tour phases $what $phases")
        // the top of the stack in samples that aren't Compose's own work
        samples.toList().map { st -> st.take(4).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}" } }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(8)
            .forEach { println("jb-tour top $what ${it.value} ${it.key}") }
    }
}

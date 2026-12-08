// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import app.sykino.sys.locked
import app.sykino.sys.sysEnv

// the frame times alone: an iPhone build has no way to sample what the UI thread is doing
internal actual object TourProbe {
    actual val on: Boolean = sysEnv("JB_TEST_TOUR") != null
    actual val settingsOnly: Boolean = sysEnv("JB_TEST_TOUR") == "settings"
    actual var showSetting: ((Int) -> Unit)? = null
    private val lock = app.sykino.sys.Lock()
    private val frames = ArrayList<Long>()

    @Composable
    actual fun Frames() {
        if (!on) return
        LaunchedEffect(Unit) {
            var last = 0L
            while (true) withFrameNanos { now -> if (last != 0L) lock.locked { frames += (now - last) / 1_000_000 }; last = now }
        }
    }

    actual fun mark(what: String) { if (on) println("jb-tour mark $what at ${lock.locked { frames.sum() }} ms") }
    actual fun move() { lock.locked { frames.clear() } }
    actual fun report(what: String, count: Int) {
        val f = lock.locked { frames.take(count) }
        println("jb-tour frames $what: worst ${f.maxOrNull()}, over 20: ${f.count { it > 20 }}, over 34: ${f.count { it > 34 }} | ${f.joinToString(" ")}")
    }
}

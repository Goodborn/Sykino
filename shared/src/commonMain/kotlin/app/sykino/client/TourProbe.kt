// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.Composable

/**
 * Test runs with JB_TEST_TOUR (PC) or the "tour" launch extra (debug phone/TV builds): how long each
 * frame of the intro and of a move between pages takes on the real device (prints "jb-tour …").
 */
internal expect object TourProbe {
    val on: Boolean
    /** JB_TEST_TOUR=settings: only Settings, setting by setting. */
    val settingsOnly: Boolean
    /** Set by Settings while it's open: opens the setting at that place in the dock. */
    var showSetting: ((Int) -> Unit)?
    /** Watches every frame (only while touring). */
    @Composable
    fun Frames()
    /** Prints how far into the counted frames (ms) [what] happened. */
    fun mark(what: String)
    /** A move starts: frames from now on count for it. */
    fun move()
    /** The move's frames (the first [count]). */
    fun report(what: String, count: Int = 40)
}

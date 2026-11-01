// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * How fast this device's graphics chip draws Sykino, learnt from the frames it really draws (a phone or TV reports
 * each frame's time, see MainActivity). A weak TV box takes 25 ms or more for a frame a PC draws in 2, so on such a
 * device the app draws lighter by itself, with Beautify on or off: no long crossfade of the banner, pages fade in
 * without the glide, and Home's banner picture isn't drawn once the rows fully cover it. Nothing is tied to a make or
 * model: it follows what this device manages, and turns back if it turns out faster after all.
 */
object DrawSpeed {
    /** this device can't keep up with every frame of the full drawing */
    var slow by mutableStateOf(false)
        private set

    private val recent = FloatArray(90)
    private var n = 0
    private var at = 0

    /** the slowness learnt last time, so the first moves after a start are already right */
    fun start(wasSlow: Boolean) { slow = wasSlow }

    /**
     * One drawn frame's time on the graphics chip, in ms. Returns the new state when it changed (to be kept for the
     * next start), else null. A frame takes 16.7 ms at 60 Hz: slow from a typical frame of 14 ms, fast again below 9.
     */
    @Synchronized
    fun frame(gpuMs: Float): Boolean? {
        recent[at] = gpuMs; at = (at + 1) % recent.size
        if (n < recent.size) n++
        if (n < 45 || at % 15 != 0) return null
        val typical = recent.copyOf(n).sorted()[n / 2]
        val now = if (slow) typical > 9f else typical > 14f
        if (now == slow) return null
        slow = now
        return now
    }
}

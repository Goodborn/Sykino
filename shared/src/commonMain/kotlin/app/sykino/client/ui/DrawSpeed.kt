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

    private var triedFull = false
    private var settled = false

    /** the slowness learnt last time, so the first moves after a start are already right */
    fun start(wasSlow: Boolean) { slow = wasSlow }

    /**
     * One drawn frame's time on the graphics chip, in ms, and the time the screen gave it ([budgetMs]: 16.7 at 60 Hz,
     * 8.3 at 120 Hz). Returns the new state when it changed (to be kept for the next start), else null. Counted as at
     * 60 Hz: slow from a typical frame of 14 ms there (84 % of the budget), fast again below 9 (54 %); a 120 Hz phone
     * is judged by its own, shorter budget, or it could stutter all the time and still count as fast.
     */
    fun frame(gpuMs: Float, budgetMs: Float = 16.7f): Boolean? = app.sykino.sys.synced(this) { frameLocked(gpuMs, budgetMs) }

    private fun frameLocked(gpuMs: Float, budgetMs: Float): Boolean? {
        // a frame's deadline outside what a screen does (unknown, or a phone idling its screen at a few Hz) counts as 60 Hz
        val budget = if (budgetMs in 6f..34f) budgetMs else 16.7f
        recent[at] = gpuMs * 16.7f / budget; at = (at + 1) % recent.size
        if (n < recent.size) n++
        if (n < 45 || at % 15 != 0) return null
        val typical = recent.copyOf(n).sorted()[n / 2]
        val now = if (slow) typical > 9f else typical > 14f
        if (now == slow) return null
        // the lighter drawing makes the frames quick, which looked like a fast device again, and back and forth it
        // went every few seconds (each switch rebuilding the screen): one try at the full drawing per run, and a
        // device that can't hold it keeps the lighter one until the next start
        if (!now) { if (settled) return null; triedFull = true }
        else if (triedFull) settled = true
        slow = now
        return now
    }
}

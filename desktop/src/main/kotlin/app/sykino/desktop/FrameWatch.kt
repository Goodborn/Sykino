// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import app.sykino.client.ui.DrawSpeed
import app.sykino.client.ui.Intro

/**
 * How well this PC keeps up, learnt from its own frames, as a phone or TV learns it from Android's frame timings
 * ([DrawSpeed]). Every frame the window really draws is timed from the one before; while something moves (frames
 * back to back), a PC that regularly takes clearly longer than its screen's refresh, that is drops frames, gets the
 * lighter drawing (no live blurs or soft shadows) for the rest of the run. A PC that keeps up is never touched.
 *
 * Refresh-agnostic: a frame is weighed against the screen's own refresh period (60, 144, 240 Hz…), so a strong PC
 * on a fast screen is judged as fairly as a weak one on a 60 Hz screen.
 */
object FrameWatch {
    private val recent = FloatArray(90)
    private var n = 0
    private var at = 0
    private var last = 0L
    /** the screen's refresh period in ms; 0 until known */
    @Volatile var periodMs = 0f
    /** the shortest frame seen, for screens that don't say their refresh rate */
    private var shortest = Float.MAX_VALUE
    private val debug = System.getenv("JB_FRAME_DEBUG") != null
    private val delay = System.getenv("JB_FRAME_DEBUG_DELAY")?.toLongOrNull() ?: 0L

    /** Starts watching [window]'s drawing; quietly does nothing where it can't (an unusual set-up). */
    fun install(window: java.awt.Window) {
        periodMs = runCatching {
            val hz = window.graphicsConfiguration.device.displayMode.refreshRate
            if (hz > 0) 1000f / hz else 0f
        }.getOrDefault(0f)
        Thread({
            // the drawing surface appears once the window is up
            repeat(100) {
                val layer = runCatching { find(window) }.getOrNull()
                val inner = layer?.renderDelegate
                if (layer != null && inner != null) {
                    if (inner !is Timed) layer.renderDelegate = Timed(inner)
                    println("Sykino: drawing: watching this PC's frames (screen refresh ${if (periodMs > 0f) "%.1f ms".format(periodMs) else "unknown"})")
                    return@Thread
                }
                Thread.sleep(200)
            }
        }, "frame-watch").apply { isDaemon = true; start() }
    }

    private class Timed(val inner: org.jetbrains.skiko.SkikoRenderDelegate) : org.jetbrains.skiko.SkikoRenderDelegate {
        override fun onRender(canvas: org.jetbrains.skia.Canvas, width: Int, height: Int, nanoTime: Long) {
            frame(System.nanoTime())
            inner.onRender(canvas, width, height, nanoTime)
            // test runs: JB_FRAME_DEBUG_DELAY=<ms> makes every frame that much slower, as on a weak graphics chip
            if (delay > 0 && !DrawSpeed.slow) Thread.sleep(delay)
        }
    }

    private fun find(c: java.awt.Component): org.jetbrains.skiko.SkiaLayer? {
        if (c is org.jetbrains.skiko.SkiaLayer) return c
        if (c is java.awt.Container) for (child in c.components) find(child)?.let { return it }
        return null
    }

    private fun frame(now: Long) {
        val before = last
        last = now
        if (before == 0L || DrawSpeed.slow || Intro.playing) return
        val ms = (now - before) / 1_000_000f
        // a pause (nothing moving, then something again) isn't a frame that came late
        if (ms > 100f) return
        if (ms > 1.5f && ms < shortest) shortest = ms
        val period = periodMs.takeIf { it > 0f } ?: shortest.takeIf { it < 50f } ?: return
        // ignore single frames far beyond a pause-like gap of several refreshes (a page being built, the window
        // being moved): only steady lateness counts, through the middle frame below
        if (ms > period * 6) return
        recent[at] = ms; at = (at + 1) % recent.size
        if (n < recent.size) n++
        if (n < 60 || at % 15 != 0) return
        val typical = recent.copyOf(n).sorted()[n / 2]
        if (debug) println("Sykino: frame-watch typical ${"%.1f".format(typical)} ms (period ${"%.1f".format(period)} ms)")
        // struggling: the middle frame takes clearly longer than a refresh (missed or late most of the time) AND it's
        // below about 50 frames a second (a PC at 144 on a 240 Hz screen is doing fine)
        if (typical > maxOf(period * 1.4f, 20f)) {
            println("Sykino: drawing: this PC drops frames (typical ${"%.1f".format(typical)} ms a frame), lighter drawing on")
            DrawSpeed.start(true)
        }
    }
}

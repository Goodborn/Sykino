// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.win32.W32APIOptions

// The few Windows calls the player's layers need, through JNA (the X11 ones are in Native.kt).

interface User32 : Library {
    fun SetWindowPos(hwnd: Pointer, after: Pointer?, x: Int, y: Int, w: Int, h: Int, flags: Int): Boolean
    companion object { val lib: User32 by lazy { Native.load("user32", User32::class.java, W32APIOptions.DEFAULT_OPTIONS) } }
}

interface Dwm : Library {
    fun DwmSetWindowAttribute(hwnd: Pointer, attribute: Int, value: Pointer, size: Int): Int
    companion object { val lib: Dwm by lazy { Native.load("dwmapi", Dwm::class.java) } }
}

object Win32 {
    private fun hwnd(id: Long) = Pointer(id)

    /**
     * The player's layers open and close at once: Windows fades and zooms every new window in, so the
     * picture and the controls would each grow in on their own (as KWin did, see [noWindowAnimation]).
     */
    fun noAnimation(w: java.awt.Window) = runCatching {
        if (!w.isDisplayable) w.addNotify()
        val id = Native.getWindowID(w).takeIf { it != 0L } ?: return@runCatching
        val on = com.sun.jna.Memory(4).apply { setInt(0, 1) }
        Dwm.lib.DwmSetWindowAttribute(hwnd(id), 3, on, 4)   // DWMWA_TRANSITIONS_FORCEDISABLED
    }.onFailure { PlayerLog.write("layer: window animation stays on ($it)") }

    /** A dark title bar in Sykino's own black, not Windows' white one (Windows 11; Windows 10 takes the dark mode only). */
    fun darkTitleBar(w: java.awt.Window) = runCatching {
        if (!w.isDisplayable) return@runCatching
        val id = hwnd(Native.getWindowID(w))
        val on = com.sun.jna.Memory(4).apply { setInt(0, 1) }
        Dwm.lib.DwmSetWindowAttribute(id, 20, on, 4)            // DWMWA_USE_IMMERSIVE_DARK_MODE
        val black = com.sun.jna.Memory(4).apply { setInt(0, 0x000000) }
        Dwm.lib.DwmSetWindowAttribute(id, 35, black, 4)         // DWMWA_CAPTION_COLOR (COLORREF)
    }

    private class Before(val style: Int, val state: Int, val bounds: java.awt.Rectangle)
    private val before = java.util.WeakHashMap<java.awt.Window, Before>()

    /**
     * Full screen as browsers do it: the same window, its title bar and edges taken off and stretched over
     * its monitor (taskbar too), then put back as it was. The player's layers belong to this window, so
     * they stay with it; Compose's own full screen swapped the window's mode under them and left them black.
     * The moving is AWT's, so it knows where the window is and the layers follow (done behind its back,
     * the layers stayed where they were).
     */
    fun fullscreen(w: java.awt.Window, on: Boolean) = runCatching {
        val frame = w as? java.awt.Frame ?: return@runCatching
        val u = com.sun.jna.platform.win32.User32.INSTANCE
        val hwnd = com.sun.jna.platform.win32.WinDef.HWND(Native.getWindowPointer(w))
        val style = com.sun.jna.platform.win32.WinUser.GWL_STYLE
        val edges = 0x00C00000 or 0x00040000   // WS_CAPTION | WS_THICKFRAME
        // SWP_NOSIZE | SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_FRAMECHANGED: just the edges, redrawn
        val reframe = 0x0001 or 0x0002 or 0x0004 or 0x0010 or 0x0020
        if (on) {
            if (w in before) return@runCatching
            val was = u.GetWindowLong(hwnd, style)
            before[w] = Before(was, frame.extendedState, frame.bounds)
            frame.extendedState = java.awt.Frame.NORMAL
            u.SetWindowLong(hwnd, style, was and edges.inv())
            u.SetWindowPos(hwnd, null, 0, 0, 0, 0, reframe)
            frame.bounds = w.graphicsConfiguration.bounds
            PlayerLog.write("window: full screen over ${frame.bounds}")
        } else {
            val b = before.remove(w) ?: return@runCatching
            u.SetWindowLong(hwnd, style, b.style)
            u.SetWindowPos(hwnd, null, 0, 0, 0, 0, reframe)
            frame.bounds = b.bounds
            frame.extendedState = b.state
            PlayerLog.write("window: back to ${frame.bounds} (state ${b.state})")
        }
    }.onFailure { PlayerLog.write("window: full screen failed ($it)") }

    /** Puts [videoId] directly under [controlsId], without moving, sizing or activating either. */
    fun below(videoId: Long, controlsId: Long) = runCatching {
        // SWP_NOSIZE | SWP_NOMOVE | SWP_NOACTIVATE | SWP_NOOWNERZORDER
        User32.lib.SetWindowPos(hwnd(videoId), hwnd(controlsId), 0, 0, 0, 0, 0x0001 or 0x0002 or 0x0010 or 0x0200)
    }
}

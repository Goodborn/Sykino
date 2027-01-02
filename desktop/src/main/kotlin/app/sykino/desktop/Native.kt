// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer

// The bits of libmpv, EGL and OpenGL the player needs, through JNA.

interface Mpv : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(h: Pointer): Int
    fun mpv_set_option_string(h: Pointer, name: String, value: String): Int
    fun mpv_set_property_string(h: Pointer, name: String, value: String): Int
    fun mpv_get_property_string(h: Pointer, name: String): Pointer?
    fun mpv_free(data: Pointer?)
    fun mpv_command(h: Pointer, args: Array<String?>): Int
    fun mpv_command_async(h: Pointer, reply: Long, args: Array<String?>): Int
    fun mpv_wait_event(h: Pointer, timeout: Double): Pointer
    fun mpv_wakeup(h: Pointer)
    fun mpv_render_context_create(res: Array<Pointer?>, h: Pointer, params: Pointer): Int
    fun mpv_render_context_set_update_callback(ctx: Pointer, cb: UpdateCb?, data: Pointer?)
    fun mpv_render_context_update(ctx: Pointer): Long
    fun mpv_render_context_render(ctx: Pointer, params: Pointer): Int
    fun mpv_render_context_free(ctx: Pointer)
    fun mpv_terminate_destroy(h: Pointer)
    fun interface UpdateCb : Callback { fun invoke(data: Pointer?) }
    fun interface ProcAddr : Callback { fun invoke(ctx: Pointer?, name: String): Pointer? }
    // Windows: libmpv-2.dll beside Sykino.exe (found through jna.library.path, set by the launcher)
    companion object { val lib: Mpv by lazy { Native.load(if (Os.windows) "libmpv-2" else "mpv", Mpv::class.java) } }
}

/** The C library's setlocale: libmpv only starts with numbers in the "C" locale, which other libraries can change. */
interface LibC : Library {
    fun setlocale(category: Int, locale: String?): Pointer?
    /** Ends the program at once, without the C library's own goodbye steps (see [leaveQuietly]). */
    fun _exit(status: Int)
    companion object {
        val lib: LibC by lazy { Native.load("c", LibC::class.java) }
        /** LC_NUMERIC back to "C" (glibc's LC_NUMERIC is 1); Windows' libmpv doesn't ask for it. */
        fun numbersInC() { if (!Os.windows) runCatching { lib.setlocale(1, "C") } }

        /**
         * Linux: the last thing Sykino does as it closes. The app's launcher (the JDK's) trips over itself in the C
         * library's goodbye steps ("pure virtual method called"), which ended every close of Sykino as a crash in the
         * system's records, with a crash file each time. Everything of Sykino's own is saved by now, so the program
         * ends here instead of walking into that.
         */
        fun leaveQuietly() { if (!Os.windows) runCatching { lib._exit(0) } }
    }
}

interface Egl : Library {
    fun eglGetProcAddress(name: String): Pointer?
    fun eglGetDisplay(native: Pointer?): Pointer?
    fun eglInitialize(dpy: Pointer, major: IntArray?, minor: IntArray?): Boolean
    fun eglBindAPI(api: Int): Boolean
    fun eglChooseConfig(dpy: Pointer, attribs: IntArray, configs: Array<Pointer?>, size: Int, num: IntArray): Boolean
    fun eglCreateContext(dpy: Pointer, config: Pointer?, share: Pointer?, attribs: IntArray?): Pointer?
    fun eglMakeCurrent(dpy: Pointer, draw: Pointer?, read: Pointer?, ctx: Pointer?): Boolean
    fun eglDestroyContext(dpy: Pointer, ctx: Pointer): Boolean
    fun eglGetError(): Int
    fun eglQueryString(dpy: Pointer, name: Int): String?
    fun eglCreatePbufferSurface(dpy: Pointer, config: Pointer?, attribs: IntArray): Pointer?
    companion object { val lib: Egl by lazy { Native.load("EGL", Egl::class.java) } }
}

/** GLX, for when the window itself draws with GLX: NVIDIA won't mix it with EGL in one process. */
interface X11 : Library {
    fun XOpenDisplay(name: String?): Pointer?
    fun XDefaultScreen(dpy: Pointer): Int
    fun XCloseDisplay(dpy: Pointer): Int
    fun XFree(data: Pointer?): Int
    fun XSetErrorHandler(handler: Pointer?): Pointer?
    fun XSync(dpy: Pointer, discard: Boolean): Int
    fun XInternAtom(dpy: Pointer, name: String, onlyIfExists: Boolean): Long
    fun XDefaultRootWindow(dpy: Pointer): Long
    fun XSendEvent(dpy: Pointer, w: Long, propagate: Boolean, mask: Long, event: Pointer): Int
    fun XQueryTree(dpy: Pointer, w: Long, root: com.sun.jna.ptr.LongByReference, parent: com.sun.jna.ptr.LongByReference,
                   children: com.sun.jna.ptr.PointerByReference, n: com.sun.jna.ptr.IntByReference): Int
    companion object { val lib: X11 by lazy { Native.load("X11", X11::class.java) } }
}

interface Glx : Library {
    fun glXChooseFBConfig(dpy: Pointer, screen: Int, attribs: IntArray, num: IntArray): Pointer?
    fun glXCreateNewContext(dpy: Pointer, config: Pointer, renderType: Int, share: Pointer?, direct: Boolean): Pointer?
    fun glXCreatePbuffer(dpy: Pointer, config: Pointer, attribs: IntArray): Long
    fun glXDestroyPbuffer(dpy: Pointer, pb: Long)
    fun glXMakeContextCurrent(dpy: Pointer, draw: Long, read: Long, ctx: Pointer?): Boolean
    fun glXDestroyContext(dpy: Pointer, ctx: Pointer)
    fun glXGetProcAddressARB(name: String): Pointer?
    companion object { val lib: Glx by lazy { Native.load("GL", Glx::class.java) } }
}

/** EGL extension functions are only reachable through eglGetProcAddress. */
object EglExt {
    private fun fn(name: String) = Egl.lib.eglGetProcAddress(name)?.let { com.sun.jna.Function.getFunction(it) }
    fun queryDevices(devices: Array<Pointer?>, num: IntArray): Boolean =
        (fn("eglQueryDevicesEXT")?.invokeInt(arrayOf(devices.size, devices, num)) ?: 0) != 0
    fun platformDisplay(platform: Int, device: Pointer?): Pointer? =
        fn("eglGetPlatformDisplayEXT")?.invokePointer(arrayOf(platform, device, null))
}

interface Gl : Library {
    fun glGenTextures(n: Int, ids: IntArray)
    fun glDeleteTextures(n: Int, ids: IntArray)
    fun glBindTexture(target: Int, id: Int)
    fun glTexImage2D(target: Int, level: Int, internal: Int, w: Int, h: Int, border: Int, format: Int, type: Int, data: Pointer?)
    fun glTexParameteri(target: Int, name: Int, value: Int)
    fun glGenFramebuffers(n: Int, ids: IntArray)
    fun glDeleteFramebuffers(n: Int, ids: IntArray)
    fun glBindFramebuffer(target: Int, id: Int)
    fun glFramebufferTexture2D(target: Int, attach: Int, texTarget: Int, tex: Int, level: Int)
    fun glReadPixels(x: Int, y: Int, w: Int, h: Int, format: Int, type: Int, data: Pointer)
    fun glPixelStorei(name: Int, value: Int)
    fun glGetString(name: Int): String?
    fun glCheckFramebufferStatus(target: Int): Int
    companion object {
        // (libOpenGL is a package of its own, missing on some PCs; libGL, which nearly all have, holds the same)
        val lib: Gl by lazy { runCatching { Native.load("OpenGL", Gl::class.java) }.getOrElse { Native.load("GL", Gl::class.java) } }
    }
}

/** An mpv_render_param[] array: (int type, void* data) pairs, ended by type 0. */
fun renderParams(vararg p: Pair<Int, Pointer?>): Memory {
    val m = Memory(16L * (p.size + 1)); m.clear()
    p.forEachIndexed { i, (t, d) -> m.setInt(16L * i, t); m.setPointer(16L * i + 8, d) }
    return m
}

/**
 * The X error handler is process-wide. mpv resets it to Xlib's default on shutdown, which exits
 * on Java's next harmless error, so we save Java's handler and put it back after mpv closes.
 */
object XErrors {
    private var java: Pointer? = null
    @Synchronized fun save() {
        if (java != null || Os.windows) return
        runCatching { X11.lib.XSetErrorHandler(null)?.let { java = it; X11.lib.XSetErrorHandler(it) } }
    }
    @Synchronized fun restore() { java?.let { h -> runCatching { X11.lib.XSetErrorHandler(h) } } }
}

/** The X Shape extension: windows that never take mouse clicks (an empty input area). */
interface Xext : Library {
    fun XShapeCombineRectangles(dpy: Pointer, window: Long, kind: Int, x: Int, y: Int, rects: Pointer?, n: Int, op: Int, ordering: Int)
    companion object { val lib: Xext by lazy { Native.load("Xext", Xext::class.java) } }
}

object XShape {
    fun noInput(windows: List<Long>) = runCatching {
        if (Os.windows) return@runCatching
        val dpy = X11.lib.XOpenDisplay(null) ?: return@runCatching
        try {
            // ShapeInput (2), ShapeSet (0), no rectangles: nothing can be clicked
            for (w in windows) Xext.lib.XShapeCombineRectangles(dpy, w, 2, 0, 0, null, 0, 0, 0)
            X11.lib.XSync(dpy, false)
        } finally { X11.lib.XCloseDisplay(dpy) }
    }
}

/**
 * The player's layers open and close at once, not with the desktop's window animation. KWin (Plasma's
 * Scale and Fade) zooms every new normal or dialog window in from 80%, so the controls and the picture
 * grew in separately before the film started; it leaves utility windows alone. Java does have a
 * utility type, but its X11 window resets the type it read to normal straight after (a field set after
 * the constructor ran), so it always said dialog: the type is put on the window itself. Call it once
 * the window exists and before it is first shown.
 */
fun noWindowAnimation(w: java.awt.Window) = if (Os.windows) Win32.noAnimation(w) else runCatching {
    if (!w.isDisplayable) w.addNotify()
    val peer = java.awt.Component::class.java.getDeclaredField("peer").apply { isAccessible = true }.get(w) ?: return@runCatching
    Class.forName("sun.awt.X11.XWindowPeer").getDeclaredField("windowType").apply { isAccessible = true }
        .set(peer, java.awt.Window.Type.UTILITY)
}.onFailure { PlayerLog.write("layer: window animation stays on ($it)") }

/** EWMH window states for the player's layers: full screen, and invisible to Alt+Tab and the taskbar. */
object XWmState {
    fun fullscreen(windowId: Long, on: Boolean) = send(windowId, on, listOf("_NET_WM_STATE_FULLSCREEN"))
    /** Over other apps' windows (the small window). */
    fun keepAbove(windowId: Long, on: Boolean) = send(windowId, on, listOf("_NET_WM_STATE_ABOVE"))
    /** Out of Alt+Tab and the taskbar (the layer hands the keyboard to the main window, see [Layers.passFocusOn]). */
    fun sideWindow(windowId: Long) =
        send(windowId, true, listOf("_NET_WM_STATE_SKIP_TASKBAR", "_NET_WM_STATE_SKIP_PAGER", "_KDE_NET_WM_STATE_SKIP_SWITCHER", "_NET_WM_STATE_SKIP_SWITCHER"))

    /**
     * Puts [windowId] directly above [siblingId] (_NET_RESTACK_WINDOW, which KWin honours): the
     * controls layer over the video layer, which KWin can otherwise swap when the app is activated.
     */
    fun above(windowId: Long, siblingId: Long) = runCatching {
        if (Os.windows) { Win32.below(siblingId, windowId); return@runCatching }
        val x = X11.lib
        val dpy = x.XOpenDisplay(null) ?: return@runCatching
        try {
            val root = x.XDefaultRootWindow(dpy)
            val e = Memory(192); e.clear()
            e.setInt(0, 33)                                               // ClientMessage
            e.setInt(16, 1)                                               // send_event
            e.setPointer(24, dpy)
            e.setLong(32, topLevel(dpy, windowId, root))
            e.setLong(40, x.XInternAtom(dpy, "_NET_RESTACK_WINDOW", false))
            e.setInt(48, 32)                                              // format
            e.setLong(56, 2)                                              // source: a pager/tool, so it's obeyed
            e.setLong(64, topLevel(dpy, siblingId, root))
            e.setLong(72, 0)                                              // Above
            x.XSendEvent(dpy, root, false, (1L shl 20) or (1L shl 19), e)
            x.XSync(dpy, false)
        } finally { x.XCloseDisplay(dpy) }
    }

    private fun send(windowId: Long, on: Boolean, states: List<String>) = runCatching {
        // Windows: full screen is the window's own size, and owned windows stay off the taskbar and Alt+Tab anyway
        if (Os.windows) return@runCatching
        val x = X11.lib
        val dpy = x.XOpenDisplay(null) ?: return@runCatching
        try {
            val root = x.XDefaultRootWindow(dpy)
            val top = topLevel(dpy, windowId, root)
            // one request per pair of states; XClientMessageEvent, 64-bit layout, in a 192-byte XEvent
            states.chunked(2).forEach { pair ->
                val e = Memory(192); e.clear()
                e.setInt(0, 33)                                           // ClientMessage
                e.setInt(16, 1)                                           // send_event
                e.setPointer(24, dpy)
                e.setLong(32, top)
                e.setLong(40, x.XInternAtom(dpy, "_NET_WM_STATE", false))
                e.setInt(48, 32)                                          // format
                e.setLong(56, if (on) 1 else 0)                           // add / remove
                e.setLong(64, x.XInternAtom(dpy, pair[0], false))
                e.setLong(72, pair.getOrNull(1)?.let { x.XInternAtom(dpy, it, false) } ?: 0L)
                e.setLong(80, 1)                                          // normal application
                x.XSendEvent(dpy, root, false, (1L shl 20) or (1L shl 19), e)   // SubstructureRedirect | SubstructureNotify
            }
            x.XSync(dpy, false)
        } finally { x.XCloseDisplay(dpy) }
    }

    /** The window's ancestor just below the root: the one the window manager manages. */
    private fun topLevel(dpy: Pointer, w: Long, root: Long): Long {
        var cur = w
        repeat(8) {
            val r = com.sun.jna.ptr.LongByReference(); val p = com.sun.jna.ptr.LongByReference()
            val kids = com.sun.jna.ptr.PointerByReference(); val n = com.sun.jna.ptr.IntByReference()
            if (X11.lib.XQueryTree(dpy, cur, r, p, kids, n) == 0) return cur
            kids.value?.let { X11.lib.XFree(it) }
            if (p.value == root || p.value == 0L) return cur
            cur = p.value
        }
        return cur
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import com.sun.jna.CallbackReference
import com.sun.jna.Memory
import com.sun.jna.Pointer
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * libmpv. With [wid], mpv draws into that window with gpu-next, same as standalone mpv (full
 * Dolby Vision, 10-bit). Without it, frames are rendered off-screen and copied into Compose.
 */
class MpvEngine(options: Map<String, String>, val wid: Long? = null) {
    /**
     * One picture of the film for the backup drawing. Three of them are filled in turn and used again ([seq] says
     * which picture it holds now): a new array for every frame was 8 MB a frame at full HD, 33 MB at 4K, dozens of
     * times a second, for Java to clear away. Filled and read under its own lock, so it's never read half written.
     */
    class Frame(val w: Int, val h: Int, val rgba: ByteArray) { @Volatile var seq = 0L }
    private val ring = arrayOfNulls<Frame>(3)
    private var ringAt = 0
    private var pictures = 0L

    /** The next picture's pixels (from [from], [w] x [h]) into the frame whose turn it is, which becomes [latest]. */
    private fun publish(from: Memory, w: Int, h: Int): Boolean {
        ringAt = (ringAt + 1) % ring.size
        val f = ring[ringAt]?.takeIf { it.w == w && it.h == h } ?: Frame(w, h, ByteArray(w * h * 4)).also { ring[ringAt] = it }
        synchronized(f) { from.read(0, f.rgba, 0, w * h * 4); f.seq = ++pictures }
        return latest.getAndSet(f) == null
    }

    val latest = AtomicReference<Frame?>(null)
    @Volatile var targetW = 1280
    @Volatile var targetH = 720

    /** Called on mpv's event thread. */
    var onLoaded: () -> Unit = {}
    /** reason: 0 = reached the end, 4 = error (e.g. network); [error] is mpv's error code. */
    var onEnded: (reason: Int, error: Int) -> Unit = { _, _ -> }

    private val mpv = Mpv.lib
    // a GL or toolkit library loaded since the start may have set the numbers' locale to the person's own
    private val h: Pointer = LibC.numbersInC().let { mpv.mpv_create() } ?: error("libmpv couldn't start (is LC_NUMERIC=C set?)")
    @Volatile private var running = true
    private val destroyed = java.util.concurrent.atomic.AtomicBoolean(false)
    private val lock = ReentrantLock()
    private val wake = lock.newCondition()
    private var pending = false
    private val keep = ArrayList<Any>()   // JNA callbacks must stay reachable
    private val renderThread: Thread?
    private val eventThread: Thread
    /** Open once the video path (GPU or CPU) is set up: films load only after that. */
    private val ready = java.util.concurrent.CountDownLatch(1)
    /** How the picture is drawn: "gpu", "cpu" or "none". */
    @Volatile var mode = "starting"
        private set

    /** Waits (up to 5 s) until frames can be drawn, so a film never starts decoding before that. */
    fun awaitReady() { ready.await(5, java.util.concurrent.TimeUnit.SECONDS) }

    /** A short log for when something goes wrong: ~/.cache/sykino/player.log */
    fun log(msg: String) = PlayerLog.write(msg)

    init {
        val base = mapOf(
            "hwdec" to "auto-safe", "terminal" to "no", "keep-open" to "yes", "idle" to "yes",
            "input-default-bindings" to "no", "osc" to "no", "cache" to "yes",
            // the film ahead and behind kept in memory, by how much this PC has (see DeviceClass): 300 MB ahead and
            // 100 behind (a jump back of 10 s even in a big 4K copy) on most, less on a 4 GB PC, more on a roomy
            // one to ride out a slow network
            "demuxer-max-bytes" to app.sykino.client.data.DeviceClass.mpvAhead,
            "demuxer-max-back-bytes" to app.sykino.client.data.DeviceClass.mpvBehind,
            "sub-auto" to "no", "network-timeout" to "20",
        )
        val video = if (wid != null) mapOf(
            // mpv's own renderer in our window; our controls sit in a see-through layer above
            "vo" to "gpu-next", "wid" to wid.toString(), "gpu-context" to if (Os.windows) "d3d11,winvk" else if (nvidiaOnly) "x11,x11vk" else "x11vk,x11egl,x11",
            "input-vo-keyboard" to "no", "input-cursor" to "no", "cursor-autohide" to "no",
        ) else mapOf(
            "vo" to "libmpv",
            // SDR screen: mpv maps HDR / Dolby Vision down to it
            "tone-mapping" to "auto", "target-colorspace-hint" to "no", "hdr-compute-peak" to "yes",
        )
        if (wid != null) XErrors.save()
        // automated test runs are silent (test clips are a loud tone)
        val test = if (System.getenv("JB_TEST_SERVER") != null) mapOf("ao" to "null") else emptyMap()
        // test runs: JB_MPV="key=value;key=value" adds mpv options (trying settings, mpv's own log)
        val jbMpv = System.getenv("JB_MPV")?.split(";")?.filter { "=" in it }?.associate { it.substringBefore("=") to it.substringAfter("=") }.orEmpty()
        for ((k, v) in base + video + options + test + jbMpv) mpv.mpv_set_option_string(h, k, v)
        check(mpv.mpv_initialize(h) >= 0) { "mpv_initialize failed" }
        if (wid != null) { mode = "native"; ready.countDown(); log("video: mpv gpu-next in window $wid") }
        renderThread = if (wid == null) Thread(::renderLoop, "mpv-render").apply { isDaemon = true; start() } else null
        eventThread = Thread(::eventLoop, "mpv-events").apply { isDaemon = true; start() }
    }

    // Every call into mpv holds this (many at once); closing takes it alone, so mpv is never shut down under a call
    // still inside it. The player asks mpv things from other threads too (a small copy of the picture for the black
    // bars, every few seconds): leaving a film at that moment freed mpv under that call, which can take the app with it.
    private val calls = java.util.concurrent.locks.ReentrantReadWriteLock()
    private inline fun <T> call(block: () -> T): T? {
        // closing already: turned away at once, without waiting for the closing to finish
        if (destroyed.get()) return null
        val l = calls.readLock()
        l.lock()
        try { return if (destroyed.get()) null else block() } finally { l.unlock() }
    }

    /** Under 0 when mpv refused it; null while closing. */
    fun command(vararg args: String): Int? = call { mpv.mpv_command(h, arrayOf(*args, null)) }
    fun set(name: String, value: String) { call { mpv.mpv_set_property_string(h, name, value) } }
    fun get(name: String): String? = call {
        val p = mpv.mpv_get_property_string(h, name) ?: return@call null
        try { p.getString(0, "UTF-8") } finally { mpv.mpv_free(p) }
    }
    /**
     * Opens [url] at [start] seconds, playing unless [paused]. Said with the file every time: at the end
     * of a film mpv pauses on its last picture (keep-open), and the next one would otherwise open paused
     * too (setting pause beforehand doesn't hold: still at the end, mpv pauses again at once).
     */
    fun load(url: String, start: Double, paused: Boolean = false) {
        val how = "start=$start,pause=${if (paused) "yes" else "no"}"
        // mpv 0.38 put a place in the playlist before the options; an older one (Ubuntu 24.04, Mint 22 and Debian 12 have
        // those) refuses the whole command with it, and no film ever started there
        val refused = command("loadfile", url, "replace", "-1", how) ?: return
        if (refused >= 0) return
        val r = command("loadfile", url, "replace", how) ?: return
        log("older mpv: opened its way ($r)")
        if (r < 0) runCatching { onEnded(4, r) }
    }
    fun double(name: String) = get(name)?.toDoubleOrNull()
    fun flag(name: String) = get(name) == "yes"

    /** Safe to call more than once; the native window must still exist when this runs. */
    fun destroy() {
        if (!destroyed.compareAndSet(false, true)) { gone.await(3, java.util.concurrent.TimeUnit.SECONDS); return }
        log("closing mpv (${Thread.currentThread().name})")
        running = false
        lock.withLock { pending = true; wake.signal() }
        mpv.mpv_wakeup(h)
        renderThread?.join(3000)
        eventThread.join(3000)
        // once the calls still inside mpv are back (new ones already turn away); a call that never returns isn't
        // waited for longer than the threads above were
        val alone = calls.writeLock()
        val got = runCatching { alone.tryLock(3, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false)
        try { mpv.mpv_terminate_destroy(h) } finally { if (got) alone.unlock() }
        if (wid != null) XErrors.restore()
        log("mpv closed")
        gone.countDown()
    }
    private val gone = java.util.concurrent.CountDownLatch(1)

    private fun eventLoop() {
        while (running) {
            val e = mpv.mpv_wait_event(h, 0.5)
            when (e.getInt(0)) {
                // (a listener that fails must not end this thread: nothing after it would be heard, the film's end included)
                8 -> runCatching { onLoaded() }.onFailure { log("loaded: $it") }                                           // MPV_EVENT_FILE_LOADED
                7 -> e.getPointer(16)?.let { d -> runCatching { onEnded(d.getInt(0), d.getInt(4)) }.onFailure { log("ended: $it") } }  // MPV_EVENT_END_FILE
                1 -> return                                                           // MPV_EVENT_SHUTDOWN
            }
        }
    }

    /** A current OpenGL context on the render thread. */
    private class GlContext(val proc: (String) -> Pointer?, val release: () -> Unit)

    /** A windowless OpenGL context: GLX first (NVIDIA refuses EGL once GLX is in use), then EGL. */
    private fun openGl(): GlContext? = if (Os.windows) null else openGlx() ?: openEgl()

    private fun openGlx(): GlContext? = runCatching {
        val x = X11.lib; val glx = Glx.lib
        val dpy = x.XOpenDisplay(null) ?: return null
        val n = IntArray(1)
        // DRAWABLE_TYPE = PBUFFER_BIT, RENDER_TYPE = RGBA_BIT
        val cfgs = glx.glXChooseFBConfig(dpy, x.XDefaultScreen(dpy), intArrayOf(0x8010, 4, 0x8011, 1, 0), n)
        if (cfgs == null || n[0] == 0) { x.XCloseDisplay(dpy); log("video: GLX has no pbuffer config"); return null }
        val cfg = cfgs.getPointer(0); x.XFree(cfgs)
        val ctx = glx.glXCreateNewContext(dpy, cfg, 0x8014, null, true)
        val pb = if (ctx != null) glx.glXCreatePbuffer(dpy, cfg, intArrayOf(0x8041, 16, 0x8040, 16, 0)) else 0L
        if (ctx == null || pb == 0L || !glx.glXMakeContextCurrent(dpy, pb, pb, ctx)) {
            log("video: GLX refused")
            if (pb != 0L) glx.glXDestroyPbuffer(dpy, pb)
            if (ctx != null) glx.glXDestroyContext(dpy, ctx)
            x.XCloseDisplay(dpy); return null
        }
        log("video: GPU GLX")
        GlContext({ glx.glXGetProcAddressARB(it) }) {
            glx.glXMakeContextCurrent(dpy, 0, 0, null)
            glx.glXDestroyPbuffer(dpy, pb); glx.glXDestroyContext(dpy, ctx); x.XCloseDisplay(dpy)
        }
    }.getOrElse { log("video: GLX failed: $it"); null }

    private fun openEgl(): GlContext? = runCatching { openEglHere() }.getOrElse { log("video: EGL failed: $it"); null }

    private fun openEglHere(): GlContext? {
        val egl = Egl.lib
        val devs = arrayOfNulls<Pointer>(8); val n = IntArray(1)
        val candidates = buildList {
            if (EglExt.queryDevices(devs, n)) for (i in 0 until n[0]) add("device $i" to { EglExt.platformDisplay(0x313F, devs[i]) })
            add("surfaceless" to { EglExt.platformDisplay(0x31DD, null) })
            add("default" to { egl.eglGetDisplay(null) })
        }
        for ((name, open) in candidates) {
            val dpy = open() ?: continue
            if (!egl.eglInitialize(dpy, null, null)) { log("video: $name not usable (${egl.eglGetError()})"); continue }
            val vendor = egl.eglQueryString(dpy, 0x3053)
            if (!egl.eglBindAPI(0x30A2)) continue   // EGL_OPENGL_API
            val cfgs = arrayOfNulls<Pointer>(1); val num = IntArray(1)
            // RENDERABLE_TYPE = OPENGL_BIT, SURFACE_TYPE = PBUFFER_BIT
            egl.eglChooseConfig(dpy, intArrayOf(0x3040, 0x0008, 0x3033, 0x0001, 0x3038), cfgs, 1, num)
            if (num[0] == 0) egl.eglChooseConfig(dpy, intArrayOf(0x3040, 0x0008, 0x3038), cfgs, 1, num)
            val ctx = egl.eglCreateContext(dpy, cfgs[0], null, intArrayOf(0x3098, 3, 0x30FB, 3, 0x3038)) ?: continue
            val done = GlContext({ egl.eglGetProcAddress(it) }) { egl.eglMakeCurrent(dpy, null, null, null); egl.eglDestroyContext(dpy, ctx) }
            if (egl.eglMakeCurrent(dpy, null, null, ctx)) { log("video: GPU EGL $name ($vendor)"); return done }
            val pb = if (num[0] > 0) egl.eglCreatePbufferSurface(dpy, cfgs[0], intArrayOf(0x3057, 16, 0x3056, 16, 0x3038)) else null
            if (pb != null && egl.eglMakeCurrent(dpy, pb, pb, ctx)) { log("video: GPU EGL $name ($vendor), pbuffer"); return done }
            log("video: EGL $name ($vendor) refused")
            egl.eglDestroyContext(dpy, ctx)
        }
        return null
    }

    /** mpv's software renderer straight into our buffer (slower, but always works). */
    private fun softwareLoop() {
        // frames decoded on the graphics card must be copied back for the CPU renderer
        mpv.mpv_set_property_string(h, "hwdec", "auto-copy-safe")
        val api = Memory(3); api.setString(0, "sw")
        val res = arrayOfNulls<Pointer>(1)
        check(mpv.mpv_render_context_create(res, h, renderParams(1 to api)) >= 0) { "mpv sw render context" }
        val rctx = res[0]!!
        val onUpdate = Mpv.UpdateCb { lock.withLock { pending = true; wake.signal() } }
        keep += onUpdate
        mpv.mpv_render_context_set_update_callback(rctx, onUpdate, null)
        mode = "cpu"; ready.countDown()
        val size = Memory(8); val format = Memory(5); format.setString(0, "rgb0"); val stride = Memory(8)
        var buf = Memory(4); var w = 0; var hh = 0
        while (running) {
            lock.withLock { while (!pending) wake.await(); pending = false }
            if (!running) break
            if ((mpv.mpv_render_context_update(rctx) and 1L) == 0L) continue
            if (w != targetW || hh != targetH) {
                w = targetW.coerceAtLeast(16); hh = targetH.coerceAtLeast(16)
                buf = Memory(w.toLong() * hh * 4)
            }
            size.setInt(0, w); size.setInt(4, hh); stride.setLong(0, w * 4L)
            // SW_SIZE, SW_FORMAT, SW_STRIDE, SW_POINTER
            val r = mpv.mpv_render_context_render(rctx, renderParams(17 to size, 18 to format, 19 to stride, 20 to buf))
            if (publish(buf, w, hh)) log("first frame ${w}x$hh (CPU, render $r)")
        }
        mpv.mpv_render_context_free(rctx)
    }

    private fun renderLoop() = try { render() } catch (e: Throwable) {
        log("video failed: $e"); mode = "none"; ready.countDown()
    }

    private fun render() {
        // (one of the PC's graphics libraries missing is as good as no context: a film plays without any of them)
        val gl = runCatching { Gl.lib }.onFailure { log("video: ${it.message?.lineSequence()?.firstOrNull()}") }.getOrNull()
        val glc = gl?.let { runCatching { openGl() }.onFailure { e -> log("video: $e") }.getOrNull() }
        if (gl == null || glc == null) {
            // no GPU context next to the window's own drawing: mpv draws on the processor instead
            log("video: no OpenGL context, drawing on the CPU")
            return softwareLoop()
        }

        // OpenGL played by the processor (no graphics driver, a virtual PC): mpv's own drawing there is right and far lighter
        val card = runCatching { gl.glGetString(0x1F01) }.getOrNull().orEmpty()
        if (listOf("llvmpipe", "softpipe", "swrast", "software rasterizer").any { card.contains(it, ignoreCase = true) }) {
            log("video: $card, drawing on the CPU")
            glc.release()
            return softwareLoop()
        }

        val proc = Mpv.ProcAddr { _, name -> glc.proc(name) }
        keep += proc
        val init = Memory(16); init.setPointer(0, CallbackReference.getFunctionPointer(proc)); init.setPointer(8, null)
        val api = Memory(7); api.setString(0, "opengl")
        val res = arrayOfNulls<Pointer>(1)
        if (mpv.mpv_render_context_create(res, h, renderParams(1 to api, 2 to init)) < 0) {
            log("video: mpv can't draw with this PC's OpenGL, drawing on the CPU")
            glc.release()
            return softwareLoop()
        }
        val rctx = res[0]!!
        val onUpdate = Mpv.UpdateCb { lock.withLock { pending = true; wake.signal() } }
        keep += onUpdate
        mpv.mpv_render_context_set_update_callback(rctx, onUpdate, null)
        mode = "gpu"; ready.countDown()

        var tex = 0; var fbo = 0; var w = 0; var hh = 0
        var buf = Memory(4)
        val fboParam = Memory(16); val flip = Memory(4); flip.setInt(0, 1)
        while (running) {
            lock.withLock { while (!pending) wake.await(); pending = false }
            if (!running) break
            if ((mpv.mpv_render_context_update(rctx) and 1L) == 0L) continue   // no new frame
            if (w != targetW || hh != targetH) {
                if (tex != 0) { gl.glDeleteTextures(1, intArrayOf(tex)); gl.glDeleteFramebuffers(1, intArrayOf(fbo)) }
                w = targetW.coerceAtLeast(16); hh = targetH.coerceAtLeast(16)
                val ids = IntArray(1)
                gl.glGenTextures(1, ids); tex = ids[0]
                gl.glBindTexture(0x0DE1, tex)
                gl.glTexImage2D(0x0DE1, 0, 0x8058, w, hh, 0, 0x1908, 0x1401, null)   // RGBA8
                gl.glTexParameteri(0x0DE1, 0x2801, 0x2601); gl.glTexParameteri(0x0DE1, 0x2800, 0x2601)
                gl.glGenFramebuffers(1, ids); fbo = ids[0]
                gl.glBindFramebuffer(0x8D40, fbo)
                gl.glFramebufferTexture2D(0x8D40, 0x8CE0, 0x0DE1, tex, 0)
                buf = Memory(w.toLong() * hh * 4)
                gl.glCheckFramebufferStatus(0x8D40).let { if (it != 0x8CD5) log("video: framebuffer not complete ($it) on $card") }
            }
            fboParam.setInt(0, fbo); fboParam.setInt(4, w); fboParam.setInt(8, hh); fboParam.setInt(12, 0)
            mpv.mpv_render_context_render(rctx, renderParams(3 to fboParam, 4 to flip))
            gl.glBindFramebuffer(0x8D40, fbo)
            gl.glPixelStorei(0x0D05, 1)
            gl.glReadPixels(0, 0, w, hh, 0x1908, 0x1401, buf)
            if (publish(buf, w, hh)) log("first frame ${w}x$hh (GPU)")
        }
        mpv.mpv_render_context_free(rctx)
        glc.release()
    }
}

/**
 * NVIDIA's own driver and no other graphics chip: its Vulkan takes about half a second to start for every film
 * (mpv says "slow!"), its OpenGL through GLX (what the app's window uses, so EGL is refused) a tenth of that, with
 * the same hardware decoding. AMD and Intel start Vulkan quickly and decode best with it, so they keep it.
 */
private val nvidiaOnly: Boolean by lazy {
    !Os.windows && java.io.File("/sys/module/nvidia").exists() &&
        listOf("i915", "xe", "amdgpu", "radeon", "nouveau").none { java.io.File("/sys/module/$it").exists() }
}

/** Appends to ~/.cache/sykino/player.log (%LOCALAPPDATA%\Sykino on Windows, kept small); also to stderr when JB_DEBUG is set. */
object PlayerLog {
    /** Where the player's layers go, each time they move (for finding out why one is off). */
    val layers = System.getProperty("sykino.debug.layers") != null || java.io.File(Os.cache, "debug-layers").exists()

    private val file = java.io.File(Os.cache, "player.log")

    @Synchronized fun write(msg: String) {
        val line = "${java.time.LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS)} $msg"
        if (System.getenv("JB_DEBUG") != null) System.err.println(line)
        runCatching {
            file.parentFile.mkdirs()
            if (file.length() > 200_000) file.writeText(file.readLines().takeLast(500).joinToString("\n", postfix = "\n"))
            file.appendText(line + "\n")
        }
    }
}

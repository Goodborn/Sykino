// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import androidx.compose.runtime.Composable
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.window.DialogWindow
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import java.awt.Canvas
import java.awt.Color
import java.awt.Dialog
import java.awt.GraphicsDevice
import java.awt.GraphicsEnvironment
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import com.sun.jna.Native

/** Needs X11 (XWayland is fine) or Windows, and see-through windows for the controls layer. */
fun canEmbedVideo(platform: DesktopPlatform): Boolean {
    if (System.getenv("JB_VIDEO") == "copy") return false
    if (platform.window == null || !Os.windows && System.getenv("DISPLAY").isNullOrEmpty()) return false
    if (GraphicsEnvironment.isHeadless()) return false
    return runCatching {
        GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
            .isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)
    }.getOrDefault(false)
}

/** A borderless window over [owner] that mpv draws into; kept separate so the app's own drawing isn't disturbed. */
class VideoWindow(private val owner: Window, onReady: (Long) -> Unit) {
    private val canvas = VideoCanvas(onReady)
    val window: Dialog = Dialog(owner, Dialog.ModalityType.MODELESS).apply {
        isUndecorated = true
        // not resizable (as the controls layer): KWin keeps a resizable window's size within the screen minus the
        // panel, so in full screen the picture stopped a panel's height short of the bottom with black under it
        isResizable = false
        title = "Sykino"
        background = Color.BLACK
        Layers.passFocusOn(this)
        add(canvas)
        SubtitleDrop.install(this)
        // keep mpv's drawing area the full size of the window (AWT doesn't always lay out again)
        addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) { canvas.setBounds(0, 0, width, height); validate() }
            override fun componentShown(e: ComponentEvent) {
                clickThrough(); place(e.component as Window, owner)
                runCatching { Native.getWindowID(window) }.getOrNull()?.let { XWmState.sideWindow(it); Layers.video = it }
            }
            override fun componentHidden(e: ComponentEvent) { Layers.video = null }
        })
    }

    /** Clicks pass through to the main window below. */
    private fun clickThrough() {
        val ids = listOfNotNull(
            runCatching { Native.getWindowID(window) }.getOrNull(),
            runCatching { Native.getComponentID(canvas) }.getOrNull(),
        ).filter { it != 0L }
        XShape.noInput(ids)
    }
    private val follow = object : ComponentAdapter() {
        override fun componentMoved(e: ComponentEvent) = place(window, owner)
        override fun componentResized(e: ComponentEvent) = place(window, owner)
    }

    /** Gone from the screen right away (mpv can take a moment to shut down after this). */
    fun hide() { window.isVisible = false }

    fun open() {
        owner.addComponentListener(follow)
        (owner as? javax.swing.RootPaneContainer)?.contentPane?.addComponentListener(follow)
        place(window, owner)
        noWindowAnimation(window)
        window.isVisible = true
    }

    /** Hides at once; [beforeGone] (mpv shutting down) runs in the background, then the window goes. */
    fun close(beforeGone: () -> Unit) {
        owner.removeComponentListener(follow)
        (owner as? javax.swing.RootPaneContainer)?.contentPane?.removeComponentListener(follow)
        window.isVisible = false
        Thread({ beforeGone(); java.awt.EventQueue.invokeLater { window.dispose() } }, "mpv-close").start()
    }
}

private class VideoCanvas(private val onReady: (Long) -> Unit) : Canvas() {
    init { background = Color.BLACK }

    override fun addNotify() {
        super.addNotify()
        runCatching { Native.getComponentID(this) }.getOrNull()?.takeIf { it != 0L }?.let(onReady)
    }
}

/** See-through window for the player's controls; Compose can't draw over mpv's window from inside ours. */
@Composable
fun VideoOverlay(owner: Window, visible: Boolean, onPreviewKeyEvent: (KeyEvent) -> Boolean, content: @Composable () -> Unit) {
    DialogWindow(
        visible = visible,
        onPreviewKeyEvent = onPreviewKeyEvent,
        onKeyEvent = { false },
        create = {
            // this layer draws in software: see-through OpenGL windows don't work everywhere
            val api = System.getProperty("skiko.renderApi")
            System.setProperty("skiko.renderApi", "SOFTWARE")
            try { ComposeDialog(owner, Dialog.ModalityType.MODELESS).apply {
                isUndecorated = true
                isTransparent = true
                isResizable = false
                // the main window keeps the keyboard (the player's keys work from there), so Alt+Tab,
                // Super and quick switching behave normally
                Layers.passFocusOn(this)
                title = "Sykino"
                val follow = object : ComponentAdapter() {
                    override fun componentMoved(e: ComponentEvent) = place(this@apply, owner)
                    override fun componentResized(e: ComponentEvent) = place(this@apply, owner)
                }
                owner.addComponentListener(follow)
                (owner as? javax.swing.RootPaneContainer)?.contentPane?.addComponentListener(follow)
                rootPane.putClientProperty("jb.follow", follow)
                // KWin can raise the video layer over this one when the app is activated again
                // (from the taskbar or Alt+Tab, in full screen): put the controls back on top
                val restack = object : java.awt.event.WindowAdapter() {
                    override fun windowActivated(e: java.awt.event.WindowEvent) { Layers.keepOnTop(this@apply) }
                }
                owner.addWindowListener(restack)
                rootPane.putClientProperty("jb.restack", restack)
                Layers.controls = this@apply
                SubtitleDrop.install(this@apply)
                addComponentListener(object : ComponentAdapter() {
                    override fun componentShown(e: ComponentEvent) {
                        place(this@apply, owner)
                        runCatching { Native.getWindowID(this@apply) }.getOrNull()?.let(XWmState::sideWindow)
                    }
                })
                pack()   // creates the drawing surface now, while the property is set
                place(this, owner)
                noWindowAnimation(this)
            } } finally {
                if (api == null) System.clearProperty("skiko.renderApi") else System.setProperty("skiko.renderApi", api)
            }
        },
        dispose = { d ->
            (d.rootPane.getClientProperty("jb.follow") as? ComponentAdapter)?.let {
                owner.removeComponentListener(it)
                (owner as? javax.swing.RootPaneContainer)?.contentPane?.removeComponentListener(it)
            }
            (d.rootPane.getClientProperty("jb.restack") as? java.awt.event.WindowListener)?.let { owner.removeWindowListener(it) }
            d.dispose()
        },
        update = { place(it, owner) },
    ) {
        // an invisible fill: fully see-through pixels could let clicks fall through
        androidx.compose.foundation.layout.Box(
            androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0x01000000))
        ) { content() }
    }
}

private val fullState = java.util.WeakHashMap<Window, Boolean>()

/** The video layer's window, so the controls layer can be kept right above it. */
internal object Layers {
    @Volatile var video: Long? = null
    @Volatile var controls: Window? = null
    /** Full screen was asked of the window manager (Main.kt). */
    @Volatile var fullscreen = false

    @Volatile private var typingInControls = false

    /**
     * The layers can be switched to (KDE's taskbar and others switch to an app through its topmost
     * window; a layer that refused made the click do nothing), but pass the keyboard straight on
     * to the main window, which keeps it for the player's keys and Alt+Tab.
     */
    fun passFocusOn(layer: Window) = layer.addWindowFocusListener(object : java.awt.event.WindowAdapter() {
        override fun windowGainedFocus(e: java.awt.event.WindowEvent) {
            if (typingInControls && layer === controls) return
            val main = generateSequence(layer.owner) { it.owner }.lastOrNull() ?: return
            PlayerLog.write("player layer got the keyboard, handing it to the app window")
            java.awt.EventQueue.invokeLater { focusContent(main) }
        }
    })

    /** Typing into the controls layer (Find a line) keeps the keyboard there; [on] = false hands it back. */
    fun typing(on: Boolean, owner: Window?) = java.awt.EventQueue.invokeLater {
        val c = controls ?: return@invokeLater
        typingInControls = on
        if (on) { c.toFront(); c.requestFocus() } else owner?.let { it.toFront(); focusContent(it) }
    }

    /** The keyboard onto the app window's Compose content (the bare frame never passes keys on to Compose). */
    private fun focusContent(owner: Window) {
        val content = (owner as? javax.swing.RootPaneContainer)?.contentPane
        val target = owner.mostRecentFocusOwner?.takeIf { it !== owner } ?: content?.let { focusableIn(it) } ?: owner
        target.requestFocus()
    }

    /** The innermost focusable part (Compose's drawing surface). */
    private fun focusableIn(c: java.awt.Container): java.awt.Component? {
        for (child in c.components) {
            if (!child.isShowing) continue
            if (child is java.awt.Container) focusableIn(child)?.let { return it }
            if (child.isFocusable) return child
        }
        return null
    }

    /** The small window: the player's layers stay over other apps' windows with it (Windows does this by itself). */
    fun keepAbove(on: Boolean) {
        if (Os.windows) return
        listOfNotNull(video, controls?.let { runCatching { Native.getWindowID(it) }.getOrNull() }).forEach { XWmState.keepAbove(it, on) }
        controls?.let { keepOnTop(it) }
    }

    fun keepOnTop(controls: Window) {
        val v = video ?: return
        // now, and again once KWin has finished re-stacking after the activation
        for (wait in listOf(0L, 250L, 800L)) javax.swing.Timer(wait.toInt()) {
            val c = runCatching { Native.getWindowID(controls) }.getOrNull() ?: return@Timer
            if (controls.isShowing) XWmState.above(c, v)
        }.apply { isRepeats = false; start() }
    }
}

private val watched = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Window, Boolean>())
private val refits = java.util.WeakHashMap<Window, Long>()

/**
 * In full screen a layer that the window manager shrank is put back over the whole screen. KWin won't
 * take the layers (utility windows, see [noWindowAnimation]) into full screen and keeps them off the
 * panel when the app window goes full screen, which left a black strip the panel's height under the
 * picture; Java then believed the layer already had the size it asked for and never asked again.
 */
private fun refitWhenShrunk(d: Window, owner: Window) {
    if (!watched.add(d)) return
    d.addComponentListener(object : ComponentAdapter() {
        override fun componentResized(e: ComponentEvent) = check()
        override fun componentMoved(e: ComponentEvent) = check()
        fun check() {
            val screen = owner.graphicsConfiguration?.bounds ?: return
            if (!Layers.fullscreen || !d.isShowing || d.bounds == screen) return
            // at most a few times a second, should the window manager keep insisting
            val now = System.currentTimeMillis()
            if (now - (refits[d] ?: 0L) < 300) return
            refits[d] = now
            if (PlayerLog.layers) PlayerLog.write("layer ${d.javaClass.simpleName} shrunk to ${d.bounds}, back to $screen")
            java.awt.EventQueue.invokeLater { if (Layers.fullscreen && d.isShowing) d.bounds = screen }
        }
    })
}

private fun place(d: Window, owner: Window) {
    // full screen: cover the panel too. Java's content bounds are off by the title bar, and
    // KWin keeps normal windows off the panel, so the layers are made full-screen windows
    refitWhenShrunk(d, owner)
    val screen = owner.graphicsConfiguration?.bounds
    // asked for full screen, or the window as big as the screen (the window manager can hand back a window a title
    // bar short, which left a black strip under the picture)
    val full = screen != null && (Layers.fullscreen || owner.width >= screen.width && owner.height >= screen.height)
    if (PlayerLog.layers) PlayerLog.write("layer ${d.javaClass.simpleName}: full $full, window ${owner.bounds}, screen $screen, showing ${d.isShowing}")
    if (d.isShowing && fullState[d] != full) {
        fullState[d] = full
        runCatching { Native.getWindowID(d) }.getOrNull()?.let { XWmState.fullscreen(it, full) }
        if (d is ComposeDialog) Layers.keepOnTop(d)
    }
    if (full) { d.bounds = screen; return }
    val area = (owner as? javax.swing.RootPaneContainer)?.contentPane ?: owner
    if (!area.isShowing) return
    val at = area.locationOnScreen
    d.setBounds(at.x, at.y, area.width, area.height)
}

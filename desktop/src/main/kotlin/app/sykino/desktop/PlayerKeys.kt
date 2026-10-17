// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import java.awt.KeyEventDispatcher
import java.awt.event.KeyEvent

/**
 * While a film plays, its keys (Space, Esc, arrows…) work whichever of the app's windows or parts
 * has the keyboard. The player is three windows (the app, mpv's video, the controls layer), and
 * Compose only hears keys when one of its own parts has focus: after the screen under the film goes
 * away, nothing in the app window may have it, and Space and Esc then did nothing.
 *
 * A key the player uses is used up here, its release and typed character too, so nothing else also
 * acts on it (a focused button would otherwise click on Space's release and undo the pause).
 */
internal class PlayerKeys(private val platform: DesktopPlatform) : KeyEventDispatcher {
    private val usedCodes = mutableSetOf<Int>()
    private val usedChars = mutableSetOf<Char>()

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val keys = platform.playerKeys
        if (keys == null) { usedCodes.clear(); usedChars.clear(); return false }
        return when (e.id) {
            KeyEvent.KEY_PRESSED -> {
                // the key itself, not a Compose KeyEvent: Compose can't wrap a plain AWT event (it threw
                // on every key, so none of the player's keys worked)
                val used = keys(androidx.compose.ui.input.key.Key(e.keyCode)) || when (e.keyCode) {
                    // not taken by the player (it only leaves full screen with Esc): Back, as everywhere
                    KeyEvent.VK_ESCAPE -> platform.back()
                    KeyEvent.VK_F11 -> { platform.fullscreen.value = !platform.fullscreen.value; true }
                    else -> false
                }
                if (used) {
                    usedCodes += e.keyCode
                    if (e.keyChar != KeyEvent.CHAR_UNDEFINED) usedChars += e.keyChar.lowercaseChar()
                }
                used
            }
            KeyEvent.KEY_RELEASED -> { platform.playerKeyUp?.invoke(androidx.compose.ui.input.key.Key(e.keyCode)); usedCodes.remove(e.keyCode) }
            KeyEvent.KEY_TYPED -> usedChars.remove(e.keyChar.lowercaseChar())
            else -> false
        }
    }
}

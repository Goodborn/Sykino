// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import app.sykino.client.ui.SykinoTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Locked, taps never reach the player; a short press on the lock does nothing; a long hold opens it. */
@OptIn(ExperimentalComposeUiApi::class)
class PlayerLockTest {
    @Test
    fun locksAndHoldsOpen() {
        val lock = PlayerLock()
        var taps = 0
        val scene = ImageComposeScene(800, 600, Density(1f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                SykinoTheme {
                    Box(Modifier.fillMaxSize().clickable { taps++ }) { LockLayer(lock) }
                }
            }
        }
        var t = 0L
        fun frames(ms: Long) { val end = t + ms * 1_000_000; while (t < end) { scene.render(t); t += 16_000_000L } }
        fun tap(at: Offset) {
            scene.sendPointerEvent(PointerEventType.Press, at); frames(50)
            scene.sendPointerEvent(PointerEventType.Release, at); frames(50)
        }
        val center = Offset(400f, 280f)   // the lock sits in the middle

        frames(100)
        tap(Offset(100f, 100f))
        assertEquals(1, taps, "unlocked, a tap reaches the player")

        lock.lock(); frames(300)
        tap(Offset(100f, 100f)); tap(center)
        assertEquals(1, taps, "locked, taps stop at the lock")
        assertTrue(lock.locked)

        // a short press on the lock: not long enough
        scene.sendPointerEvent(PointerEventType.Press, center); frames(500)
        scene.sendPointerEvent(PointerEventType.Release, center); frames(400)
        assertTrue(lock.locked, "half a second doesn't unlock")

        // held for longer than UNLOCK_MS
        scene.sendPointerEvent(PointerEventType.Press, center); frames(PlayerLock.UNLOCK_MS + 300L)
        assertFalse(lock.locked, "a long hold unlocks")
        scene.sendPointerEvent(PointerEventType.Release, center); frames(100)
        tap(Offset(100f, 100f))
        assertEquals(2, taps, "unlocked again, taps reach the player")
        runCatching { scene.close() }
    }

    @Test
    fun heldKeyUnlocksOnlyWhileHeld() {
        val lock = PlayerLock()
        lock.lock()
        lock.keyDown(unlockKey = false)
        assertFalse(lock.holding, "any other key only shows the lock")
        lock.keyDown(unlockKey = true); assertTrue(lock.holding)
        lock.keyDown(unlockKey = true); assertTrue(lock.holding, "a held key's repeats keep holding")
        lock.keyUp(); assertFalse(lock.holding, "letting go stops the hold")
    }
}

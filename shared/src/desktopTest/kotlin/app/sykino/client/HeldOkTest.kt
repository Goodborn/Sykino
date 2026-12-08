// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.ui.ConfirmDialog
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.Tile
import app.sykino.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** TV: holding OK on a Continue watching tile opens "Remove?", and letting go of OK doesn't press its Cancel. */
@OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class HeldOkTest {
    @Test
    fun letGoOfOkKeepsTheRemoveQuestionOpen() {
        val api = Jellyfin(Session(ScreensTest.MemoryPrefs().apply {
            putString("serverUrl", "http://127.0.0.1:9"); putString("token", "t"); putString("userId", "u1")
        }), "Test")
        val film = Item.from(JSONObject().put("Id", "f").put("Name", "Sintel").put("Type", "Movie"))
        var asking by mutableStateOf(false)
        var opened = 0
        var removed = 0
        val scene = ImageComposeScene(960, 540, Density(1f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true)) {
                SykinoTheme {
                    Box(Modifier.fillMaxSize()) {
                        val focus = remember { FocusRequester() }
                        Tile(api, film, 240.dp, Modifier.focusRequester(focus), onFocus = {}, onClick = { opened++ },
                            onRemove = { asking = true })
                        LaunchedEffect(Unit) { focus.requestFocus() }
                        if (asking) ConfirmDialog("Remove from Continue watching?", "Remove",
                            onConfirm = { removed++; asking = false }, onDismiss = { asking = false })
                    }
                }
            }
        }
        var t = 0L
        fun frames(ms: Long) { val end = t + ms * 1_000_000; while (t < end) { scene.render(t); t += 16_000_000L } }
        fun key(type: KeyEventType) { scene.sendKeyEvent(KeyEvent(Key.DirectionCenter, type)); frames(50) }

        frames(200)
        // held OK: the remote repeats the press until it comes up
        key(KeyEventType.KeyDown)
        repeat(20) { Thread.sleep(50); key(KeyEventType.KeyDown) }
        assertTrue(asking, "holding OK asks")
        key(KeyEventType.KeyUp); frames(300)
        assertTrue(asking, "letting go of OK leaves the question open")
        assertEquals(0, opened, "the hold doesn't open the film either")

        // a fresh press works again: OK on Cancel closes it
        key(KeyEventType.KeyDown); key(KeyEventType.KeyUp); frames(300)
        assertTrue(!asking, "a new OK press reaches Cancel")
        assertEquals(0, removed)
        runCatching { scene.close() }
    }
}

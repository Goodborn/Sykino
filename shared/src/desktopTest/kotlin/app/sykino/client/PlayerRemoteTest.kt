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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import app.sykino.client.data.Item
import app.sykino.client.data.Settings
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.LocalIsTv
import app.sykino.json.JSONObject
import java.io.File
import androidx.compose.foundation.background
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The player with a TV remote: a menu opens on what's chosen now, the remote can't wander out of it
 * onto the buttons behind, and once it closes the remote is back on the button that opened it.
 */
@OptIn(ExperimentalTestApi::class)
class PlayerRemoteTest {
    /** The player's buttons on a 1080p TV (JB_RENDER_DIR). */
    @Test
    fun paintTvControls() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        val film = Item.from(JSONObject().put("Id", "f1").put("Name", "Big Buck Bunny").put("Type", "Movie"))
        val scene = androidx.compose.ui.ImageComposeScene(1920, 1080, androidx.compose.ui.unit.Density(2f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true) {
                SykinoTheme {
                    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(
                        androidx.compose.ui.graphics.Color(0xFF2B4A6B), androidx.compose.ui.graphics.Color(0xFF9A7A50))))) {
                        Controls(film, isPlaying = true, position = 1_260_000, duration = 5_940_000, skipMs = 10_000, playFocus = remember { FocusRequester() },
                            onBack = {}, onPlayPause = {}, onSeekBy = {}, onSeekTo = {}, onMenu = {},
                            hasSubs = true, hasAudioChoice = true, sleepLabel = null, viewLabel = "Fit", chapters = emptyList(),
                            chapterImage = { _, _ -> null }, showChapters = false, onChapters = {}, at = Settings.ControlsAt.Middle,
                            showStats = false, onStats = {}, onPoke = {}, onFindLine = {}, onLock = {})
                        // loading while the controls show: as the Android player places it
                        BufferingIndicator(true, Modifier.fillMaxSize(), words = false)
                    }
                }
            }
        }
        for (ms in 0..1000 step 50) scene.render(ms * 1_000_000L).encodeToData()?.bytes?.let { File(dir, "tv_controls.png").writeBytes(it) }
        scene.close()
    }

    @Test
    fun menusKeepAndGiveBackTheRemote() = runComposeUiTest {
        var menu by mutableStateOf<Int?>(null)
        var picked: String? = "unset"
        val film = Item.from(JSONObject().put("Id", "f1").put("Name", "Big Buck Bunny").put("Type", "Movie"))
        val subs = listOf(TrackChoice("English", true), TrackChoice("Dutch", false))
        setContent {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true) {
                SykinoTheme {
                    val play = remember { FocusRequester() }
                    // as the Android player does: the menu's button gets the remote back when the menu closes
                    var last by remember { mutableStateOf<Int?>(null) }
                    LaunchedEffect(menu) {
                        val closed = last; last = menu
                        if (menu == null && closed != null) { withFrameNanos { }; if (!MenuAnchors.refocus(closed)) play.requestFocus() }
                    }
                    Box(Modifier.fillMaxSize()) {
                        Controls(film, isPlaying = true, position = 60_000, duration = 600_000, skipMs = 10_000, playFocus = play,
                            onBack = {}, onPlayPause = {}, onSeekBy = {}, onSeekTo = {}, onMenu = { menu = it },
                            hasSubs = true, hasAudioChoice = true, sleepLabel = null, viewLabel = "Fit", chapters = emptyList(),
                            chapterImage = { _, _ -> null }, showChapters = false, onChapters = {}, at = Settings.ControlsAt.Middle,
                            showStats = false, onStats = {}, onPoke = {})
                        if (menu == TEXT_MENU) TrackMenu("Subtitles", subs, allowOff = true, offSelected = false,
                            onPick = { picked = it?.label; menu = null }, onDismiss = { menu = null })
                    }
                }
            }
        }
        waitForIdle()
        // on the Subtitles button, OK opens its menu
        MenuAnchors.refocus(TEXT_MENU)
        waitForIdle()
        onNode(hasContentDescription("Subtitles")).assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        // it starts on what's on now
        waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused() and hasText("English")).fetchSemanticsNodes().isNotEmpty() }
        // pushing past its edges keeps the remote in the menu
        onRoot().performKeyInput { repeat(4) { pressKey(Key.DirectionUp) }; repeat(3) { pressKey(Key.DirectionLeft) }; pressKey(Key.DirectionRight) }
        waitForIdle()
        assertEquals(1, onAllNodes(isFocused() and (hasText("Off") or hasText("English") or hasText("Dutch"))).fetchSemanticsNodes().size,
            "the remote is still on a row of the menu")
        // up at Off: pick it; the menu closes and the remote is back on Subtitles
        onRoot().performKeyInput { repeat(4) { pressKey(Key.DirectionUp) } }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertNull(picked, "Off was picked")
        waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused() and hasContentDescription("Subtitles")).fetchSemanticsNodes().isNotEmpty() }
    }

    /** The sleep timer's last minute: the card has the remote (it can't wander off), and OK keeps watching. */
    @Test
    fun sleepCardHoldsTheRemote() = runComposeUiTest {
        var kept = 0
        setContent {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true) {
                SykinoTheme {
                    Box(Modifier.fillMaxSize()) {
                        androidx.compose.foundation.layout.Row {
                            // something else the remote could have wandered to
                            PlayerButton(app.sykino.client.ui.JbIcons.gear, "Elsewhere", {})
                        }
                        SleepCountdown(30_000, onKeep = { kept++ })
                    }
                }
            }
        }
        waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused() and hasText("Keep watching")).fetchSemanticsNodes().isNotEmpty() }
        onRoot().performKeyInput { pressKey(Key.DirectionUp) }; Thread.sleep(120)
        onRoot().performKeyInput { pressKey(Key.DirectionLeft) }; Thread.sleep(120)
        onRoot().performKeyInput { pressKey(Key.DirectionLeft) }; Thread.sleep(120)
        waitForIdle()
        assertEquals(0, onAllNodes(isFocused() and hasContentDescription("Elsewhere")).fetchSemanticsNodes().size, "still on the card")
        onAllNodes(isFocused() and hasText("Keep watching")).fetchSemanticsNodes().let { assertEquals(1, it.size, "still on Keep watching") }
        onRoot().performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(1, kept)
    }

    /** Buttons in the middle: left and right on play / pause always skip, and never land on the skip buttons. */
    @Test
    fun leftAndRightOnPlaySkip() = runComposeUiTest {
        var skipped = 0L
        val film = Item.from(JSONObject().put("Id", "f1").put("Name", "Big Buck Bunny").put("Type", "Movie"))
        val play = FocusRequester()
        setContent {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true) {
                SykinoTheme {
                    Box(Modifier.fillMaxSize()) {
                        Controls(film, isPlaying = true, position = 60_000, duration = 600_000, skipMs = 10_000, playFocus = play,
                            onBack = {}, onPlayPause = {}, onSeekBy = { skipped += it }, onSeekTo = {}, onMenu = {},
                            hasSubs = true, hasAudioChoice = true, sleepLabel = null, viewLabel = "Fit", chapters = emptyList(),
                            chapterImage = { _, _ -> null }, showChapters = false, onChapters = {}, at = Settings.ControlsAt.Middle,
                            showStats = false, onStats = {}, onPoke = {})
                    }
                }
            }
        }
        waitForIdle()
        runOnIdle { play.requestFocus() }
        waitForIdle()
        onNode(hasContentDescription("Pause")).assertIsFocused()
        for (k in listOf(Key.DirectionRight, Key.DirectionRight, Key.DirectionLeft, Key.DirectionRight)) {
            onRoot().performKeyInput { pressKey(k) }
            waitForIdle()
            Thread.sleep(120)
            onNode(hasContentDescription("Pause")).assertIsFocused()
        }
        assertEquals(20_000L, skipped, "three forward, one back")
    }
}

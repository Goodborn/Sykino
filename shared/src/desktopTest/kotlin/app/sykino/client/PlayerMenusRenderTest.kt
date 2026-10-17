// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Settings
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.SykinoTheme
import java.io.File
import kotlin.test.Test

/** Paints the player's settings panel and subtitle menu on a PC and a TV, over a stand-in film (only with JB_RENDER_DIR). */
class PlayerMenusRenderTest {
    private fun paint(dir: File, name: String, w: Int, h: Int, density: Float, tv: Boolean, frames: Int = 10, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(w, h, Density(density)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(tv), LocalIsTv provides tv) {
                SykinoTheme {
                    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF1B2A4A), Color(0xFFC77B4A))))) { content() }
                }
            }
        }
        var t = 0L
        repeat(frames) { scene.render(t); t += 100_000_000L; if (frames > 10) Thread.sleep(100) }
        scene.render(t).encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
        scene.close()
    }

    /** A stand-in for the player's bottom: the progress bar with the track buttons under it, on the right. */
    @Composable
    private fun BarAndButtons() {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 10.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Bottom) {
            Box(Modifier.fillMaxWidth().height(24.dp).then(MenuAnchors.bar()), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.5f)))
            }
            androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                PlayerButton(app.sykino.client.ui.JbIcons.subtitles, "Subtitles", {}, MenuAnchors.at(TEXT_MENU))
                PlayerButton(app.sykino.client.ui.JbIcons.aspect, "Picture", {}, MenuAnchors.at(VIEW_MENU))
                PlayerButton(app.sykino.client.ui.JbIcons.gear, "Settings", {}, MenuAnchors.at(SETTINGS_MENU))
            }
        }
    }

    @Test
    fun paintPlayerMenus() {
        val dir = System.getenv("JB_RENDER_DIR")?.let { File(it, "player-menus") } ?: return
        dir.mkdirs()
        val subs = listOf(TrackChoice("English", true), TrackChoice("English (SDH)", false), TrackChoice("Deutsch", false),
            TrackChoice("Français", false), TrackChoice("Shqip", false))
        for ((look, size) in listOf("pc" to Triple(1600, 900, 1f), "tv" to Triple(1920, 1080, 2f))) {
            val (w, h, d) = size
            val tv = look == "tv"
            paint(dir, "settings-$look", w, h, d, tv) {
                BarAndButtons()
                PlayerSettingsPanel(Settings(ScreensTestPrefs()), volumeBoost = !tv, surround = tv, onDismiss = {},
                    anchor = MenuAnchors[SETTINGS_MENU], subDelayMs = 500, onSubDelay = {})
            }
            for ((t, name) in listOf(1 to "picture", 2 to "player")) paint(dir, "settings-$name-$look", w, h, d, tv) {
                BarAndButtons()
                PlayerSettingsPanel(Settings(ScreensTestPrefs()), volumeBoost = !tv, surround = tv, onDismiss = {},
                    anchor = MenuAnchors[SETTINGS_MENU], filmPace = tv, startTab = t)
            }
            paint(dir, "subtitles-$look", w, h, d, tv) {
                BarAndButtons()
                TrackMenu("Subtitles", subs, allowOff = true, offSelected = false, onPick = {}, onDismiss = {},
                    anchor = MenuAnchors[TEXT_MENU], timingMs = 0, onTiming = {})
            }
            paint(dir, "view-$look", w, h, d, tv) {
                BarAndButtons()
                OptionMenu("View", ViewMode.entries.map { it.label }, 0, {}, {}, anchor = MenuAnchors[VIEW_MENU])
            }
            // loading: a short wait, starting, slow, and the connection gone (5 s in, so the words show)
            for ((state, f) in listOf("starting" to booleanArrayOf(true, false, false), "wait" to booleanArrayOf(false, false, false),
                    "slow" to booleanArrayOf(false, true, false), "offline" to booleanArrayOf(false, false, true)))
                paint(dir, "loading-$state-$look", w, h, d, tv, frames = if (state == "wait") 20 else 30) {
                    Box(Modifier.fillMaxSize()) {
                        BarAndButtons()
                        BufferingIndicator(true, Modifier.fillMaxSize(), starting = f[0], slow = f[1], offline = f[2])
                    }
                }
            // the loader's beam sweeping, a few moments of it
            if (!tv) for (i in 0 until 6) paint(dir, "sweep-$i", 300, 300, 1f, false, frames = 1 + i * 5) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { app.sykino.client.ui.LogoLoader(220.dp) }
            }
            // the sleep timer: off, running, and set to the end of an episode
            for ((state, args) in listOf("off" to Triple(0, false, false), "running" to Triple(23, false, false), "episode" to Triple(0, true, true)))
                paint(dir, "sleep-$state-$look", w, h, d, tv) {
                    BarAndButtons()
                    SleepMenu(isEpisode = args.third, leftMs = 135 * 60_000L, minutesLeft = args.first, endOfFilm = args.second,
                        onPick = {}, onDismiss = {}, anchor = MenuAnchors[VIEW_MENU], left = 23 / 45f)
                }
        }
    }
}

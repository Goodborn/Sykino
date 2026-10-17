// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.SykinoTheme
import java.io.File
import kotlin.test.Test

/**
 * The player's loader going through its four cases, as numbered frames for a video (only with
 * JB_RENDER_DIR): starting, the film playing, a stall mid-film that turns slow, then the connection lost.
 * Runs in real time, since the loader's waits do.
 */
class LoaderVideoTest {
    @Test
    fun paintLoaderVideo() {
        val dir = System.getenv("JB_RENDER_DIR")?.let { File(it, "loader-video") } ?: return
        dir.mkdirs()
        var visible by mutableStateOf(true)
        var starting by mutableStateOf(true)
        var offline by mutableStateOf(false)
        val scene = ImageComposeScene(1280, 720, Density(1.33f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false), LocalIsTv provides false) {
                SykinoTheme {
                    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF1B2A4A), Color(0xFFC77B4A)))),
                        contentAlignment = Alignment.Center) {
                        BufferingIndicator(visible, starting = starting, offline = offline)
                    }
                }
            }
        }
        val fps = 30
        val start = System.nanoTime()
        for (i in 0 until 17 * fps) {
            val s = i / fps.toFloat()
            when {
                s < 4.5f -> { visible = true; starting = true }          // the film opening
                s < 5.5f -> { visible = false; starting = false }        // playing
                s < 11.5f -> visible = true                              // stalls: Just a moment, then slow
                else -> offline = true                                   // the connection drops
            }
            // keep to real time, so the loader's own waits line up with the frames
            val due = start + i * 1_000_000_000L / fps
            (due - System.nanoTime()).takeIf { it > 0 }?.let { Thread.sleep(it / 1_000_000) }
            scene.render(i * 1_000_000_000L / fps).encodeToData()?.bytes?.let { File(dir, "f%04d.png".format(i)).writeBytes(it) }
        }
        scene.close()
    }
}

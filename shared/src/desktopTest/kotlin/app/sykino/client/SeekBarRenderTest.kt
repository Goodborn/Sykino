// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.sykino.client.data.Chapter
import app.sykino.client.data.Settings
import app.sykino.client.ui.SykinoTheme
import java.io.File
import kotlin.test.Test

/** Paints the player's seek bar, a film with chapters, in every player look; only when JB_RENDER_DIR is set. */
class SeekBarRenderTest {
    @Test fun oneUnbrokenLine() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        val minute = 60_000L
        val chapters = (0 until 8).map { Chapter("Chapter ${it + 1}", it * 15 * minute, null) }
        for (look in Settings.PlayerButtons.entries) {
            val scene = ImageComposeScene(900, 120, Density(1.5f)) {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) { SykinoTheme {
                    CompositionLocalProvider(LocalPlayerLook provides look) {
                        Box(Modifier.fillMaxSize().background(Color(0xFF15202E)).padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                            SeekBar(52 * minute, 120 * minute, chapters, 10_000, {}, {}, {})
                        }
                    }
                } }
            }
            File(dir, "seekbar-${look.name}.png").writeBytes(scene.render().encodeToData()!!.bytes)
            scene.close()
        }
    }
}

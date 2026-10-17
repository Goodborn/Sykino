// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.MagicShow
import app.sykino.client.ui.SykinoTheme
import java.io.File
import kotlin.test.Test

/** Paints the "Magic!" show on a TV as frames (only with JB_RENDER_DIR; JB_MAGIC_FPS frames a second, 10 by default). */
class MagicRenderTest {
    @Test
    fun paintMagic() {
        val dir = System.getenv("JB_RENDER_DIR")?.let { File(it, "magic") } ?: return
        dir.mkdirs()
        val fps = System.getenv("JB_MAGIC_FPS")?.toInt() ?: 10
        val scene = ImageComposeScene(1920, 1080, Density(2f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true) {
                SykinoTheme { MagicShow(onBack = {}) }
            }
        }
        val step = 1_000_000_000L / fps
        var t = 0L
        for (i in 0 until 70 * fps) {
            scene.render(t).encodeToData()?.bytes?.let { File(dir, "f%04d.png".format(i)).writeBytes(it) }
            t += step
        }
        runCatching { scene.close() }
    }
}

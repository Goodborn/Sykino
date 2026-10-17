// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.ui.Splash
import app.sykino.client.ui.SykinoTheme
import java.io.File
import kotlin.test.Test

/** Paints the start screen as frames, 30 a second (only with JB_RENDER_DIR; JB_SPLASH_SIZE=phone or tv for those screens). */
class SplashRenderTest {
    @Test
    fun paintSplash() {
        val dir = System.getenv("JB_RENDER_DIR")?.let { File(it, "splash") } ?: return
        dir.mkdirs()
        val (w, h, density) = when (System.getenv("JB_SPLASH_SIZE")) {
            "phone" -> Triple(1080, 2340, 2.75f)
            "tv" -> Triple(1920, 1080, 2f)
            else -> Triple(1600, 900, 1f)
        }
        var done = false
        val scene = ImageComposeScene(w, h, Density(density)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                SykinoTheme { if (!done) Splash(quick = false) { done = true } }
            }
        }
        var t = 0L
        var i = 0
        while (i < 150) {
            scene.render(t).encodeToData()?.bytes?.let { File(dir, "f%03d.png".format(i)).writeBytes(it) }
            t += 33_333_333L; i++
        }
        runCatching { scene.close() }
    }
}

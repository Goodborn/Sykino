// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Filter
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.RandomPick
import app.sykino.client.ui.Section
import app.sykino.client.ui.SykinoTheme
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Paints the random pick before Spin is pressed, twice, seconds apart: the posters stand still until then, so both
 * pictures are the same. Against a test server (JB_TEST_SERVER, JB_TEST_ADMIN, JB_TEST_ADMIN_PASS) with JB_RENDER_DIR.
 */
class RandomPickRenderTest {
    @Test fun postersStandStillUntilSpin() {
        val root = System.getenv("JB_RENDER_DIR") ?: return
        val server = System.getenv("JB_TEST_SERVER") ?: return
        val dir = File(root, "random").apply { mkdirs() }
        val api = runBlocking {
            Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "Test") }, "Test")
                .also { assertNull(it.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))) }
        }
        // the words' language is set up before anything draws, as the app does at its start
        app.sykino.client.ui.Words.tr("Spin")
        val scene = ImageComposeScene(1600, 1000, Density(1.25f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                SykinoTheme {
                    CompositionLocalProvider(LocalApi provides api, LocalSettings provides Settings(ScreensTestPrefs())) {
                        RandomPick(api, "Movie", Filter(), false, Section.Movies, {}, {})
                    }
                }
            }
        }
        var t = 0L
        fun frame(seconds: Int): org.jetbrains.skia.Image {
            repeat(seconds * 10) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
            return scene.render(t)
        }
        // only the reel: the Spin button below it breathes on purpose
        fun reel(img: org.jetbrains.skia.Image): List<Int> {
            val b = org.jetbrains.skia.Bitmap.makeFromImage(img)
            return (300 until 630 step 3).flatMap { y -> (480 until 1120 step 3).map { x -> b.getColor(x, y) } }
        }
        // the films load and their posters arrive
        val first = frame(4)
        val later = frame(3)
        File(dir, "idle.png").writeBytes(later.encodeToData()!!.bytes)
        val same = reel(first) == reel(later)
        runCatching { scene.close() }
        assertTrue(same, "the posters moved before Spin was pressed")
    }
}

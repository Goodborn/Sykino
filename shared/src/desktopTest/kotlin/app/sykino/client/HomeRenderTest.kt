// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.HomeScreen
import app.sykino.client.ui.HomeState
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.UpdateState
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test

/** Paints Home on a TV, a PC and a phone; only with JB_RENDER_DIR and a test server. */
class HomeRenderTest {
    @Test
    fun paintTopBars() = runBlocking {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return@runBlocking
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        dir.mkdirs()
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
        val settings = Settings(ScreensTestPrefs())
        for ((name, size) in listOf("tv" to Triple(1920, 1080, 2f), "pc" to Triple(1600, 900, 1f), "phone" to Triple(1080, 2340, 2.75f))) {
            val (w, h, density) = size
            val scene = ImageComposeScene(w, h, Density(density)) {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(name == "tv")) {
                    SykinoTheme {
                        CompositionLocalProvider(LocalApi provides api, LocalSettings provides settings) {
                            HomeScreen(api, HomeState(), UpdateState(), {}, {}, {}, {}, {}, {}, {})
                        }
                    }
                }
            }
            // let the rows and pictures arrive
            var t = 0L
            repeat(40) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
            scene.render(t).encodeToData()?.bytes?.let { File(dir, "home_$name.png").writeBytes(it) }
            // closing the test canvas can trip over Compose's own bookkeeping; the picture is already saved
            runCatching { scene.close() }
        }
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.DetailScreen
import app.sykino.client.ui.HomeScreen
import app.sykino.client.ui.HomeState
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.UpdateState
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test

/**
 * Home's banner film, then that film's own page, on a TV, a PC and a phone, so their title, lines and
 * buttons can be checked to sit in the same places (going from one to the other should only fade).
 * Only with JB_RENDER_DIR and a test server (JB_TEST_SERVER, JB_TEST_ADMIN, JB_TEST_ADMIN_PASS).
 */
class HomeDetailMatchTest {
    @Test
    fun paintHomeThenDetail() = runBlocking {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return@runBlocking
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        dir.mkdirs()
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
        val settings = Settings(ScreensTestPrefs())
        for ((name, size) in listOf("tv" to Triple(1920, 1080, 2f), "pc" to Triple(1600, 900, 1f), "phone" to Triple(1080, 2340, 2.75f))) {
            val (w, h, density) = size
            fun paint(file: String, content: @Composable () -> Unit) {
                val scene = ImageComposeScene(w, h, Density(density)) {
                    CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(name == "tv")) {
                        SykinoTheme { CompositionLocalProvider(LocalApi provides api, LocalSettings provides settings) { content() } }
                    }
                }
                // real time between frames: big jumps in the clock trip the test canvas up on the film's page
                val t0 = System.nanoTime()
                repeat(40) { scene.render(System.nanoTime() - t0); Thread.sleep(100) }
                scene.render(System.nanoTime() - t0).encodeToData()?.bytes?.let { File(dir, file).writeBytes(it) }
                runCatching { scene.close() }
            }
            val home = HomeState()
            paint("match_${name}_home.png") { HomeScreen(api, home, UpdateState(), {}, {}, {}, {}, {}, {}, {}) }
            val film = home.featured ?: continue
            paint("match_${name}_detail.png") { DetailScreen(api, film, { _, _, _ -> }, {}, {}, {}) }
        }
    }
}

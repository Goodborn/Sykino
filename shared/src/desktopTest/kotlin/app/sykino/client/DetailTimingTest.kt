// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.ui.DetailScreen
import app.sykino.client.ui.SykinoTheme
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

/** How long each frame of opening a film page takes; only with JB_TIMING=1 and a test server. */
class DetailTimingTest {
    @Test
    fun openFilmPage() = runBlocking {
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        if (System.getenv("JB_TIMING") == null) return@runBlocking
        val prefs = ScreensTestPrefs()
        val api = Jellyfin(Session(prefs).apply { setServer(server, "test") }, "test")
        api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
        val film = api.randomBackdrops(20).first { it.type == "Movie" }
        repeat(2) { round ->
            val scene = ImageComposeScene(1920, 1080, Density(1f)) {
                CompositionLocalProvider(LocalPlatform provides ScreensTestPlatform()) {
                    SykinoTheme { DetailScreen(api, film, { _, _, _ -> }, {}, {}, {}) }
                }
            }
            val times = mutableListOf<Long>()
            var t = 0L
            repeat(90) {
                val a = System.nanoTime(); scene.render(t); times += (System.nanoTime() - a) / 1_000_000
                t += 16_666_667L
                Thread.sleep(8)
            }
            println("round $round ${film.name}: " + times.joinToString(" "))
            scene.close()
        }
    }
}

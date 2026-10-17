// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.ProfileScreen
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test

/** Paints "View profile" on a PC, a TV and a phone; only with JB_RENDER_DIR and a test server with watched films (JB_TEST_SERVER, JB_TEST_ADMIN, JB_TEST_ADMIN_PASS). */
class ProfileRenderTest {
    @Test
    fun paintProfile() = runBlocking {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return@runBlocking
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        dir.mkdirs()
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
        for ((name, size) in listOf("pc" to Triple(1600, 900, 1f), "tv" to Triple(1920, 1080, 2f), "phone" to Triple(1080, 2340, 2.75f))) {
            val (w, h, density) = size
            val scene = ImageComposeScene(w, h, Density(density)) {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(name == "tv"), LocalIsTv provides (name == "tv"), LocalApi provides api) {
                    SykinoTheme { ProfileScreen(api, {}, {}, {}) }
                }
            }
            var t = 0L
            repeat(40) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
            scene.render(t).encodeToData()?.bytes?.let { File(dir, "profile_$name.png").writeBytes(it) }
            runCatching { scene.close() }
        }
    }
}

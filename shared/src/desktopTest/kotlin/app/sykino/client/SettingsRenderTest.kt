// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.SettingsScreen
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.UpdateState
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test

/**
 * Paints User settings on a PC, a TV and a phone, drawn on the test server's
 * own films; only with JB_RENDER_DIR and a test server (JB_TEST_SERVER, JB_TEST_ADMIN, JB_TEST_ADMIN_PASS).
 */
class SettingsRenderTest {
    @Test
    fun paintSettings() = runBlocking {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return@runBlocking
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        dir.mkdirs()
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
        // About's version and latest changes as a real install has them (JB_VERSION="2026.10.16-1945:3415785")
        val version = System.getenv("JB_VERSION")?.split(":")?.let { it[0] to it[1].toLong() } ?: ("2026.09.27" to 1L)
        // JB_EACH=1: every setting in turn, not just the first
        val each = System.getenv("JB_EACH") == "1"
        run {
            for ((name, size) in listOf("pc" to Triple(1600, 900, 1f), "tv" to Triple(1920, 1080, 2f), "phone" to Triple(1080, 2340, 2.75f))) for (topic in listOf(0, 2)) for (setting in if (topic == 0 && each) 0..7 else 0..0) {
                val (w, h, density) = size
                val settings = Settings(ScreensTest.MemoryPrefs())
                val scene = ImageComposeScene(w, h, Density(density)) {
                    CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(name == "tv", versionName = version.first, versionCode = version.second), LocalIsTv provides (name == "tv"), LocalApi provides api) {
                        SykinoTheme {
                            if (topic == 2) app.sykino.client.ui.AboutScreen(api, UpdateState(), {}, {})
                            else SettingsScreen(api, settings, {}, startTopic = topic, startSetting = setting)
                        }
                    }
                }
                var t = 0L
                repeat(30) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
                scene.render(t).encodeToData()?.bytes?.let { File(dir, "settings${if (each && topic == 0) "_$setting" else ""}${if (topic == 2) "_about" else ""}_$name.png").writeBytes(it) }
                runCatching { scene.close() }
            }
        }
    }
}

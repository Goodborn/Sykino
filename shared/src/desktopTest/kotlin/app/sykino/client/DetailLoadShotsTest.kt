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
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/**
 * Paints a film or show page opening, frame by frame (0 to 1.6 s, twice: the second time from memory), to
 * check nothing pops in late. Needs JB_RENDER_DIR, JB_TEST_SERVER/ADMIN/ADMIN_PASS and JB_IDS (item ids).
 */
class DetailLoadShotsTest {
    @Test
    fun shots() = runBlocking {
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        val dir = File(System.getenv("JB_RENDER_DIR") ?: return@runBlocking).apply { mkdirs() }
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
        val ids = System.getenv("JB_IDS").split(",")
        for (id in ids) {
            val start = api.item(id)!!.copy(people = emptyList(), sources = emptyList(), genres = emptyList(), studios = emptyList())
            repeat(2) { round ->
                val scene = ImageComposeScene(1080, 2340, Density(2.75f)) {
                    CompositionLocalProvider(LocalPlatform provides ScreensTestPlatform()) {
                        SykinoTheme { DetailScreen(api, start, { _, _, _ -> }, {}, {}, {}) }
                    }
                }
                val t0 = System.nanoTime()
                for (ms in listOf(0, 60, 150, 300, 600, 1000, 1600)) {
                    while ((System.nanoTime() - t0) / 1_000_000 < ms) Thread.sleep(5)
                    val img = scene.render(System.nanoTime() - t0)
                    File(dir, "${start.type}_r${round}_${ms}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                scene.close()
            }
        }
    }
}

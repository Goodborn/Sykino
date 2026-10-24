// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Findable
import app.sykino.client.data.More
import app.sykino.client.data.Progress
import app.sykino.client.data.Settings
import app.sykino.client.data.Standing
import app.sykino.client.data.Wanted
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.WantedScreen
import java.io.File
import java.time.Instant
import kotlin.test.Test

/** Paints the page of a film not on the server yet, in each state and on PC, TV and phone: JB_RENDER_DIR (and JB_WANTED_ART, a folder with backdrop.jpg and poster.jpg). */
class WantedRenderTest {
    @Test fun paintWanted() {
        val root = System.getenv("JB_RENDER_DIR") ?: return
        val dir = File(root, "wanted").apply { mkdirs() }
        val art = System.getenv("JB_WANTED_ART")
        val film = Findable(10378, false, "Big Buck Bunny", "2008",
            "A large and lovable rabbit deals with three tiny bullies, led by a flying squirrel, who are determined to squelch his happiness.",
            art?.let { "$it/poster.jpg" }, art?.let { "$it/backdrop.jpg" }, Wanted.None, null)
        val more = More(10, 6.4, listOf("Animation", "Comedy", "Family"), emptyList(), 0, "1080p")
        val states = listOf(
            "request" to (Wanted.None to null),
            "asked" to (Wanted.Asked to Standing(Wanted.Asked, null, null)),
            "ready" to (Wanted.Coming to Standing(Wanted.Coming, null, null)),
            "downloading" to (Wanted.Coming to Standing(Wanted.Coming, Progress(0.43f, Instant.now().plusSeconds(12 * 60 + 20), 4_300_000_000, 2_451_000_000), null)),
            "here" to (Wanted.Here to Standing(Wanted.Here, null, "abc")),
        )
        for ((name, s) in states) for ((device, size) in listOf("pc" to Triple(1600, 1000, 1.25f), "tv" to Triple(1920, 1080, 2f), "phone" to Triple(1080, 2340, 2.75f))) {
            val tv = device == "tv"
            val scene = ImageComposeScene(size.first, size.second, Density(size.third)) {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(tv), LocalIsTv provides tv) {
                    SykinoTheme {
                        CompositionLocalProvider(LocalSettings provides Settings(ScreensTestPrefs())) {
                            WantedScreen(film.copy(wanted = s.first), onOpen = {}, onBack = {}, seen = s.second, seenMore = more)
                        }
                    }
                }
            }
            var t = 0L
            repeat(30) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
            scene.render(t).encodeToData()?.bytes?.let { File(dir, "$device-$name.png").writeBytes(it) }
            runCatching { scene.close() }
        }
    }
}

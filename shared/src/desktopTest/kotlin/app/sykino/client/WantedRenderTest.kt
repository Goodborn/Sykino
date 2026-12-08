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
import app.sykino.sys.time.*
import kotlin.test.Test

/** Paints the page of a film not on the server yet, in each state and on PC, TV and phone: JB_RENDER_DIR (and JB_WANTED_ART, a folder with backdrop.jpg and poster.jpg). */
class WantedRenderTest {
    private data class Quad(val a: String, val b: Int, val c: Int, val d: Float)
    @Test fun paintWanted() {
        val root = System.getenv("JB_RENDER_DIR") ?: return
        val dir = File(root, "wanted").apply { mkdirs() }
        val art = System.getenv("JB_WANTED_ART")
        val film = Findable(10378, false, "Big Buck Bunny", "2008",
            "A large and lovable rabbit deals with three tiny bullies, led by a flying squirrel, who are determined to squelch his happiness.",
            art?.let { "$it/poster.jpg" }, art?.let { "$it/backdrop.jpg" }, Wanted.None, null)
        val people = listOf("Sacha Goedegebure" to "Director", "Ton Roosendaal" to "Producer", "Thom Hoffman" to "Actor", "Derek de Lint" to "Actor",
            "Sergio Hasselbaink" to "Actor", "Rogier Schippers" to "Actor", "Vanja Rukavina" to "Actor", "Denise Rebergen" to "Actor", "Jody Bhe" to "Actor")
        val pics = File(System.getenv("JB_SHOTS_LIBRARY") ?: (System.getProperty("user.home") + "/Android/sykino-shots-server/config/data/metadata/library")).walk().filter { it.name == "poster.jpg" }.map { it.path }.toList()
        val credits = people.sortedBy { if (it.second == "Actor") 0 else 1 }.mapIndexed { i, (n, t) ->
            app.sykino.client.data.Credit(i + 1, n, if (t == "Actor") "Role ${i + 1}" else null, t, pics.getOrNull(i % maxOf(1, pics.size))) }
        val more = More(10, 6.4, listOf("Animation", "Comedy", "Family"), emptyList(), 0, "1080p", credits, "2008-05-30", listOf("Blender Foundation"))
        val states = listOf(
            "request" to (Wanted.None to null),
            "asked" to (Wanted.Asked to Standing(Wanted.Asked, null, null)),
            "ready" to (Wanted.Coming to Standing(Wanted.Coming, null, null)),
            "downloading" to (Wanted.Coming to Standing(Wanted.Coming, Progress(0.43f, kotlin.time.Clock.System.now().plusSeconds(12 * 60 + 20), 4_300_000_000, 2_451_000_000), null)),
            "here" to (Wanted.Here to Standing(Wanted.Here, null, "abc")),
        )
        // the About panel and the page of someone with nothing on the server
        for ((device, w, h, d) in listOf(Quad("pc", 1600, 1000, 1.25f), Quad("phone", 1080, 2340, 2.75f))) {
            val scene = ImageComposeScene(w, h, Density(d)) {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                    SykinoTheme {
                        CompositionLocalProvider(LocalSettings provides Settings(ScreensTestPrefs())) {
                            WantedScreen(film, onOpen = {}, onBack = {}, seenMore = more)
                            app.sykino.client.ui.AboutPanel(device == "phone", {}) {
                                listOf("Released" to "30 May 2008", "Director" to "Sacha Goedegebure", "Studios" to "Blender Foundation", "Genres" to "Animation, Comedy")
                                    .forEach { (k, v) -> app.sykino.client.ui.FactRow(k, v) }
                            }
                        }
                    }
                }
            }
            var t = 0L
            repeat(20) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
            scene.render(t).encodeToData()?.bytes?.let { File(dir, "$device-about.png").writeBytes(it) }
            runCatching { scene.close() }
            val api = app.sykino.client.data.Jellyfin(app.sykino.client.data.Session(MemoryPrefs()).apply { setServer("http://127.0.0.1:9", "Test") }, "Test")
            val person = ImageComposeScene(w, h, Density(d)) {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                    SykinoTheme { CompositionLocalProvider(LocalSettings provides Settings(ScreensTestPrefs())) {
                        app.sykino.client.ui.PersonScreen(api, app.sykino.client.data.Person("", "Derek de Lint", "Role", "Actor", null), true, {}, {}, photo = pics.firstOrNull())
                    } }
                }
            }
            t = 0L
            repeat(20) { person.render(t); t += 100_000_000L; Thread.sleep(100) }
            person.render(t).encodeToData()?.bytes?.let { File(dir, "$device-person-none.png").writeBytes(it) }
            runCatching { person.close() }
        }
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

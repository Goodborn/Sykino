// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.sykino.client.data.Findable
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.data.TopEntry
import app.sykino.client.data.Wanted
import app.sykino.client.ui.*
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test

/** Paints the poster hover, the spotlight cards and the ⓘ popup; only with JB_RENDER_DIR and a test server. */
class HoverLookRenderTest {
    @Test
    fun paint() = runBlocking {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return@runBlocking
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        dir.mkdirs()
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
        val settings = Settings(ScreensTestPrefs())
        val films = api.library("Movie", 0, limit = 6).first
        fun scene(w: Int, h: Int, content: @androidx.compose.runtime.Composable () -> Unit) = ImageComposeScene(w, h, Density(1f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                SykinoTheme { CompositionLocalProvider(LocalApi provides api, LocalSettings provides settings) { content() } }
            }
        }
        fun ImageComposeScene.run(name: String, frames: Int = 30, before: ImageComposeScene.() -> Unit = {}) {
            var t = 0L
            repeat(frames) { render(t); t += 100_000_000L; Thread.sleep(100) }
            before()
            repeat(12) { render(t); t += 100_000_000L; Thread.sleep(60) }
            render(t).encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
            runCatching { close() }
        }
        // Home with the mouse over the first poster of the first row
        scene(1600, 900) { HomeScreen(api, HomeState(), UpdateState(), {}, {}, {}, {}, {}, {}, {}) }
            .run("hover_home", 40) { sendPointerEvent(PointerEventType.Move, Offset(System.getenv("JB_HOVER_X")?.toFloat() ?: 150f, System.getenv("JB_HOVER_Y")?.toFloat() ?: 700f)) }
        scene(1600, 900) { HomeScreen(api, HomeState(), UpdateState(), {}, {}, {}, {}, {}, {}, {}) }
            .run("home_scrolled", 40) { repeat(2) { sendPointerEvent(PointerEventType.Scroll, Offset(800f, 450f), scrollDelta = Offset(0f, 3f)) } }
        Ambient.last = films.firstNotNullOfOrNull { api.item(it.id)?.backdropHash }
        scene(1600, 900) { BrowseScreen(api, settings, Section.Search, null, {}, {}, {}, {}, {}) }.run("search", 25)
        scene(1600, 900) { SettingsScreen(api, settings, onBack = {}) }.run("settings", 20)
        scene(1000, 160) {
            val hz = dev.chrisbanes.haze.rememberHazeState()
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().hazeSource(hz).background(androidx.compose.ui.graphics.Color.White))
                NavBar(Section.Home, { 0f }, false, 32.dp, {}, {}, {}, haze = hz)
            }
        }.run("bar_white", 5)
        scene(1600, 900) { BrowseScreen(api, settings, Section.Movies, null, {}, {}, {}, {}, {}) }.run("series", 25)
        // spotlight cards: one on the server, one to ask for
        val entries = films.take(6).mapIndexed { i, f ->
            TopEntry(Findable(i + 1, false, f.name, f.year?.toString(), "", null, null, if (i == 1) Wanted.None else Wanted.Here, null), if (i == 1) null else f)
        }
        scene(1400, 300) {
            Row(Modifier.fillMaxSize().background(Jb.bg).padding(24.dp)) {
                entries.forEachIndexed { i, e -> Box(Modifier.padding(end = 16.dp)) { TopRankCard(api, e, i + 1, 220.dp, Modifier) {} } }
            }
        }.run("spotlight") { sendPointerEvent(PointerEventType.Move, Offset(175f, 150f)) }
        // the popup over a dark page
        val film = api.item(films.first().id)!!
        scene(1600, 900) {
            Box(Modifier.fillMaxSize().background(Jb.bg)) {
                Box(Modifier.fillMaxSize().blur(20.dp)) { HomeScreen(api, HomeState(), UpdateState(), {}, {}, {}, {}, {}, {}, {}) }
                FilmPopup(api, film, {}, {}, {})
            }
        }.run("popup", 50)
    }
}

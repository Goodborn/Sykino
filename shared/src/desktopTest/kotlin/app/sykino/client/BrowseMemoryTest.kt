// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Filter
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.BrowseMemory
import app.sykino.client.ui.BrowseScreen
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.Section
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Back from a film's page lands where you were in Movies, without loading it again. Needs a test server. */
class BrowseMemoryTest {
    @Test
    fun scrollSurvivesAFilmPage(): Unit = runBlocking {
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
        val settings = Settings(ScreensTestPrefs())
        val memory = BrowseMemory(Filter())
        var onFilm by mutableStateOf(false)
        // a small window, so the grid has somewhere to scroll
        val scene = ImageComposeScene(420, 520, Density(1f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                SykinoTheme {
                    CompositionLocalProvider(LocalApi provides api, LocalSettings provides settings) {
                        if (onFilm) Box(Modifier.fillMaxSize())   // the film's page
                        else BrowseScreen(api, settings, Section.Movies, null, {}, { onFilm = true }, {}, {}, {}, memory = memory)
                    }
                }
            }
        }
        var t = 0L
        fun settle(n: Int = 30) = repeat(n) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
        settle()
        assertTrue(memory.items.size > 6, "the test server's films loaded (${memory.items.size})")
        val loaded = memory.items.toList()
        memory.grid.scrollToItem(6)
        settle(5)
        val at = memory.grid.firstVisibleItemIndex
        assertTrue(at > 0, "scrolled down")

        onFilm = true; settle(5)
        onFilm = false; settle(10)

        assertEquals(at, memory.grid.firstVisibleItemIndex, "back where you were")
        assertEquals(loaded.map { it.id }, memory.items.map { it.id }, "the same films, not loaded again")
        assertSame(loaded.first(), memory.items.first(), "the very same items: no reload")
        runCatching { scene.close() }
        Unit
    }

    /** Each page carries on after the last one the server sent. It used to count only what was kept, so the
     *  Anime tab (a few kept from every film and show) asked for nearly the same page over and over, and it now
     *  only asks for animated films and shows. */
    @Test
    fun pagesFollowOnFromWhatTheServerSent(): Unit = runBlocking {
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
        val settings = Settings(ScreensTestPrefs())
        val animated = api.library("Movie,Series", 0, Filter(genre = "Anime|Animation"), limit = 120).second
        val memory = BrowseMemory(Filter())
        val scene = ImageComposeScene(420, 520, Density(1f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                SykinoTheme {
                    CompositionLocalProvider(LocalApi provides api, LocalSettings provides settings) {
                        BrowseScreen(api, settings, Section.Anime, null, {}, {}, {}, {}, {}, memory = memory)
                    }
                }
            }
        }
        var t = 0L
        repeat(30) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
        assertTrue(animated > 0, "the test server has animated films")
        // only the animated ones are asked for, and each page starts after the last (none are anime here, which used
        // to ask for the first page again forever)
        assertEquals(minOf(animated, 120), memory.fetched, "the next page starts after the ones already sent")
        runCatching { scene.close() }
        Unit
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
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
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A finger pulled down at the top loads Movies again; a mouse wheel at the top never does. Needs a test server. */
@OptIn(ExperimentalComposeUiApi::class)
class PullRefreshTest {
    @Test
    fun pullLoadsAgain(): Unit = runBlocking {
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
        val settings = Settings(ScreensTestPrefs())
        val memory = BrowseMemory(Filter())
        val scene = ImageComposeScene(420, 700, Density(1f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                SykinoTheme {
                    CompositionLocalProvider(LocalApi provides api, LocalSettings provides settings) {
                        BrowseScreen(api, settings, Section.Movies, null, {}, {}, {}, {}, {}, memory = memory)
                    }
                }
            }
        }
        var t = 0L
        fun settle(n: Int = 30) = repeat(n) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
        settle()
        assertTrue(memory.items.isNotEmpty(), "films loaded")
        val first = memory.items.first()

        // a mouse wheel turned up while already at the top: nothing reloads
        repeat(10) { scene.sendPointerEvent(PointerEventType.Scroll, Offset(200f, 400f), scrollDelta = Offset(0f, -5f), type = PointerType.Mouse) }
        settle(15)
        assertSame(first, memory.items.first(), "a wheel at the top doesn't reload")

        // a finger: down, drag 300 px down in steps, up
        var y = 300f
        scene.sendPointerEvent(PointerEventType.Press, Offset(200f, y), type = PointerType.Touch)
        repeat(30) { y += 10f; scene.sendPointerEvent(PointerEventType.Move, Offset(200f, y), type = PointerType.Touch); scene.render(t); t += 16_000_000L }
        scene.sendPointerEvent(PointerEventType.Release, Offset(200f, y), type = PointerType.Touch)
        settle(40)
        assertTrue(memory.items.isNotEmpty(), "films there again")
        assertNotSame(first, memory.items.first(), "pulling down loaded the list again")
        runCatching { scene.close() }
        Unit
    }
}

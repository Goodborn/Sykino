// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.DetailScreen
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.SykinoTheme
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

/**
 * A film's page on a TV with the remote: Up and Down always land on the first thing of a row (Up from
 * Sound comes to Play, not to the watched tick above it). Only with JB_TEST_SERVER, JB_TEST_ADMIN and
 * JB_TEST_ADMIN_PASS (a server with Big Buck Bunny, like sykino-shots).
 */
@OptIn(ExperimentalTestApi::class)
class DetailRemoteTest {
    @Test
    fun rowsStartAtTheirFirstThing() {
        val server = System.getenv("JB_TEST_SERVER") ?: return
        runComposeUiTest {
            val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
            val film = runBlocking {
                api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
                api.itemsOf("/Items?userId=${api.session.userId}&Recursive=true&IncludeItemTypes=Movie&Fields=${Jellyfin.FIELDS}")
                    .first { it.name == "Big Buck Bunny" }
            }
            val settings = Settings(ScreensTestPrefs())
            setContent {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true) {
                    SykinoTheme {
                        CompositionLocalProvider(LocalApi provides api, LocalSettings provides settings) {
                            DetailScreen(api, film, { _, _, _ -> }, {}, {}, {})
                        }
                    }
                }
            }
            fun focused(): SemanticsNode? = onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()
            fun words(): String = focused()?.let { n ->
                (n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
                    ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()).orEmpty()
            } ?: "nothing"
            fun press(k: Key) { onRoot().performKeyInput { pressKey(k) }; mainClock.advanceTimeBy(600); Thread.sleep(120) }
            waitUntil("the page and its cast", 20_000) { onAllNodes(hasText("Cast & Crew")).fetchSemanticsNodes().isNotEmpty() }
            waitUntil("the remote on Play", 5_000) { words().contains("Play") }

            // over to the heart, then down to the row under the buttons and back up: Play, not the tick or the heart
            press(Key.DirectionRight); press(Key.DirectionRight)
            println("on ${words()}")
            press(Key.DirectionDown)
            println("Down -> ${words()}")
            check(!words().contains("favorites") && words() != "nothing") { "Down from the buttons went to '${words()}'" }
            press(Key.DirectionUp)
            println("Up -> ${words()}")
            check(words().contains("Play")) { "Up went to '${words()}', not Play" }
        }
    }
}

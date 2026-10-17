// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.ProfileScreen
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

/** "View profile" with a TV remote: from Back, every poster, the graph's Week / Month / Year, the genres, the badges and Log out can be reached. Needs JB_TEST_SERVER with watched films. */
@OptIn(ExperimentalTestApi::class)
class ProfileRemoteTest {
    @Test
    fun everythingReachable() {
        val server = System.getenv("JB_TEST_SERVER") ?: return
        runComposeUiTest {
            val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
            runBlocking { api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS")) }
            mainClock.autoAdvance = false
            setContent {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true, LocalApi provides api) {
                    SykinoTheme { ProfileScreen(api, {}, {}, {}) }
                }
            }
            // the sky never stops moving, so the clock only moves when the test moves it
            mainClock.autoAdvance = false
            val until = System.currentTimeMillis() + 20_000
            while (onAllNodesWithText("films").fetchSemanticsNodes().isEmpty()) {
                check(System.currentTimeMillis() < until) { "the profile didn't load" }
                mainClock.advanceTimeBy(100); Thread.sleep(50)
            }
            fun name(): String = onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.let { n ->
                (n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()).orEmpty()
            } ?: "nothing"
            val seen = mutableSetOf<String>()
            fun press(k: Key, times: Int = 1) = repeat(times) { onRoot().performKeyInput { pressKey(k) }; mainClock.advanceTimeBy(400); seen += name() }
            mainClock.advanceTimeBy(1500)
            println("initially focused: ${name()}")
            seen += name()
            press(Key.DirectionDown, 3)          // down the left: to Log out
            press(Key.DirectionRight)            // into the page
            // on a TV the graph's Week / Month / Year sit beside Log out; the posters are just above
            if (name() in setOf("Week", "Month", "Year")) press(Key.DirectionUp)
            press(Key.DirectionRight, 14)        // along the posters
            press(Key.DirectionDown)             // on to the graph's Week / Month / Year
            press(Key.DirectionRight, 2)
            press(Key.DirectionDown, 3)          // on down the page: what you watch, then the badges at the very bottom
            println("reached: $seen")
            check(seen.any { "Back" in it }) { "starts on Back: $seen" }
            check(seen.any { "Log out" in it }) { "Log out reachable: $seen" }
            val controls = setOf("Back", "Log out", "Week", "Month", "Year", "Your numbers", "What you watch", "Badges", "nothing", "")
            check(seen.any { it !in controls }) { "posters reachable: $seen" }
            check(seen.any { it == "Week" || it == "Month" || it == "Year" }) { "the graph's spans reachable: $seen" }
            check(seen.any { it == "What you watch" }) { "genres reachable: $seen" }
            check(seen.any { it == "Badges" }) { "badges reachable: $seen" }
        }
    }
}

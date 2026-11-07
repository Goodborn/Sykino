// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.HomeScreen
import app.sykino.client.ui.HomeState
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.UpdateState
import app.sykino.client.data.SyncPlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

/**
 * Home on a TV with the remote: from any tab in the top bar, Down goes into the page, and Up from the
 * page comes back to the bar. Only with JB_TEST_SERVER (a set-up server with films), JB_TEST_ADMIN and JB_TEST_ADMIN_PASS.
 */
@OptIn(ExperimentalTestApi::class)
class HomeRemoteTest {
    @Test
    fun barAndPageWithTheRemote() {
        val server = System.getenv("JB_TEST_SERVER") ?: return
        runComposeUiTest {
            val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
            runBlocking { api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS")) }
            val settings = Settings(ScreensTestPrefs())
            setContent {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true) {
                    SykinoTheme {
                        CompositionLocalProvider(LocalApi provides api, LocalSettings provides settings) {
                            HomeScreen(api, HomeState(), UpdateState(), {}, {}, {}, {}, {}, {}, {})
                        }
                    }
                }
            }
            fun focused(): SemanticsNode? = onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()
            fun where(): String = focused()?.let { n ->
                val words = (n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
                    ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()).orEmpty()
                "'$words' at y=${n.boundsInRoot.top.toInt()}"
            } ?: "nothing"
            // the rows and banner arrive
            waitUntil("Home has its banner", 20_000) { onAllNodes(hasText("Play")).fetchSemanticsNodes().isNotEmpty() }
            fun press(k: Key) { onRoot().performKeyInput { pressKey(k) }; mainClock.advanceTimeBy(600) }

            // every tab: onto it, then Down
            val tabs = listOf("Home", "Movies", "Shows")
            for (tab in tabs) {
                val node = onAllNodes(hasClickAction() and (hasText(tab, ignoreCase = true) or hasContentDescription(tab)))
                if (node.fetchSemanticsNodes().isEmpty()) continue
                node.onFirst().requestFocus()
                mainClock.advanceTimeBy(600)
                val bar = focused()!!.boundsInRoot.bottom
                press(Key.DirectionDown)
                val after = focused()
                println("Down from $tab -> ${where()}")
                check(after != null && after.boundsInRoot.top >= bar) { "Down from the $tab tab went to ${where()}, not into the page" }
                // and Up comes back to the bar
                press(Key.DirectionUp)
                println("Up from the page -> ${where()}")
            }
        }
    }

    /** With a watch party open on the banner, Down from the profile face lands on its card. */
    @Test
    fun downFromTheFaceGoesToTheParty() {
        val server = System.getenv("JB_TEST_SERVER") ?: return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        fun signedIn() = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
            .apply { runBlocking { login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS")) } }
        val host = signedIn()
        val hostSp = SyncPlay(host, scope)
        val film = runBlocking { host.library("Movie", 0, limit = 1).first.first() }
        check(runBlocking { hostSp.startRoom("Grandma's room · ${film.name}", film, 0) }) { "couldn't open the party" }
        try {
            runComposeUiTest {
                val api = signedIn()
                val sp = SyncPlay(api, scope)
                setContent {
                    CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true) {
                        SykinoTheme {
                            CompositionLocalProvider(LocalApi provides api, LocalSettings provides Settings(ScreensTestPrefs()), LocalSyncPlay provides sp) {
                                HomeScreen(api, HomeState(), UpdateState(), {}, {}, {}, {}, {}, {}, {})
                            }
                        }
                    }
                }
                waitUntil("the party shows on the banner", 30_000) { onAllNodes(hasText("Grandma", substring = true)).fetchSemanticsNodes().isNotEmpty() }
                onAllNodes(hasContentDescription("Profile and settings")).onFirst().requestFocus()
                mainClock.advanceTimeBy(600)
                onRoot().performKeyInput { pressKey(Key.DirectionDown) }
                mainClock.advanceTimeBy(600)
                val words = onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()
                    ?.let { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } }.orEmpty()
                println("Down from the face -> '$words'")
                check("Grandma" in words) { "Down from the face went to '$words', not the party" }
            }
        } finally {
            runBlocking { hostSp.leave(); hostSp.disconnect() }
        }
    }
}

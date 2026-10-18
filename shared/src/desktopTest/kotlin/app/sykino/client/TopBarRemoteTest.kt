// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.NavBar
import app.sykino.client.ui.Section
import androidx.compose.ui.semantics.getOrNull
import kotlin.test.Test

/** On a TV, Down from any tab in the top bar (not just the profile face) goes to the page under it. */
@OptIn(ExperimentalTestApi::class)
class TopBarRemoteTest {
    @Test
    fun downFromATabGoesToThePage() {
        runComposeUiTest {
            val api = Jellyfin(Session(ScreensTest.MemoryPrefs()), "Test")
            setContent {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true,
                    LocalApi provides api) {
                    SykinoTheme {
                        val page = remember { FocusRequester() }
                        Column {
                            NavBar(Section.Home, { 0f }, compact = false, gutter = 40.dp, onSection = {}, onSettings = {}, onLogout = {}, page = page)
                            // the page: its first poster far to the right, so a guess straight down from Home would miss it
                            Box(Modifier.fillMaxWidth().height(300.dp)) {
                                Box(Modifier.padding(start = 700.dp, top = 120.dp).size(120.dp).semantics { contentDescription = "First poster" }
                                    .focusRequester(page).focusable())
                            }
                        }
                    }
                }
            }
            mainClock.autoAdvance = false
            mainClock.advanceTimeBy(1000)
            // the remote on the Home tab (a word, or an icon with Home as its name)
            onAllNodes(androidx.compose.ui.test.hasClickAction() and (hasText("Home", ignoreCase = true) or hasContentDescription("Home")))
                .onFirst().requestFocus()
            mainClock.advanceTimeBy(500)
            check(onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty()) { "the remote is on Home" }
            onRoot().performKeyInput { pressKey(Key.DirectionDown) }
            mainClock.advanceTimeBy(800)
            check(onAllNodes(isFocused() and hasContentDescription("First poster")).fetchSemanticsNodes().isNotEmpty()) {
                "Down from the Home tab lands on the page"
            }
        }
    }

    /**
     * Moving over the tabs only lights them up; OK opens the one you're on, and the remote stays on
     * that tab in the new page's own bar.
     */
    @Test
    fun okOnATabOpensIt() {
        runComposeUiTest {
            val api = Jellyfin(Session(ScreensTest.MemoryPrefs()), "Test")
            val opened = mutableListOf<Section>()
            var current by mutableStateOf(Section.Home)
            setContent {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true,
                    LocalApi provides api) {
                    SykinoTheme {
                        // each page brings its own bar, as in the app
                        key(current) {
                            NavBar(current, { 0f }, compact = false, gutter = 40.dp, onSection = { opened += it; current = it },
                                onSettings = {}, onLogout = {})
                        }
                    }
                }
            }
            mainClock.autoAdvance = false
            mainClock.advanceTimeBy(1000)
            fun tab(s: Section) = androidx.compose.ui.test.hasClickAction() and (hasText(s.label, ignoreCase = true) or hasContentDescription(s.label))
            onAllNodes(tab(Section.Home)).onFirst().requestFocus()
            mainClock.advanceTimeBy(500)
            // the app takes one arrow per 110 ms of real time
            fun press(k: Key) { Thread.sleep(120); onRoot().performKeyInput { pressKey(k) } }
            press(Key.DirectionRight)
            mainClock.advanceTimeBy(1500)
            check(opened.isEmpty()) { "resting on Movies only lights it up: $opened" }
            check(onAllNodes(isFocused() and tab(Section.Movies)).fetchSemanticsNodes().isNotEmpty()) { "the remote is on Movies" }
            press(Key.DirectionCenter)
            mainClock.advanceTimeBy(800)
            check(opened == listOf(Section.Movies)) { "OK opens Movies: $opened" }
            check(onAllNodes(isFocused() and tab(Section.Movies)).fetchSemanticsNodes().isNotEmpty()) { "the remote stays on Movies" }
        }
    }

    /** OK on the profile face opens its menu with the remote already on the first line; About starts on Check for updates. */
    @Test
    fun menusAndAboutStartOnTheirFirstButton() {
        runComposeUiTest {
            val api = Jellyfin(Session(ScreensTest.MemoryPrefs()), "Test")
            var about by mutableStateOf(false)
            setContent {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true,
                    LocalApi provides api) {
                    SykinoTheme {
                        if (about) app.sykino.client.ui.AboutScreen(api, app.sykino.client.ui.UpdateState(), {}, {})
                        else NavBar(Section.Home, { 0f }, compact = false, gutter = 40.dp, onSection = {}, onSettings = {}, onLogout = {})
                    }
                }
            }
            // the menu is a popup with its own focus, so the face keeps its own too: every focused thing's words
            fun focusedWords() = onAllNodes(isFocused()).fetchSemanticsNodes().joinToString { n ->
                n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text }.orEmpty() }
            onAllNodes(hasContentDescription("Profile and settings")).onFirst().requestFocus()
            waitForIdle()
            onRoot().performKeyInput { pressKey(Key.Enter) }
            waitUntil("the menu opens on User settings", 3000) { "User settings" in focusedWords() }
            // About's night sky never stops moving, so the clock is moved by hand from here
            mainClock.autoAdvance = false
            about = true
            var landed = false
            repeat(30) { if (!landed) { mainClock.advanceTimeBy(100); landed = "Check for updates" in focusedWords() } }
            check(landed) { "About starts on Check for updates, not '${focusedWords()}'" }
        }
    }
}

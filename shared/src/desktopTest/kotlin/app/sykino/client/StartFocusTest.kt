// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.AdminScreen
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.SettingsScreen
import app.sykino.client.ui.UpdateState
import app.sykino.client.ui.rememberStartFocus
import app.sykino.client.ui.startFocus
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.unit.dp
import kotlin.test.Test

/**
 * A TV opens Settings and Server admin with the remote already on the first thing, not on nothing.
 * No server needed: it points at an address nobody answers on.
 */
@OptIn(ExperimentalTestApi::class)
class StartFocusTest {
    private fun api(): Jellyfin {
        val prefs = ScreensTest.MemoryPrefs().apply {
            putString("serverUrl", "http://127.0.0.1:9"); putString("serverName", "Test server"); putString("token", "t")
            putString("userId", "u0"); putString("userName", "jbadmin"); putString("deviceId", "me")
        }
        return Jellyfin(Session(prefs), "Test")
    }

    /** What the remote is on once the screen has settled, by its words. */
    private fun ComposeUiTest.startsOn(api: Jellyfin, screen: @Composable () -> Unit): String {
        setContent {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true, LocalApi provides api) {
                SykinoTheme { screen() }
            }
        }
        waitUntil("something has the remote", 3_000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
        val n = onAllNodes(isFocused()).fetchSemanticsNodes().first()
        return (n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
            ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()).orEmpty()
    }

    @Test
    fun settingsStartsOnSettings() = runComposeUiTest {
        val api = api()
        val on = startsOn(api) { SettingsScreen(api, Settings(ScreensTest.MemoryPrefs()), {}) }
        check(on.startsWith("Hide spoilers")) { "Settings starts on the open setting, Hide spoilers (the first), not: $on" }
    }

    @Test
    fun adminStartsOnWatchingNow() = runComposeUiTest {
        val api = api()
        val on = startsOn(api) { AdminScreen(api, onBack = {}, startTab = 0) }
        check("Watching now" in on) { "Server admin starts on Watching now, not: $on" }
    }

    /** The thing to start on turns up a moment late (asking once, straight away, would miss it). */
    @Test
    fun waitsForALateTarget() = runComposeUiTest {
        setContent {
            var shown by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { kotlinx.coroutines.delay(300); shown = true }
            val start = rememberStartFocus()
            if (shown) Box(Modifier.size(40.dp).testTag("late").startFocus(start).focusable())
        }
        mainClock.advanceTimeBy(1000)
        waitForIdle()
        onNodeWithTag("late").assertIsFocused()
    }
}

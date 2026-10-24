// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.SettingsScreen
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.UpdateState
import kotlin.test.Test

/**
 * On a PC, going to another setting and back leaves the first one as it was picked. In the old dock
 * the click that opened a setting used to also step it to its next answer.
 * No server needed: it points at an address nobody answers on.
 */
@OptIn(ExperimentalTestApi::class)
class SettingsKeptTest {
    private fun api(): Jellyfin {
        val prefs = ScreensTest.MemoryPrefs().apply {
            putString("serverUrl", "http://127.0.0.1:9"); putString("serverName", "Test server"); putString("token", "t")
            putString("userId", "u0"); putString("userName", "jbadmin"); putString("deviceId", "me")
        }
        return Jellyfin(Session(prefs), "Test")
    }

    @Test
    fun dockKeepsAnswersWhenMovingAround() = runComposeUiTest {
        val api = api()
        val settings = Settings(ScreensTest.MemoryPrefs())
        setContent {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false), LocalIsTv provides false, LocalApi provides api) {
                SykinoTheme { SettingsScreen(api, settings, {}) }
            }
        }
        fun dock(name: String) { onAllNodesWithContentDescription(name).onFirst().performMouseInput { click() }; waitForIdle() }

        dock("Quality labels")
        onNodeWithText("Glass").performMouseInput { click() }
        waitForIdle()
        check(settings.filmDetails == Settings.FilmDetails.Glass) { "picking Glass sets it, got ${settings.filmDetails}" }

        dock("Director and writers")
        check(settings.filmFacts == Settings.FilmFacts.More) { "opening Director and writers leaves it as it was, got ${settings.filmFacts}" }
        dock("Quality labels")
        check(settings.filmDetails == Settings.FilmDetails.Glass) { "coming back to Quality labels keeps Glass, got ${settings.filmDetails}" }

        // a yes / no one: opening it doesn't flip it
        val titles = settings.showTitles
        dock("Film names")
        check(settings.showTitles == titles) { "opening Film names leaves it as it was" }
        // clicking the one already open changes nothing: answers change only in the card beside the rail
        dock("Film names")
        check(settings.showTitles == titles) { "a second click on the open one leaves it as it was" }
        dock("Film names")
        check(settings.showTitles == titles) { "a third click on the open one leaves it as it was too" }
    }

    @Test
    fun railNamesEverySettingUnderItsGroup() = runDesktopComposeUiTest(1440, 900) {
        val api = api()
        val settings = Settings(ScreensTest.MemoryPrefs())
        setContent {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false), LocalIsTv provides false, LocalApi provides api) {
                SykinoTheme { SettingsScreen(api, settings, {}) }
            }
        }
        waitForIdle()
        for (group in listOf("HOME", "FILM PAGES", "PLAYER", "EVERYWHERE"))
            check(onAllNodesWithText(group).fetchSemanticsNodes().isNotEmpty()) { "the rail shows the group $group" }
        for (name in listOf("Home rows", "Film names", "Quality labels", "Director and writers", "Play buttons", "Player buttons", "Beautify"))
            check(onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty()) { "the rail names $name" }
        // what each is set to sits beside its name
        check(onAllNodesWithText("More info link").fetchSemanticsNodes().isNotEmpty()) { "Director and writers shows its answer in the rail" }
        check(settings.filmFacts == Settings.FilmFacts.More) { "looking changes nothing" }
    }

    @Test
    fun homeRowsMoveByDragging() = runComposeUiTest {
        val api = api()
        val settings = Settings(ScreensTest.MemoryPrefs())
        val before = settings.homeOrder
        setContent {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false), LocalIsTv provides false, LocalApi provides api) {
                SykinoTheme { SettingsScreen(api, settings, {}) }
            }
        }
        onAllNodesWithContentDescription("Home rows").onFirst().performMouseInput { click() }
        waitForIdle()
        // the second row dragged well past the first: it's now on top, and nothing else moved
        onNode(androidx.compose.ui.test.hasText(before[1].label) and androidx.compose.ui.test.hasClickAction()).performMouseInput { moveTo(center); press(); moveBy(androidx.compose.ui.geometry.Offset(-12f, 0f)); moveBy(androidx.compose.ui.geometry.Offset(-220f, 0f)); release() }
        waitForIdle()
        check(settings.homeOrder == listOf(before[1], before[0]) + before.drop(2)) { "dragging ${before[1]} to the front, got ${settings.homeOrder}" }
        // a plain click only lights a row
        onNode(androidx.compose.ui.test.hasText(before[3].label) and androidx.compose.ui.test.hasClickAction()).performMouseInput { click() }
        waitForIdle()
        check(settings.homeOrder == listOf(before[1], before[0]) + before.drop(2)) { "a click moves nothing, got ${settings.homeOrder}" }
    }
}

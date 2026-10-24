// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.sykino.client.data.Findable
import app.sykino.client.data.Settings
import app.sykino.client.data.Wanted
import app.sykino.client.ui.LocalGoHome
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.WantedScreen
import kotlin.test.Test
import kotlin.test.assertEquals

/** Back and Home on the page of a film not on the server answer a tap, as on a film's own page. */
@OptIn(ExperimentalTestApi::class)
class WantedBackTest {
    @Test fun backAndHomeAnswer() = runComposeUiTest {
        var back = 0; var home = 0
        setContent {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                SykinoTheme {
                    CompositionLocalProvider(LocalSettings provides Settings(ScreensTestPrefs()), LocalGoHome provides { home++ }) {
                        WantedScreen(Findable(1, false, "A film", "2020", "A story.", null, null, Wanted.None, null), onOpen = {}, onBack = { back++ })
                    }
                }
            }
        }
        waitForIdle()
        onNodeWithContentDescription("Back").performClick()
        onNodeWithContentDescription("Home").performClick()
        waitForIdle()
        assertEquals(1, back, "Back")
        assertEquals(1, home, "Home")
    }
}

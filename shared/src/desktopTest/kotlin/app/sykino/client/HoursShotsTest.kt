// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Admin
import app.sykino.client.data.Hours
import app.sykino.client.data.Jellyfin
import app.sykino.client.ui.HoursDialog
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.RestScreen
import java.io.File
import kotlinx.datetime.DayOfWeek.*
import kotlinx.datetime.LocalDateTime
import app.sykino.sys.time.*
import kotlin.test.Test

/**
 * The README's watching hours pictures: a made-up profile (Mia) with a made-up week, in the
 * planner admins set it with and on her rest screen; only when JB_RENDER_DIR is set.
 */
class HoursShotsTest {
    private val week = Hours(mapOf(
        MONDAY to (16 * 60 to 19 * 60 + 30), TUESDAY to (16 * 60 to 19 * 60 + 30), WEDNESDAY to (14 * 60 to 19 * 60 + 30),
        THURSDAY to (16 * 60 to 19 * 60 + 30), FRIDAY to (16 * 60 to 21 * 60), SATURDAY to (9 * 60 to 21 * 60), SUNDAY to (9 * 60 to 19 * 60),
    ))

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    private fun paint(dir: File, name: String, w: Int, h: Int, density: Float, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(w, h, Density(density)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) { SykinoTheme(content) }
        }
        var t = 0L
        repeat(16) { scene.render(t); t += 250_000_000L; Thread.sleep(60) }
        scene.render(t).encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
        scene.close()
    }

    @Test
    fun paintHours() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        val mia = Admin.Person("mia", "Mia", admin = false, paused = false, lastSeen = null, imageTag = null, hours = week)
        paint(dir, "hours-planner", 1000, 1560, 2f) { HoursDialog(mia, null, false, onSave = {}, onDismiss = {}) }
        val now = LocalDateTime.now()
        paint(dir, "hours-rest", 1600, 900, 1f) {
            RestScreen(Jellyfin.Rest("Mia", week.nextStart(now), paused = false, signedIn = false, hours = week), onSwitchProfile = {})
        }
    }
}

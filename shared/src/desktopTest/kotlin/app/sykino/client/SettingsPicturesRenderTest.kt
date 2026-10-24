// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.SettingsScreen
import java.io.File
import kotlin.test.Test

/** Home posters, Film pages and Ready alerts, each open, on a PC window (only with JB_RENDER_DIR). */
class SettingsPicturesRenderTest {
    @Test
    fun paintPictures() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        val api = Jellyfin(Session(ScreensTest.MemoryPrefs()), "Test")
        for ((name, at) in listOf("names" to 0, "posters" to 1, "quality" to 2, "facts" to 3, "alerts" to 7))
            ScreensTest.paintScene(dir, "pic_${name}_pc", 1600, 900, 1f, false) { SettingsScreen(api, Settings(ScreensTest.MemoryPrefs()), {}, startSetting = at) }
    }

    /** A narrow PC window keeps the PC's layout (only with JB_RENDER_DIR). */
    @Test
    fun narrowPcWindow() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        val api = Jellyfin(Session(ScreensTest.MemoryPrefs()), "Test")
        ScreensTest.paintScene(dir, "pic_narrow_pc", 560, 900, 1f, false) { SettingsScreen(api, Settings(ScreensTest.MemoryPrefs()), {}, startSetting = 1) }
    }

    @Test
    fun aboutButton() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        val api = Jellyfin(Session(ScreensTest.MemoryPrefs()), "Test")
        val settings = Settings(ScreensTest.MemoryPrefs()).apply { filmFacts = Settings.FilmFacts.Sheet }
        ScreensTest.paintScene(dir, "pic_about_pc", 1600, 900, 1f, false) { SettingsScreen(api, settings, {}, startSetting = 3) }
    }
}

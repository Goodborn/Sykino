// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Settings
import app.sykino.client.data.Settings.HomeRowKind.Genres
import app.sykino.client.data.Settings.HomeRowKind.Recent
import app.sykino.client.data.Settings.HomeRowKind.Resume
import app.sykino.client.data.Settings.HomeRowKind.Shows
import app.sykino.client.data.Settings.HomeRowKind.TopNew
import kotlin.test.Test
import kotlin.test.assertEquals

/** A fresh phone or PC starts with the chosen look; a TV, and an install already there, keep theirs. */
class SettingsDefaultsTest {
    @Test
    fun freshPhoneOrPc() {
        val prefs = ScreensTest.MemoryPrefs()
        Settings(prefs)
        // read back as the next start sees it, not just as this one holds it
        val s = Settings(prefs)
        assertEquals(true, s.showTitles)
        assertEquals(true, s.tallPosters)
        assertEquals(Settings.FilmDetails.Badges, s.filmDetails)
        assertEquals(listOf(Resume, TopNew, Recent, Genres, Shows), s.homeOrder)
        assertEquals(false, s.performance, "Beautify stays on")
    }

    @Test
    fun freshTvKeepsItsOwn() {
        val s = Settings(ScreensTest.MemoryPrefs(), tv = true)
        assertEquals(false, s.showTitles)
        assertEquals(false, s.tallPosters)
        assertEquals(Settings.FilmDetails.Tags, s.filmDetails)
        assertEquals(listOf(Resume, TopNew, Recent, Genres, Shows), s.homeOrder)
        assertEquals(true, s.performance, "animations off on a TV")
    }

    @Test
    fun installAlreadyThereIsLeftAlone() {
        val prefs = ScreensTest.MemoryPrefs().apply { putString("homeOrder", "Resume,Recent,TopNew,Genres,Shows"); putBoolean("recentUpDone", true) }
        val s = Settings(prefs)
        assertEquals(false, s.showTitles)
        assertEquals(false, s.tallPosters)
        assertEquals(Settings.FilmDetails.Tags, s.filmDetails)
        // Continue watching and Top new releases go to the top once, on every device
        assertEquals(listOf(Resume, TopNew, Recent, Genres, Shows), s.homeOrder)
    }

    @Test
    fun orderPickedAfterwardsSticks() {
        val prefs = ScreensTest.MemoryPrefs().apply { putString("homeOrder", "Genres,Recent,Resume,TopNew,Shows"); putBoolean("recentUpDone", true) }
        val s = Settings(prefs)
        assertEquals(listOf(Resume, TopNew, Genres, Recent, Shows), s.homeOrder)
        s.homeOrder = listOf(Recent, Resume, TopNew, Genres, Shows)
        assertEquals(listOf(Recent, Resume, TopNew, Genres, Shows), Settings(prefs).homeOrder)
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Updater
import kotlin.test.Test
import kotlin.test.assertEquals

/** Admin-only release notes reach admins only. */
class NotesTest {
    private val notes = "New: Skip intro with a button\nAdmin New: Server admin > Features shows the server setup\nTweak: Security update"

    @Test fun peopleSeeTheirs() = assertEquals("New: Skip intro with a button\nTweak: Security update", Updater.forAudience(notes, admin = false))
    @Test fun adminsSeeEverything() = assertEquals(
        "New: Skip intro with a button\nNew: Server admin > Features shows the server setup\nTweak: Security update", Updater.forAudience(notes, admin = true))
    @Test fun neverEmpty() = assertEquals("Tweak: Performance and stability improvements", Updater.forAudience("Admin New: Only for admins", admin = false))

    @Test fun stutterMeansConstantDrops() {
        assertEquals(true, keepsStuttering(listOf(4, 5, 3, 6, 4)), "steady drops every second")
        assertEquals(false, keepsStuttering(listOf(0, 60, 0, 0, 0)), "one bad moment")
        assertEquals(false, keepsStuttering(listOf(5, 5, 0, 5, 5)), "a gap: not constant")
        assertEquals(false, keepsStuttering(listOf(1, 1, 1, 1, 1)), "a few frames, not stutter")
        assertEquals(false, keepsStuttering(listOf(9, 9, 9)), "not long enough yet")
    }

    @Test fun frozenPictureAndQuietRestarts() {
        assertEquals(true, pictureFrozen(listOf(24, 0, 0, 0, 0)), "no picture for four seconds")
        assertEquals(false, pictureFrozen(listOf(0, 0, 0)), "not long enough yet")
        assertEquals(false, pictureFrozen(listOf(0, 0, 3, 0)), "a slow scene still moves")
        assertEquals(true, mayHealQuietly(emptyList(), 1_000_000), "first time")
        assertEquals(true, mayHealQuietly(listOf(990_000), 1_000_000), "once just now")
        assertEquals(false, mayHealQuietly(listOf(900_000, 990_000), 1_000_000), "twice in two minutes: say so")
        assertEquals(true, mayHealQuietly(listOf(100_000, 200_000), 1_000_000), "long ago")
    }

    @Test fun nextEpisodeStartsLikeOpenedAgain() {
        assertEquals(true, needsFreshPlayer("ep1", "ep2"), "on to the next episode: a fresh player")
        assertEquals(false, needsFreshPlayer("ep1", "ep1"), "the same moment again keeps it")
        assertEquals(false, needsFreshPlayer(null, "ep1"), "the first one already has one")
        assertEquals("ep2-file", restartSource("ep2-file", false, "ep1-file", "ep2", "ep1"), "the version playing now")
        assertEquals(null, restartSource(null, false, "ep1-file", "ep2", "ep1"), "the first episode's pick never goes to the next")
        assertEquals("ep1-file", restartSource(null, false, "ep1-file", "ep1", "ep1"), "the pick, for the episode it was made on")
        assertEquals("ep1-file", restartSource("ep1", true, "ep1-file", "ep1", "ep1"), "a downloaded copy isn't a server version")
    }

    @Test fun pickedTracksFindTheirPlaceInThePlayer() {
        fun st(i: Int, type: String, ext: Boolean = false) = app.sykino.client.data.Stream(i, type, "", "eng", "aac", isExternal = ext)
        val source = app.sykino.client.data.Source("s", "", "hevc", 1920, 1080, null, 24.0, 0,
            audio = listOf(st(1, "Audio"), st(2, "Audio")),
            subtitles = listOf(st(3, "Subtitle"), st(4, "Subtitle"), st(9, "Subtitle", ext = true)))
        assertEquals(1, audioOrdinal(source, 2), "second sound track")
        assertEquals(1, subtitleOrdinal(source, 4), "second subtitles inside the file")
        assertEquals(2, subtitleOrdinal(source, 9), "separate file comes after the file's own")
        assertEquals(null, audioOrdinal(source, 7))
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.TimedLine
import app.sykino.client.data.activeLines
import app.sykino.client.data.parseSrtTimed
import app.sykino.client.data.timedSubtitles
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SubtitleTimingTest {
    private val srt = "1\r\n00:00:02,000 --> 00:00:06,500\r\n<i>Hello</i> there\r\nsecond row\r\n\r\n2\n00:01:00.250 --> 00:01:03,000\n{\\an8}Up top\n"

    @Test
    fun parsesStartsEndsAndRows() {
        val lines = parseSrtTimed(srt)
        assertEquals(listOf(TimedLine(2_000, 6_500, "Hello there\nsecond row"), TimedLine(60_250, 63_000, "Up top")), lines)
    }

    @Test
    fun shiftsBothWays() {
        val lines = parseSrtTimed(srt)
        // on time: 0:03 shows the first line, 0:07 nothing
        assertEquals(1, activeLines(lines, 3_000, 0).size)
        assertTrue(activeLines(lines, 7_000, 0).isEmpty())
        // 1.5 s later: the first line is still up at 0:07 and not yet at 0:03
        assertEquals(1, activeLines(lines, 7_000, 1_500).size)
        assertTrue(activeLines(lines, 3_000, 1_500).isEmpty())
        // 1.5 s earlier: the first line is already up at 0:01
        assertEquals(1, activeLines(lines, 1_000, -1_500).size)
    }

    /** The server hands over the test film's .srt as timed lines (needs a test server). */
    @Test
    fun fromTheServer(): Unit = runBlocking {
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
        // jb-v2-test has it (tools/test-server.sh); other test servers skip this
        val film = api.library("Movie", 0, term = "Test Film", limit = 1).first.firstOrNull() ?: return@runBlocking
        val lines = api.timedSubtitles(film.id, null, "en")
        assertEquals(listOf(TimedLine(2_000, 6_000, "Hello from the test film."), TimedLine(40_000, 45_000, "Still here.")), lines)
        // two-letter and three-letter codes are the same language
        assertEquals(lines, api.timedSubtitles(film.id, null, "eng"))
    }
}

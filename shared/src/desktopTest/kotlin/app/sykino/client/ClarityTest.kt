// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Clarity against a real server: Full plays the file as it is, a smaller Clarity gets a conversion no
 * bigger than asked for. Only with JB_TEST_SERVER, JB_TEST_ADMIN, JB_TEST_ADMIN_PASS and a 1080p film
 * in its Movies library.
 */
class ClarityTest {
    @Test
    fun smallerClarityConvertsDown() = runBlocking {
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
        // the library scan may still be running
        var film: app.sykino.client.data.Item? = null
        repeat(60) {
            film = api.itemsOf("/Items?userId=${api.session.userId}&Recursive=true&IncludeItemTypes=Movie&Fields=MediaSources,MediaStreams")
                .firstOrNull { (it.sources.firstOrNull()?.height ?: 0) >= 1080 }
            if (film != null) return@repeat
            delay(2000)
        }
        val f = film ?: error("no 1080p film on the server")
        val full = api.playbackInfo(f)
        println("Full: converted=${full.converted} url=${full.url}")
        assertFalse(full.converted, "Full plays the file as it is")
        val small = api.playbackInfo(f, clarity = Settings.Clarity.Q720)
        println("720p: converted=${small.converted} why=${small.why} url=${small.url}")
        assertTrue(small.converted, "720p converts a 1080p film")
        val q = small.url.lowercase()
        assertTrue("maxheight=720" in q || "maxwidth=1280" in q || "height=720" in q || "width=1280" in q, "no bigger than 720p: ${small.url}")
        val same = api.playbackInfo(f, clarity = Settings.Clarity.Q1080)
        assertFalse(same.converted, "1080p leaves a 1080p film as it is")
        api.stopConversion(small)
    }
}

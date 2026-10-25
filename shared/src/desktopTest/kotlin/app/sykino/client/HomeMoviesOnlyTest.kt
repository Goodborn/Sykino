// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Home is films only: a half-watched episode and a server's new episodes stay on the Shows tab, and the banner
 * picks films. JB_TEST_SERVER / JB_TEST_USER / JB_TEST_PASS for a profile on a server with series (jb-v2-test's Kids).
 */
class HomeMoviesOnlyTest {
    @Test
    fun noSeriesOnHome() = runBlocking {
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        val api = Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "Test") }, "Home test")
        assertTrue(api.login(System.getenv("JB_TEST_USER") ?: "Kids", System.getenv("JB_TEST_PASS") ?: "") == null)
        val u = api.session.userId
        val episode = api.itemsOf("/Items?userId=$u&Recursive=true&IncludeItemTypes=Episode&Limit=1&Fields=${Jellyfin.FIELDS}").firstOrNull()
            ?: return@runBlocking
        // half watched: it would be in Continue watching
        api.post("/UserItems/${episode.id}/UserData?userId=$u", JSONObject().put("PlaybackPositionTicks", episode.runTimeTicks / 2))
        try {
            val rows = api.homeRows()
            println("rows ${rows.map { r -> r.title to r.items.map { "${it.type} ${it.name}" } }}")
            assertTrue(rows.isNotEmpty(), "Home has rows")
            assertTrue(rows.all { r -> r.items.all { it.type == "Movie" } }, "films only")
            assertTrue(api.randomBackdrops(types = "Movie").all { it.type == "Movie" }, "banner films only")
        } finally {
            api.post("/UserItems/${episode.id}/UserData?userId=$u", JSONObject().put("PlaybackPositionTicks", 0))
        }
    }
}

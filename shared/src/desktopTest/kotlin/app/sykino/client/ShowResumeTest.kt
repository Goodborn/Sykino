// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals

/** A show's page offers Resume on the episode left half-watched, not Next Up's pick after the last finished one. */
class ShowResumeTest {
    @Test
    fun aHalfWatchedEpisodeBeatsNextUp() {
        var lastPosition = 600_000_000L   // E3 half-watched, after E1 was finished
        fun ep(n: Int, position: Long = 0) = JSONObject().put("Id", "e$n").put("Name", "Episode $n").put("Type", "Episode")
            .put("SeriesId", "show").put("ParentIndexNumber", 1).put("IndexNumber", n).put("RunTimeTicks", 1_200_000_000L)
            .put("UserData", JSONObject().put("PlaybackPositionTicks", position))
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val items = when (ex.requestURI.path) {
                    "/Shows/NextUp" -> listOf(ep(2))
                    "/Items" -> listOf(ep(3, lastPosition))
                    else -> emptyList()
                }
                val body = JSONObject().put("Items", JSONArray(items)).toString().toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            start()
        }
        try {
            val prefs = ScreensTest.MemoryPrefs().apply {
                putString("serverUrl", "http://127.0.0.1:${server.address.port}"); putString("serverId", "s"); putString("token", "t")
                putString("userId", "u1"); putString("userName", "Mia"); putString("deviceId", "tv")
            }
            val api = Jellyfin(Session(prefs), "Test")
            val show = Item.from(JSONObject().put("Id", "show").put("Name", "Show").put("Type", "Series"))
            runBlocking {
                assertEquals("e3", api.playable(show)?.id)
                // the last one touched was finished: carry on with Next Up
                lastPosition = 0
                assertEquals("e2", api.playable(show)?.id)
            }
        } finally { server.stop(0) }
    }

    /** Jellyfin forgets a stop in an episode's first 5%; this device remembers it, so it doesn't start at the intro again. */
    @Test
    fun anEarlyStopIsRememberedHere() {
        var played = false
        // the server has no position for E3: it was stopped 1½ minutes into a 60-minute episode
        fun ep3() = JSONObject().put("Id", "e3").put("Name", "Episode 3").put("Type", "Episode")
            .put("SeriesId", "show").put("ParentIndexNumber", 1).put("IndexNumber", 3).put("RunTimeTicks", 36_000_000_000L)
            .put("UserData", JSONObject().put("PlaybackPositionTicks", 0).put("Played", played))
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val body = (if (ex.requestURI.path == "/Items/e3") ep3()
                    else JSONObject().put("Items", JSONArray(if (ex.requestURI.path == "/Items") listOf(ep3()) else emptyList()))).toString().toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            start()
        }
        try {
            val prefs = ScreensTest.MemoryPrefs().apply {
                putString("serverUrl", "http://127.0.0.1:${server.address.port}"); putString("serverId", "s"); putString("token", "t")
                putString("userId", "u1"); putString("userName", "Mia"); putString("deviceId", "tv")
            }
            val show = Item.from(JSONObject().put("Id", "show").put("Name", "Show").put("Type", "Series"))
            val info = app.sykino.client.data.PlayInfo("x", "e3", "p", 0.0, emptyList())
            runBlocking {
                val api = Jellyfin(Session(prefs), "Test")
                api.report(Jellyfin.Report.Stop, Item.from(ep3()), info, 90_000, false)
                assertEquals(900_000_000L, api.playable(show)?.positionTicks)
                // still there after the app starts again, on the episode's own page too
                val again = Jellyfin(Session(prefs), "Test")
                assertEquals(900_000_000L, again.item("e3")?.positionTicks)
                // another profile on this TV didn't watch it
                prefs.putString("userId", "u2")
                assertEquals(0L, Jellyfin(Session(prefs), "Test").item("e3")?.positionTicks)
                prefs.putString("userId", "u1")
                // finished since on another device: the server's word counts, and the early stop is gone
                played = true
                assertEquals(0L, again.item("e3")?.positionTicks)
                played = false
                assertEquals(0L, again.item("e3")?.positionTicks)
                // stopped within the first seconds: nothing worth keeping
                again.report(Jellyfin.Report.Stop, Item.from(ep3()), info, 4_000, false)
                assertEquals(0L, again.item("e3")?.positionTicks)
            }
        } finally { server.stop(0) }
    }
}

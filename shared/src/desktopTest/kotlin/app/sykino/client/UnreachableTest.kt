// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.PlayInfo
import app.sykino.client.data.Session
import app.sykino.client.data.WatchChanged
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * A server that can't be asked is never taken for one with nothing on it: a long list keeps its place and Home keeps
 * its rows (both try again), instead of ending early or saying there are no films. And a film stopped in the player
 * says so, for the pages that stay built under it.
 */
class UnreachableTest {
    private fun api(address: String): Jellyfin {
        val prefs = ScreensTest.MemoryPrefs().apply {
            putString("serverUrl", address); putString("serverId", "s"); putString("token", "t")
            putString("userId", "u1"); putString("userName", "Mia"); putString("deviceId", "tv")
        }
        return Jellyfin(Session(prefs), "Test")
    }

    /** A server that answers everything with [body]. */
    private fun <T> withServer(body: String, block: suspend (Jellyfin) -> T): T {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val bytes = body.toByteArray()
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            start()
        }
        try { return runBlocking { block(api("http://127.0.0.1:${server.address.port}")) } } finally { server.stop(0) }
    }

    @Test
    fun aServerThatDoesntAnswerIsNotAnEmptyOne() = runBlocking {
        // nobody answers on this address
        val api = api("http://127.0.0.1:9")
        assertNull(api.libraryPage("Movie", 0), "a page that couldn't be asked for")
        assertEquals(emptyList<Item>() to 0, api.library("Movie", 0), "the plain call still gives nothing")
        assertNull(api.homeRowsOrNull(), "Home's rows that couldn't be asked for")
        assertEquals(emptyList(), api.homeRows())
    }

    @Test
    fun anEmptyServerIsNotAnUnreachableOne() {
        withServer(JSONObject().put("Items", JSONArray()).put("TotalRecordCount", 0).toString()) { api ->
            assertEquals(emptyList<Item>() to 0, assertNotNull(api.libraryPage("Movie", 0), "the server answered: nothing there"))
            assertEquals(emptyList(), assertNotNull(api.homeRowsOrNull(), "the server answered: no rows"))
        }
    }

    @Test
    fun aStoppedFilmSaysTheWatchingChanged() {
        withServer("{}") { api ->
            val film = Item.from(JSONObject().put("Id", "f").put("Name", "Film").put("Type", "Movie").put("RunTimeTicks", 60_000_000_000L))
            val info = PlayInfo("http://x/film.mkv", "f", "p", 0.0, emptyList())
            val before = WatchChanged.version
            api.report(Jellyfin.Report.Progress, film, info, 30_000, false)
            assertEquals(before, WatchChanged.version, "a film still playing changes nothing for the pages")
            api.report(Jellyfin.Report.Stop, film, info, 30_000, false)
            assertEquals(before + 1, WatchChanged.version, "a stop is said once, after the server has it")
        }
    }
}

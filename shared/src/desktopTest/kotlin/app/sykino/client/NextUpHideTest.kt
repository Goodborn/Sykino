// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.hideFromNextUp
import app.sykino.client.data.hiddenNextUp
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Next up's ×: the episode leaves Home and stays gone (kept with the person's preferences on the server). */
class NextUpHideTest {
    @Test
    fun aRemovedEpisodeStaysOffNextUp() {
        var stored = JSONObject()
        fun ep(id: String, n: Int) = JSONObject().put("Id", id).put("Name", "Episode $n").put("Type", "Episode")
            .put("SeriesId", "show$id").put("SeriesName", "Show $id").put("ParentIndexNumber", 1).put("IndexNumber", n)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val path = ex.requestURI.path
                val body = when {
                    path.startsWith("/DisplayPreferences") && ex.requestMethod == "POST" -> { stored = JSONObject(ex.requestBody.readBytes().decodeToString()); "" }
                    path.startsWith("/DisplayPreferences") -> stored.toString()
                    path == "/Shows/NextUp" -> JSONObject().put("Items", JSONArray(listOf(ep("a", 3), ep("b", 7)))).toString()
                    path == "/UserViews" || path.startsWith("/UserItems/Resume") -> JSONObject().put("Items", JSONArray()).toString()
                    else -> JSONObject().put("Items", JSONArray()).toString()
                }.toByteArray()
                ex.sendResponseHeaders(if (body.isEmpty()) 204 else 200, if (body.isEmpty()) -1 else body.size.toLong())
                if (body.isNotEmpty()) ex.responseBody.use { it.write(body) } else ex.close()
            }
            start()
        }
        try {
            val prefs = ScreensTest.MemoryPrefs().apply {
                putString("serverUrl", "http://127.0.0.1:${server.address.port}"); putString("serverId", "s"); putString("token", "t")
                putString("userId", "u1"); putString("userName", "Mia"); putString("deviceId", "tv")
            }
            val api = Jellyfin(Session(prefs), "Test")
            runBlocking {
                fun nextUp(rows: List<app.sykino.client.data.HomeRow>) = rows.first { it.key == "nextup" }.items.map { it.id }
                assertEquals(listOf("a", "b"), nextUp(api.homeRows()))
                val first = api.homeRows().first { it.key == "nextup" }.items.first()
                assertTrue(api.hideFromNextUp(first))
                assertEquals(setOf("a"), api.hiddenNextUp())
                assertEquals(listOf("b"), nextUp(api.homeRows()))
                // other preferences on the server are kept
                assertTrue(stored.getString("Id") == "sykino")
            }
        } finally { server.stop(0) }
    }
}

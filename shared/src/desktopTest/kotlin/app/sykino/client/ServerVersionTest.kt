// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals

/** What the app turns on by the server's version: Jellyfin 12.2's copied Dolby Vision 8 picture, and nothing older. */
class ServerVersionTest {
    private fun at(version: String, check: suspend (Jellyfin) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/System/Info/Public") { ex ->
                val body = """{"ProductName":"Jellyfin Server","Id":"x","ServerName":"t","Version":"$version"}""".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) }
            }
            start()
        }
        try {
            val api = Jellyfin(Session(ScreensTest.MemoryPrefs()).apply { setServer("http://127.0.0.1:${server.address.port}", "t") }, "Test")
            runBlocking { check(api) }
        } finally { server.stop(0) }
    }

    @Test
    fun readsTheVersion() {
        for ((version, newEnough) in listOf("10.11.5" to false, "12.0.0" to false, "12.1.0" to false, "12.2.0" to true, "12.10.1" to true, "13.0.0" to true))
            at(version) { assertEquals(newEnough, it.serverAtLeast(12, 2), version) }
    }
}

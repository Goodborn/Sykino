// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TypedAddressTest {
    private val api = Jellyfin(Session(ScreensTest.MemoryPrefs()), "Test")

    @Test
    fun whereATypedAddressMayLead() {
        assertEquals(listOf("http://192.168.1.5:8096", "https://192.168.1.5", "https://192.168.1.5:8920", "http://192.168.1.5"), api.typedAddresses(" 192.168.1.5/ "))
        assertEquals("https://films.example.com/jellyfin", api.typedAddresses("films.example.com/jellyfin")[1])
        assertEquals(listOf("http://nas:9000", "https://nas:9000"), api.typedAddresses("nas:9000"))
        assertEquals("https://films.example.com", api.typedAddresses("http://films.example.com").first(), "straight at where it sends people anyway")
        assertEquals(listOf("https://a.b", "https://a.b:8920"), api.typedAddresses("https://a.b/web/index.html#/home"))
        assertEquals(listOf("http://127.0.0.1:8096"), api.typedAddresses("http://127.0.0.1:8096"))
        assertEquals(emptyList(), api.typedAddresses("  "))
    }

    @Test
    fun nobodyThereSaysSo() = runBlocking { assertNull(api.probeTyped("127.0.0.1:9")) }

    /** A question asked before a change and answered after it must not be what the next one gets. */
    @Test
    fun anAnswerFromBeforeAChangeIsNotKept() = runBlocking {
        var value = "old"
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = java.util.concurrent.Executors.newCachedThreadPool()
            createContext("/") { ex ->
                ex.requestBody.readBytes()
                val said = value
                if (ex.requestMethod == "GET" && said == "old") Thread.sleep(400) else if (ex.requestMethod == "POST") value = "new"
                val out = """{"CustomCss":"$said"}""".toByteArray()
                ex.sendResponseHeaders(200, out.size.toLong()); ex.responseBody.use { it.write(out) }
            }
            start()
        }
        val prefs = ScreensTest.MemoryPrefs().apply { putString("serverUrl", "http://127.0.0.1:${server.address.port}"); putString("token", "t"); putString("userId", "u"); putString("serverId", "s") }
        val a = Jellyfin(Session(prefs), "Test")
        val slow = async(kotlinx.coroutines.Dispatchers.IO) { a.getObj("/Branding/Configuration").optString("CustomCss") }
        delay(150)
        a.post("/System/Configuration/branding", app.sykino.json.JSONObject())
        assertEquals("new", a.getObj("/Branding/Configuration").optString("CustomCss"), "asked anew, not joined to the old question")
        assertEquals("old", slow.await())
        assertEquals("new", a.getObj("/Branding/Configuration").optString("CustomCss"), "nor kept from it")
        server.stop(0)
    }
}

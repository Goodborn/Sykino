// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.cast.CastRelay
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The film passed on from this device for a TV that can't open the server: JB_TEST_SERVER / JB_TEST_USER / JB_TEST_PASS,
 * JB_RELAY_TV = an address on a private network of this PC standing in for the TV (e.g. 172.17.0.2 on docker0).
 */
class CastRelayTest {
    private fun open(url: String, method: String = "GET", range: String? = null) = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        range?.let { setRequestProperty("Range", it) }
        connectTimeout = 5000; readTimeout = 30_000
    }

    /**
     * Something on the Wi-Fi opening connection after connection and saying nothing gets its share and no more: the
     * TV (another address) is still served, and the silent ones are let go by themselves. JB_RELAY_TV as above,
     * JB_RELAY_OTHER = another address of this PC the "something else" connects from (e.g. 127.0.0.1).
     */
    @Test
    fun aFloodFromOneDeviceLeavesTheTvItsShare() {
        val server = System.getenv("JB_TEST_SERVER") ?: return
        val tv = System.getenv("JB_RELAY_TV") ?: return
        val other = System.getenv("JB_RELAY_OTHER") ?: "127.0.0.1"
        val relay = assertNotNull(CastRelay.open(server, tv, ::println))
        relay.use { r ->
            val port = java.net.URI(r.base).port
            // 80 silent connections from the other address: more than its share, fewer threads than that are made
            val before = Thread.getAllStackTraces().keys.count { it.name == "cast-relay-req" }
            val silent = (1..80).mapNotNull { runCatching { java.net.Socket().apply { bind(java.net.InetSocketAddress(other, 0)); connect(java.net.InetSocketAddress(other, port), 3000) } }.getOrNull() }
            Thread.sleep(500)
            val held = Thread.getAllStackTraces().keys.count { it.name == "cast-relay-req" } - before
            println("silent connections made: ${silent.size}, relay threads held: $held")
            assertTrue(held <= app.sykino.client.cast.JvmCastRelay.PER_DEVICE, "one device held $held threads")
            // the TV's own address is served meanwhile
            assertEquals(200, open("${r.base}/System/Info/Public").responseCode)
            // and the silent ones are dropped after 15 s, so that device is served again too
            Thread.sleep(16_500)
            val after = Thread.getAllStackTraces().keys.count { it.name == "cast-relay-req" } - before
            println("after 16 s: $after threads still held")
            assertTrue(after <= 1, "silent connections were kept: $after")
            silent.forEach { runCatching { it.close() } }
        }
    }

    @Test
    fun passesTheFilmOn() {
        val server = System.getenv("JB_TEST_SERVER") ?: return
        val tv = System.getenv("JB_RELAY_TV") ?: return
        val api = Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "Test") }, "Relay test")
        runBlocking { assertTrue(api.login(System.getenv("JB_TEST_USER") ?: "Mia", System.getenv("JB_TEST_PASS") ?: "") == null) }
        val relay = assertNotNull(CastRelay.open(server, tv, ::println))
        relay.use { r ->
            println("relay at ${r.base}")
            assertTrue(!r.base.contains("127.0.0.1"))
            val info = open("${r.base}/System/Info/Public")
            assertEquals(200, info.responseCode)
            assertTrue(info.inputStream.reader().readText().contains("\"Id\""))
            // only with the secret, only to read
            assertEquals(404, open(r.base.substringBeforeLast('/') + "/nope/System/Info/Public").responseCode)
            assertEquals(404, open("${r.base}/System/Info/Public", "POST").apply { doOutput = true; outputStream.close() }.responseCode)
            // a jump in the film: a piece of the file, as the TV asks for it
            val s = api.session
            val items = runBlocking { api.getObj("/Users/${s.userId}/Items?Recursive=true&IncludeItemTypes=Movie&Limit=1") }
            val id = items.getJSONArray("Items").getJSONObject(0).getString("Id")
            val part = open("${r.base}/Videos/$id/stream?static=true&ApiKey=${s.token}", range = "bytes=1000-1999")
            assertEquals(206, part.responseCode)
            assertEquals(1000, part.inputStream.readBytes().size)
            assertTrue(part.getHeaderField("Content-Range")?.startsWith("bytes 1000-1999/") == true)
            // Chromecast needs the permission header on every answer
            assertEquals("*", open("${r.base}/System/Info/Public").getHeaderField("Access-Control-Allow-Origin"))
            // a DLNA TV's question about the file goes through (the server may or may not answer it)
            val dlna = open("${r.base}/Videos/$id/stream?static=true&ApiKey=${s.token}", "HEAD").apply { setRequestProperty("getcontentFeatures.dlna.org", "1") }
            assertTrue(dlna.responseCode in 200..299)
            // never for the VPN: a connection from a Tailscale address is dropped
            System.getenv("JB_RELAY_VPN")?.let { vpn ->
                val port = java.net.URI(r.base).port
                val refused = runCatching { open("http://$vpn:$port/${r.base.substringAfterLast('/')}/System/Info/Public").responseCode }
                assertTrue(refused.isFailure, "relay answered over the VPN")
            }
        }
    }
}

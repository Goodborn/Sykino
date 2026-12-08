// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Discovery
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.TAILSCALE_MARK
import kotlinx.coroutines.runBlocking
import app.sykino.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A server keeps its Tailscale addresses (a comment in Jellyfin's custom CSS), so every device learns
 * them at home and can switch to them away. The server part runs against a throwaway test server
 * only (JB_TEST_SERVER, JB_TEST_ADMIN, JB_TEST_ADMIN_PASS, JB_TEST_USER, JB_TEST_USER_PASS).
 */
class TailscaleShareTest {
    private val server = System.getenv("JB_TEST_SERVER")

    @Test
    fun readsTheMark() {
        val css = "body { color: red }\n/* sykino-tailscale: http://box.tail1234.ts.net:8096 http://100.101.102.103:8096 */"
        assertEquals("http://box.tail1234.ts.net:8096 http://100.101.102.103:8096", TAILSCALE_MARK.find(css)?.groupValues?.get(1))
        assertEquals("body { color: red }", css.replace(TAILSCALE_MARK, "").trim())
    }

    private fun api(): Jellyfin {
        val id = JSONObject(java.net.URI("$server/System/Info/Public").toURL().readText()).getString("Id")
        return Jellyfin(Session(MemoryPrefs()).apply { setServer(server!!, "test", id) }, "test")
    }

    @Test
    fun everyDeviceLearnsTheServersTailscale() = runBlocking {
        if (server == null) return@runBlocking
        val own = Discovery.ownTailscale()
        if (own.isEmpty()) return@runBlocking   // this PC isn't in a Tailscale network
        val admin = api()
        assertEquals(null, admin.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS") ?: ""))
        val before = admin.getObj("/System/Configuration/branding")
        try {
            // the test server runs on this PC, so the admin's app saves this PC's own Tailscale addresses
            admin.learnTailscale()
            val port = java.net.URI(server).port
            assertEquals(own.map { "http://$it:$port" }, admin.savedTailscale())
            // (without Sykino's own note, which an earlier run may have left with other addresses)
            assertTrue(admin.getObj("/System/Configuration/branding").optString("CustomCss")
                .contains(before.optString("CustomCss").replace(TAILSCALE_MARK, "").trim()), "the admin's own custom CSS is kept")
            // and nothing of it is left where anyone could read it without signing in
            val public = app.sykino.sys.JvmHttp.client.newCall(okhttp3.Request.Builder().url("$server/Branding/Css").build()).execute().use { it.body.string() }
            assertTrue("sykino-tailscale" !in public && "sykino-seerr" !in public, "public CSS: $public")
            // someone else's app picks them up, without being an admin
            val other = api()
            assertEquals(null, other.login(System.getenv("JB_TEST_USER") ?: "", System.getenv("JB_TEST_USER_PASS") ?: ""))
            other.learnTailscale()
            val id = other.session.serverId
            assertTrue(own.all { "http://$it:$port" in other.session.addresses(id) }, "learned: ${other.session.addresses(id)}")
        } finally {
            admin.post("/System/Configuration/branding", before)
        }
    }
}

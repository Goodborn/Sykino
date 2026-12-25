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
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A server that no longer knows this device's sign-in sends it back to sign in; one that paused a profile still says so. */
class ForgottenSignInTest {
    private var asked: (String) -> Unit = {}
    private fun run(users: String, admin: Boolean, block: suspend (Jellyfin) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                asked(ex.requestURI.path)
                val open = ex.requestURI.path == "/Users/Public"
                val out = (if (open) users else "").toByteArray()
                ex.sendResponseHeaders(if (open) 200 else 401, if (out.isEmpty()) -1 else out.size.toLong())
                ex.responseBody.use { it.write(out) }
            }
            start()
        }
        val prefs = ScreensTest.MemoryPrefs().apply {
            putString("serverUrl", "http://127.0.0.1:${server.address.port}"); putString("serverId", "s"); putString("token", "t")
            putString("userId", "u1"); putString("userName", "Mia"); putString("deviceId", "tv")
        }
        val api = Jellyfin(Session(prefs), "Test")
        api.session.markAdmin(admin)
        try { runBlocking { block(api) } } finally { server.stop(0) }
    }
    private fun mia(paused: Boolean) = """[{"Id":"u1","Name":"Mia","Policy":{"IsAdministrator":false,"IsDisabled":$paused}}]"""

    @Test
    fun aForgottenProfileSignsInAgain() = run(mia(false), admin = false) { api ->
        assertNull(api.checkRest())
        assertEquals(true, api.signedOutThere); assertNull(api.resting, "not told it was paused")
    }

    @Test
    fun aForgottenOwnerSignsInAgain() = run(mia(false), admin = true) { api ->
        assertEquals(true, api.checkRest()); assertEquals(false, api.signedOutThere, "nothing was refused yet")
        assertNull(api.homeRowsOrNull())
        api.checkRest()
        assertEquals(true, api.signedOutThere)
    }

    /** Two checks at once: the first signs out while the second still waits for its answer, which said "paused". */
    @Test
    fun signedOutMeanwhileIsNotPaused() {
        for (at in listOf("/Users/Me", "/Users/Public")) run(mia(false), admin = false) { api ->
            asked = { if (it == at) api.session.setUser("", "", "") }
            assertNull(api.checkRest(), at)
            assertNull(api.resting, "not told it was paused ($at)")
        }
    }

    @Test
    fun aPausedProfileIsToldSo() = run(mia(true), admin = false) { api ->
        assertEquals(false, api.checkRest())
        assertEquals(true, assertNotNull(api.resting).paused); assertEquals(false, api.signedOutThere)
    }
}

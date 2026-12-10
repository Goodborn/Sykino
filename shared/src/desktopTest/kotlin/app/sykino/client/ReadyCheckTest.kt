// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.ReadyCheck
import app.sykino.client.data.Service
import app.sykino.client.data.ServiceLink
import app.sykino.client.data.SeerrClient
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReadyCheckTest {
    private class MemoryPrefs : Prefs {
        val m = mutableMapOf<String, Any?>()
        override fun getString(key: String, def: String?) = m[key] as String? ?: def
        override fun putString(key: String, value: String?) { m[key] = value }
        override fun getBoolean(key: String, def: Boolean) = m[key] as Boolean? ?: def
        override fun putBoolean(key: String, value: Boolean) { m[key] = value }
        override fun getInt(key: String, def: Int) = m[key] as Int? ?: def
        override fun putInt(key: String, value: Int) { m[key] = value }
        @Suppress("UNCHECKED_CAST") override fun getStringSet(key: String) = m[key] as Set<String>? ?: emptySet()
        override fun putStringSet(key: String, value: Set<String>) { m[key] = value }
    }

    /** A Seerr that answers with whatever [requests] holds: (id, request status, media status, tmdb id). */
    /** [tmdbDown]: Seerr can't reach TMDB, so its film and show pages fail; [onServer]: requests carry a Jellyfin id. */
    private fun serve(tmdbDown: () -> Boolean = { false }, onServer: Boolean = false, requests: () -> List<List<Int>>): Pair<HttpServer, SeerrClient> {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        fun reply(e: com.sun.net.httpserver.HttpExchange, body: String) {
            val b = body.toByteArray(); e.responseHeaders.add("Content-Type", "application/json"); e.sendResponseHeaders(200, b.size.toLong()); e.responseBody.use { it.write(b) }
        }
        s.createContext("/api/v1/auth/me") { reply(it, """{"id":7,"displayName":"Mia","permissions":0}""") }
        fun down(e: com.sun.net.httpserver.HttpExchange) = tmdbDown().also { if (it) { e.sendResponseHeaders(500, -1); e.close() } }
        s.createContext("/api/v1/movie") { e -> if (!down(e)) reply(e, """{"id":${e.requestURI.path.substringAfterLast('/')},"title":"Film ${e.requestURI.path.substringAfterLast('/')}"}""") }
        s.createContext("/api/v1/tv") { e -> if (!down(e)) reply(e, """{"id":${e.requestURI.path.substringAfterLast('/')},"name":"Show ${e.requestURI.path.substringAfterLast('/')}"}""") }
        s.createContext("/api/v1/request") { e ->
            assertTrue(e.requestURI.query.contains("requestedBy=7"), "only their own requests are asked for")
            reply(e, """{"results":[""" + requests().joinToString(",") { (id, st, media, tmdb) ->
                """{"id":$id,"status":$st,"media":{"tmdbId":$tmdb,"mediaType":"${if (tmdb >= 9000) "tv" else "movie"}","status":$media${if (onServer) ""","jellyfinMediaId":"jf$tmdb"""" else ""}},"requestedBy":{"id":7,"displayName":"Mia"},"modifiedBy":{"id":${if (st == 2 && tmdb % 2 == 1) 1 else 7}}}""" } + "]}")
        }
        s.start()
        return s to SeerrClient(ServiceLink(Service.Seerr, "http://127.0.0.1:${s.address.port}", key = "k"))
    }

    @Test fun tellsOnceWhenARequestBecomesReady() = runBlocking {
        var list = listOf(listOf(1, 2, 5, 100), listOf(2, 2, 3, 200))   // one already here, one coming
        val (server, seerr) = serve { list }
        val check = ReadyCheck(MemoryPrefs(), "srv", "mia")
        // the first look only learns what is there: nothing is announced, but one is still on its way
        val first = check.look(seerr)!!
        assertTrue(first.fresh.isEmpty()); assertTrue(first.waiting)
        // the second film arrives
        list = listOf(listOf(1, 2, 5, 100), listOf(2, 2, 5, 200))
        val second = check.look(seerr)!!
        assertEquals(listOf("Film 200"), second.fresh.map { it.title }); assertFalse(second.waiting)
        assertEquals("Film 200 is ready to watch", ReadyCheck.sentence(second.fresh))
        // not told yet: it is offered again; once told, never again
        assertEquals(1, check.look(seerr)!!.fresh.size)
        check.told(second.fresh)
        assertTrue(check.look(seerr)!!.fresh.isEmpty())
        server.stop(0)
    }

    /** Seerr losing TMDB for a moment never puts a bare TMDB number on a card: the server's name, or a later look. */
    @Test fun aRequestIsNeverAnnouncedWithoutItsName() = runBlocking {
        var down = false
        var list = listOf(listOf(1, 2, 3, 100))
        val (server, seerr) = serve({ down }) { list }
        val check = ReadyCheck(MemoryPrefs(), "srv", "mia")
        check.look(seerr)
        // it arrives while TMDB is out of reach, and the server can't name it either: it waits
        down = true; list = listOf(listOf(1, 2, 5, 100))
        assertTrue(check.look(seerr)!!.fresh.isEmpty())
        // TMDB is back: said with its real name
        down = false
        assertEquals(listOf("Film 100"), check.look(seerr)!!.fresh.map { it.title })
        server.stop(0)

        // on the server: its name comes from there straight away
        var list2 = listOf(listOf(1, 2, 3, 100))
        val (server2, seerr2) = serve({ true }, onServer = true) { list2 }
        val check2 = ReadyCheck(MemoryPrefs(), "srv", "mia")
        check2.look(seerr2)
        list2 = listOf(listOf(1, 2, 5, 100))
        val named = check2.look(seerr2, onServer = { id -> if (id == "jf100") "Heat" to "http://server/poster" else null })!!.fresh
        assertEquals(listOf("Heat"), named.map { it.title }); assertEquals("http://server/poster", named[0].poster)
        assertTrue(named.none { it.title.startsWith("TMDB") })
        server2.stop(0)
    }

    @Test fun declinedRequestsAndPartialShowsAreNotAnnounced() = runBlocking {
        var list = listOf(listOf(1, 2, 1, 100))
        val (server, seerr) = serve { list }
        val check = ReadyCheck(MemoryPrefs(), "srv", "mia")
        check.look(seerr)
        list = listOf(listOf(1, 3, 5, 100), listOf(2, 2, 4, 200))   // declined but the film exists; another only partly here
        assertTrue(check.look(seerr)!!.fresh.isEmpty())
        server.stop(0)
    }

    /**
     * A show still airing: Seerr keeps it "partly there" (4) until its last episode is in, so it's ready from its first
     * episodes on and no longer counts as on its way (tmdb ids from 9000 are shows here). A film partly there isn't.
     */
    @Test fun anAiringShowIsReadyFromItsFirstEpisodes() = runBlocking {
        var list = listOf(listOf(1, 2, 3, 9002))
        val (server, seerr) = serve { list }
        val check = ReadyCheck(MemoryPrefs(), "srv", "mia")
        assertTrue(check.look(seerr)!!.waiting)
        list = listOf(listOf(1, 2, 4, 9002))
        val look = check.look(seerr)!!
        assertEquals(listOf("Show 9002"), look.fresh.map { it.title })
        assertFalse(look.waiting)
        check.told(look.fresh)
        // the season finishing later isn't told again
        list = listOf(listOf(1, 2, 5, 9002))
        assertTrue(check.look(seerr)!!.fresh.isEmpty())
        server.stop(0)
    }

    /** Approved by the owner (an odd tmdb id here), or seen waiting first: told once as approved, then as ready. */
    @Test fun tellsApprovedThenReady() = runBlocking {
        var list = listOf(listOf(1, 1, 2, 300))   // waiting for a yes
        val (server, seerr) = serve { list }
        val check = ReadyCheck(MemoryPrefs(), "srv", "mia")
        assertTrue(check.look(seerr)!!.approved.isEmpty())
        list = listOf(listOf(1, 2, 3, 300), listOf(2, 2, 3, 401))   // the yes; and one approved by the owner
        val yes = check.look(seerr)!!
        assertEquals(listOf("Film 300", "Film 401"), yes.approved.map { it.title })
        check.told(yes.approved, approved = true)
        assertTrue(check.look(seerr)!!.approved.isEmpty())
        list = listOf(listOf(1, 2, 5, 300), listOf(2, 2, 3, 401))
        assertEquals(listOf("Film 300"), check.look(seerr)!!.fresh.map { it.title })
        server.stop(0)
    }

    @Test fun ownRequestsAreNotToldAsApproved() = runBlocking {
        var list = emptyList<List<Int>>()
        val (server, seerr) = serve { list }
        val check = ReadyCheck(MemoryPrefs(), "srv", "mia")
        check.look(seerr)
        list = listOf(listOf(1, 2, 3, 500))   // asked and approved by themselves at once
        assertTrue(check.look(seerr)!!.approved.isEmpty())
        server.stop(0)
    }

    @Test fun theAppStillShowsWhatThePhoneTold() = runBlocking {
        var list = listOf(listOf(1, 2, 3, 200))
        val (server, seerr) = serve { list }
        val prefs = MemoryPrefs()
        val app = ReadyCheck(prefs, "srv", "mia"); val phone = ReadyCheck(prefs, "srv", "mia", "phone")
        app.look(seerr); phone.look(seerr)
        list = listOf(listOf(1, 2, 5, 200))
        phone.told(phone.look(seerr)!!.fresh)
        assertTrue(phone.look(seerr)!!.fresh.isEmpty())
        assertEquals(1, app.look(seerr)!!.fresh.size)
        server.stop(0)
    }

    @Test fun noSeerrMeansNoAnswer() = runBlocking {
        assertEquals(null, ReadyCheck(MemoryPrefs(), "s", "u").look(null))
    }
}

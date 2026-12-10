// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.cast.CastFinder
import app.sykino.client.cast.CastSession
import app.sykino.client.cast.CastTarget
import app.sykino.client.cast.Casting
import app.sykino.client.cast.DlnaDevice
import app.sykino.client.cast.TvMemory
import app.sykino.client.cast.Way
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/**
 * The app closes while a film plays on a TV (an update, the system ending it) and opens again: the cast's remote
 * comes back while the TV still plays that film, and nothing is picked up when the TV moved on. A pretend DLNA TV on
 * this PC (no network search); the film's details from the test server: JB_TEST_SERVER (+ JB_CAST_SERVER the same).
 */
class CastResumeTest {
    /** A DLNA TV that does what it's told and counts its clock on while playing; it never fetches the film. */
    private class FakeTv {
        @Volatile var state = "NO_MEDIA_PRESENT"
        @Volatile var uri = ""
        @Volatile private var base = 0L
        @Volatile private var since = 0L
        fun pos() = if (state == "PLAYING") base + (System.currentTimeMillis() - since) else base
        private fun hms(ms: Long) = "%d:%02d:%02d".format(ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60)
        val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/avt") { ex ->
                val action = ex.requestHeaders.getFirst("SOAPACTION").substringAfter('#').trimEnd('"')
                val body = ex.requestBody.readBytes().decodeToString()
                fun arg(n: String) = Regex("<$n>([^<]*)</$n>").find(body)?.groupValues?.get(1).orEmpty()
                when (action) {
                    "SetAVTransportURI" -> { uri = arg("CurrentURI"); state = "STOPPED"; base = 0 }
                    "Play" -> { since = System.currentTimeMillis(); state = "PLAYING" }
                    "Pause" -> { base = pos(); state = "PAUSED_PLAYBACK" }
                    "Stop" -> { state = "STOPPED"; base = 0 }
                    "Seek" -> { val p = arg("Target").split(':').map { it.substringBefore('.').toLong() }; base = (p[0] * 3600 + p[1] * 60 + p[2]) * 1000; since = System.currentTimeMillis() }
                }
                val out = when (action) {
                    "GetTransportInfo" -> "<CurrentTransportState>$state</CurrentTransportState>"
                    "GetPositionInfo" -> "<TrackURI>$uri</TrackURI><RelTime>${hms(pos())}</RelTime><TrackDuration>0:00:00</TrackDuration>"
                    "GetMediaInfo" -> "<CurrentURI>$uri</CurrentURI>"
                    else -> ""
                }
                val xml = """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:${action}Response>$out</u:${action}Response></s:Body></s:Envelope>"""
                ex.sendResponseHeaders(200, 0); ex.responseBody.use { it.write(xml.toByteArray()) }
            }
            start()
        }
        val device = "http://127.0.0.1:${server.address.port}".let { DlnaDevice("$it/d.xml", "Pretend TV", null, "127.0.0.1", "$it/avt", null) }
        val target get() = CastTarget("pretend", "Pretend TV", null, listOf(Way.Upnp(device)))
    }

    private fun api(): Jellyfin? {
        val server = System.getenv("JB_TEST_SERVER") ?: return null
        return Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "Test") }, "Cast test").also {
            runBlocking { assertTrue(it.login(System.getenv("JB_TEST_USER") ?: "Mia", System.getenv("JB_TEST_PASS") ?: "") == null) }
        }
    }

    private val prefs = MemoryPrefs()

    private suspend fun waitFor(what: String, ms: Long = 60_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) { if (System.currentTimeMillis() > end) error("timed out waiting for $what: ${Casting.session?.phase} ${Casting.session?.note}"); delay(300) }
    }

    /** A cast playing on [tv], then the app ends without a word: nothing stopped, nothing said to the TV. */
    private suspend fun castThenAppCloses(api: Jellyfin, tv: FakeTv) {
        Casting.log = { println("cast: $it") }
        CastFinder.onlyOn = setOf("lo")
        TvMemory.prefs = prefs
        val film = api.library("Movie", 0, term = "Caminandes", limit = 3).first.first { it.name.startsWith("Caminandes") }
        val s = Casting.start(api, tv.target, film, startMs = 30_000)
        waitFor("playing") { s.phase == CastSession.Phase.Playing && s.positionNow() > 30_000 }
        assertNotNull(prefs.getString("castNow", null), "the cast is kept on the device while it plays")
        fun field(n: String) = CastSession::class.java.getDeclaredField(n).apply { isAccessible = true }.get(s)
        (field("scope") as CoroutineScope).cancel()
        (field("receiver") as AutoCloseable).close()
        Casting.session = null
        assertTrue(tv.state == "PLAYING", "the TV plays on")
    }

    @Test fun comesBackWhileTheTvPlaysIt() = runBlocking {
        val api = api() ?: return@runBlocking
        val tv = FakeTv()
        try {
            castThenAppCloses(api, tv)
            delay(3000)
            Casting.resume(api)
            val s = assertNotNull(Casting.session, "the remote is back")
            waitFor("following the TV") { s.phase == CastSession.Phase.Playing && s.remote.started }
            delay(1500)
            println("TV at ${tv.pos()}, remote at ${s.positionNow()}")
            assertTrue(kotlin.math.abs(s.positionNow() - tv.pos()) < 3000, "the remote shows where the TV is")
            s.playPause(); waitFor("paused") { tv.state == "PAUSED_PLAYBACK" }
            s.end()
            waitFor("stopped") { tv.state == "STOPPED" }
            assertNull(prefs.getString("castNow", null), "a stopped cast isn't picked up again")
        } finally { Casting.session?.end(); tv.server.stop(0) }
    }

    /** The same with the Google TV emulator's real Cast receiver: JB_CAST_EMU=127.0.0.1:18009, JB_CAST_SERVER=http://10.0.2.2:18297. */
    @Test fun aChromecastComesBackToo() = runBlocking {
        val at = System.getenv("JB_CAST_EMU") ?: return@runBlocking
        val api = api() ?: return@runBlocking
        val (h, p) = at.split(':').let { it[0] to it[1].toInt() }
        val target = CastTarget("emu", "Emulator TV", null, listOf(Way.Cast(h, p, null)))
        Casting.log = { println("cast: $it") }
        CastFinder.onlyOn = setOf("lo")
        TvMemory.prefs = prefs
        try {
            val film = api.library("Movie", 0, term = "Caminandes", limit = 3).first.first { it.name.startsWith("Caminandes") }
            val s = Casting.start(api, target, film, startMs = 30_000)
            waitFor("playing", 120_000) { s.phase == CastSession.Phase.Playing && s.remote.started && s.positionNow() > 30_000 }
            fun field(n: String) = CastSession::class.java.getDeclaredField(n).apply { isAccessible = true }.get(s)
            (field("scope") as CoroutineScope).cancel()
            // the app ends: its connection to the TV just drops, nothing is said to the TV
            val cc = field("receiver") as app.sykino.client.cast.Chromecast
            fun ccField(n: String) = app.sykino.client.cast.Chromecast::class.java.getDeclaredField(n).apply { isAccessible = true }.get(cc)
            (ccField("scope") as CoroutineScope).cancel()
            ccField("channel")!!.let { ch -> ch.javaClass.getMethod("close").invoke(ch) }
            Casting.session = null
            delay(4000)
            Casting.resume(api)
            val again = assertNotNull(Casting.session, "the remote is back")
            waitFor("following the TV") { again.phase == CastSession.Phase.Playing && again.remote.started }
            val a = again.positionNow(); delay(3000)
            println("picked up at $a, then ${again.positionNow()}")
            assertTrue(a > 33_000 && again.positionNow() > a + 1500, "follows the film where the TV is: ${again.remote}")
            again.playPause(); delay(2500)
            assertTrue(!again.remote.playing, "the buttons reach the TV")
            again.end(); delay(2000)
            assertNull(prefs.getString("castNow", null))
        } finally { Casting.session?.end() }
    }

    @Test fun notPickedUpWhenTheTvMovedOn() = runBlocking {
        val api = api() ?: return@runBlocking
        val tv = FakeTv()
        try {
            castThenAppCloses(api, tv)
            tv.uri = "http://somewhere.else/another-film.mp4"
            Casting.resume(api)
            assertNull(Casting.session, "another film on the TV isn't taken over")
            assertNull(prefs.getString("castNow", null), "and it's forgotten")
        } finally { Casting.session?.end(); tv.server.stop(0) }
    }

    @Test fun keptWhenTheTvCantBeReachedNow() = runBlocking {
        val api = api() ?: return@runBlocking
        val tv = FakeTv()
        try {
            castThenAppCloses(api, tv)
            tv.server.stop(0)
            Casting.resume(api)
            assertNull(Casting.session)
            assertNotNull(prefs.getString("castNow", null), "looked for again at the next start")
        } finally { Casting.session?.end(); CastResumeHelper.clear(prefs) }
    }
}

private object CastResumeHelper { fun clear(p: MemoryPrefs) = p.putString("castNow", null) }

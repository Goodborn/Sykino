// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.cast.CastFinder
import app.sykino.client.cast.CastSession
import app.sykino.client.cast.CastTarget
import app.sykino.client.cast.Casting
import app.sykino.client.cast.Way
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Casting to a DLNA TV: a real UPnP renderer (gmrender-resurrect, picture and sound to nowhere) on a private network
 * of this PC. JB_DLNA_IF = that network (e.g. docker0), so the search never goes out on the home network;
 * JB_CAST_SERVER = the server as the renderer sees it; JB_TEST_SERVER / JB_TEST_USER / JB_TEST_PASS.
 */
class CastDlnaTest {
    private fun api(): Jellyfin? {
        val server = System.getenv("JB_TEST_SERVER") ?: return null
        return Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "Test") }, "Cast test").also {
            runBlocking { assertTrue(it.login(System.getenv("JB_TEST_USER") ?: "Mia", System.getenv("JB_TEST_PASS") ?: "") == null) }
        }
    }

    private fun find(): CastTarget? {
        val net = System.getenv("JB_DLNA_IF") ?: return null
        CastFinder.onlyOn = setOf(net)
        val tvs = CastFinder.dlnaTvs(3000)
        println("found ${tvs.map { it.name + " " + it.location }}")
        val d = tvs.firstOrNull { it.name == "Sykino Test TV" } ?: error("the test renderer wasn't found")
        return CastTarget(d.host, d.name, d.model, listOf(Way.Upnp(d)))
    }

    private suspend fun waitFor(s: CastSession, what: String, ms: Long = 90_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) {
            if (System.currentTimeMillis() > end) error("timed out waiting for $what: ${s.phase} ${s.note} ${s.remote}")
            delay(300)
        }
    }

    @Test
    fun playsTheFileAsItIs() = runBlocking {
        val t = find() ?: return@runBlocking
        val api = api() ?: return@runBlocking
        Casting.log = { println("cast: $it") }
        val film = api.library("Movie", 0, term = "Caminandes", limit = 3).first.first { it.name.startsWith("Caminandes") }
        val s = Casting.start(api, t, film, startMs = 30_000)
        waitFor(s, "playing") { s.phase == CastSession.Phase.Playing && s.remote.started && s.remote.positionMs > 0 }
        delay(3000)
        println("try ${s.playingMedia?.rung} ${s.playingMedia?.contentType} at ${s.positionNow()} ${s.remote}")
        assertTrue(s.playingMedia?.rung == 0 && s.playingMedia?.converted == false, "the file itself")
        assertTrue(s.positionNow() in 29_000..45_000, "from the resume point: ${s.positionNow()}")
        s.seekTo(120_000)
        delay(3000)
        assertTrue(s.positionNow() in 119_000..126_000, "jump: ${s.remote}")
        s.playPause(); delay(2500)
        assertTrue(!s.remote.playing, "paused: ${s.remote}")
        s.playPause(); delay(2500)
        assertTrue(s.remote.playing, "playing again: ${s.remote}")
        s.setVolume(0.4f); delay(6000)
        println("volume ${s.remote.volume}")
        assertTrue(s.remote.volume != null && kotlin.math.abs(s.remote.volume!! - 0.4f) < 0.05f, "volume: ${s.remote.volume}")
        s.end(); delay(2000)
    }

    @Test
    fun aTvStuckOnAFormatGetsAnEasierOne() = runBlocking {
        val t = find() ?: return@runBlocking
        val api = api() ?: return@runBlocking
        Casting.log = { println("cast: $it") }
        // the test renderer says PLAYING on this HEVC file but its clock never moves, like some TVs
        val film = api.library("Movie", 0, term = "Big Buck Bunny", limit = 3).first.first { it.name == "Big Buck Bunny" }
        val s = Casting.start(api, t, film, startMs = 30_000)
        waitFor(s, "playing", 120_000) { s.phase == CastSession.Phase.Playing && s.remote.started }
        // at the resume point (an HLS stream jumps there a few seconds in), then moving on
        waitFor(s, "the resume point", 60_000) { s.remote.positionMs in 29_000..70_000 }
        val at = s.remote.positionMs
        waitFor(s, "playing on", 60_000) { s.remote.positionMs > at + 2000 }
        println("try ${s.playingMedia?.rung} at ${s.positionNow()}")
        assertTrue((s.playingMedia?.rung ?: 0) >= 1, "an easier format: ${s.playingMedia}")
        s.end(); delay(2000)
    }

    @Test
    fun subtitlesInThePictureAndJumpsInAConversion() = runBlocking {
        val t = find() ?: return@runBlocking
        val api = api() ?: return@runBlocking
        Casting.log = { println("cast: $it") }
        val film = api.library("Movie", 0, term = "Tears of Steel", limit = 3).first.first { it.name == "Tears of Steel" }
        val srt = api.item(film.id)!!.sources.first().subtitles.first { it.codec == "subrip" }.index
        val s = Casting.start(api, t, film, startMs = 60_000, subtitle = srt)
        waitFor(s, "playing") { s.phase == CastSession.Phase.Playing && s.remote.started && s.remote.positionMs > 0 }
        val m = s.playingMedia!!
        println("try ${m.rung} ${m.contentType} converted=${m.converted} burnt=${m.burnt} offset=${m.offsetMs} at ${s.positionNow()}")
        // a TV that lists HLS gets it (it jumps by itself); others one long stream from the resume point
        val hls = m.contentType.contains("hls", true) || m.contentType.contains("mpegurl", true)
        assertTrue(m.burnt && m.converted, "a conversion with the subtitles in the picture")
        assertTrue(if (hls) m.seekable && m.offsetMs == 0L else !m.seekable && m.offsetMs == 60_000L, "kind of conversion: $m")
        // the resume point: right away in a long stream; in HLS once the TV has jumped there (a few seconds in)
        waitFor(s, "the resume point", 45_000) { println("  at ${s.positionNow()}"); s.positionNow() in 59_000..80_000 && s.remote.playing }
        s.seekTo(150_000)
        waitFor(s, "the jump", 60_000) { s.remote.started && s.positionNow() in 149_000..170_000 }
        val landed = s.positionNow(); delay(5000)
        assertTrue(s.positionNow() > landed + 2000, "plays on after the jump: ${s.remote}")
        println("after jump: ${s.playingMedia?.offsetMs} ${s.positionNow()} same stream ${s.playingMedia?.url == m.url}")
        if (hls) assertTrue(s.playingMedia?.url == m.url, "HLS: the TV jumped by itself, nothing loaded again")
        s.end(); delay(2000)
    }

    /** A relay to the TV that can be cut, like the phone's Wi-Fi dropping out. */
    private class Relay(private val to: java.net.InetSocketAddress) : AutoCloseable {
        val server = java.net.ServerSocket(0)
        @Volatile var cut = false
        private val open = java.util.Collections.synchronizedList(mutableListOf<java.net.Socket>())
        init {
            Thread {
                while (!server.isClosed) {
                    val c = runCatching { server.accept() }.getOrNull() ?: break
                    if (cut) { runCatching { c.close() }; continue }
                    val u = runCatching { java.net.Socket().apply { connect(to, 3000) } }.getOrNull() ?: run { c.close(); null } ?: continue
                    open += c; open += u
                    fun pipe(a: java.net.Socket, b: java.net.Socket) = Thread { runCatching { a.getInputStream().copyTo(b.getOutputStream()) }; runCatching { a.close(); b.close() } }.start()
                    pipe(c, u); pipe(u, c)
                }
            }.apply { isDaemon = true }.start()
        }
        fun cutNow() { cut = true; synchronized(open) { open.forEach { runCatching { it.close() } }; open.clear() } }
        override fun close() { cutNow(); server.close() }
    }

    @Test
    fun aWifiDropDoesntRestartTheFilm() = runBlocking {
        val t = find() ?: return@runBlocking
        val api = api() ?: return@runBlocking
        Casting.log = { println("cast: $it") }
        val d = (t.ways.first() as Way.Upnp).device
        val tv = java.net.URI(d.transport)
        val relay = Relay(java.net.InetSocketAddress(tv.host, tv.port))
        fun via(u: String?) = u?.let { java.net.URI(it).let { x -> "http://127.0.0.1:${relay.server.localPort}${x.rawPath}" } }
        val target = CastTarget(t.key, t.name, t.model, listOf(Way.Upnp(d.copy(transport = via(d.transport)!!, rendering = via(d.rendering), connection = via(d.connection)))))
        val film = api.library("Movie", 0, term = "Caminandes", limit = 3).first.first { it.name.startsWith("Caminandes") }
        val s = Casting.start(api, target, film, startMs = 10_000)
        waitFor(s, "playing") { s.phase == CastSession.Phase.Playing && s.remote.started && s.remote.positionMs > 0 }
        val url = s.playingMedia?.url
        delay(3000)
        relay.cutNow()
        waitFor(s, "noticing the TV can't be reached", 20_000) { s.remote.unreachable }
        println("away: ${s.phase} ${s.note}")
        delay(15_000)
        assertTrue(s.phase == CastSession.Phase.Playing && s.playingMedia?.url == url, "still the same film, not restarted: ${s.phase} ${s.note}")
        relay.cut = false
        waitFor(s, "back", 20_000) { !s.remote.unreachable }
        val back = s.remote.positionMs; delay(3000)
        println("back: ${s.note} at ${s.remote.positionMs}")
        assertTrue(s.note == null && s.remote.positionMs > back && s.playingMedia?.url == url, "carries on: ${s.remote}")
        s.end(); delay(2000)
        relay.close()
    }
}

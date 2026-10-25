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
        val at = s.positionNow(); delay(4000)
        println("try ${s.playingMedia?.rung} at ${s.positionNow()}")
        assertTrue((s.playingMedia?.rung ?: 0) >= 1 && s.positionNow() > at + 2000 && at in 29_000..60_000, "an easier format plays on: ${s.remote}")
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
        assertTrue(m.burnt && m.converted && !m.seekable && m.offsetMs == 60_000L, "a conversion from the resume point")
        assertTrue(s.positionNow() in 59_000..75_000, "film time, not the stream's: ${s.positionNow()}")
        s.seekTo(150_000)
        waitFor(s, "the jump", 60_000) { s.remote.started && s.positionNow() in 149_000..165_000 }
        println("after jump: ${s.playingMedia?.offsetMs} ${s.positionNow()}")
        s.end(); delay(2000)
    }
}

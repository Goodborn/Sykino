// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.cast.CastSession
import app.sykino.client.cast.CastTarget
import app.sykino.client.cast.Casting
import app.sykino.client.cast.Way
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A whole cast, as the remote does it, to the Google TV emulator's real Cast receiver: start partway in, jump,
 * pause, subtitles, stop, and Jellyfin keeps the spot. JB_CAST_EMU=127.0.0.1:18009 (adb forward to the emulator's 8009),
 * JB_CAST_SERVER=http://10.0.2.2:18297 (the server as the emulator sees it), JB_TEST_SERVER / JB_TEST_USER / JB_TEST_PASS.
 * Never a real TV.
 */
class CastSessionEmulatorTest {
    private fun target(): CastTarget? {
        val at = System.getenv("JB_CAST_EMU") ?: return null
        val (h, p) = at.split(':').let { it[0] to it[1].toInt() }
        return CastTarget("emu", "Emulator TV", null, listOf(Way.Cast(h, p, null)))
    }

    private fun api(): Jellyfin? {
        val server = System.getenv("JB_TEST_SERVER") ?: return null
        return Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "Test") }, "Cast test").also {
            runBlocking { assertTrue(it.login(System.getenv("JB_TEST_USER") ?: "Mia", System.getenv("JB_TEST_PASS") ?: "") == null) }
        }
    }

    private suspend fun waitFor(s: CastSession, what: String, ms: Long = 90_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) {
            if (System.currentTimeMillis() > end) error("timed out waiting for $what: ${s.phase} ${s.note} ${s.remote}")
            delay(300)
        }
    }

    @Test
    fun aFilmTheTvCantPlayAsItIsStillPlays() = runBlocking {
        val t = target() ?: return@runBlocking
        val api = api() ?: return@runBlocking
        Casting.log = { println("cast: $it") }
        // HEVC with Dolby Digital Plus in MKV: the first try may not play, a later one must
        val film = api.library("Movie", 0, term = "Big Buck Bunny", limit = 3).first.first { it.name == "Big Buck Bunny" }
        val s = Casting.start(api, t, film, startMs = 30_000)
        waitFor(s, "playing") { s.phase == CastSession.Phase.Playing && s.remote.started }
        println("playing with try ${s.playingMedia?.rung}: ${s.playingMedia?.contentType} at ${s.positionNow()}")
        assertTrue(s.positionNow() in 29_000..60_000, "starts at the resume point: ${s.positionNow()}")
        delay(3000)
        val before = s.positionNow(); delay(2000)
        assertTrue(s.positionNow() > before + 1000, "moves on: ${s.remote}")

        s.seekTo(200_000)
        waitFor(s, "the jump", 30_000) { s.remote.started && s.positionNow() in 199_000..215_000 && s.remote.playing }
        s.playPause()
        waitFor(s, "pause", 10_000) { !s.remote.playing }
        val paused = s.positionNow(); delay(2000)
        assertTrue(kotlin.math.abs(s.positionNow() - paused) < 1500, "stays paused: ${s.remote}")
        s.playPause()
        waitFor(s, "play", 10_000) { s.remote.playing }
        delay(11_000)   // a progress report
        val at = s.positionNow()
        s.end(stopTv = true)
        delay(3000)
        assertTrue(Casting.session == null)
        val saved = api.item(film.id)
        assertNotNull(saved)
        println("Jellyfin kept ${saved.positionTicks / 10_000} ms (stopped at $at)")
        assertTrue(kotlin.math.abs(saved.positionTicks / 10_000 - at) < 15_000, "resume point kept: ${saved.positionTicks / 10_000} vs $at")
    }

    @Test
    fun subtitlesSwitchOnTheTv() = runBlocking {
        val t = target() ?: return@runBlocking
        val api = api() ?: return@runBlocking
        Casting.log = { println("cast: $it") }
        val film = api.library("Movie", 0, term = "Tears of Steel", limit = 3).first.first { it.name == "Tears of Steel" }
        val full = api.item(film.id)!!
        val srt = full.sources.first().subtitles.first { it.codec == "subrip" }.index
        val s = Casting.start(api, t, film, startMs = 60_000, subtitle = srt)
        waitFor(s, "playing") { s.phase == CastSession.Phase.Playing && s.remote.started }
        val m = s.playingMedia!!
        println("tracks ${m.textTracks.map { it.id to it.name }} active ${m.activeText} try ${m.rung}")
        assertTrue(m.textTracks.isNotEmpty() && m.activeText == srt, "subtitles go beside the picture")
        System.getenv("JB_CAST_SHOT")?.let { delay(4000); shot("$it-subs.png"); delay(9000); shot("$it-subs2.png") }
        s.setSubtitle(null)
        delay(2000)
        assertTrue(s.playingMedia?.activeText == null && s.playingMedia?.url == m.url, "switched off without loading again")
        s.end(stopTv = true)
        delay(2000)
    }

    @Test
    fun loadingAgainKeepsCasting() = runBlocking {
        val t = target() ?: return@runBlocking
        val api = api() ?: return@runBlocking
        Casting.log = { println("cast: $it") }
        val film = api.library("Movie", 0, term = "Tears of Steel", limit = 3).first.first { it.name == "Tears of Steel" }
        val s = Casting.start(api, t, film, startMs = 60_000)
        waitFor(s, "playing") { s.phase == CastSession.Phase.Playing && s.remote.started }
        delay(3000)
        val first = s.playingMedia!!.url
        // other sound (as subtitles drawn into the picture) loads the film again: the TV's word that the old one was
        // interrupted isn't a stop
        s.setAudio(api.item(film.id)!!.sources.first().audio.first().index)
        val end = System.currentTimeMillis() + 60_000
        while (!(s.phase == CastSession.Phase.Playing && s.remote.started && s.playingMedia?.url != first)) {
            assertTrue(s.phase != CastSession.Phase.Stopped && s.phase != CastSession.Phase.Failed, "kept casting: ${s.phase} ${s.note}")
            assertTrue(System.currentTimeMillis() < end, "plays again: ${s.phase} ${s.note} ${s.remote}")
            delay(100)
        }
        delay(5000)
        assertTrue(s.phase == CastSession.Phase.Playing && s.positionNow() > 55_000, "plays on: ${s.phase} ${s.positionNow()}")
        s.end(stopTv = true)
        delay(2000)
    }

    private fun shot(path: String) {
        val adb = System.getProperty("user.home") + "/Android/Sdk/platform-tools/adb"
        ProcessBuilder(adb, "-s", System.getenv("JB_CAST_ADB") ?: "emulator-5570", "exec-out", "screencap", "-p")
            .redirectOutput(java.io.File(path)).start().waitFor()
        println("shot $path")
    }
}

/**
 * Casting to Sykino open on a TV (the Google TV emulator running this build, signed in as the same profile):
 * Jellyfin hands it the film and the remote's buttons. JB_CAST_APP=1 plus JB_TEST_SERVER / JB_TEST_USER / JB_TEST_PASS.
 */
class CastAppTest {
    @Test
    fun sykinoOnTheTvFollowsThePhone() = runBlocking {
        System.getenv("JB_CAST_APP") ?: return@runBlocking
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        val api = Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "Test") }, "Cast test")
        assertTrue(api.login(System.getenv("JB_TEST_USER") ?: "Mia", System.getenv("JB_TEST_PASS") ?: "") == null)
        Casting.log = { println("cast: $it") }
        val apps = app.sykino.client.cast.CastFinder.apps(api)
        println("apps ${apps.map { it.second }}")
        val tv = apps.first { it.second.sykino }.second
        val t = CastTarget("app:${tv.deviceId}", tv.device, null, listOf(tv))
        val film = api.library("Movie", 0, term = "Tears of Steel", limit = 3).first.first { it.name == "Tears of Steel" }
        val s = Casting.start(api, t, film, startMs = 40_000)
        suspend fun waitFor(what: String, ms: Long = 60_000, ok: () -> Boolean) {
            val end = System.currentTimeMillis() + ms
            while (!ok()) { if (System.currentTimeMillis() > end) error("timed out waiting for $what: ${s.phase} ${s.note} ${s.remote}"); delay(300) }
        }
        waitFor("playing") { s.phase == CastSession.Phase.Playing && s.remote.started }
        println("playing at ${s.positionNow()} volume ${s.remote.volume} hasVolume ${s.hasVolume}")
        assertTrue(s.positionNow() in 38_000..70_000, "from where the phone said: ${s.positionNow()}")
        System.getenv("JB_CAST_SHOT")?.let { delay(3000); shotOf("$it-app.png") }
        s.playPause()
        waitFor("pause on the TV", 15_000) { !s.remote.playing }
        delay(2500)
        assertTrue(!s.remote.playing, "stays paused (the TV reported it): ${s.remote}")
        s.seekTo(200_000)
        waitFor("the jump", 20_000) { s.positionNow() in 199_000..215_000 }
        s.playPause()
        waitFor("playing again", 15_000) { s.remote.playing }
        s.setVolume(0.3f)
        delay(4000)
        println("volume after ${s.remote.volume}")
        // subtitles switch in the TV's player as it plays: no starting over
        val sub = api.item(film.id)!!.sources.first().subtitles.first { it.codec == "subrip" }.index
        run {
            val at = s.positionNow()
            s.setSubtitle(sub)
            val end = System.currentTimeMillis() + 4000
            while (System.currentTimeMillis() < end) { assertTrue(s.phase == CastSession.Phase.Playing, "kept playing: ${s.phase} ${s.note}"); delay(50) }
            System.getenv("JB_CAST_SHOT")?.let { shotOf("$it-app-subs.png") }
            s.setSubtitle(null)
            delay(3000)
            assertTrue(s.phase == CastSession.Phase.Playing && s.positionNow() > at, "played on: ${s.phase} ${s.positionNow()} from $at")
        }
        s.end(stopTv = true)
        delay(4000)
        val left = api.getArr("/Sessions?deviceId=${tv.deviceId}").optJSONObject(0)?.optJSONObject("NowPlayingItem")
        assertTrue(left == null, "the TV's player closed: $left")
    }

    private fun shotOf(path: String) {
        val adb = System.getProperty("user.home") + "/Android/Sdk/platform-tools/adb"
        ProcessBuilder(adb, "-s", System.getenv("JB_CAST_ADB") ?: "emulator-5570", "exec-out", "screencap", "-p")
            .redirectOutput(java.io.File(path)).start().waitFor()
        println("shot $path")
    }
}

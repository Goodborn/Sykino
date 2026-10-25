// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.cast.CastMedia
import app.sykino.client.cast.Chromecast
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Casting to a real Cast receiver: the Google TV emulator's built-in one, reached through `adb forward tcp:18009 tcp:8009`.
 * JB_CAST_EMU=127.0.0.1:18009, JB_CAST_URL = a stream the emulator can open (it sees this PC as 10.0.2.2).
 * Never point it at a real TV.
 */
class CastEmulatorTest {
    @Test
    fun playsPausesAndSeeksOnTheTv() = runBlocking {
        val at = System.getenv("JB_CAST_EMU") ?: return@runBlocking
        val url = System.getenv("JB_CAST_URL") ?: return@runBlocking
        val (host, port) = at.split(':').let { it[0] to it[1].toInt() }
        val tv = Chromecast(host, port) { println(it) }
        tv.connect()
        println("volume ${tv.state.value.volume}")
        tv.load(CastMedia(url, System.getenv("JB_CAST_TYPE") ?: "application/x-mpegURL", "Cast test", null, null, 0), 20_000)
        var s = tv.state.value
        repeat(60) { if (!tv.state.value.started) { delay(500) } }
        s = tv.state.value
        println("after load: $s")
        assertTrue(s.started && s.failed == null, "plays: $s")
        delay(3000)
        println("playing: ${tv.state.value.positionNow()} ms")
        assertTrue(tv.state.value.positionNow() > 20_000)
        tv.pause(); delay(1500)
        assertTrue(!tv.state.value.playing, "paused: ${tv.state.value}")
        tv.seek(60_000); delay(3000)
        println("after seek: ${tv.state.value}")
        assertTrue(tv.state.value.positionNow() in 59_000..62_000, "seek: ${tv.state.value}")
        tv.play(); delay(3000)
        assertTrue(tv.state.value.playing && tv.state.value.positionNow() > 60_500, "play again: ${tv.state.value}")
        tv.stop(); delay(1500)
        tv.close()
    }
}

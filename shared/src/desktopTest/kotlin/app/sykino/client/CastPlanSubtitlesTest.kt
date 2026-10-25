// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.cast.CastPlan
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Which stream a TV gets with subtitles off, drawn in, or as their own file. Needs a test server
 * (JB_TEST_SERVER / JB_TEST_USER / JB_TEST_PASS) with Tears of Steel (text subtitles).
 */
class CastPlanSubtitlesTest {
    @Test
    fun subtitlesAreOnlyDrawnInWhereTheTimingHolds() = runBlocking {
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        val api = Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "Test") }, "Cast test")
        assertTrue(api.login(System.getenv("JB_TEST_USER") ?: "Mia", System.getenv("JB_TEST_PASS") ?: "") == null)
        val film = api.library("Movie", 0, term = "Tears of Steel", limit = 3).first.first { it.name == "Tears of Steel" }
        val srt = api.item(film.id)!!.sources.first().subtitles.first { it.codec == "subrip" }.index
        val base = server.trimEnd('/')
        fun subParams(u: String) = Regex("Subtitle[A-Za-z]*=[^&]*").findAll(u).map { it.value }.toList()
        for (rung in 0..2) {
            val off = CastPlan.media(api, film, rung, false, 60_000, null, null, null, base, hlsType = "application/x-hls")
            println("off, try $rung: ${off.contentType} ${subParams(off.url)}")
            assertTrue(subParams(off.url).none { it.contains("Encode") }, "subtitles off: none drawn in ($rung)")
        }
        val hls = CastPlan.media(api, film, 1, false, 60_000, null, null, srt, base, hlsType = "application/x-hls")
        println("HLS TV, picked: ${hls.contentType} burnt=${hls.burnt}")
        assertTrue(hls.burnt && hls.seekable, "drawn into HLS")
        val old = CastPlan.media(api, film, 0, false, 60_000, null, null, srt, base, hlsType = null)
        println("no-HLS TV, picked: ${old.contentType} converted=${old.converted} file=${old.subtitleFile?.substringBefore("?")}")
        assertTrue(!old.burnt && !old.converted && old.subtitleFile != null, "as their own file, the film as it is")
        val last = CastPlan.media(api, film, 2, false, 60_000, null, null, srt, base, hlsType = "application/x-hls")
        println("last try, picked: ${last.contentType} burnt=${last.burnt} ${subParams(last.url)}")
        assertTrue(!last.burnt && last.subtitleFile != null, "never drawn into one long stream")
    }
}

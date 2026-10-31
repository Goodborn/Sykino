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
 * A Chromecast's best try keeps the picture as it is: a 4K HEVC HDR10 MKV (which a Chromecast can't open) is sent with
 * its picture copied, never made into 1080p H.264. JB_TEST_SERVER / JB_TEST_USER / JB_TEST_PASS, JB_QUALITY_FILM = a
 * film's name with such a file (sykino-shots: Big Buck Bunny).
 */
class CastQualityTest {
    @Test
    fun bestTryKeepsThePicture() = runBlocking {
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        val name = System.getenv("JB_QUALITY_FILM") ?: return@runBlocking
        val api = Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "Test") }, "Quality test")
        assertTrue(api.login(System.getenv("JB_TEST_USER") ?: "Mia", System.getenv("JB_TEST_PASS") ?: "") == null)
        val id = api.getObj("/Users/${api.session.userId}/Items?Recursive=true&IncludeItemTypes=Movie&SearchTerm=${java.net.URLEncoder.encode(name, "UTF-8")}")
            .getJSONArray("Items").getJSONObject(0).getString("Id")
        val item = api.item(id)!!
        for (cap in listOf(null, 20_000_000L)) {
            val m = CastPlan.media(api, item, 0, true, 0, null, null, null, server, capBps = cap)
            println("cap=$cap -> ${m.stats}\n   ${m.url.substringAfter('?').replace(Regex("ApiKey=[^&]*"), "")}")
            api.stopConversion(app.sykino.client.data.PlayInfo(m.url, m.mediaSourceId, m.playSessionId, 0.0, emptyList(), converted = m.converted))
            if (cap == null) assertTrue(m.stats!!.sent.startsWith("The file as it is") || "Picture as it is" in m.stats!!.sent, "picture changed: ${m.stats}")
            else assertTrue("HEVC" in m.stats!!.sent || "Picture as it is" in m.stats!!.sent, "lost HEVC under a cap: ${m.stats}")
        }
        // a 4K HDR TV that plays Dolby: picture and Dolby Digital+ 5.1 as they are
        val big = app.sykino.client.cast.TvCaps(setOf("h264", "hevc", "hevc10"), setOf("aac", "ac3", "eac3"), setOf("HDR10"), 2160, 60, 6)
        val m4k = CastPlan.media(api, item, 0, true, 0, null, null, null, server, tv = big)
        println("4K HDR TV -> ${m4k.stats}")
        api.stopConversion(app.sykino.client.data.PlayInfo(m4k.url, m4k.mediaSourceId, m4k.playSessionId, 0.0, emptyList(), converted = m4k.converted))
        assertTrue("Picture as it is" in m4k.stats!!.sent && "AAC" !in m4k.stats!!.sent, "4K HDR TV didn't get the best: ${m4k.stats}")
        // a 1080p TV without HDR: made to fit it on the first try (no waiting for a failure)
        val small = app.sykino.client.cast.TvCaps(setOf("h264", "hevc"), setOf("aac"), emptySet(), 1080, 30, 2)
        val m1080 = CastPlan.media(api, item, 0, true, 0, null, null, null, server, tv = small)
        println("1080p TV -> ${m1080.stats}")
        api.stopConversion(app.sykino.client.data.PlayInfo(m1080.url, m1080.mediaSourceId, m1080.playSessionId, 0.0, emptyList(), converted = m1080.converted))
        assertTrue("1080p" in m1080.stats!!.sent && "Picture as it is" !in m1080.stats!!.sent, "1080p TV got 4K: ${m1080.stats}")
    }
}

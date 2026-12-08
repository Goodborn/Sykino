// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.ArrClient
import app.sykino.client.data.CopyGuard
import app.sykino.client.data.Service
import app.sykino.client.data.ServiceLink
import app.sykino.client.data.keepGuard
import app.sykino.client.data.objects
import kotlinx.coroutines.runBlocking
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Never a cinema copy or one below 720p: the name rule, and (with the automation test stack, SY_TEST_RADARR and
 * SY_TEST_SONARR with their keys) the guard on a real Radarr and Sonarr, whose own parser has to agree with the rule.
 */
class CopyGuardTest {
    private val cinema = listOf(
        "Dune.Part.Two.2024.HDCAM.x264-GRP", "Film 2024 1080p HDTS x264", "Movie.2023.TELESYNC.720p", "Some.Film.2024.TS.x264-GRP",
        "A.Film.2025.CAM.AAC", "A.Film.2025.HDTC.x264", "A.Film.2025.DVDSCR.XviD", "A.Film.2025.1080p.HDCAM-C1NEM4",
    )
    private val fine = listOf(
        "Cam.2018.1080p.NF.WEB-DL.DDP5.1.x264", "TC.2020.1080p.WEB-DL", "Dune.2021.1080p.WEB-DL.DDP5.1.H.264",
        "Scream.2022.1080p.BluRay.x264", "The.Screening.2019.720p.WEB", "Camp.X-Ray.2014.1080p.BluRay", "Its.2019.1080p.WEBRip",
        "Tsotsi.2005.1080p.BluRay", "Workprint.Story.2020.1080p.WEB",
    )

    @Test fun cinemaNamesAreCaughtAndRealOnesAreNot() {
        cinema.forEach { assertTrue(CopyGuard.cinemaCopy(it), it) }
        fine.forEach { assertFalse(CopyGuard.cinemaCopy(it), it) }
    }

    @Test fun aProfileNeverEndsWithNothingAllowed() {
        fun q(id: Int, name: String, res: Int, src: String = "web") = JSONObject().put("id", id).put("name", name).put("resolution", res).put("source", src)
        fun one(q: JSONObject, allowed: Boolean) = JSONObject().put("quality", q).put("items", JSONArray()).put("allowed", allowed)
        // only SD and a cinema quality allowed: both go, 720p and 1080p come back, the cut-off follows
        val p = JSONObject().put("cutoff", 2).put("items", JSONArray()
            .put(one(q(1, "CAM", 0, "cam"), true)).put(one(q(2, "SDTV", 480, "tv"), true))
            .put(one(q(3, "WEBDL-720p", 720), false)).put(one(q(4, "WEBDL-1080p", 1080), false)))
        assertTrue(CopyGuard.fix(p))
        val allowed = p.getJSONArray("items").objects().filter { it.optBoolean("allowed") }.map { it.getJSONObject("quality").getString("name") }
        assertEquals(listOf("WEBDL-720p", "WEBDL-1080p"), allowed)
        assertEquals(4, p.getInt("cutoff"))
        // a group that mixes 480p and 720p keeps 720p, and 480p leaves it
        val g = JSONObject().put("id", 1001).put("name", "WEB").put("allowed", true).put("items", JSONArray()
            .put(one(q(5, "WEBDL-480p", 480), true)).put(one(q(3, "WEBDL-720p", 720), true)))
        val p2 = JSONObject().put("cutoff", 1001).put("items", JSONArray().put(g))
        assertTrue(CopyGuard.fix(p2, format = 9))
        val items = p2.getJSONArray("items").objects()
        assertEquals(2, items.size)
        assertFalse(items[0].getBoolean("allowed"))
        assertEquals(1, items[1].getJSONArray("items").length())
        assertEquals(-10_000, p2.getJSONArray("formatItems").objects().single().getInt("score"))
        // run again: nothing left to change
        assertFalse(CopyGuard.fix(p2, format = 9))
    }

    @Test fun guardOnRealRadarrAndSonarr() = runBlocking {
        val radarrUrl = System.getenv("SY_TEST_RADARR") ?: return@runBlocking
        val radarr = ArrClient(ServiceLink(Service.Radarr, radarrUrl, System.getenv("SY_TEST_RADARR_KEY")))
        val sonarr = System.getenv("SY_TEST_SONARR")?.let { ArrClient(ServiceLink(Service.Sonarr, it, System.getenv("SY_TEST_SONARR_KEY"))) }
        for (a in listOfNotNull(radarr, sonarr)) {
            // a profile that takes everything, cinema copies and SD too
            val schema = a.obj("${a.api}/qualityprofile/schema")
            schema.getJSONArray("items").objects().forEach { it.put("allowed", true); it.optJSONArray("items").objects().forEach { i -> i.put("allowed", true) } }
            schema.put("name", "Guard test ${System.currentTimeMillis()}").put("cutoff", schema.getJSONArray("items").objects().first().let {
                if (it.optJSONArray("items").objects().isEmpty()) it.getJSONObject("quality").getInt("id") else it.getInt("id") })
            val id = JSONObject(a.ok("POST", "${a.api}/qualityprofile", schema)).getInt("id")
            try {
                a.keepGuard()
                val p = a.obj("${a.api}/qualityprofile/$id")
                val all = p.getJSONArray("items").objects()
                fun quals(i: JSONObject) = i.optJSONArray("items").objects().map { it.getJSONObject("quality") }.ifEmpty { listOf(i.getJSONObject("quality")) }
                val allowed = all.filter { it.getBoolean("allowed") }.flatMap(::quals)
                assertTrue(allowed.isNotEmpty(), "${a.service}: something still allowed")
                assertTrue(allowed.none { CopyGuard.badQuality(it) }, "${a.service}: nothing bad allowed: ${allowed.map { it.getString("name") }}")
                val cut = p.getInt("cutoff")
                assertTrue(all.any { it.getBoolean("allowed") && (it.optInt("id") == cut || (it.optJSONArray("items").objects().isEmpty() && it.getJSONObject("quality").getInt("id") == cut)) },
                    "${a.service}: the cut-off is allowed")
                // running it again changes nothing more
                assertFalse(CopyGuard.fix(p, if (a.service == Service.Radarr) a.arr("${a.api}/customformat").objects().first { it.getString("name") == CopyGuard.FORMAT }.getInt("id") else null))
            } finally { runCatching { a.ok("DELETE", "${a.api}/qualityprofile/$id") } }
        }
        // the copies a film has, as the owner's picker lists them: the test source's 1080p one, good and the automatic pick
        val bunny = radarr.arr("${radarr.api}/movie").objects().firstOrNull { it.optInt("tmdbId") == 10378 }
        if (bunny != null) {
            val copies = app.sykino.client.data.Board(app.sykino.client.data.AutomationKeys(listOf(ServiceLink(Service.Radarr, radarrUrl, System.getenv("SY_TEST_RADARR_KEY")))))
                .copies(10378, tv = false)
            assertTrue(copies.isNotEmpty(), "the test source's copy is listed")
            assertTrue(copies.none { it.cinema || it.resolution < 720 })
            assertEquals("1080p", copies.first().quality)
        }
        // Radarr's own parser agrees: its format matches cinema names, and not real ones
        fun matched(title: String) = runBlocking {
            radarr.obj("${radarr.api}/parse?title=" + java.net.URLEncoder.encode(title, "UTF-8")).optJSONArray("customFormats").objects()
                .any { it.optString("name") == CopyGuard.FORMAT }
        }
        cinema.forEach { assertTrue(matched(it), "Radarr matches $it") }
        fine.forEach { assertFalse(matched(it), "Radarr leaves $it") }
    }
}

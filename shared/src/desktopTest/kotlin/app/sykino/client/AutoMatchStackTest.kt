// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.AutoMatch
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.objects
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import app.sykino.json.JSONObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Films Jellyfin couldn't match, matched by Sykino: on the automation test stack's Jellyfin (SY_TEST_JELLYFIN, its films
 * folder SY_TEST_FILMS as the PC sees it), two films in a pack with release-style names. One loses its match (as when
 * a scan stops half-way), one gets the wrong one (the IMDb-only "Special Extended Edition Scenes"); the sweep puts the
 * right TMDb films back, with their pictures. Skipped without them; the films are taken out again afterwards.
 */
class AutoMatchStackTest {
    private fun env(k: String): String? = System.getenv(k)

    @Test
    fun matchesMessyAndWronglyMatchedFilms() = runBlocking {
        val server = env("SY_TEST_JELLYFIN") ?: return@runBlocking
        val films = File(env("SY_TEST_FILMS") ?: return@runBlocking)
        val clip = File(env("SY_TEST_CLIP") ?: return@runBlocking)
        val api = Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "test") }, "test")
        assertNull(api.login("owner", "owner-pass"))
        val pack = File(films, "Sykino Pack (2 Movies)")
        val names = mapOf(
            "The Lord of the Rings The Fellowship of the Ring Extended 2001 UHD BluRay 2160p DV HEVC TrueHD Atmos 7.1 x265-E" to
                "The Lord of the Rings- The Fellowship of the Ring Extended 4K 2001.mkv",
            "The Lord of the Rings The Two Towers Extended 4K 2002 UHD BluRay 2160p DV HEVC TrueHD Atmos 7.1 x265-E" to
                "The Lord of the Rings- The Two Towers Extended 4K 2002.mkv",
        )
        try {
            names.forEach { (folder, file) -> File(pack, folder).mkdirs(); clip.copyTo(File(File(pack, folder), file), overwrite = true) }
            api.post("/Library/Refresh", JSONObject())
            suspend fun mine() = api.getObj("/Items?Recursive=true&IncludeItemTypes=Movie&Fields=ProviderIds,Path&EnableImages=false")
                .optJSONArray("Items").objects().filter { "Sykino Pack" in it.optString("Path") }
            var items = emptyList<JSONObject>()
            for (i in 0 until 90) { items = mine(); if (items.size == 2 && !api.scanRunning()) break; delay(2000) }
            assertEquals(2, items.size, "both films in")
            val fellowship = items.first { "Fellowship" in it.optString("Path") }.optString("Id")
            val towers = items.first { "Two Towers" in it.optString("Path") }.optString("Id")

            // the state on the user's server: one with nothing, one with the bonus-scenes entry from IMDb
            val dto = api.getObj("/Items/$fellowship?userId=${api.session.userId}")
            dto.put("Name", "The Lord of the Rings The Fellowship of the Ring Extended 2001 UHD BluRay 2160p DV HEVC TrueHD Atmos 7.1 x265-E")
                .put("ProviderIds", JSONObject())
            api.post("/Items/$fellowship", dto)
            api.post("/Items/RemoteSearch/Apply/$towers?replaceAllImages=true",
                JSONObject().put("Name", "The Lord of the Rings: The Two Towers - Special Extended Edition Scenes").put("ProductionYear", 2003)
                    .put("ProviderIds", JSONObject().put("Imdb", "tt21811594")).put("SearchProviderName", "The Open Movie Database"))
            fun ids(id: String) = runBlocking { api.getObj("/Items/$id?userId=${api.session.userId}").optJSONObject("ProviderIds") ?: JSONObject() }
            assertTrue(ids(fellowship).optString("Tmdb").isBlank() && ids(towers).optString("Tmdb").isBlank(), "set up unmatched")

            val matched = AutoMatch.sweep(api, MemoryPrefs())
            assertEquals(2, matched)
            assertEquals("120", ids(fellowship).optString("Tmdb"))
            assertEquals("121", ids(towers).optString("Tmdb"))
            val t = api.getObj("/Items/$towers?userId=${api.session.userId}")
            assertEquals("The Lord of the Rings: The Two Towers", t.optString("Name"))
            // TMDb's poster, not OMDb's small one
            val img = api.getArr("/Items/$towers/Images").objects().first { it.optString("ImageType") == "Primary" }
            assertTrue(img.optInt("Width") >= 500, "sharp poster, was ${img.optInt("Width")} wide")
            // tried once: a second sweep asks nothing again
            println("auto-match: ${t.optString("Name")} / ${api.getObj("/Items/$fellowship?userId=${api.session.userId}").optString("Name")}, poster ${img.optInt("Width")}px")
        } finally {
            pack.deleteRecursively()
            runCatching { api.post("/Library/Refresh", JSONObject()) }
        }
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.SubSync
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Lines up a test film's out-of-step subtitle file with a good one and saves it on the server, as an admin.
 * Needs JB_SYNC_SERVER/USER/PW and JB_SYNC_FILM (a film with an out-of-step JB_SYNC_LANG subtitle and an English one).
 */
class SubSyncServerTest {
    @Test
    fun linesUpAndSaves() = runBlocking {
        val url = System.getenv("JB_SYNC_SERVER") ?: return@runBlocking
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(url, "test") }, "test")
        api.login(System.getenv("JB_SYNC_USER"), System.getenv("JB_SYNC_PW"))
        val film = api.itemsOf("/Items?userId=${api.session.userId}&Recursive=true&IncludeItemTypes=Movie&SearchTerm=${java.net.URLEncoder.encode(System.getenv("JB_SYNC_FILM"), "UTF-8")}").first()
        api.post("/Items/${film.id}/Refresh?metadataRefreshMode=Default&imageRefreshMode=None&replaceAllMetadata=false", org.json.JSONObject())
        val lang = System.getenv("JB_SYNC_LANG")
        var item = api.item(film.id)!!
        repeat(20) { if (item.sources.first().subtitles.none { it.language?.startsWith(lang) == true }) { kotlinx.coroutines.delay(1500); item = api.item(film.id)!! } }
        val source = item.sources.first()
        val target = source.subtitles.first { it.language?.startsWith(lang) == true }
        val reference = source.subtitles.first { it.language == "eng" }
        val r = SubSync.syncAndSave(api, item.id, source.id, target, reference)
        println("result: $r")
        assertTrue(r is SubSync.Result.Saved, "$r")
        val after = api.item(film.id)!!.sources.first().subtitles
        println("subtitles now: " + after.joinToString { "${it.index} ${it.language} ext=${it.isExternal}" })
    }
}

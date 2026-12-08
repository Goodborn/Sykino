// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Credit
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import kotlinx.coroutines.runBlocking
import app.sykino.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The cast of a film not on the server yet, and finding those people on the server (JB_TEST_SERVER for that part). */
class WantedPeopleTest {
    @Test fun castThenMakersEachOnce() {
        val o = JSONObject("""{"credits":{
            "cast":[{"id":2,"name":"B Actor","character":"Second","order":1,"profilePath":null},
                    {"id":1,"name":"A Actor","character":"Lead","order":0,"profilePath":"/a.jpg"},
                    {"id":1,"name":"A Actor","character":"Lead","order":0,"profilePath":"/a.jpg"}],
            "crew":[{"id":9,"name":"Dee Rector","job":"Director"},{"id":9,"name":"Dee Rector","job":"Director"},
                    {"id":9,"name":"Dee Rector","job":"Screenplay"},{"id":7,"name":"Pro Ducer","job":"Producer"},
                    {"id":0,"name":"","job":"Director"},{"id":5,"name":"Grip","job":"Key Grip"}]}}""")
        val c = Credit.credits(o, tv = false)
        assertEquals(listOf("A Actor/Actor", "B Actor/Actor", "Dee Rector/Director", "Dee Rector/Writer", "Pro Ducer/Producer"),
            c.map { "${it.name}/${it.type}" })
        assertEquals("https://image.tmdb.org/t/p/w185/a.jpg", c[0].photo)
        assertNull(c[1].photo)
        assertEquals("Lead", c[0].role)
        // a show: its creators instead of directors; nothing at all is fine
        val tv = Credit.credits(JSONObject("""{"createdBy":[{"id":3,"name":"Cree Ator"}],"credits":{"cast":[],"crew":[]}}"""), tv = true)
        assertEquals(listOf("Cree Ator/Creator"), tv.map { "${it.name}/${it.type}" })
        assertTrue(Credit.credits(JSONObject("{}"), tv = false).isEmpty())
    }

    @Test fun findsPeopleOnTheServerOnly() {
        val server = System.getenv("JB_TEST_SERVER") ?: return
        val api = Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "Test") }, "Test")
        runBlocking {
            assertNull(api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS").orEmpty()))
            // someone in a film here: by TMDB id, and by name alone when TMDB's id differs
            val anyone = api.library("Movie", 0, limit = 50).first.firstNotNullOfOrNull { api.item(it.id)?.people?.firstOrNull { p -> p.type == "Actor" } }
            assertNotNull(anyone)
            val byName = api.findPerson(anyone.name.uppercase(), -1)
            assertEquals(anyone.id, byName?.id)
            // their page lists only what's on the server
            assertTrue(api.filmography(anyone.id).isNotEmpty())
            // someone with nothing here
            assertNull(api.findPerson("Zzyzx Nobody Qwerty", 999_999_999))
        }
    }
}

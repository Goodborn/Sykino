// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Jellyfin
import app.sykino.client.data.NewLibrary
import app.sykino.client.data.ServerSetup
import app.sykino.client.data.Session
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A brand-new Jellyfin set up from the app: folders browsed, first admin made, libraries added,
 * signed in. Only with JB_SETUP_SERVER pointing at a fresh, never set up server (it sets it up),
 * one with /media/Movies and /media/Shows on its disk.
 */
class ServerSetupTest {
    @Test
    fun setsUpAFreshServer(): Unit = runBlocking {
        val url = System.getenv("JB_SETUP_SERVER") ?: return@runBlocking
        val api = Jellyfin(Session(ScreensTestPrefs()), "test")
        val info = api.probe(url)!!
        assertTrue(!info.setUp, "the server is fresh")

        val setup = ServerSetup(api, info.address)
        assertTrue(setup.folders(null).isNotEmpty(), "its drives")
        assertEquals(listOf("Movies", "Shows"), setup.folders("/media").map { it.name })
        assertEquals("/media", setup.parent("/media/Movies"))

        val err = setup.finish("Living room", "jbsetup", "setup-test-1111",
            listOf(NewLibrary("Movies", "movies", listOf("/media/Movies")), NewLibrary("Shows", "tvshows", listOf("/media/Shows"))), java.util.Locale.UK)
        assertNull(err, "set up without a problem")

        assertTrue(api.session.signedIn, "signed in as the new admin")
        assertTrue(api.session.isAdmin)
        assertEquals("jbsetup", api.session.userName)
        val after = api.probe(url)!!
        assertTrue(after.setUp, "the server now counts as set up")
        assertEquals("Living room", after.name)
        assertEquals(setOf("jbsetup", "Kids"), api.publicUsers().map { it.name }.toSet(), "the owner and Kids are on Who's watching?")
        val libs = api.getArr("/Library/VirtualFolders")
        assertEquals(setOf("Movies", "Shows"), (0 until libs.length()).map { libs.getJSONObject(it).optString("Name") }.toSet())

        // later, from Server admin → Films & shows: a folder more, a library more, and both out again
        val admin = app.sykino.client.data.Admin(api)
        admin.addFolder("Movies", "/media/Shows")
        assertEquals(listOf("/media/Movies", "/media/Shows"), admin.libraries().first { it.name == "Movies" }.folders.sorted())
        admin.removeFolder("Movies", "/media/Shows")
        assertEquals(listOf("/media/Movies"), admin.libraries().first { it.name == "Movies" }.folders)
        admin.addLibrary("Extra", "movies", "/media/Shows")
        assertTrue(admin.libraries().any { it.name == "Extra" && it.kind == "movies" })
        admin.removeLibrary("Extra")
        assertEquals(setOf("Movies", "Shows"), admin.libraries().map { it.name }.toSet())
    }
}

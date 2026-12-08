// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** In-memory settings, so tests never touch the app's real ones. */
class MemoryPrefs : Prefs {
    private val m = HashMap<String, Any?>()
    override fun getString(key: String, def: String?) = m[key] as String? ?: def
    override fun putString(key: String, value: String?) { m[key] = value }
    override fun getBoolean(key: String, def: Boolean) = m[key] as Boolean? ?: def
    override fun putBoolean(key: String, value: Boolean) { m[key] = value }
    override fun getInt(key: String, def: Int) = m[key] as Int? ?: def
    override fun putInt(key: String, value: Int) { m[key] = value }
    @Suppress("UNCHECKED_CAST") override fun getStringSet(key: String) = m[key] as Set<String>? ?: emptySet()
    override fun putStringSet(key: String, value: Set<String>) { m[key] = value }
}

/**
 * Adding profiles from the admin screen, against a throwaway test server (never a real one): JB_TEST_SERVER=http://127.0.0.1:18096,
 * JB_TEST_ADMIN / JB_TEST_ADMIN_PASS for its admin,
 * JB_TEST_USER / JB_TEST_USER_PASS for someone who isn't. Every profile it makes is deleted again.
 */
class ProfilesTest {
    private val server = System.getenv("JB_TEST_SERVER")
    private val adminName = System.getenv("JB_TEST_ADMIN") ?: "jbadmin"
    private val adminPass = System.getenv("JB_TEST_ADMIN_PASS") ?: ""

    private fun api(): Jellyfin {
        val session = Session(MemoryPrefs())
        session.setServer(server!!, "test")
        return Jellyfin(session, "test")
    }

    /** The admin's view of every user (the public list hides hidden ones). */
    private fun adminUsers(api: Jellyfin): List<JSONObject> {
        val base = """MediaBrowser Client="Sykino-test", Device="test", DeviceId="jb-test-check", Version="1""""
        val auth = app.sykino.sys.JvmHttp.client.newCall(Request.Builder().url("$server/Users/AuthenticateByName").header("Authorization", base)
            .post(okhttp3.RequestBody.create(null, JSONObject().put("Username", adminName).put("Pw", adminPass).toString().toByteArray()))
            .header("Content-Type", "application/json").build()).execute().use { JSONObject(it.body.string()) }
        val token = auth.getString("AccessToken")
        val h = """$base, Token="$token""""
        val arr = app.sykino.sys.JvmHttp.client.newCall(Request.Builder().url("$server/Users").header("Authorization", h).build()).execute().use { JSONArray(it.body.string()) }
        app.sykino.sys.JvmHttp.client.newCall(Request.Builder().url("$server/Sessions/Logout").header("Authorization", h).post(okhttp3.RequestBody.create(null, ByteArray(0))).build()).execute().close()
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    private fun remove(api: Jellyfin, name: String) {
        val u = adminUsers(api).firstOrNull { it.getString("Name") == name } ?: return
        val base = """MediaBrowser Client="Sykino-test", Device="test", DeviceId="jb-test-check", Version="1""""
        val token = app.sykino.sys.JvmHttp.client.newCall(Request.Builder().url("$server/Users/AuthenticateByName").header("Authorization", base)
            .post(okhttp3.RequestBody.create(null, JSONObject().put("Username", adminName).put("Pw", adminPass).toString().toByteArray()))
            .header("Content-Type", "application/json").build()).execute().use { JSONObject(it.body.string()).getString("AccessToken") }
        val h = """$base, Token="$token""""
        app.sykino.sys.JvmHttp.client.newCall(Request.Builder().url("$server/Users/${u.getString("Id")}").header("Authorization", h).delete().build()).execute().close()
        app.sykino.sys.JvmHttp.client.newCall(Request.Builder().url("$server/Sessions/Logout").header("Authorization", h).post(okhttp3.RequestBody.create(null, ByteArray(0))).build()).execute().close()
    }

    @Test
    fun adminAddsSafeVisibleProfile() = runBlocking {
        if (server == null) return@runBlocking
        val api = api()
        val name = "JbTestNew"
        remove(api, name)
        try {
            assertEquals(null, api.login(adminName, adminPass))
            assertEquals(null, api.addProfile(name, "", kids = false))
            val p = adminUsers(api).first { it.getString("Name") == name }.getJSONObject("Policy")
            assertFalse(p.getBoolean("IsHidden"), "shown on the picker")
            assertFalse(p.getBoolean("IsAdministrator"))
            assertFalse(p.getBoolean("EnableContentDeletion"))
            assertFalse(p.getBoolean("EnableContentDownloading"), "no downloads until the admin allows them")
            assertTrue(api.publicUsers().any { it.name == name }, "listed publicly")
            api.logout()
            assertEquals(null, api.login(name, ""), "signs in with no password")
            api.logout()
        } finally { remove(api, name) }
    }

    @Test
    fun kidsGetsFamilyRatings() = runBlocking {
        if (server == null) return@runBlocking
        val api = api()
        val name = "JbTestKids"
        remove(api, name)
        try {
            assertEquals(null, api.login(adminName, adminPass))
            assertEquals(null, api.addProfile(name, "", kids = true))
            val p = adminUsers(api).first { it.getString("Name") == name }.getJSONObject("Policy")
            assertEquals(10, p.getInt("MaxParentalRating"))
            assertTrue(p.getJSONArray("BlockUnratedItems").toString().contains("Movie"))
            api.logout()
        } finally { remove(api, name) }
    }

    @Test
    fun onlyAdminsAndNoDuplicates() = runBlocking {
        if (server == null) return@runBlocking
        val api = api()
        val name = "JbTestNope"
        remove(api, name)
        // someone who isn't an admin is refused and nothing is made
        val plain = System.getenv("JB_TEST_USER") ?: return@runBlocking
        assertEquals(null, api.login(plain, System.getenv("JB_TEST_USER_PASS") ?: ""))
        assertEquals("Only an admin can add profiles.", api.addProfile(name, "", kids = false))
        api.logout()
        assertFalse(adminUsers(api).any { it.getString("Name") == name }, "nothing left behind")
        // a taken name
        assertEquals(null, api.login(adminName, adminPass))
        assertTrue(api.addProfile(adminName, "", kids = false)!!.contains("already a profile"))
        api.logout()
    }

    @Test
    fun adminDeletesAProfileButNotThemselves() = runBlocking {
        if (server == null) return@runBlocking
        val api = api()
        val name = "JbTestGone"
        remove(api, name)
        assertEquals(null, api.login(adminName, adminPass))
        assertEquals(null, api.addProfile(name, "", kids = false))
        val admin = app.sykino.client.data.Admin(api)
        val person = admin.people().first { it.name == name }
        admin.deleteProfile(person.id)
        assertFalse(admin.people().any { it.name == name }, "gone from the server")
        val me = admin.people().first { it.id == api.session.userId }
        assertTrue(runCatching { admin.deleteProfile(me.id) }.isFailure, "can't delete yourself")
        api.logout()
    }
}

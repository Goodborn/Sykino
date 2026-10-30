// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.cast.AppRemote
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.SyncPlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A Sykino TV pauses a cast film when the phone casting it goes quiet, and not while it's there (JB_TEST_SERVER). */
class CastAliveTest {
    private fun api(name: String): Jellyfin? {
        val server = System.getenv("JB_TEST_SERVER") ?: return null
        return Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "Test") }, name).also {
            runBlocking { kotlin.test.assertTrue(it.login(System.getenv("JB_TEST_USER") ?: "Mia", System.getenv("JB_TEST_PASS") ?: "") == null) }
        }
    }

    @Test fun quietPhoneStopsTheTv() = runBlocking {
        val tvApi = api("Alive TV") ?: return@runBlocking
        val phoneApi = api("Alive phone")!!
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val tv = SyncPlay(tvApi, scope).also { it.connect() }
        val lost = mutableListOf<String>()
        scope.launch { tv.castLost.collect { lost += it } }
        val played = scope.launch { tv.plays.first() }
        // the TV's session, once it has told the server what it can do
        var sid: String? = null
        for (i in 0 until 40) {
            val s = phoneApi.getArr("/Sessions?deviceId=${tvApi.session.deviceId}").optJSONObject(0)
            val cmds = s?.optJSONArray("SupportedCommands")?.toString() ?: s?.optJSONObject("Capabilities")?.optJSONArray("SupportedCommands")?.toString() ?: ""
            if (s != null && "SendString" in cmds) { sid = s.optString("Id"); break }
            delay(250)
        }
        assertNotNull(sid, "the TV says it takes SendString")
        val film = phoneApi.library("Movie", 0, limit = 1).first.first()
        val phone = AppRemote(phoneApi, sid, tvApi.session.deviceId, { println("phone: $it") })
        phone.connect()
        phone.playItem(film.id, 0, film.runTimeTicks / 10_000, null, null, null)
        assertNotNull(withTimeoutOrNull(10_000) { played.join() }, "the TV got the film")
        delay(20_000)
        assertEquals(emptyList(), lost, "nothing stopped while the phone is there")
        // the phone goes away without a word (app killed, battery out)
        phone.close()
        val at = System.currentTimeMillis()
        while (lost.isEmpty() && System.currentTimeMillis() - at < 25_000) delay(200)
        println("stopped after ${System.currentTimeMillis() - at} ms")
        assertEquals(listOf(film.id), lost, "the TV pauses the film")

        // a phone that stops casting itself: nothing left to stop later
        lost.clear()
        val phone2 = AppRemote(phoneApi, sid, tvApi.session.deviceId)
        phone2.connect()
        phone2.playItem(film.id, 0, film.runTimeTicks / 10_000, null, null, null)
        delay(6000)
        phone2.stop(); phone2.close()
        delay(20_000)
        assertNull(lost.firstOrNull(), "a stopped cast isn't paused later")
        tv.disconnect(); scope.cancel()
    }
}

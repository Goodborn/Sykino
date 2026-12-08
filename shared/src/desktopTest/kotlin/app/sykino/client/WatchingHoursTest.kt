// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Hours
import app.sykino.client.ui.clockText
import app.sykino.client.ui.hoursSummary
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.DayOfWeek.FRIDAY
import kotlinx.datetime.DayOfWeek.MONDAY
import kotlinx.datetime.DayOfWeek.SATURDAY
import kotlinx.datetime.DayOfWeek.SUNDAY
import kotlinx.datetime.LocalDateTime
import app.sykino.sys.time.*
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Watching hours: what Jellyfin is sent, reading it back, and who may watch when. */
class WatchingHoursTest {
    private fun h(vararg d: Pair<DayOfWeek, Pair<Int, Int>>) = Hours(mapOf(*d))
    private fun at(d: Int, hour: Int, min: Int = 0) = LocalDateTime(2026, 10, d, hour, min)   // 12 Oct 2026 is a Monday

    /** What Jellyfin hands back: the entries we sent, with ids. */
    private fun echo(h: Hours) = JSONArray().apply {
        val sent = h.toSchedules("u")
        for (i in 0 until sent.length()) put(JSONObject(sent.getJSONObject(i).toString()).put("Id", i + 1))
    }

    @Test fun anEveningIsOneEntry() {
        val s = h(MONDAY to (19 * 60 to 21 * 60 + 30)).toSchedules("u")
        assertEquals(1, s.length())
        assertEquals("Monday", s.getJSONObject(0).getString("DayOfWeek"))
        assertEquals(19.0, s.getJSONObject(0).getDouble("StartHour"))
        assertEquals(21.5, s.getJSONObject(0).getDouble("EndHour"))
    }

    @Test fun pastMidnightIsSplitAndJoinedBack() {
        val late = h(FRIDAY to (20 * 60 to 60))   // Friday 8pm to 1am
        val s = late.toSchedules("u")
        assertEquals(2, s.length())
        assertEquals("Saturday", s.getJSONObject(1).getString("DayOfWeek"))
        assertEquals(1.0, s.getJSONObject(1).getDouble("EndHour"))
        assertEquals(late, Hours.from(echo(late)))
    }

    @Test fun untilMidnightAndAllDayRoundTrip() {
        for (x in listOf(h(SUNDAY to (18 * 60 to 0)), h(SATURDAY to (0 to 0)), h(MONDAY to (9 * 60 to 17 * 60), SUNDAY to (22 * 60 to 2 * 60))))
            assertEquals(x, Hours.from(echo(x)))
    }

    @Test fun readsTheDashboardsGroups() {
        val a = JSONArray().put(JSONObject().put("DayOfWeek", "Weekday").put("StartHour", 16).put("EndHour", 20))
        val got = Hours.from(a)
        assertEquals(5, got.days.size)
        assertEquals(16 * 60 to 20 * 60, got.days[MONDAY])
        assertEquals("Weekdays 4pm–8pm, not weekends", hoursSummary(got))
    }

    @Test fun whoMayWatchWhen() {
        val evenings = h(MONDAY to (19 * 60 to 21 * 60), FRIDAY to (20 * 60 to 60))
        assertTrue(evenings.allowsAt(at(12, 19, 30)))
        assertFalse(evenings.allowsAt(at(12, 21, 0)))
        assertFalse(evenings.allowsAt(at(13, 20)))         // Tuesday: not at all
        assertTrue(evenings.allowsAt(at(16, 23)))          // Friday night
        assertTrue(evenings.allowsAt(at(17, 0, 30)))       // and on past midnight
        assertFalse(evenings.allowsAt(at(17, 1, 0)))
        assertTrue(Hours(emptyMap()).allowsAt(at(13, 3)))
        assertEquals(at(16, 20), evenings.nextStart(at(13, 10)))
    }

    @Test fun readableTimes() {
        assertEquals("7pm", clockText(19 * 60))
        assertEquals("7:30am", clockText(7 * 60 + 30))
        assertEquals("midnight", clockText(0))
        assertEquals("noon", clockText(720))
        assertEquals("Every day 8am–9pm", hoursSummary(Hours(DayOfWeek.entries.associateWith { 8 * 60 to 21 * 60 })))
        assertEquals("Any time", hoursSummary(Hours(emptyMap())))
    }

    // --- the rest screen: which it says, from what the server answers ------------------------

    /** A signed-in profile on a pretend server whose /Users/Me answers [status]. */
    private fun shutOut(status: Int, cached: Hours?, paused: Boolean = false, check: suspend (Jellyfin) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> ex.sendResponseHeaders(status, -1); ex.close() }
            start()
        }
        try {
            val prefs = ScreensTest.MemoryPrefs().apply {
                putString("serverUrl", "http://127.0.0.1:${server.address.port}"); putString("serverId", "s"); putString("token", "t")
                putString("userId", "u1"); putString("userName", "Mia"); putString("deviceId", "tv")
            }
            val api = Jellyfin(Session(prefs), "Test")
            cached?.let { api.session.rememberHours("Mia", it, paused) }
            runBlocking { check(api) }
        } finally { server.stop(0) }
    }

    // hours that are never open right now: only on a day other than today
    private val notToday = Hours(mapOf(LocalDateTime.now().dayOfWeek.plus(1) to (16 * 60 to 20 * 60)))

    @Test fun outsideHoursIsNeverCalledPaused() {
        // the TV's case: the server says "outside the hours" (403) but this device never saw them
        shutOut(403, cached = null) { api ->
            api.checkRest()
            val r = api.resting!!
            assertFalse(r.paused); assertTrue(r.hoursUnknown)
        }
        // seen them before: the week shows, and when it opens
        shutOut(403, cached = notToday) { api ->
            api.checkRest()
            val r = api.resting!!
            assertFalse(r.paused); assertFalse(r.hoursUnknown)
            assertEquals(notToday, r.hours); assertTrue(r.opens != null)
        }
    }

    @Test fun pausedIs401() = shutOut(401, cached = notToday) { api ->
        api.checkRest()
        assertTrue(api.resting!!.paused)
    }

    /**
     * Signing in on a pretend server that refuses with 403 (as Jellyfin does both when paused and
     * outside the hours) and lists [listed] on "Who's watching?" (paused profiles drop off it).
     */
    private fun signInRefused(listed: List<String>, prefs: ScreensTest.MemoryPrefs = ScreensTest.MemoryPrefs(), check: (Jellyfin) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                if (ex.requestURI.path == "/Users/Public") {
                    val body = JSONArray(listed.map { n -> JSONObject().put("Id", n).put("Name", n)
                        .put("Policy", JSONObject().put("AccessSchedules", notToday.toSchedules(n))) }).toString().toByteArray()
                    ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) }
                } else { ex.sendResponseHeaders(403, -1); ex.close() }
            }
            start()
        }
        try {
            prefs.putString("serverUrl", "http://127.0.0.1:${server.address.port}"); prefs.putString("serverId", "s"); prefs.putString("deviceId", "tv")
            val api = Jellyfin(Session(prefs), "Test")
            runBlocking { api.login("Mia", "") }
            check(api)
        } finally { server.stop(0) }
    }

    @Test fun pausedAtSignInIsNotCalledOffHours() {
        val prefs = ScreensTest.MemoryPrefs()
        // still listed: outside the hours, so the week shows
        signInRefused(listOf("Mia", "Leo"), prefs) { api ->
            val r = api.resting!!
            assertFalse(r.paused); assertEquals(notToday, r.hours); assertTrue(r.opens != null)
        }
        // then paused (which takes her off the list), though her hours are closed too: it says paused
        signInRefused(listOf("Leo"), prefs) { api -> assertTrue(api.resting!!.paused) }
        // a profile this device never saw listed (hidden) isn't taken for paused
        signInRefused(listOf("Leo")) { api -> assertFalse(api.resting!!.paused) }
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.DiskGuard
import app.sykino.client.data.HealthLight
import app.sykino.client.data.Service
import app.sykino.client.data.ServiceHealth
import app.sykino.client.data.ServiceLink
import app.sykino.client.data.TvAsk
import app.sykino.client.ui.AppLanguage
import app.sykino.client.ui.Words
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Still watching?, TV sign-in links, the health light and the word lists, without a server. */
class TodaysPartsTest {
    @Test
    fun stillWatchingAsksAfterThreeAndAnyPressCarriesOn() {
        val s = StillWatching()
        repeat(StillWatching.ASK_AFTER - 1) { s.playedOn() }
        assertFalse(s.asking)
        s.playedOn()
        assertTrue(s.asking)
        s.timedOut()
        assertTrue(s.dimmed && !s.asking)
        assertTrue(s.pressed(), "a press while dimmed only answers it")
        assertFalse(s.active)
        // the count starts again after a press
        repeat(StillWatching.ASK_AFTER - 1) { s.playedOn() }
        assertFalse(s.pressed())
        s.playedOn()
        assertFalse(s.asking)
    }

    @Test
    fun aSignInLinkComesBackAsItWent() {
        val a = TvAsk("srv 1", "user&1", "Zoë Ölm", "482917", "Living Room TV = big")
        assertEquals(a, TvAsk.parse(a.link))
        assertNull(TvAsk.parse("https://example.com/?c=123456"))
        assertNull(TvAsk.of(mapOf("c" to "12")))
        assertEquals("A TV", TvAsk.of(mapOf("c" to "12 34 56"))?.device)
    }

    private fun down(s: Service) = ServiceHealth(ServiceLink(s, "http://x"), null, "Not answering")
    private fun up(s: Service) = ServiceHealth(ServiceLink(s, "http://x"), "1", null)

    @Test
    fun theHealthLightSaysTheWorstThing() {
        // past the first minutes after Sykino starts, when nothing is called down yet
        HealthLight.started = System.currentTimeMillis() - 60 * 60_000L
        assertEquals(HealthLight.Level.Green, HealthLight.of(listOf(up(Service.Radarr)), null).level)
        val vpn = HealthLight.of(listOf(down(Service.Seerr), down(Service.Vpn)), null)
        assertEquals(HealthLight.Level.Red, vpn.level)
        assertTrue(vpn.sentence!!.contains("VPN"))
        val full = HealthLight.of(listOf(down(Service.Seerr)), DiskGuard.State(10 * DiskGuard.GB, paused = true, keepGoing = false))
        assertEquals(HealthLight.Fix.FreeUp, full.fix)
        val low = HealthLight.of(emptyList(), DiskGuard.State(25 * DiskGuard.GB, paused = false, keepGoing = false))   // under the 30 GB warning, over the 20 GB pause
        assertEquals(HealthLight.Level.Orange, low.level)
    }

    @Test
    fun everyLanguageFileReadsAndKeepsItsGaps() = runBlocking {
        try {
            for (lang in AppLanguage.entries.drop(1)) {
                Words.load(lang)
                val said = Words.tr("Season 3")
                assertTrue("3" in said && said != "Season 3", "$lang: Season 3 → $said")
            }
        } finally { Words.load(AppLanguage.English) }
    }

    /** Film and show names aren't Sykino's words: a film called "Up" or "Home" keeps its name in German. */
    @Test
    fun filmNamesStayAsTheServerHasThem() = runBlocking {
        try {
            Words.load(AppLanguage.German)
            val names = listOf("Up", "Home", "Frozen", "On the Waterfront", "Skip Tracer", "Watching the Detectives")
            names.forEach { app.sykino.client.data.Item.from(app.sykino.json.JSONObject().put("Id", it).put("Name", it).put("Type", "Movie")) }
            assertEquals(names, names.map { Words.tr(it) })
            // Sykino's own words still change
            assertTrue(Words.tr("Settings") != "Settings")
        } finally { Words.load(AppLanguage.English) }
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later
package app.sykino.client

import app.sykino.client.data.HealthLight
import app.sykino.client.data.Service
import app.sykino.client.data.ServiceHealth
import app.sykino.client.data.ServiceLink
import app.sykino.client.ui.PcSwitch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** An app started here moments ago doesn't answer yet: that's said calmly, and anything else wrong still shows. */
class WakingUpTest {
    private fun h(s: Service, problem: String?) = ServiceHealth(ServiceLink(s, "http://127.0.0.1:1", "k"), "1".takeIf { problem == null }, problem)

    @Test fun startedMomentsAgoIsNotBroken() {
        val silent = h(Service.Radarr, ServiceHealth.NOT_ANSWERING)
        assertTrue(PcSwitch.settling(listOf(silent)).single().broken, "nothing was started: it's broken")
        PcSwitch.woke(Service.Radarr)
        val (radarr, sonarr, seerr) = PcSwitch.settling(listOf(silent, h(Service.Sonarr, ServiceHealth.NOT_ANSWERING), h(Service.Seerr, null)))
        assertTrue(radarr.starting); assertFalse(radarr.broken)
        assertTrue(sonarr.broken, "another one that doesn't answer still shows")
        assertTrue(seerr.ok)
        assertFalse(PcSwitch.settling(listOf(h(Service.Radarr, "Doesn't accept the key or password any more"))).single().starting, "a wrong key isn't waking up")
        assertEquals(HealthLight.Level.Green, HealthLight.of(listOf(radarr, seerr), null).level)
    }
}

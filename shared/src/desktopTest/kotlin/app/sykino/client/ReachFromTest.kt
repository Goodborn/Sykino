// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Service
import app.sykino.client.data.ServiceLink
import app.sykino.client.data.reachFrom
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals

/** A service saved under an address this device can't reach is tried on the computer it reaches Jellyfin at. */
class ReachFromTest {
    @Test fun unreachableAddressFallsBackToTheServers() = runBlocking {
        ServerSocket(0).use { radarr ->
            val p = radarr.localPort
            // 192.0.2.1 is a documentation address: never there
            val saved = ServiceLink(Service.Radarr, "http://192.0.2.1:$p", "k")
            assertEquals("http://127.0.0.1:$p", saved.reachFrom("http://127.0.0.1:8096").url)
            // one that answers stays as saved
            val near = ServiceLink(Service.Radarr, "http://127.0.0.1:$p", "k")
            assertEquals(near.url, near.reachFrom("http://localhost:8096").url)
        }
        // nothing on the server either: left as it was
        val gone = ServiceLink(Service.Radarr, "http://192.0.2.1:1", "k")
        assertEquals(gone.url, gone.reachFrom("http://127.0.0.1:8096").url)
    }
}

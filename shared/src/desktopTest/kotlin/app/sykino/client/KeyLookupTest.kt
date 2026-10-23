// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Service
import app.sykino.client.data.ServiceLink
import app.sykino.client.data.autofill
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KeyLookupTest {
    @Test fun leavesAnUnreachableServiceAlone() = runBlocking {
        val l = ServiceLink(Service.Radarr, "http://127.0.0.1:1")
        assertEquals(l, autofill(l))
        assertEquals(ServiceLink(Service.Seerr, ""), autofill(ServiceLink(Service.Seerr, "")))
    }

    /** Against a running Bazarr (JB_BAZARR=http://host:6767): its key is read from its own page. */
    @Test fun readsBazarrsKey() = runBlocking {
        val url = System.getenv("JB_BAZARR") ?: return@runBlocking
        assertTrue(autofill(ServiceLink(Service.Bazarr, url)).key.length >= 16)
    }
}

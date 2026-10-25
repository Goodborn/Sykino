// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.cast.CastFinder
import kotlin.test.Test

/** Only looks (mDNS and SSDP) on this PC's networks and prints what answers; connects to nothing. JB_CAST_FIND=1. */
class CastFindLanTest {
    @Test
    fun listsWhatAnswers() {
        System.getenv("JB_CAST_FIND") ?: return
        println("chromecasts: ${CastFinder.chromecasts(4000)}")
        println("dlna: ${CastFinder.dlnaTvs(4000).map { it.name + " " + it.location }}")
    }
}

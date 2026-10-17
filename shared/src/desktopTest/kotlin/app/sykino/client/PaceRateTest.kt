// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import kotlin.test.Test
import kotlin.test.assertEquals

class PaceRateTest {
    private val tv = listOf(23.976f, 24f, 25f, 29.97f, 30f, 50f, 59.94f, 60f)

    @Test
    fun picksTheFilmsOwnRate() {
        assertEquals(23.976f, paceRate(60f, tv, 23.976))
        assertEquals(24f, paceRate(60f, tv, 24.0))
        assertEquals(25f, paceRate(60f, tv, 25.0))
        assertEquals(50f, paceRate(60f, listOf(50f, 60f), 25.0))
    }

    @Test
    fun keepsAScreenThatAlreadyFits() {
        assertEquals(null, paceRate(60f, tv, 30.0))
        assertEquals(null, paceRate(59.94f, tv, 29.97))
        assertEquals(null, paceRate(120f, listOf(60f, 120f), 24.0))
    }

    @Test
    fun nearlyThereOnlyWhenNothingFits() {
        assertEquals(24f, paceRate(60f, listOf(24f, 60f), 23.976))
        assertEquals(null, paceRate(60f, listOf(60f), 23.976))
        assertEquals(null, paceRate(60f, tv, 0.0))
    }
}

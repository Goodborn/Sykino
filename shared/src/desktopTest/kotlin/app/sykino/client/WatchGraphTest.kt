// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.ui.Span
import app.sykino.client.ui.buckets
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/** "Films over time" on the profile: films counted by week, month and year. */
class WatchGraphTest {
    private val today = LocalDate.of(2026, 10, 14)   // a Wednesday
    private val days = listOf(
        LocalDate.of(2026, 10, 12), LocalDate.of(2026, 10, 14),   // this week (Monday 12th on)
        LocalDate.of(2026, 10, 11),                               // last week's Sunday
        LocalDate.of(2026, 9, 3), LocalDate.of(2026, 9, 30),
        LocalDate.of(2025, 11, 1),                                // 11 months back: still in the year of months
        LocalDate.of(2025, 10, 31),                               // 12 months back: not
        LocalDate.of(2019, 5, 5),
    )

    @Test fun weeksStartOnMonday() {
        val w = buckets(days, Span.Week, today)
        assertEquals(12, w.size)
        assertEquals("12 Oct", w.last().label)
        assertEquals(2, w.last().count)
        assertEquals(1, w[10].count)
    }

    @Test fun theLastTwelveMonths() {
        val m = buckets(days, Span.Month, today)
        assertEquals(12, m.size)
        assertEquals(listOf("Nov", "Oct"), listOf(m.first().label, m.last().label))
        assertEquals("October 2026", m.last().long)
        assertEquals(3, m.last().count)
        assertEquals(2, m[10].count)
        assertEquals(1, m.first().count)
    }

    @Test fun yearsSinceTheFirstFilm() {
        val y = buckets(days, Span.Year, today)
        assertEquals((2019..2026).map { "$it" }, y.map { it.label })
        assertEquals(5, y.last().count)
        // a newcomer still sees five years
        assertEquals(5, buckets(listOf(today), Span.Year, today).size)
        // and a long history only the last twelve
        assertEquals(12, buckets(listOf(LocalDate.of(1990, 1, 1)), Span.Year, today).size)
    }
}

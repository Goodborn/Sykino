// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The sleep timer's sound: full until three minutes left, barely lower until ten seconds left, then fading to silence. */
class SleepTimerTest {
    @Test
    fun soundEasesThenFadesInTheLastTenSeconds() {
        assertEquals(1f, sleepVolume(Long.MAX_VALUE))
        assertEquals(1f, sleepVolume(180_000))
        val steps = listOf(170_000L, 120_000, 60_000, 30_000, 10_000, 7_500, 5_000, 2_500, 0).map(::sleepVolume)
        assertTrue(steps.zipWithNext().all { (a, b) -> b < a }, "goes down the whole way: $steps")
        assertTrue(sleepVolume(10_000) >= 0.89f, "hardly quieter until the last ten seconds")
        assertTrue(sleepVolume(5_000) in 0.4f..0.5f, "half way through the fade at five seconds")
        assertEquals(0f, sleepVolume(0), "silent as it stops")
    }

    @Test
    fun menuSaysLengthsAndClockTimesPlainly() {
        assertEquals(listOf("15 minutes", "45 minutes", "1 hour", "2 hours"), listOf(15, 45, 60, 120).map(::sleepLength))
        val ten = kotlinx.datetime.LocalTime(22, 50)
        assertEquals("23:20", sleepClock(30 * 60_000L, ten))
        assertEquals("00:20", sleepClock(90 * 60_000L, ten), "past midnight")
        assertEquals(null, sleepClock(Long.MAX_VALUE, ten), "no time when the film's length is unknown")
    }
}

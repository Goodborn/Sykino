// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.SubSync
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SubSyncTest {
    /** A film's worth of lines at uneven times, as real subtitles are. */
    private fun reference(): List<SubSync.Cue> {
        val r = java.util.Random(7)
        var t = 5_000L
        return (1..700).map { i -> val len = 900L + r.nextInt(3_500); val c = SubSync.Cue(t, t + len, "Line $i"); t += len + 200 + r.nextInt(6_000); c }
    }

    @Test
    fun findsShiftAndSpeed() {
        val ref = reference()
        // the same lines made for a 25 fps copy (faster) and 3.4 s late, a few lines missing and a few extra
        val scale = 23.976 / 25.0
        val off = 3_400L
        val target = ref.filterIndexed { i, _ -> i % 37 != 0 }.map { SubSync.Cue((it.start * scale).toLong() + off, (it.end * scale).toLong() + off, it.text) } +
            listOf(SubSync.Cue(1_000, 2_000, "Translated by"))
        val fit = assertNotNull(SubSync.align(target.sortedBy { it.start }, ref))
        assertEquals(25.0 / 23.976, fit.scale, 1e-6)
        // target * fit.scale + fit.offset should land back on the reference
        val back = SubSync.retime(target.sortedBy { it.start }, fit)
        val diffs = back.filter { it.text.startsWith("Line") }.map { b -> b.start - ref.first { it.text == b.text }.start }
        assertTrue(diffs.all { kotlin.math.abs(it) <= 60 }, "worst ${diffs.maxOf { kotlin.math.abs(it) }} ms off")
        assertTrue(fit.match > 0.8, "match ${fit.match}")
    }

    @Test
    fun linesUpAcrossACut() {
        val ref = reference()
        // made for a copy with an extra 12 s scene a third of the way in, and 2 s late from the start
        val cut = ref[ref.size / 3].start - 500
        val target = ref.filterIndexed { i, _ -> i % 29 != 0 }.map { c -> val d = 2_000L + if (c.start > cut) 12_000 else 0; SubSync.Cue(c.start + d, c.end + d, c.text) }
        val (fixed, fit) = assertNotNull(SubSync.lineUp(target, ref))
        val diffs = fixed.map { b -> b.start - ref.first { it.text == b.text }.start }
        val off = diffs.count { kotlin.math.abs(it) > 150 }
        assertTrue(off <= 3, "$off lines still off (worst ${diffs.maxOf { kotlin.math.abs(it) }} ms), ${fit.words()}")
        // only shifted the whole way: every line already right
        val (same, _) = assertNotNull(SubSync.lineUp(ref.map { it.copy(start = it.start + 3_000, end = it.end + 3_000) }, ref))
        assertTrue(same.zip(ref).all { (a, b) -> kotlin.math.abs(a.start - b.start) <= 60 })
    }

    @Test
    fun saysNoToUnrelatedSubtitles() {
        val r = java.util.Random(99)
        var t = 0L
        val other = (1..500).map { val len = 3_000L + r.nextInt(500); val c = SubSync.Cue(t, t + len, "x"); t += len + 9_000 + r.nextInt(20_000); c }
        assertNull(SubSync.align(other, reference()))
    }

    @Test
    fun readsAndWritesSrt() {
        val text = "﻿1\r\n00:00:01,500 --> 00:00:03,000\r\nHello\r\nthere\r\n\r\n2\r\n00:01:02.250 --> 00:01:04.000\r\nBye\r\n"
        val cues = SubSync.parseSrt(text)
        assertEquals(listOf(1_500L, 62_250L), cues.map { it.start })
        assertEquals("Hello\nthere", cues[0].text)
        assertEquals(cues, SubSync.parseSrt(SubSync.toSrt(cues)))
    }
}

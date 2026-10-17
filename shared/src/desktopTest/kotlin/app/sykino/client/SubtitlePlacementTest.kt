// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.ui.layout.ContentScale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SubtitlePlacementTest {
    private val pad = 0.07f
    private val frac = 0.0533f
    private fun place(vw: Float, vh: Float, scale: ContentScale, burned: Float = 0f, size: Float = 1f) =
        subtitlePlace(1920, 1080, vw, vh, scale, burned, size, pad, frac)
    private fun inBlack(p: Pair<Float, Float>, black: Float) {
        val bottom = p.first * 1080
        assertTrue(bottom > 0f && bottom + 2 * 1.17f * p.second <= black + 0.5f, "two lines inside the black: bottom $bottom, text ${p.second}, black $black")
    }

    @Test fun filmFillingTheScreenKeepsTheUsualPlace() {
        for (s in listOf(ContentScale.Fit, ContentScale.Crop, ContentScale.FillBounds, ContentScale.None))
            assertEquals(pad, place(1920f, 1080f, s).first)
    }

    @Test fun barsInTheFilmTakeTheSubtitles() = inBlack(place(1920f, 1080f, ContentScale.Crop, burned = 0.128f), 0.128f * 1080)

    @Test fun fitBarsTakeTheSubtitles() = inBlack(place(1920f, 804f, ContentScale.Fit), (1080 - 1920 / (1920f / 804)) / 2)

    @Test fun croppedWideFilmHasNoBars() = assertEquals(pad, place(1920f, 804f, ContentScale.Crop).first)

    @Test fun croppedFilmLosesItsBurnedBarsToo() = assertEquals(pad, place(1440f, 1080f, ContentScale.Crop, burned = 0.1f).first)

    @Test fun sideBarsChangeNothing() = assertEquals(pad, place(1440f, 1080f, ContentScale.Fit).first)

    @Test fun thinBarsChangeNothing() = assertEquals(pad, place(1920f, 1040f, ContentScale.Fit).first)

    @Test fun bigSubtitlesGoLowButDontShrinkMuch() {
        val p = place(1920f, 1080f, ContentScale.Fit, burned = 0.128f, size = 1.6f)
        assertTrue(p.first < pad && p.second >= frac * 1.6f * 1080 * (1 - pad) * 0.999f, "low, same size: $p")
        // too big for even one line in the bar: as before
        assertEquals(pad, place(1920f, 1080f, ContentScale.Fit, burned = 0.05f, size = 1.6f).first)
    }

    @Test fun neverShrinksBelow85Percent() {
        for (b in listOf(0.08f, 0.1f, 0.12f, 0.128f, 0.15f, 0.2f)) for (size in listOf(0.8f, 1f, 1.2f, 1.6f)) {
            val p = place(1920f, 1080f, ContentScale.Crop, burned = b, size = size)
            assertTrue(p.second >= frac * size * 1080 * (1 - pad) * 0.849f, "b=$b size=$size: $p")
            assertTrue(p.first > 0f && p.first <= pad, "b=$b size=$size: $p")
        }
    }

    @Test fun unknownSizesKeepTheUsualPlace() {
        assertEquals(pad, subtitlePlace(0, 0, 1920f, 1080f, ContentScale.Fit, 0.1f, 1f, pad, frac).first)
        assertEquals(pad, subtitlePlace(1920, 1080, 0f, 0f, ContentScale.Fit, 0.1f, 1f, pad, frac).first)
    }

    @Test fun sizeStaysAsBefore() = assertEquals(frac * 1080 * (1 - pad), place(1920f, 1080f, ContentScale.Fit, burned = 0.18f).second, 0.01f)

    // a film opening in full frame (logo, recap) and then in its wide picture: the bars still count
    @Test fun barsSurviveAFullFrameOpening() {
        assertEquals(0f, burnedBars(listOf(0f)))
        assertEquals(0f, burnedBars(listOf(0f, 0f, 0.11f)))
        assertEquals(0.11f, burnedBars(listOf(0f, 0f, 0.11f, 0.11f, 0.11f)))
        // a dark scene that looks like wider bars doesn't count either
        assertEquals(0.11f, burnedBars(listOf(0.11f, 0.11f, 0.3f, 0.11f)))
        // a film that fills the screen keeps its subtitles where they always were
        assertEquals(0f, burnedBars(listOf(0f, 0f, 0f, 0.2f)))
    }
}

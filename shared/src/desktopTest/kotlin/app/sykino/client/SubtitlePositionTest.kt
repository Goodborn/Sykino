// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.LIFT_MIN
import app.sykino.client.data.subDown
import app.sykino.client.data.subRoom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Subtitle position: lowering goes a share of the way to the edge for each subtitle, styled ones by their own room. */
class SubtitlePositionTest {
    private val header = """
        [Script Info]
        ScriptType: v4.00+
        PlayResX: 1920
        PlayResY: 1080

        [V4+ Styles]
        Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
        Style: Sign,Arial,40,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,3,0,8,40,40,200,1
        Style: Default,Arial,64,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,3,0,2,40,40,54,1
    """.trimIndent()

    @Test
    fun styledRoomIsItsDefaultStylesMargin() {
        assertEquals(54f / 1080, assRoom(header)!!, 1e-5f)
        // no Default: the first style along the bottom, not the sign at the top
        assertEquals(30f / 1080, assRoom(header.replace("Style: Default", "Style: Main").replace(",54,1", ",30,1"))!!, 1e-5f)
        // no PlayResY: ASS's own 288
        assertEquals(54f / 288, assRoom(header.replace("PlayResY: 1080\n", ""))!!, 1e-5f)
        assertNull(assRoom(null)); assertNull(assRoom("[Script Info]"))
    }

    @Test
    fun lowerIsAShareOfTheRoom() {
        assertEquals(0f, subDown(0)); assertEquals(0f, subDown(20)); assertEquals(1f, subDown(LIFT_MIN))
        assertEquals(0.5f, subDown(LIFT_MIN / 2))
        // usual room 8 %: halfway down leaves 4 %, the edge none, 10 % higher 18 %
        assertEquals(0.04f, subRoom(0.08f, LIFT_MIN / 2), 1e-5f)
        assertEquals(0f, subRoom(0.08f, LIFT_MIN))
        assertEquals(0.18f, subRoom(0.08f, 10), 1e-5f)
    }
}

/** Picture subtitles (PGS): sized from their bottom, lowered by a share of the room under each one. */
class PictureSubtitleTest {
    @Test
    fun movesAndSizesFromTheBottom() {
        // a line from 0.8 to 0.9: room 0.1 under it
        assertEquals(0.8f, pictureTop(0.8f, 0.1f, 1f, 0), 1e-5f)
        // twice the size, same bottom
        assertEquals(0.7f, pictureTop(0.8f, 0.1f, 2f, 0), 1e-5f)
        // on the edge, halfway down, 10 % higher
        assertEquals(0.9f, pictureTop(0.8f, 0.1f, 1f, LIFT_MIN), 1e-5f)
        assertEquals(0.85f, pictureTop(0.8f, 0.1f, 1f, LIFT_MIN / 2), 1e-5f)
        assertEquals(0.7f, pictureTop(0.8f, 0.1f, 1f, 10), 1e-5f)
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import kotlin.test.Test
import kotlin.test.assertEquals

/** The spoiler smudge is made from a tiny picture without failing, at its own small size. */
class VeilSmudgeTest {
    private fun smudge(p: Painter): ImageBitmap {
        val m = Class.forName("app.sykino.client.ui.DetailScreenKt").getDeclaredMethod("smudge", Painter::class.java)
        m.isAccessible = true
        return m.invoke(null, p) as ImageBitmap
    }

    @Test
    fun makesASmudge() {
        val tiny = ImageBitmap(48, 28).also { b ->
            androidx.compose.ui.graphics.Canvas(b).drawRect(0f, 0f, 24f, 28f, androidx.compose.ui.graphics.Paint().apply { color = Color.Red })
        }
        val out = smudge(BitmapPainter(tiny))
        assertEquals(96, out.width); assertEquals(56, out.height)
        val px = IntArray(96 * 56); out.readPixels(px)
        // soft: from the red side to the empty side in steps, not one hard edge
        val row = (0 until 96).map { px[28 * 96 + it] ushr 24 }.distinct()
        assert(row.size > 8) { "not soft: $row" }
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.withSign

/**
 * A picture's colours as a tiny image (4 x 3), from the BlurHash the server keeps for it. Stretched over the page it is
 * nothing but soft colour, no shapes: the backdrop's "light" behind Home's rows.
 */
object Ambient {
    /** The colours last shown behind Home (its banner film's), for Search's background. */
    var last by androidx.compose.runtime.mutableStateOf<String?>(null)
    private val cache = HashMap<String, ImageBitmap?>()

    fun image(hash: String?): ImageBitmap? {
        if (hash.isNullOrBlank()) return null
        return synchronized(cache) { cache.getOrPut(hash) { runCatching { paint(decode(hash, 4, 3)) }.getOrNull() } }
    }

    private fun paint(px: Array<Array<Color>>): ImageBitmap {
        val h = px.size; val w = px[0].size
        val bmp = ImageBitmap(w, h)
        val c = androidx.compose.ui.graphics.Canvas(bmp)
        val p = Paint()
        for (y in 0 until h) for (x in 0 until w) {
            p.color = px[y][x]
            c.drawRect(x.toFloat(), y.toFloat(), x + 1f, y + 1f, p)
        }
        return bmp
    }

    private const val CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#$%*+,-.:;=?@[]^_{|}~"
    private fun b83(s: String, from: Int, to: Int): Int { var v = 0; for (i in from until to) v = v * 83 + CHARS.indexOf(s[i]); return v }
    private fun toLinear(v: Int): Float { val c = v / 255f; return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f) }
    private fun toSrgb(v: Float): Int {
        val c = v.coerceIn(0f, 1f)
        return ((if (c <= 0.0031308f) c * 12.92f else 1.055f * c.pow(1 / 2.4f) - 0.055f) * 255 + 0.5f).toInt().coerceIn(0, 255)
    }
    private fun signPow(v: Float, e: Float) = kotlin.math.abs(v).pow(e).withSign(v)

    /** The standard BlurHash decoding, to [w] x [h] colours. */
    private fun decode(hash: String, w: Int, h: Int): Array<Array<Color>> {
        val size = b83(hash, 0, 1)
        val nx = size % 9 + 1; val ny = size / 9 + 1
        require(hash.length == 4 + 2 * nx * ny)
        val maxAc = (b83(hash, 1, 2) + 1) / 166f
        val colors = Array(nx * ny) { i ->
            if (i == 0) {
                val v = b83(hash, 2, 6)
                floatArrayOf(toLinear(v shr 16), toLinear((v shr 8) and 255), toLinear(v and 255))
            } else {
                val v = b83(hash, 4 + i * 2, 6 + i * 2)
                floatArrayOf(signPow(((v / (19 * 19)) - 9) / 9f, 2f) * maxAc,
                    signPow((((v / 19) % 19) - 9) / 9f, 2f) * maxAc, signPow(((v % 19) - 9) / 9f, 2f) * maxAc)
            }
        }
        return Array(h) { y -> Array(w) { x ->
            var r = 0f; var g = 0f; var b = 0f
            for (j in 0 until ny) for (i in 0 until nx) {
                val basis = (cos(PI * x * i / w) * cos(PI * y * j / h)).toFloat()
                val c = colors[i + j * nx]
                r += c[0] * basis; g += c[1] * basis; b += c[2] * basis
            }
            Color(toSrgb(r), toSrgb(g), toSrgb(b))
        } }
    }
}

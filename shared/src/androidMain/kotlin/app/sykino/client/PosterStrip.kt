// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Several films in one notification: their posters side by side on Sykino's dark, rounded and a little apart, for the
 * notification's big picture (and the first alone for its small one). Posters that can't be had quickly are left out.
 */
internal object PosterStrip {
    /** One poster, or null when it can't be had within a few seconds. */
    suspend fun poster(url: String?): Bitmap? = if (url == null) null else withContext(Dispatchers.IO) {
        runCatching {
            okhttp3.OkHttpClient.Builder().callTimeout(6, java.util.concurrent.TimeUnit.SECONDS).build()
                .newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r -> r.body.bytes() }
                .let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
        }.getOrNull()
    }

    /** Up to five [urls]' posters fetched together; empty when none came. */
    suspend fun posters(urls: List<String?>): List<Bitmap> = coroutineScope {
        urls.filterNotNull().distinct().take(5).map { async { poster(it) } }.awaitAll().filterNotNull()
    }

    /** The strip: 2:1, posters centred, each 2:3 with rounded corners. Null when there are no posters. */
    fun strip(posters: List<Bitmap>): Bitmap? {
        if (posters.isEmpty()) return null
        val w = 1024; val h = 512
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.rgb(16, 15, 19))
        val ph = h - 64f; val pw = ph * 2f / 3f; val gap = 22f
        val n = posters.size.coerceAtMost(((w - 40) / (pw + gap)).toInt().coerceAtLeast(1))
        val total = n * pw + (n - 1) * gap
        var x = (w - total) / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        for (b in posters.take(n)) {
            val box = RectF(x, 32f, x + pw, 32f + ph)
            // cropped to 2:3 from its middle
            val srcRatio = b.width.toFloat() / b.height
            val src = if (srcRatio > 2f / 3f) {
                val cw = (b.height * 2f / 3f).toInt(); android.graphics.Rect((b.width - cw) / 2, 0, (b.width + cw) / 2, b.height)
            } else {
                val ch = (b.width * 3f / 2f).toInt(); android.graphics.Rect(0, (b.height - ch) / 2, b.width, (b.height + ch) / 2)
            }
            c.save()
            c.clipPath(android.graphics.Path().apply { addRoundRect(box, 18f, 18f, android.graphics.Path.Direction.CW) })
            c.drawBitmap(b, src, box, paint)
            c.restore()
            x += pw + gap
        }
        return out
    }
}

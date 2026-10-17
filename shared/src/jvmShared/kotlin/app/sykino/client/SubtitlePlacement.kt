// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.ContentScale

/**
 * The room under the subtitles showing now, at their usual place (a fraction of the screen's height), set by the
 * player; null while none is playing. With none, the position slider has nothing below the usual place.
 */
object SubtitleRoom {
    var now by mutableStateOf<Float?>(null)
    /** The subtitles showing are pictures (Blu-ray PGS, DVD): no dark box can go behind them. */
    var pictures by mutableStateOf(false)
}

/**
 * The room Blu-ray picture subtitles usually leave under them (their place is drawn into each picture, so it
 * can't be read ahead; about 65 of 1080 rows).
 */
const val PICTURE_ROOM = 0.055f

/**
 * A picture subtitle at [top] .. [top] + [height] (fractions of the screen's height) moved and sized for the
 * settings: [scale] (1 its own size) keeps its bottom where it is, then [lift] moves it (see subRoom). Returns its new top.
 */
fun pictureTop(top: Float, height: Float, scale: Float, lift: Int): Float {
    val bottom = (top + height).coerceAtMost(1f)
    val room = 1f - bottom
    val newBottom = 1f - app.sykino.client.data.subRoom(room, lift)
    return newBottom - height * scale
}

/**
 * The room a styled (ASS) subtitle keeps under its lines, as a fraction of the screen's height, from its header
 * ([extradata]): the bottom margin of its "Default" style (or the first one along the bottom) over its height.
 * Null when it can't be told.
 */
fun assRoom(extradata: String?): Float? {
    if (extradata.isNullOrBlank()) return null
    val lines = extradata.lines().map { it.trim() }
    val height = lines.firstOrNull { it.startsWith("PlayResY:", true) }?.substringAfter(':')?.trim()?.toFloatOrNull() ?: 288f
    val format = lines.firstOrNull { it.startsWith("Format:", true) && "MarginV" in it }
        ?.substringAfter(':')?.split(',')?.map { it.trim().lowercase() } ?: return null
    val margin = format.indexOf("marginv"); val align = format.indexOf("alignment")
    val styles = lines.filter { it.startsWith("Style:", true) }.map { it.substringAfter(':').split(',').map { f -> f.trim() } }
        .filter { it.size == format.size }
    val style = styles.firstOrNull { it[0].equals("Default", true) }
        ?: styles.firstOrNull { align < 0 || it[align].toIntOrNull() in 1..3 } ?: return null
    val m = style[margin].toFloatOrNull() ?: return null
    return (m / height).coerceIn(0f, 0.5f)
}

/**
 * Where subtitles go, as the bottom padding (a fraction of the view's height), and their size in px. When the black
 * under the picture (the player's own bars, or [burned] bars in the film, a fraction of its height at each edge) has
 * room for two lines, they sit in it, centred; otherwise (a film filling the screen, thin bars, side bars, a cropped
 * picture) just above the bottom, as before.
 */
fun subtitlePlace(viewW: Int, viewH: Int, videoW: Float, videoH: Float, scale: ContentScale, burned: Float, sizeScale: Float,
                  defaultPadding: Float, textFraction: Float): Pair<Float, Float> {
    // the size it always had (a fraction of the height above the usual padding)
    val text = textFraction * sizeScale * viewH * (1 - defaultPadding)
    if (viewW <= 0 || viewH <= 0 || videoW <= 0f || videoH <= 0f) return defaultPadding to text
    val video = videoW / videoH
    val screen = viewW.toFloat() / viewH
    // how tall the picture is drawn (taller than the view when cropped)
    val shownH = when (scale) {
        ContentScale.Crop -> if (screen > video) viewW / video else viewH.toFloat()
        ContentScale.FillBounds -> viewH.toFloat()
        else -> if (screen > video) viewH.toFloat() else viewW / video
    }
    val black = (viewH - shownH) / 2 + burned.coerceIn(0f, 0.4f) * shownH
    // two lines with the gap above and below them, in text sizes (a line is about 1.17 of its size)
    val two = 2 * 1.17f + 0.25f
    return when {
        // room for two lines: centred in the black
        black >= two * text -> ((black - 2 * 1.17f * text) / 2) / viewH to text
        // nearly: a touch smaller (never under 85 %) so two lines still fit
        black >= 0.85f * two * text -> (black / two).let { t -> 0.12f * t / viewH to t }
        // one line: close to the bottom, so single lines are in the black and longer ones mostly
        black >= 1.4f * text -> 0.1f * text / viewH to text
        else -> defaultPadding to text
    }
}

/**
 * The film's own black bars from the measurements so far (fractions of the picture's height): their
 * middle value, so the odd full-frame moment (a studio logo, a recap, the titles) or a dark scene that
 * looks like bars doesn't count. Fewer than two measurements: none yet.
 */
fun burnedBars(seen: List<Float>): Float {
    if (seen.size < 2) return 0f
    val sorted = seen.sorted()
    return sorted[(sorted.size - 1) / 2]
}

/**
 * Black rows at the top and bottom alike in a small copy of the picture ([px] as ARGB, [w] × [h]), as a fraction
 * of its height at each edge, or null for a picture too dark to tell.
 */
fun edgeBars(px: IntArray, w: Int, h: Int): Float? {
    fun bright(y: Int): Int {
        var most = 0
        for (x in 0 until w) { val p = px[y * w + x]; most = maxOf(most, (p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF) }
        return most
    }
    if (bright(h / 2) < 50) return null
    var top = 0
    while (top < h / 3 && bright(top) < 28) top++
    var bottom = 0
    while (bottom < h / 3 && bright(h - 1 - bottom) < 28) bottom++
    // a row the picture's edge blurs into is already too bright to count
    return minOf(top, bottom).toFloat() / h
}

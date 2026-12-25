// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily

/**
 * The device's own font for [c]'s script, where it wouldn't be found by itself: on some PCs Hindi (and other scripts)
 * came out as empty boxes with a font for it installed. Null when nothing needs doing (phones and TVs always).
 */
internal expect fun scriptFont(c: Char): FontFamily?

/** [text] with [scriptFont]s where it needs them; null when it's fine as it is (nearly always). */
internal fun withScriptFonts(text: String): AnnotatedString? {
    if (text.none { it.code in 0x0590..0x0FFF && scriptFont(it) != null }) return null
    return buildAnnotatedString {
        append(text)
        var i = 0
        while (i < text.length) {
            val font = text[i].takeIf { it.code in 0x0590..0x0FFF }?.let(::scriptFont)
            var end = i + 1
            // (the joiners between letters belong to them)
            if (font != null) while (end < text.length && (text[end].code in 0x200C..0x200D || (text[end].code in 0x0590..0x0FFF && scriptFont(text[end]) == font))) end++
            if (font != null) addStyle(SpanStyle(fontFamily = font), i, end)
            i = end
        }
    }
}

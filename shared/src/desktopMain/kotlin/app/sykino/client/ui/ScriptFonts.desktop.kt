// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Typeface
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/** A script's block of letters, and a language written in it (what the PC's fonts are asked by). */
private class Script(val range: IntRange, val language: String)

private val scripts = listOf(
    Script(0x0590..0x05FF, "he"), Script(0x0600..0x06FF, "ar"), Script(0x0900..0x097F, "hi"), Script(0x0980..0x09FF, "bn"),
    Script(0x0A00..0x0A7F, "pa"), Script(0x0A80..0x0AFF, "gu"), Script(0x0B80..0x0BFF, "ta"), Script(0x0C00..0x0C7F, "te"),
    Script(0x0C80..0x0CFF, "kn"), Script(0x0D00..0x0D7F, "ml"), Script(0x0D80..0x0DFF, "si"), Script(0x0E00..0x0E7F, "th"),
    Script(0x0E80..0x0EFF, "lo"), Script(0x0F00..0x0FFF, "bo"),
)
private val found = ConcurrentHashMap<Script, Optional<FontFamily>>()

internal actual fun scriptFont(c: Char): FontFamily? {
    val script = scripts.firstOrNull { c.code in it.range } ?: return null
    // asked once per script: first as the drawing library does (without a language), then by the language
    return found.getOrPut(script) {
        Optional.ofNullable(runCatching {
            val fonts = FontMgr.default
            fun find(vararg language: String) = fonts.matchFamilyStyleCharacter(null, FontStyle.NORMAL, arrayOf(*language), c.code)
            if (find() != null) null else find(script.language)?.let { FontFamily(Typeface(it)) }
        }.getOrNull())
    }.orElse(null)
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.ui.text.font.FontFamily

/** The iPhone finds its fonts for every script by itself. */
internal actual fun scriptFont(c: Char): FontFamily? = null

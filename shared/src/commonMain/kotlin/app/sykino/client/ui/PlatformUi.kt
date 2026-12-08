// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.sykino.client.LocalPlatform

/**
 * Back (Android back button / gesture, Esc on the PC). Only the page on top answers it. A page that has only just come
 * back on top (the one above closed on this same press) lets the rest of that press pass for a moment: it stays built
 * underneath (see SykinoApp), so it was ready in time to take it too, and one Back closed two pages.
 */
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val top = LocalPageOnTop.current
    var settled by remember { mutableStateOf(top) }
    LaunchedEffect(top) {
        if (!top) { settled = false; return@LaunchedEffect }
        if (!settled) { kotlinx.coroutines.delay(250); settled = true }
    }
    // still taken while settling, so the press doesn't fall through to the system (which would close the app)
    LocalPlatform.current.BackHandler(enabled && top) { if (settled) onBack() }
}

/** A TV or a PC: things there are picked with a remote or a mouse, not tapped, and the words say so. */
@Composable
fun noTouch(): Boolean = LocalIsTv.current || LocalPlatform.current.isPc

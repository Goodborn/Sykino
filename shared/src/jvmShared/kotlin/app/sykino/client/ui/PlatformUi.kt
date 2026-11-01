// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.runtime.Composable
import app.sykino.client.LocalPlatform

/** Back (Android back button / gesture, Esc on the PC). */
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) = LocalPlatform.current.BackHandler(enabled && LocalPageOnTop.current, onBack)

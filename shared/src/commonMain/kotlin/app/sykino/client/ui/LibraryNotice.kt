// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.FolderGuard
import app.sykino.client.data.Jellyfin
import kotlinx.coroutines.delay

/** Looked at once per run of the app, so Home doesn't ask the server every time it's opened. */
private object LibraryNoticeRun { var checked = false; var dismissed = false }

/**
 * For the server's owner (admins), a small card on Home when films can't be reached: a drive with films not
 * plugged in, or a folder Jellyfin can't open. "Fix it" goes straight to Library Folders, where each one says
 * what's wrong and has its button. Nobody has to find out by noticing films are gone.
 */
@Composable
internal fun LibraryNotice(api: Jellyfin, modifier: Modifier = Modifier) {
    if (!api.session.isAdmin || LibraryNoticeRun.dismissed) return
    val openAdmin = LocalOpenAdmin.current
    var trouble by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(api.session.serverId) {
        if (LibraryNoticeRun.checked) return@LaunchedEffect
        // after Home has settled: never in the way of the first look
        delay(8000)
        LibraryNoticeRun.checked = true
        val guard = FolderGuard(api, null, here = false)
        val folders = runCatching { app.sykino.client.data.Admin(api).libraries().flatMap { it.folders }.distinct() }.getOrNull() ?: return@LaunchedEffect
        val bad = folders.filter { guard.seen(it) == null }
        if (bad.isEmpty()) return@LaunchedEffect
        val drives = bad.mapNotNull { guard.driveOf(it) }.distinct()
        trouble = when {
            drives.size == 1 && bad.all { guard.driveOf(it) != null } ->
                "The drive “${drives[0]}” with your films isn't there, so its films are hidden. Plug it in, or see what's wrong."
            bad.size == 1 -> "Jellyfin can't open one of your films folders, so its films are hidden."
            else -> "Jellyfin can't open ${bad.size} of your films folders, so their films are hidden."
        }
    }
    val text = trouble ?: return
    Column(modifier.widthIn(max = 340.dp).clip(RoundedCornerShape(16.dp)).background(Jb.surface.copy(alpha = 0.97f))
        .border(1.dp, warn.copy(alpha = 0.45f), RoundedCornerShape(16.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Some films can't be reached", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(text, color = Jb.textDim, fontSize = 14.sp, lineHeight = 19.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            JbButton("Later", { LibraryNoticeRun.dismissed = true; trouble = null })
            JbButton("Fix it", { LibraryNoticeRun.dismissed = true; trouble = null; AdminStart.tab = 4; openAdmin() }, primary = true)
        }
    }
}

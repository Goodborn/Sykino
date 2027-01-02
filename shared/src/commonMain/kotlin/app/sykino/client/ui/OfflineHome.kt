// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Offline
import kotlinx.coroutines.launch

/** The server can't be reached and this device keeps downloads: they're all there is to see. */
@Composable
internal fun onlyDownloads() = Offline.on && LocalPlatform.current.downloads != null

/** Home while the server can't be reached: the films and episodes downloaded on this device. */
@Composable
fun OfflineHome(api: Jellyfin, onPlay: (Item) -> Unit, onSection: (Section) -> Unit, onSettings: () -> Unit, onSwitchProfile: () -> Unit) {
    val platform = LocalPlatform.current
    val saved = rememberDownloads(shows = null, on = true) ?: return
    val grid = rememberLazyGridState()
    val page = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxSize().background(Jb.bg)) {
        PageAmbient()
        val compact = maxWidth < 600.dp
        val gutter = pageGutter(maxWidth, compact)
        val look: suspend () -> Unit = { Offline.look(api, platform) }
        PullToRefresh(look, Modifier.fillMaxSize(), indicatorTop = barSpace(compact) - 20.dp) {
            LazyVerticalGrid(GridCells.Fixed(1), Modifier.fillMaxSize().tvPage(page), state = grid, flingBehavior = rememberGlide(),
                contentPadding = PaddingValues(start = gutter, end = gutter, top = barSpace(compact), bottom = 90.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) { downloadItems(saved, onPlay) }
        }
        AmbientEdges()
        NavBar(Section.Home, { 0f }, compact, gutter, { s -> if (s != Section.Home) onSection(s) }, onSettings, onSwitchProfile, page,
            reachable = { grid.firstVisibleItemIndex == 0 }, onLogo = look, onTop = { scope.launch { runCatching { grid.animateScrollToItem(0) } } })
        RemoveDownload(saved)
    }
}

/**
 * At the foot of every page while the server can't be reached. It goes by itself once it answers. [off]: it was switched
 * off on this very PC, so what's offered is starting it.
 */
@Composable
fun OfflineSign(modifier: Modifier = Modifier, off: app.sykino.client.data.ThisPc? = null) {
    val shape = RoundedCornerShape(50)
    if (off != null) {
        val scope = rememberActionScope()
        val busy = PcSwitch.doing != null
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PcSwitch.problem?.let {
                Text(it, fontSize = 13.sp, color = Color.White, lineHeight = 18.sp, modifier = Modifier.widthIn(max = 420.dp).clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF0E0E10).copy(alpha = 0.92f)).padding(horizontal = 16.dp, vertical = 10.dp))
            }
            Row(Modifier.clip(shape).background(Color(0xFF0E0E10).copy(alpha = 0.92f)).border(1.dp, Color.White.copy(alpha = 0.14f), shape)
                .clickable(enabled = !busy) { PcSwitch.start(scope, off) }.padding(horizontal = 18.dp, vertical = 11.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Your server is switched off", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
                if (busy) Spinner(16.dp)
                else Text("Start everything", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Jb.accent, maxLines = 1)
            }
        }
        return
    }
    Row(modifier.clip(shape).background(Color(0xFF0E0E10).copy(alpha = 0.92f)).border(1.dp, Color.White.copy(alpha = 0.14f), shape)
        // (a TV's remote has no business down here: it looks again by itself)
        .then(if (LocalIsTv.current) Modifier else Modifier.clickable { Offline.lookNow() })
        .padding(horizontal = 18.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (Offline.noNetwork) "You are offline" else "Can't reach your server", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
        if (!LocalIsTv.current) Text("Try again", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Jb.accent, maxLines = 1)
    }
}

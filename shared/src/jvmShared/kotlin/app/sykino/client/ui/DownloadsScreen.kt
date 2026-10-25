// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.Download
import app.sykino.client.data.Item
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

/** Films kept on this phone: watch them anywhere, even with no connection. */
@Composable
fun DownloadsScreen(onPlay: (Item) -> Unit, onBack: () -> Unit) {
    val platform = LocalPlatform.current
    val downloads = platform.downloads
    platform.BackHandler(true, onBack)
    var list by remember { mutableStateOf(downloads?.all().orEmpty()) }
    // progress moves on by itself (asked of Android's download manager off the main thread, so the list never stutters)
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            app.sykino.client.AppVisibility.awaitVisible()
            list = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { downloads?.all().orEmpty() }
        }
    }
    var removing by remember { mutableStateOf<Download?>(null) }
    // whether the admin allows downloads for this profile (null: still asking, or offline)
    val api = LocalApi.current
    var allowed by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { allowed = api?.let { if (it.reachable()) it.canDownload() else null } }

    Column(Modifier.fillMaxSize().jbPage().safeDrawingPadding()) {
        Row(Modifier.padding(start = 24.dp, top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            JbButton(null, onBack, icon = JbIcons.back, round = true, description = "Back")
            HomeNextToBack()
            Spacer(Modifier.width(10.dp))
            Text("Downloads", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            if (list.isEmpty()) Text(
                if (allowed == false) "Downloads aren't available for your profile at the moment."
                else "Nothing downloaded yet. Tap Download on a film to watch it without a connection.",
                color = Jb.textDim, fontSize = 15.sp, modifier = Modifier.padding(24.dp).widthIn(max = 520.dp))
            LazyColumn(
                Modifier.widthIn(max = 760.dp).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 24.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // turned off after these were downloaded: they still play, there just can't be new ones
                if (allowed == false && list.isNotEmpty()) item {
                    Text("New downloads aren't available for your profile at the moment. The ones below still play.",
                        color = Jb.textDim, fontSize = 14.sp, modifier = Modifier.padding(bottom = 4.dp))
                }
                items(list, key = { it.item.id }, contentType = { "item" }) { d ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Jb.cardFill)
                            .clickable(enabled = d.done) { onPlay(d.item) }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(60.dp, 90.dp).clip(RoundedCornerShape(8.dp)).background(Jb.surface)) {
                            d.poster?.let { AsyncImage(java.io.File(it), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(d.item.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(d.item.subtitle, fontSize = 12.sp, color = Jb.textDim, maxLines = 1)
                            when {
                                d.failed -> Text("Download failed", fontSize = 12.sp, color = Jb.danger)
                                !d.done -> {
                                    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Jb.surface)) {
                                        Box(Modifier.fillMaxHeight().fillMaxWidth(d.progress.coerceIn(0f, 1f)).background(Jb.accent))
                                    }
                                    Text("Downloading ${(d.progress * 100).toInt()}%", fontSize = 12.sp, color = Jb.textDim)
                                }
                                else -> Text(formatBytes(d.bytes), fontSize = 12.sp, color = Jb.textFaint)
                            }
                        }
                        if (d.done) JbButton(null, { onPlay(d.item) }, icon = JbIcons.play, round = true, description = "Play")
                        JbButton(null, { removing = d }, icon = JbIcons.trash, round = true, description = "Delete download")
                    }
                }
            }
        }
    }
    Leaving(removing) { d ->
        ConfirmDialog(if (d.done) "Delete the download?" else "Stop downloading?", "Delete",
            onConfirm = { downloads?.remove(d.item.id); list = downloads?.all().orEmpty(); removing = null },
            onDismiss = { removing = null }, detail = "${d.item.title} stays on the server; only this phone's copy goes.")
    }
}

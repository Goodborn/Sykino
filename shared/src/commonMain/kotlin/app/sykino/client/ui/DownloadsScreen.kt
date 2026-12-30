// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import kotlinx.coroutines.IO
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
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
import kotlinx.coroutines.launch

/** What's kept on this device: its films, or with [shows] its episodes (null: both). */
internal class SavedHere(val downloads: app.sykino.client.data.Downloads, val shows: Boolean?) {
    /** null until it was read (when Downloads is picked, so the tabs open without waiting for it). */
    var list by mutableStateOf<List<Download>?>(null)
    /** Whether the admin allows downloads for this profile (null: still asking, or offline). */
    var allowed by mutableStateOf<Boolean?>(null)
    var removing by mutableStateOf<Download?>(null)
    fun read() = downloads.all().filter { shows == null || it.item.isEpisode == shows }
}

/** The downloads for Movies or Shows (or both, for Home without a connection), kept current while they're the ones shown ([on]); null on a device that keeps none (a TV). */
@Composable
internal fun rememberDownloads(shows: Boolean?, on: Boolean): SavedHere? {
    val downloads = LocalPlatform.current.downloads ?: return null
    val saved = remember(downloads, shows) { SavedHere(downloads, shows) }
    val api = LocalApi.current
    // progress moves on by itself (asked of Android's download manager off the main thread, so the list never stutters);
    // not while another page covers this one
    val onTop = LocalPageOnTop.current
    LaunchedEffect(saved, on, onTop) {
        if (!on || !onTop) return@LaunchedEffect
        while (true) {
            saved.list = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { saved.read() }
            delay(1000)
            app.sykino.client.AppVisibility.awaitQuiet()
        }
    }
    LaunchedEffect(saved, on) { if (on) saved.allowed = api?.let { if (it.reachable()) it.canDownload() else null } }
    return saved
}

/** Movies' and Shows' "Downloads": watch them anywhere, even with no connection. */
internal fun LazyGridScope.downloadItems(saved: SavedHere, onPlay: (Item) -> Unit) {
    item(key = "downloads", span = { GridItemSpan(maxLineSpan) }, contentType = "downloads") { Centred { DownloadsTop(saved) } }
    items(saved.list.orEmpty(), key = { "download " + it.item.id }, span = { GridItemSpan(maxLineSpan) }, contentType = { "download" }) { d ->
        Centred { DownloadRow(d, onPlay) { saved.removing = d } }
    }
}

@Composable
private fun Centred(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) { Box(Modifier.widthIn(max = 760.dp).fillMaxWidth()) { content() } }

/** Over the list: keeping shows up to date (Shows only), and why there's nothing here or nothing new. */
@Composable
private fun DownloadsTop(saved: SavedHere) {
    val api = LocalApi.current
    val platform = LocalPlatform.current
    val settings = LocalSettings.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val offline = app.sykino.client.data.Offline.on
        if (saved.shows == null) Text("On this device", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 18.dp))
        // downloads that keep themselves current (off unless switched on)
        if (saved.shows == true && !offline && saved.allowed != false) settings?.let { st -> KeepShowsCard(st) {
            api?.let { a -> scope.launch { runCatching { app.sykino.client.data.DownloadKeeper.run(a, saved.downloads, st, platform.unmetered) } } }
        } }
        if (saved.list?.isEmpty() == true) Text(when {
            offline -> "Nothing is downloaded here yet. Once you're connected again, tap Download on a film or episode to keep it on this device."
            saved.allowed == false -> "Downloads aren't available for your profile at the moment."
            saved.shows == true -> "Nothing downloaded yet. Tap Download on an episode to watch it without a connection."
            else -> "Nothing downloaded yet. Tap Download on a film to watch it without a connection."
        }, color = Jb.textDim, fontSize = 15.sp, modifier = Modifier.padding(vertical = 16.dp).widthIn(max = 520.dp))
        // turned off after these were downloaded: they still play, there just can't be new ones
        else if (saved.allowed == false) Text("New downloads aren't available for your profile at the moment. The ones below still play.",
            color = Jb.textDim, fontSize = 14.sp)
    }
}

/** One film or episode on this device: how far along it is, Play and Delete. */
@Composable
private fun DownloadRow(d: Download, onPlay: (Item) -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Jb.cardFill)
            .clickable(enabled = d.done) { onPlay(d.item) }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(60.dp, 90.dp).clip(RoundedCornerShape(8.dp)).background(Jb.surface)) {
            d.poster?.let { AsyncImage(okio.Path.Companion.run { it.toPath() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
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
                else -> Text(formatBytes(d.bytes), fontSize = 12.sp, color = Jb.textDim)
            }
        }
        if (d.done) JbButton(null, { onPlay(d.item) }, icon = JbIcons.play, round = true, description = "Play")
        JbButton(null, { onRemove() }, icon = JbIcons.trash, round = true, description = "Delete download")
    }
}

/** "Delete the download?", over the page. */
@Composable
internal fun RemoveDownload(saved: SavedHere) = Leaving(saved.removing) { d ->
    ConfirmDialog(if (d.done) "Delete the download?" else "Stop downloading?", "Delete",
        onConfirm = { saved.downloads.remove(d.item.id); saved.list = saved.read(); saved.removing = null },
        onDismiss = { saved.removing = null }, detail = "${d.item.title} stays on the server; only this device's copy goes.")
}

/**
 * Keep shows up to date: each show with an episode on this phone keeps its next few episodes here, and the
 * ones watched are deleted to give the space back. [onChanged]: run it now (just switched on, or more episodes).
 */
@Composable
private fun KeepShowsCard(settings: app.sykino.client.data.Settings, onChanged: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Jb.cardFill).padding(horizontal = 14.dp, vertical = 8.dp)) {
        ToggleRow("Keep shows up to date", settings.keepShows) { settings.keepShows = it; if (it) onChanged() }
        Text(if (settings.keepShows) "Shows you've downloaded keep their next episodes on this device. Episodes you've watched are deleted to make room."
            else "Downloaded a show? Its next episodes download by themselves, and the ones you've watched are deleted to make room.",
            fontSize = 12.sp, color = Jb.textDim, modifier = Modifier.padding(horizontal = 4.dp).padding(bottom = 6.dp))
        if (settings.keepShows) {
            Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Episodes ahead", fontSize = 15.sp, modifier = Modifier.weight(1f))
                for (n in listOf(2, 3, 5)) {
                    val on = settings.keepCount == n
                    Spacer(Modifier.width(6.dp))
                    Text("$n", fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                        color = if (on) Jb.bg else Jb.text,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Jb.accent else Jb.surface)
                            .clickable { settings.keepCount = n; onChanged() }.padding(horizontal = 14.dp, vertical = 6.dp))
                }
            }
            ToggleRow("Only on Wi-Fi", settings.keepWifiOnly) { settings.keepWifiOnly = it; if (!it) onChanged() }
        }
    }
}

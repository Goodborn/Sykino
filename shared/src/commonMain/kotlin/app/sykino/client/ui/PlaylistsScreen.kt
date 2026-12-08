// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Playlist
import app.sykino.client.data.PlaylistEntry
import app.sykino.client.data.PlaylistShare
import app.sykino.client.data.addToPlaylist
import app.sykino.client.data.deletePlaylist
import app.sykino.client.data.movePlaylistEntry
import app.sykino.client.data.newPlaylist
import app.sykino.client.data.playlistEntries
import app.sykino.client.data.playlistShares
import app.sykino.client.data.playlists
import app.sykino.client.data.removeFromPlaylist
import app.sykino.client.data.renamePlaylist
import app.sykino.client.data.sharePlaylist
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

/** A page's title row: Back, Home, the title, and whatever goes at its end. */
@Composable
private fun PageTop(title: String, onBack: () -> Unit, end: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        JbButton(null, onBack, icon = JbIcons.back, round = true, description = "Back")
        HomeNextToBack()
        Spacer(Modifier.width(10.dp))
        Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        end()
    }
}

/** A small picture for a list row: the poster, or the playlist's own picture. */
@Composable
private fun Thumb(api: Jellyfin, item: Item) {
    Box(Modifier.size(60.dp, 90.dp).clip(RoundedCornerShape(8.dp)).background(Jb.surface), contentAlignment = Alignment.Center) {
        Image(JbIcons.list, null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
        api.poster(item, 200)?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

/** Every playlist this profile has or was given; New playlist at the top. */
@Composable
fun PlaylistsScreen(api: Jellyfin, onOpen: (Playlist) -> Unit, onBack: () -> Unit) {
    LocalPlatform.current.BackHandler(true, onBack)
    var lists by remember { mutableStateOf<List<Playlist>?>(null) }
    var round by remember { mutableStateOf(0) }
    // again each time it's back on top (a playlist opened from here may have changed), not as it goes under
    val onTop = LocalPageOnTop.current
    LaunchedEffect(round, onTop) { if (onTop) lists = runCatching { api.playlists() }.getOrDefault(lists ?: emptyList()) }
    var naming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val start = rememberStartFocus()

    Column(Modifier.fillMaxSize().jbPage().safeDrawingPadding()) {
        PageTop("Playlists", onBack) {
            JbButton("New playlist", { naming = true }, Modifier.startFocus(start), icon = JbIcons.plus)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().widthIn(max = 760.dp).align(Alignment.CenterHorizontally),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val l = lists
            if (l != null && l.isEmpty()) item {
                Text("No playlists yet. Make one here, or press Add to playlist on any film or episode.",
                    color = Jb.textDim, fontSize = 15.sp, modifier = Modifier.padding(vertical = 16.dp))
            }
            items(l.orEmpty(), key = { it.id }) { p ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Jb.cardFill).clickable { onOpen(p) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Thumb(api, p.item)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(p.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(if (p.count == 1) "1 film or episode" else "${p.count} films and episodes",
                            if (!p.mine) "shared with you" else null).joinToString(" · "), fontSize = 12.sp, color = Jb.textDim, maxLines = 1)
                    }
                    Chevron()
                }
            }
        }
    }
    if (naming) NameDialog("New playlist", "", "Make it", onDismiss = { naming = false }) { name ->
        naming = false
        scope.launch { api.newPlaylist(name, emptyList()); round++ }
    }
}

/**
 * One playlist: Play (everything in order), and each film or episode with Play, up, down and Remove for those who may
 * change it. Its maker can also share it, rename it or delete it.
 */
@Composable
fun PlaylistScreen(api: Jellyfin, playlist: Playlist, onPlay: (List<Item>, Item) -> Unit, onBack: () -> Unit) {
    LocalPlatform.current.BackHandler(true, onBack)
    var entries by remember { mutableStateOf<List<PlaylistEntry>?>(null) }
    var name by remember { mutableStateOf(playlist.name) }
    var round by remember { mutableStateOf(0) }
    val onTop = LocalPageOnTop.current
    LaunchedEffect(round, onTop) { if (onTop) entries = runCatching { api.playlistEntries(playlist.id) }.getOrDefault(entries ?: emptyList()) }
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    val start = rememberStartFocus(entries != null)

    // moved on the page at once, then on the server
    fun move(from: Int, to: Int) {
        val now = entries ?: return
        if (to !in now.indices) return
        val e = now[from]
        entries = now.toMutableList().apply { removeAt(from); add(to, e) }
        scope.launch { if (!api.movePlaylistEntry(playlist.id, e.entry, to)) round++ }
    }

    Column(Modifier.fillMaxSize().jbPage().safeDrawingPadding()) {
        PageTop(name, onBack)
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(Modifier.padding(horizontal = 24.dp).padding(bottom = 6.dp).fillMaxWidth().widthIn(max = 760.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            val list = entries.orEmpty()
            JbButton("Play", { list.firstOrNull()?.let { onPlay(list.map { it.item }, it.item) } }, Modifier.startFocus(start),
                icon = JbIcons.play, primary = true, enabled = list.isNotEmpty())
            if (playlist.mine) {
                JbButton("Share", { sharing = true }, icon = JbIcons.people)
                JbButton(null, { renaming = true }, icon = JbIcons.edit, round = true, description = "Rename")
                JbButton(null, { deleting = true }, icon = JbIcons.trash, round = true, description = "Delete playlist")
            } else Text(if (playlist.canEdit) "Shared with you. You can change it too." else "Shared with you.", fontSize = 13.sp, color = Jb.textDim)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().widthIn(max = 760.dp).align(Alignment.CenterHorizontally),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val l = entries
            if (l != null && l.isEmpty()) item {
                Text("Nothing in it yet. Press Add to playlist on a film or an episode.", color = Jb.textDim, fontSize = 15.sp,
                    modifier = Modifier.padding(vertical = 16.dp))
            }
            itemsIndexed(l.orEmpty(), key = { _, e -> e.entry }) { i, e ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Jb.cardFill)
                    .clickable { onPlay(l.orEmpty().map { it.item }, e.item) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", fontSize = 14.sp, color = Jb.textFaint, modifier = Modifier.width(26.dp))
                    Thumb(api, e.item)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(e.item.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(e.item.subtitle, fontSize = 12.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (e.item.played) Text("Watched", fontSize = 12.sp, color = Jb.textFaint)
                    }
                    if (playlist.canEdit) {
                        if (i > 0) JbButton(null, { move(i, i - 1) }, icon = JbIcons.chevron, round = true, description = "Move up",
                            modifier = Modifier.graphicsLayer { rotationZ = -90f })
                        if (i < l.orEmpty().lastIndex) JbButton(null, { move(i, i + 1) }, icon = JbIcons.chevron, round = true, description = "Move down",
                            modifier = Modifier.graphicsLayer { rotationZ = 90f })
                        JbButton(null, {
                            entries = l.orEmpty().filter { it.entry != e.entry }
                            scope.launch { if (!api.removeFromPlaylist(playlist.id, listOf(e.entry))) round++ }
                        }, icon = JbIcons.close, round = true, description = "Remove from playlist")
                    }
                }
            }
        }
    }
    if (renaming) NameDialog("Rename playlist", name, "Rename", onDismiss = { renaming = false }) { n ->
        renaming = false; name = n
        scope.launch { api.renamePlaylist(playlist.id, n) }
    }
    Leaving(deleting) {
        ConfirmDialog("Delete \"$name\"?", "Delete", onConfirm = {
            deleting = false
            scope.launch { if (api.deletePlaylist(playlist.id)) onBack() }
        }, onDismiss = { deleting = false }, detail = "Only the playlist goes: the films and episodes stay on the server.")
    }
    if (sharing) ShareSheet(api, playlist, onDismiss = { sharing = false })
}

/** A name to type, with [confirm] to keep it. */
@Composable
private fun NameDialog(title: String, start: String, confirm: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(start) }
    PopupSheet(onDismiss) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            JbField(text, { text = it.take(80) }, "Name", Modifier.fillMaxWidth(), onDone = { if (text.isNotBlank()) onDone(text.trim()) })
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                JbButton(confirm, { onDone(text.trim()) }, primary = true, enabled = text.isNotBlank())
                JbButton("Cancel", onDismiss)
            }
        }
    }
}

/** Who else at home sees this playlist: not at all, watch only, or may change it too. */
@Composable
private fun ShareSheet(api: Jellyfin, playlist: Playlist, onDismiss: () -> Unit) {
    var people by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var shares by remember { mutableStateOf<Map<String, PlaylistShare>>(emptyMap()) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        shares = api.playlistShares(playlist.id).associateBy { it.userId.replace("-", "").lowercase() }
        people = runCatching { api.publicUsers().map { it.id to it.name } }.getOrDefault(emptyList())
            .filter { it.first.replace("-", "").lowercase() != api.session.userId.replace("-", "").lowercase() }
    }
    PopupSheet(onDismiss) {
        Column(Modifier.padding(20.dp).heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Share \"${playlist.name}\"", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("They find it under Playlists. Can change: they may add, remove and move things too.", fontSize = 13.sp, color = Jb.textDim)
            val list = people
            if (list == null) Text("Loading…", fontSize = 14.sp, color = Jb.textFaint)
            else if (list.isEmpty()) Text("There's nobody else on this server to share it with.", fontSize = 14.sp, color = Jb.textDim)
            list.orEmpty().forEach { (id, who) ->
                val key = id.replace("-", "").lowercase()
                val now = shares[key]
                val pick = when { now == null -> 0; now.canEdit -> 2; else -> 1 }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Jb.cardFill).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(who, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    // wraps onto a second line on a narrow phone instead of cutting the last choice off
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Not shared", "Can watch", "Can change").forEachIndexed { i, label ->
                            JbButton(label, {
                                if (i == pick) return@JbButton
                                shares = if (i == 0) shares - key else shares + (key to PlaylistShare(id, i == 2))
                                scope.launch { api.sharePlaylist(playlist.id, id, share = i > 0, canEdit = i == 2) }
                            }, primary = i == pick, modifier = Modifier.height(40.dp))
                        }
                    }
                }
            }
            JbButton("Done", onDismiss, primary = true)
        }
    }
}

/**
 * Add to playlist, from a film's or episode's page: the playlists it can go into, or a new one named here.
 * [onAdded]: the playlist's name, for a short note.
 */
@Composable
fun AddToPlaylistSheet(api: Jellyfin, item: Item, onDismiss: () -> Unit, onAdded: (String) -> Unit) {
    var lists by remember { mutableStateOf<List<Playlist>?>(null) }
    var name by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { lists = runCatching { api.playlists().filter { it.canEdit } }.getOrDefault(emptyList()) }
    PopupSheet(onDismiss) {
        Column(Modifier.padding(20.dp).heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Add to playlist", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(item.title + (if (item.isEpisode) " · ${item.subtitle}" else ""), fontSize = 13.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (lists == null) Text("Loading…", fontSize = 14.sp, color = Jb.textFaint)
            lists.orEmpty().forEach { p ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Jb.cardFill).clickable {
                    scope.launch { if (api.addToPlaylist(p.id, listOf(item.id))) onAdded(p.name); onDismiss() }
                }.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(JbIcons.list, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(Jb.textDim))
                    Spacer(Modifier.width(12.dp))
                    Text(p.name, fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${p.count}", fontSize = 13.sp, color = Jb.textFaint)
                }
            }
            Text("Or a new one", fontSize = 13.sp, color = Jb.textDim, modifier = Modifier.padding(top = 6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                fun make() {
                    val n = name.trim().ifEmpty { return }
                    scope.launch { if (api.newPlaylist(n, listOf(item.id)) != null) onAdded(n); onDismiss() }
                }
                JbField(name, { name = it.take(80) }, "New playlist's name", Modifier.weight(1f), onDone = ::make)
                JbButton("Make it", ::make, primary = true, enabled = name.isNotBlank())
            }
        }
    }
}

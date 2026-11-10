// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.Admin
import app.sykino.client.data.FolderSource
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.LibraryScan
import app.sykino.client.data.LocalFolders
import app.sykino.client.data.ServerSetup
import kotlinx.coroutines.launch
import java.io.File

/** A folder picked for a new library, waiting for its name and kind. */
private data class NewOne(val path: String, val name: String, val kind: String)

/**
 * Library Folders (Server admin): each library with its folders, a folder added or taken out, a new
 * library from another folder, and "Look for new films". No Jellyfin dashboard; films taken out stay on the disk.
 */
@Composable
internal fun LibrariesPart(api: Jellyfin, admin: Admin, scan: LibraryScan, compact: Boolean,
                           /** Where its popups go: over the whole admin screen, not at the bottom of the scrolling page. */
                           popups: androidx.compose.runtime.MutableState<(@Composable () -> Unit)?>) {
    val platform = LocalPlatform.current
    val scope = rememberActionScope()
    var libraries by remember { mutableStateOf<List<Admin.Library>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    // where the films live: this PC's disk when the server is the one Sykino put here, else the server's own folders
    var here by remember { mutableStateOf<Boolean?>(null) }
    var choosingFor by remember { mutableStateOf<String?>(null) }     // a library's name, or "" for a new library
    var naming by remember { mutableStateOf<NewOne?>(null) }
    var removing by remember { mutableStateOf<Pair<String, String?>?>(null) }  // library, folder (null: the whole library)
    var busy by remember { mutableStateOf(false) }
    val local = remember { LocalFolders() }
    // chapter pictures: off unless the admin turns them on (heavy for a small server); null until known
    var chapters by remember { mutableStateOf<Boolean?>(null) }
    var askChapters by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { chapters = runCatching { admin.setup().chapterPictures }.getOrNull() }
    fun setChapters(on: Boolean) {
        chapters = on
        scope.launch { if (runCatching { admin.setChapterPictures(on) }.isFailure) { chapters = !on; problem = "The server didn't take that. Nothing was changed." } }
    }

    LaunchedEffect(reload) { libraries = runCatching { admin.libraries() }.getOrNull() ?: libraries.also { problem = "Can't reach the server right now." } }
    LaunchedEffect(Unit) {
        val installer = platform.serverInstaller
        here = installer != null && api.probe(installer.address)?.id?.let { it.isNotEmpty() && it == api.session.serverId } == true
    }
    // the list follows the server while it takes films in, and once more when it's done
    LaunchedEffect(reload) { scan.follow(startGraceMs = 4000) { reload++ } }

    /** Gives the folder to a Jellyfin on this PC first (it may restart), then [then]. */
    fun withFolder(path: String, then: suspend () -> Unit) {
        busy = true; problem = null
        scope.launch {
            val shared = if (here == true) platform.serverInstaller?.share(listOf(path)) else null
            if (shared != null) problem = shared
            else runCatching { then() }.onFailure { problem = "The server didn't take that folder. Nothing was changed." }
            busy = false; reload++
            scan.follow(startGraceMs = 6000) { reload++ }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        AnimatedVisibility(scan.running, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            GroupCard {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Taking films in", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text((if (scan.count > 0) "${scan.count} in · " else "") + "${(scan.progress * 100).toInt()}%", fontSize = 13.sp, color = Jb.textFaint)
                    }
                    ScanBar(scan.progress, Modifier.fillMaxWidth())
                }
            }
        }
        val libs = libraries
        if (libs == null) Box(Modifier.fillMaxWidth().padding(top = 60.dp), contentAlignment = Alignment.Center) { Spinner(32.dp) }
        else {
            if (libs.isEmpty()) GroupCard { GroupRow("No films or shows yet", "Add the folder where your films are, and they show up in a few minutes.", JbIcons.film) }
            libs.forEach { lib ->
                GroupCard {
                    GroupRow(lib.name, kindName(lib.kind), if (lib.kind == "tvshows") JbIcons.tv else JbIcons.film) {
                        GlassButton("Remove", JbIcons.trash, { removing = lib.name to null }, small = true, tint = bad)
                    }
                    lib.folders.forEach { f ->
                        RowLine()
                        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Image(JbIcons.folder, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(lavender))
                            Spacer(Modifier.width(14.dp))
                            Text(f, fontSize = 14.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            // a library keeps at least one folder; the last one goes with the library
                            if (lib.folders.size > 1) Box(Modifier.size(36.dp).clip(CircleShape).clickable { removing = lib.name to f }, contentAlignment = Alignment.Center) {
                                Image(JbIcons.close, "Take this folder out", Modifier.size(14.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
                            }
                        }
                    }
                    RowLine()
                    Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { choosingFor = lib.name }.padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Image(JbIcons.plus, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(lavender))
                        Spacer(Modifier.width(14.dp))
                        Text("Add a folder", fontSize = 14.sp, color = lavender, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassButton("New library from a folder", JbIcons.plus, { if (!busy) choosingFor = "" })
                GlassButton("Look for new films", JbIcons.refresh, {
                    scope.launch { runCatching { admin.rescan() }; scan.follow(startGraceMs = 6000) { reload++ } }
                })
                if (busy) Spinner(20.dp)
            }
            Text(if (here == true) "Taking a folder out only takes its films out of Sykino. The files stay on this PC."
                else "Folders are on the server. Taking one out only takes its films out of Sykino; the files stay.",
                fontSize = 13.sp, color = Jb.textFaint, lineHeight = 18.sp)
            // a finished download is hardlinked into a folder on its own drive, but copied to one on another drive
            Text("Films saved to a different drive than your downloads are copied there, so for a while they take space on both drives. On the same drive they move instantly and take no extra space.",
                fontSize = 13.sp, color = Jb.textFaint, lineHeight = 18.sp)
            chapters?.let { on ->
                GroupCard {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        ToggleRow("Chapter pictures", on) { if (it) askChapters = true else setChapters(false) }
                        Text("A small picture for each chapter, shown when you jump around a film. Making them takes the server hours " +
                            "and keeps it busy; leave it off on a NAS or an older computer.",
                            fontSize = 13.sp, color = Jb.textFaint, lineHeight = 18.sp, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
                    }
                }
            }
            SharpBackdrops(api)
            problem?.let { Text(it, color = bad, fontSize = 14.sp) }
        }
    }

    val shown: @Composable () -> Unit = remember { {
        choosingFor?.let { forLib ->
            val source: FolderSource = remember(here) { if (here == true) local else ServerSetup(api, api.session.serverUrl) }
            FolderChooser(source, onDismiss = { choosingFor = null }) { path, look ->
                choosingFor = null
                if (forLib.isNotEmpty()) withFolder(path) { admin.addFolder(forLib, path) }
                else {
                    val f = File(path)
                    val kind = LocalFolders.kindOf(f.name, look)
                    naming = NewOne(path, LocalFolders.libraryName(f, kind, local.home), kind)
                }
            }
        }
        Leaving(naming) { n ->
            RailDialog("Add “${File(n.path).name.ifEmpty { n.path }}”", "Add", busy = busy,
                onConfirm = {
                    val name = n.name.trim()
                    if (name.isEmpty()) return@RailDialog
                    naming = null
                    withFolder(n.path) { admin.addLibrary(name, n.kind, n.path) }
                },
                onDismiss = { naming = null },
                detail = "Its name in Sykino, and whether it holds films or TV shows.",
            ) {
                RailField(n.name, { naming = n.copy(name = it.take(40)) }, "Name, e.g. Movies")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RailPill("Films", n.kind == "movies", JbIcons.film) { naming = n.copy(kind = "movies") }
                    RailPill("TV shows", n.kind == "tvshows", JbIcons.tv) { naming = n.copy(kind = "tvshows") }
                }
            }
        }
        Leaving(removing) { (lib, folder) ->
            RailDialog(if (folder == null) "Remove “$lib”?" else "Take this folder out of “$lib”?", "Remove", danger = true,
                detail = if (folder == null) "Its films and shows leave Sykino for everyone, with their watch history. The files stay on the disk."
                    else "$folder\n\nIts films leave Sykino. The files stay on the disk.",
                onConfirm = {
                    removing = null
                    busy = true
                    scope.launch {
                        runCatching { if (folder == null) admin.removeLibrary(lib) else admin.removeFolder(lib, folder) }
                            .onFailure { problem = "The server didn't take it out. Nothing was changed." }
                        busy = false; reload++
                    }
                },
                onDismiss = { removing = null })
        }
        if (askChapters) RailDialog("Make chapter pictures?", "Turn on",
            detail = "The server goes through every film and show to make them. On a strong computer that's a few hours; on a NAS or " +
                "an older computer it can take days and slow films down meanwhile. You can turn it off again here.",
            onConfirm = { askChapters = false; setChapters(true) },
            onDismiss = { askChapters = false })
    } }
    androidx.compose.runtime.DisposableEffect(Unit) {
        popups.value = shown
        onDispose { if (popups.value === shown) popups.value = null }
    }
}

private fun kindName(kind: String) = when (kind) {
    "movies" -> "Films"
    "tvshows" -> "TV shows"
    "music" -> "Music"
    "" -> "Mixed films and shows"
    else -> kind.replaceFirstChar { it.uppercase() }
}

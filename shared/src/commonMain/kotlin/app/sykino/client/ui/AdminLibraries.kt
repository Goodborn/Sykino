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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.Admin
import app.sykino.client.data.FolderGuard
import app.sykino.client.data.FolderSource
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.LibraryScan
import app.sykino.client.data.ServerSetup
import kotlinx.coroutines.launch
import app.sykino.client.data.FolderNames
import app.sykino.client.data.folderName
import app.sykino.client.data.hereFolders

/** A folder picked for a new library, waiting for its name and kind. */
private data class NewOne(val path: String, val name: String, val kind: String)

/** A folder Jellyfin can't open yet, waiting on the person: [state] says why, [then] adds it once it can (null: it's in a library already). */
private data class Asking(val folder: String, val state: FolderGuard.State, val then: (suspend (String) -> Unit)?, val working: Boolean = false, val problem: String? = null)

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
    var rescanAnyway by remember { mutableStateOf(false) }
    val local = remember { hereFolders() }
    val guard = remember(here) { FolderGuard(api, if (here == true) platform.serverInstaller else null, here == true) }
    var asking by remember { mutableStateOf<Asking?>(null) }
    // how each library folder is for Jellyfin (a drive unplugged, a folder it can't open), looked at again every little while
    var health by remember { mutableStateOf<Map<String, FolderGuard.State>>(emptyMap()) }
    var recheck by remember { mutableIntStateOf(0) }
    val folderKey = libraries?.flatMap { it.folders }?.distinct()?.sorted()

    LaunchedEffect(reload) { libraries = runCatching { admin.libraries() }.getOrNull() ?: libraries.also { problem = "Can't reach the server right now." } }
    LaunchedEffect(Unit) {
        val installer = platform.serverInstaller
        here = installer != null && api.probe(installer.address)?.id?.let { it.isNotEmpty() && it == api.session.serverId } == true
    }
    // the list follows the server while it takes films in, and once more when it's done
    LaunchedEffect(reload) { scan.follow(startGraceMs = 4000) { reload++ } }

    LaunchedEffect(folderKey, here, recheck) {
        val folders = folderKey ?: return@LaunchedEffect
        if (here == null) return@LaunchedEffect
        while (true) {
            health = folders.associateWith { f -> runCatching { guard.check(f) }.getOrElse { FolderGuard.State.Ok(f) } }
            kotlinx.coroutines.delay(15_000)
        }
    }

    /** Adds the folder Jellyfin can open (as [path]), then follows it going in. */
    suspend fun add(path: String, then: suspend (String) -> Unit) {
        runCatching { then(path) }.onFailure { problem = "The server didn't take that folder. Nothing was changed." }
        reload++
        scan.follow(startGraceMs = 6000) { reload++ }
    }

    /**
     * Makes sure Jellyfin can really open the folder first: straight in when it can, else the person is asked
     * (let it in with a restart, plug the drive in, or what to change themselves). Never a library Jellyfin can't read.
     */
    fun withFolder(path: String, then: suspend (String) -> Unit) {
        busy = true; problem = null
        scope.launch {
            when (val st = runCatching { guard.check(path) }.getOrElse { FolderGuard.State.Problem("Sykino couldn't check that folder. Try again.") }) {
                is FolderGuard.State.Ok -> add(st.path, then)
                else -> asking = Asking(path, st, then)
            }
            busy = false
        }
    }

    /** The person said yes (restart, open the drive, check again): done, then added, or the next thing to say. */
    fun answer(a: Asking) {
        asking = a.copy(working = true, problem = null)
        scope.launch {
            val st = a.state
            val result: Pair<String?, String?> = when (st) {
                is FolderGuard.State.Fix -> guard.fix(a.folder, st)
                is FolderGuard.State.Unplugged -> {
                    val opened = st.device?.let { guard.open(it) }
                    if (st.device != null && opened != null) null to opened
                    else when (val again = guard.check(a.folder)) {
                        is FolderGuard.State.Ok -> again.path to null
                        else -> { asking = a.copy(state = again, working = false, problem = null); recheck++; return@launch }
                    }
                }
                else -> when (val again = guard.check(a.folder)) {
                    is FolderGuard.State.Ok -> again.path to null
                    else -> { asking = a.copy(state = again, working = false,
                        problem = if (again::class == st::class) "Jellyfin still can't open it." else null); return@launch }
                }
            }
            val (path, why) = result
            if (path == null) { asking = a.copy(working = false, problem = why); return@launch }
            asking = null
            recheck++
            if (a.then != null) add(path, a.then)
            // a library folder it can open again: its films are looked for
            else { runCatching { admin.rescan() }; scan.follow(startGraceMs = 6000) { reload++ } }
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
                        val st = health[f]
                        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Image(if (guard.driveOf(f) != null) JbIcons.drive else JbIcons.folder, null, Modifier.size(18.dp),
                                colorFilter = ColorFilter.tint(if (st == null || st is FolderGuard.State.Ok) lavender else warn))
                            Spacer(Modifier.width(14.dp))
                            Text(f, fontSize = 14.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            // a library keeps at least one folder; the last one goes with the library
                            if (lib.folders.size > 1) Box(Modifier.size(36.dp).clip(CircleShape).clickable { removing = lib.name to f }, contentAlignment = Alignment.Center) {
                                Image(JbIcons.close, "Take this folder out", Modifier.size(14.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
                            }
                        }
                        if (st != null && st !is FolderGuard.State.Ok) FolderTrouble(st, busy) { asking = Asking(f, st, null) }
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
                    // with a films drive away, looking now finds nothing there: said first, so nobody wonders where the films went
                    if (health.values.any { it is FolderGuard.State.Unplugged || it is FolderGuard.State.Fix }) rescanAnyway = true
                    else scope.launch { runCatching { admin.rescan() }; scan.follow(startGraceMs = 6000) { reload++ } }
                })
                if (busy) Spinner(20.dp)
            }
            Text(if (here == true) "Taking a folder out only takes its films out of Sykino. The files stay on this PC."
                else "Folders are on the server. Taking one out only takes its films out of Sykino; the files stay.",
                fontSize = 13.sp, color = Jb.textFaint, lineHeight = 18.sp)
            // a finished download is hardlinked into a folder on its own drive, but copied to one on another drive
            Text("Films saved to a different drive than your downloads are copied there, so for a while they take space on both drives. On the same drive they move instantly and take no extra space.",
                fontSize = 13.sp, color = Jb.textFaint, lineHeight = 18.sp)
            // (chapter pictures are in Server admin → Advanced)
            SharpBackdrops(api)
            problem?.let { Text(it, color = bad, fontSize = 14.sp) }
        }
    }

    val shown: @Composable () -> Unit = remember { {
        choosingFor?.let { forLib ->
            val source: FolderSource = remember(here) { local?.takeIf { here == true } ?: ServerSetup(api, api.session.serverUrl) }
            FolderChooser(source, onDismiss = { choosingFor = null }) { path, look ->
                choosingFor = null
                if (forLib.isNotEmpty()) withFolder(path) { p -> admin.addFolder(forLib, p) }
                else {
                    val kind = FolderNames.kindOf(folderName(path), look)
                    naming = NewOne(path, FolderNames.libraryName(path, kind, local?.homePath), kind)
                }
            }
        }
        Leaving(naming) { n ->
            RailDialog("Add “${folderName(n.path).ifEmpty { n.path }}”", "Add", busy = busy,
                onConfirm = {
                    val name = n.name.trim()
                    if (name.isEmpty()) return@RailDialog
                    naming = null
                    withFolder(n.path) { p -> admin.addLibrary(name, n.kind, p) }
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
        Leaving(asking) { a -> AskingDialog(a, onYes = { answer(a) }, onDismiss = { if (!a.working) asking = null }) }
        Leaving(rescanAnyway) {
            val away = health.values.filterIsInstance<FolderGuard.State.Unplugged>().map { it.drive }.distinct()
            RailDialog(if (away.size == 1) "The drive “${away[0]}” isn't there" else "Some films can't be reached", "Look anyway",
                detail = "Films on a drive that isn't plugged in, or in a folder Jellyfin can't open, aren't found until that's sorted. " +
                    "Plug the drive in (or press Fix it beside the folder) first.",
                onConfirm = { rescanAnyway = false; scope.launch { runCatching { admin.rescan() }; scan.follow(startGraceMs = 6000) { reload++ } } },
                onDismiss = { rescanAnyway = false })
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

/** Under a library folder Jellyfin can't use: what's wrong, in words, and the one button that sorts it. */
@Composable
private fun FolderTrouble(st: FolderGuard.State, busy: Boolean, onFix: () -> Unit) {
    val (text, button) = when (st) {
        is FolderGuard.State.Unplugged -> if (st.device != null) "The drive “${st.drive}” is plugged in but not open, so its films are hidden." to "Open it"
            else "The drive “${st.drive}” isn't plugged in, so its films are hidden until it's back. Plug it in and Sykino does the rest." to null
        is FolderGuard.State.Fix -> "Jellyfin can't open this folder, so its films don't show." to "Fix it"
        is FolderGuard.State.Manual -> "Jellyfin can't open this folder, so its films don't show." to "How to fix"
        is FolderGuard.State.Problem -> st.text to null
        is FolderGuard.State.Ok -> return
    }
    Row(Modifier.fillMaxWidth().padding(start = 50.dp, end = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontSize = 13.sp, color = warn, lineHeight = 18.sp, modifier = Modifier.weight(1f))
        if (button != null) { Spacer(Modifier.width(10.dp)); GlassButton(button, null, { if (!busy) onFix() }, small = true) }
    }
}

/** The question for a folder Jellyfin can't open yet: let it in (a restart), open or plug in the drive, or what to change. */
@Composable
private fun AskingDialog(a: Asking, onYes: () -> Unit, onDismiss: () -> Unit) {
    val name = folderName(a.folder).ifEmpty { a.folder }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    val (title, confirm, detail) = when (val st = a.state) {
        is FolderGuard.State.Fix -> Triple("Let Jellyfin open “$name”?", "Restart Jellyfin",
            "Jellyfin needs a quick restart to open this folder (about half a minute). Anyone watching right now gets a short pause." +
                (st.note?.let { "\n\n$it" } ?: ""))
        is FolderGuard.State.Unplugged -> if (st.device != null) Triple("Open the drive “${st.drive}”?", "Open it",
            "It's plugged in but not open yet. Sykino opens it the way the file manager does; your PC may ask for its password.")
            else Triple("The drive “${st.drive}” isn't plugged in", "Check again", "Plug it in (and switch it on, if it has a switch), then press Check again.")
        is FolderGuard.State.Manual -> Triple("Jellyfin can't open “$name” yet", "Check again", st.how)
        is FolderGuard.State.Problem -> Triple("Jellyfin can't use “$name”", "Check again", st.text)
        is FolderGuard.State.Ok -> return
    }
    RailDialog(title, confirm, onConfirm = { if (!a.working) onYes() }, onDismiss = onDismiss, detail = detail, busy = a.working, showCancel = !a.working) {
        val line = (a.state as? FolderGuard.State.Manual)?.line
        if (line != null) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.35f))
            .border(1.dp, hairline, RoundedCornerShape(12.dp)).padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(line, fontSize = 13.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, modifier = Modifier.weight(1f))
            GlassButton(if (copied) "Copied" else "Copy", null, { clipboard.setText(androidx.compose.ui.text.AnnotatedString(line)); copied = true }, small = true)
        }
        if (a.working) Text(if (a.state is FolderGuard.State.Fix) "Restarting Jellyfin…" else "One moment…", fontSize = 13.sp, color = Jb.textFaint)
        a.problem?.let { Text(it, fontSize = 13.5.sp, color = bad, lineHeight = 19.sp) }
    }
}

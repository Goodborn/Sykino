// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.fmt
import kotlinx.coroutines.IO
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.FolderLook
import app.sykino.client.data.FolderSource
import app.sykino.client.data.LocalFolders
import app.sykino.client.data.ServerFolder
import app.sykino.client.data.SleepingDrive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Picks the folder with the films. On the left: this PC's own places, its drives (with how full they are, a drive
 * plugged in but not opened yet one press away, and a drive plugged in while this is open showing up by itself) and
 * folders that look like films. On the right: where you are (each step of the path pressable), the folders inside
 * with how many videos each holds, and "Use this folder". A server elsewhere shows its own drives instead.
 */
@Composable
internal fun FolderChooser(source: FolderSource, onDismiss: () -> Unit, onPick: (String, FolderLook?) -> Unit) {
    val local = source as? LocalFolders
    val installer = if (local != null) LocalPlatform.current.serverInstaller else null
    var places by remember { mutableStateOf(emptyList<ServerFolder>()) }
    var sleeping by remember { mutableStateOf(emptyList<SleepingDrive>()) }
    var suggested by remember { mutableStateOf<List<Pair<File, FolderLook>>?>(null) }
    var at by remember { mutableStateOf<String?>(null) }
    var opening by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // the places, then the drives again every few seconds: one plugged in (or taken out) while this is open shows at once
    LaunchedEffect(Unit) {
        var first = true
        while (true) {
            places = runCatching { source.places() }.getOrDefault(places)
            if (installer != null) sleeping = runCatching { installer.sleepingDrives() }.getOrDefault(sleeping)
            if (first) {
                at = at ?: (places.firstOrNull { it.name == "Videos" } ?: places.firstOrNull())?.path
                first = false
            }
            if (local == null) break
            delay(3000)
        }
    }
    LaunchedEffect(Unit) { suggested = if (local != null) runCatching { local.suggested() }.getOrDefault(emptyList()) else emptyList() }
    LaunchedEffect(at) { problem = null }

    val list by produceState<List<ServerFolder>?>(null, at) { value = null; value = at?.let { runCatching { source.list(it) }.getOrDefault(emptyList()) } ?: emptyList() }
    val look by produceState<FolderLook?>(null, at) { value = null; value = at?.let { runCatching { source.look(it) }.getOrNull() } }

    fun openDrive(d: SleepingDrive) {
        if (opening != null || installer == null) return
        opening = d.device; problem = null
        scope.launch {
            installer.openDrive(d.device)
                .onSuccess { path -> places = runCatching { source.places() }.getOrDefault(places); sleeping = sleeping - d; at = path }
                .onFailure { problem = it.message }
            opening = null
        }
    }

    Overlay(onDismiss, maxWidth = 940.dp, height = 700.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Where are your films?", fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text(if (local != null) "Pick a place or a drive, open folders until you're in the one with your films, then press Use this folder."
                    else "These are the server's folders. Open folders until you're in the one with your films, then press Use this folder.",
                    fontSize = 13.sp, color = Jb.textFaint, lineHeight = 18.sp)
            }
            Spacer(Modifier.width(12.dp))
            RoundButton(JbIcons.close, "Close", onClick = onDismiss)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 640.dp
            val side: @Composable (Modifier) -> Unit = { m ->
                Sidebar(m, places, sleeping, suggested, local != null, at, opening, wide,
                    onGo = { at = it }, onOpen = ::openDrive)
            }
            if (wide) Row(Modifier.fillMaxSize()) {
                side(Modifier.width(260.dp).fillMaxHeight())
                Spacer(Modifier.width(14.dp))
                Browser(Modifier.weight(1f).fillMaxHeight(), at, places, list, local != null, onGo = { at = it },
                    onUp = { scope.launch { at?.let { a -> source.parent(a)?.let { at = it } } } }, onPick = { p, l -> onPick(p, l) })
            } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                side(Modifier.fillMaxWidth())
                Browser(Modifier.weight(1f).fillMaxWidth(), at, places, list, local != null, onGo = { at = it },
                    onUp = { scope.launch { at?.let { a -> source.parent(a)?.let { at = it } } } }, onPick = { p, l -> onPick(p, l) })
            }
        }
        problem?.let { Text(it, fontSize = 13.5.sp, color = bad, lineHeight = 18.sp) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(at?.let { File(it).name.ifEmpty { it } } ?: "", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(lookText(look, at != null && look == null && local != null), fontSize = 13.sp,
                    color = if (look?.videos == 0) Jb.textFaint else good, maxLines = 1)
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.width(210.dp)) { GoButtonSmall("Use this folder", at != null) { at?.let { onPick(it, look) } } }
        }
    }
}

/** What's in a folder, in words: "143 videos · looks like TV shows". */
private fun lookText(look: FolderLook?, counting: Boolean): String = when {
    counting -> "Counting…"
    look == null -> ""
    look.videos == 0 -> "No videos in here"
    else -> {
        // whole sentences, so each language says them its own way
        val n = look.videos.toString() + if (look.complete) "" else "+"
        val one = look.videos == 1 && look.complete
        when {
            look.shows && one -> "1 video · looks like TV shows"
            look.shows -> "$n videos · looks like TV shows"
            one -> "1 video"
            else -> "$n videos"
        }
    }
}

/** A drive's size the way people say it: "1.8 TB", "500 GB". */
internal fun sizeWords(bytes: Long): String {
    val gb = bytes / 1_000_000_000.0
    return when {
        gb >= 1000 -> "%.1f TB".fmt(gb / 1000).replace(".0 ", " ")
        gb >= 10 -> "${gb.toInt()} GB"
        gb >= 1 -> "%.1f GB".fmt(gb).replace(".0 ", " ")
        else -> "${(bytes / 1_000_000).coerceAtLeast(1)} MB"
    }
}

@Composable
private fun Sidebar(
    modifier: Modifier, places: List<ServerFolder>, sleeping: List<SleepingDrive>, suggested: List<Pair<File, FolderLook>>?,
    local: Boolean, at: String?, opening: String?, wide: Boolean, onGo: (String) -> Unit, onOpen: (SleepingDrive) -> Unit,
) {
    // the place you're in: the deepest one the folder is inside
    val inPlace = at?.let { a -> places.filter { a == it.path || a.startsWith(it.path.trimEnd('/', '\\') + "/") || a.startsWith(it.path.trimEnd('/', '\\') + "\\") }.maxByOrNull { it.path.length } }
    val mine = places.filter { !it.drive }
    val drives = places.filter { it.drive }
    if (!wide) {
        // a phone-sized window: one strip of places and drives
        Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (p in places) RailPill(p.name, selected = inPlace == p, icon = placeIcon(p)) { onGo(p.path) }
            for (d in sleeping) RailPill(if (opening == d.device) "Opening…" else d.name, selected = false, icon = JbIcons.drive) { onOpen(d) }
        }
        return
    }
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.025f)).verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (mine.isNotEmpty()) {
            Heading(if (local) "On this PC" else "On the server")
            mine.forEach { p -> SideItem(placeIcon(p), p.name, null, inPlace == p) { onGo(p.path) } }
        }
        if (local || drives.isNotEmpty()) {
            Heading(if (local) "Drives" else "Drives on the server")
            drives.forEach { d ->
                val f = File(d.path)
                val total = if (local) f.totalSpace else 0L
                val free = if (local) f.usableSpace else 0L
                SideItem(JbIcons.drive, d.name, if (total > 0) "${sizeWords(free)} free of ${sizeWords(total)}" else null, inPlace == d,
                    fill = if (total > 0) 1f - free.toFloat() / total else null) { onGo(d.path) }
            }
            sleeping.forEach { d ->
                SideItem(JbIcons.drive, d.name, if (opening == d.device) "Opening…" else "${sizeWords(d.size)} · plugged in, press to open", false,
                    dim = true) { onOpen(d) }
            }
            if (local && drives.isEmpty() && sleeping.isEmpty())
                Text("Plug in a USB drive or an external disk and it shows up here by itself.", fontSize = 12.5.sp, color = Jb.textFaint,
                    lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        }
        if (local) {
            Heading("Looks like films")
            val s = suggested
            when {
                s == null -> Text("Looking…", fontSize = 12.5.sp, color = Jb.textFaint, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                s.isEmpty() -> Text("Nothing found by itself. Open the place where your films are.", fontSize = 12.5.sp, color = Jb.textFaint,
                    lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                else -> s.forEach { (f, l) ->
                    SideItem(if (l.shows) JbIcons.tv else JbIcons.film, f.name.ifEmpty { f.path }, lookText(l, false), at == f.path) { onGo(f.path) }
                }
            }
        }
    }
}

private fun placeIcon(p: ServerFolder): ImageVector = when {
    p.drive -> JbIcons.drive
    p.name == "Home" -> JbIcons.home
    p.name == "Downloads" -> JbIcons.download
    p.name == "Videos" -> JbIcons.film
    else -> JbIcons.folder
}

@Composable
private fun Heading(text: String) =
    Text(text.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Jb.textFaint, letterSpacing = 0.8.sp,
        modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp))

@Composable
private fun SideItem(icon: ImageVector, name: String, line: String?, selected: Boolean, fill: Float? = null, dim: Boolean = false, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(11.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(if (selected) lavender.copy(alpha = 0.13f) else if (lit) glassLit else Color.Transparent)
        .tvRing(focused, shape).hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(icon, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(if (selected) lavender else if (dim) Jb.textFaint else Jb.textDim))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (dim) Jb.textDim else Jb.text)
            if (line != null) Text(line, fontSize = 11.5.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (fill != null) Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.08f))) {
                Box(Modifier.fillMaxWidth(fill.coerceIn(0.02f, 1f)).fillMaxHeight().clip(CircleShape)
                    .background(if (fill > 0.92f) bad else lavender.copy(alpha = 0.8f)))
            }
        }
    }
}

/** The steps of [at]'s path, from the place it's in ("Home › Videos › Films"), each with where it goes. */
internal fun crumbs(at: String, places: List<ServerFolder>): List<Pair<String, String>> {
    val sep = if ('\\' in at && '/' !in at) '\\' else '/'
    val base = places.filter { at == it.path || at.startsWith(it.path.trimEnd(sep) + sep) }.maxByOrNull { it.path.length }
    val start = base?.path?.trimEnd(sep) ?: ""
    val first = base?.let { it.name to it.path } ?: (if (sep == '/') "Computer" to "/" else null)
    var path = start
    val rest = at.removePrefix(start).split(sep).filter { it.isNotEmpty() }.map { part ->
        path = if (path.isEmpty() && sep == '/') "/$part" else if (path.isEmpty()) part else "$path$sep$part"
        part to path
    }
    return listOfNotNull(first) + rest
}

@Composable
private fun Browser(
    modifier: Modifier, at: String?, places: List<ServerFolder>, list: List<ServerFolder>?, local: Boolean,
    onGo: (String) -> Unit, onUp: () -> Unit, onPick: (String, FolderLook?) -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundButton(JbIcons.back, "Up one folder", size = 34.dp, onClick = onUp)
            Spacer(Modifier.width(10.dp))
            val steps = at?.let { crumbs(it, places) }.orEmpty()
            val scroll = rememberScrollState()
            LaunchedEffect(at) { scroll.scrollTo(Int.MAX_VALUE) }
            Row(Modifier.weight(1f).horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
                steps.forEachIndexed { i, (name, path) ->
                    val last = i == steps.lastIndex
                    if (i > 0) Image(JbIcons.chevron, null, Modifier.padding(horizontal = 2.dp).size(11.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
                    Text(name, fontSize = 13.5.sp, fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (last) Jb.text else Jb.textDim, maxLines = 1,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !last) { onGo(path) }.padding(horizontal = 6.dp, vertical = 4.dp))
                }
            }
        }
        val state = rememberLazyListState()
        LaunchedEffect(at) { state.scrollToItem(0) }
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.025f))
            .border(1.dp, hairline, RoundedCornerShape(14.dp))) {
            val l = list
            when {
                l == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(24.dp) }
                l.isEmpty() -> Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    Image(JbIcons.folder, null, Modifier.size(30.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
                    Text("No more folders in here", fontSize = 14.sp, color = Jb.textDim, modifier = Modifier.padding(top = 10.dp))
                    Text("If your films are right here, press Use this folder.", fontSize = 12.5.sp, color = Jb.textFaint, modifier = Modifier.padding(top = 2.dp))
                }
                else -> LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = androidx.compose.foundation.layout.PaddingValues(6.dp)) {
                    items(l, key = { it.path }) { f -> FolderRow(f, local, onOpen = { onGo(f.path) }, onPick = onPick) }
                }
            }
        }
    }
}

@Composable
private fun FolderRow(f: ServerFolder, local: Boolean, onOpen: () -> Unit, onPick: (String, FolderLook?) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(10.dp)
    // how many videos it holds, looked at briefly (only on this PC: a server's folders would take a call each)
    val look by produceState<FolderLook?>(null, f.path) {
        if (local) value = withContext(Dispatchers.IO) { runCatching { LocalFolders.look(File(f.path), budgetMs = 160, maxDepth = 4) }.getOrNull() }
    }
    Row(Modifier.fillMaxWidth().clip(shape).background(if (lit) glassLit else Color.Transparent).tvRing(focused, shape)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onOpen).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val l = look
        val icon = when { f.drive -> JbIcons.drive; l != null && l.videos > 0 && l.shows -> JbIcons.tv; l != null && l.videos > 0 -> JbIcons.film; else -> JbIcons.folder }
        Image(icon, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(if (l != null && l.videos > 0) lavender else warn))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(f.name, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (l != null && l.videos > 0) Text(lookText(l, false), fontSize = 12.sp, color = Jb.textFaint, maxLines = 1)
        }
        // a folder with videos can be used straight from the list
        if (l != null && l.videos > 0) GlassButton("Use", null, { onPick(f.path, l) }, small = true)
        Spacer(Modifier.width(6.dp))
        Image(JbIcons.chevron, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
    }
}

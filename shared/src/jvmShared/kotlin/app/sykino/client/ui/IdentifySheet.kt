// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import app.sykino.client.ui.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import app.sykino.client.LocalPlatform
import app.sykino.client.data.Identify
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import coil3.compose.AsyncImage
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch

/**
 * Admin: fix a film or show. Identify (which film it really is), Poster and Backdrop (one from the databases, a link,
 * or a file on this computer) and Details (title and story, e.g. to say it is dubbed). [onDone] gets the item as the server now has it.
 */
@Composable
fun EditSheet(api: Jellyfin, item: Item, onDone: (Item) -> Unit, onDismiss: () -> Unit,
              /** A film or show: Delete from the server at the foot, which asks first. */
              onDelete: (() -> Unit)? = null) {
    var tab by remember { mutableStateOf(0) }
    PopupSheet(onDismiss) {
        Column(Modifier.padding(horizontal = 22.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Edit", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.06f)).padding(3.dp)) {
                listOf("Identify", "Poster", "Backdrop", "Details").forEachIndexed { i, label ->
                    val on = i == tab
                    Text(label, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        color = if (on) Jb.onAccent else Jb.textDim, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(50)).background(if (on) Jb.accent else Color.Transparent)
                            .clickableQuiet { tab = i }.padding(vertical = 8.dp))
                }
            }
            when (tab) {
                0 -> IdentifyTab(api, item, onDone)
                1 -> PictureTab(api, item, Identify.POSTER, onDone)
                2 -> PictureTab(api, item, Identify.BACKDROP, onDone)
                else -> DetailsTab(api, item, onDone)
            }
            if (onDelete != null) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickableQuiet(onDelete).padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.Icon(JbIcons.trash, null, Modifier.size(20.dp), tint = Jb.danger)
                    Column(Modifier.weight(1f)) {
                        Text("Delete from the server", fontSize = 15.sp, color = Jb.danger, fontWeight = FontWeight.Medium)
                        Text("Gone for everyone. Asks first.", fontSize = 13.sp, color = Jb.textDim)
                    }
                }
            }
        }
    }
}

@Composable
private fun IdentifyTab(api: Jellyfin, item: Item, onDone: (Item) -> Unit) {
    val identify = remember { Identify(api) }
    val scope = rememberCoroutineScope()
    // a name that's really the file's ("… Extended 4K 2002 UHD BluRay 2160p …") starts as the film's own
    var typed by remember {
        mutableStateOf(if (app.sykino.client.data.FilmName.messy(item.name)) app.sykino.client.data.FilmName.clean(item.name).let { listOfNotNull(it.name, it.year ?: item.year).joinToString(" ") }
            else listOfNotNull(item.name, item.year).joinToString(" "))
    }
    var matches by remember { mutableStateOf<List<Identify.Match>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var applying by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun search() {
        if (busy || applying || typed.isBlank()) return
        busy = true; problem = null
        scope.launch {
            matches = runCatching { identify.find(item, typed) }.onFailure { problem = "The server couldn't search just now." }.getOrNull()
            busy = false
        }
    }
    LaunchedEffect(Unit) { search() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Pick the right ${if (item.type == "Series") "show" else "film"}. Its name, story, cast and pictures replace the ones now.",
                fontSize = 14.sp, color = Jb.textDim, lineHeight = 20.sp)
            RailField(typed, { typed = it }, "Name, name and year, or a TMDb number", onDone = ::search)
            GlassButton("Search", JbIcons.search, ::search, Modifier.fillMaxWidth())
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val list = matches
                when {
                    busy || applying -> Box(Modifier.fillMaxWidth().height(90.dp), contentAlignment = Alignment.Center) { Spinner(28.dp) }
                    problem != null -> Text(problem!!, color = Jb.textDim, fontSize = 14.sp)
                    list != null && list.isEmpty() -> Text("Nothing found. Try the name alone, or its TMDb number.", color = Jb.textDim, fontSize = 14.sp)
                    list != null -> list.forEach { m ->
                        MatchRow(m) {
                            applying = true; problem = null
                            scope.launch {
                                val ok = runCatching { identify.apply(item, m) }.isSuccess
                                val fresh = if (ok) api.item(item.id) else null
                                applying = false
                                if (fresh != null) onDone(fresh) else problem = "The server didn't take that one."
                            }
                        }
                    }
                }
            }
        }
}

@Composable
private fun MatchRow(m: Identify.Match, onPick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.04f))
            .clickableQuiet(onPick).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(52.dp).height(78.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.06f))) {
            m.picture?.let { AsyncImage(it, null, Modifier.fillMaxWidth().height(78.dp), contentScale = ContentScale.Crop) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(listOfNotNull(m.name, m.year).joinToString("  ·  "), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (m.source.isNotEmpty()) Text(m.source, fontSize = 12.sp, color = Jb.textFaint)
            m.overview?.let { Text(it, fontSize = 13.sp, color = Jb.textDim, lineHeight = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** The poster, or the backdrop (the wide picture behind the film's page and on Home): [type] is [Identify.POSTER] or [Identify.BACKDROP]. */
@Composable
private fun PictureTab(api: Jellyfin, item: Item, type: String, onDone: (Item) -> Unit) {
    val wide = type == Identify.BACKDROP
    val what = if (wide) "backdrop" else "poster"
    val identify = remember { Identify(api) }
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    var pictures by remember { mutableStateOf<List<Identify.Picture>?>(null) }
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableStateOf<String?>(null) }
    var round by remember { mutableStateOf(0) }
    LaunchedEffect(type) { pictures = runCatching { identify.pictures(item, type) }.getOrDefault(emptyList()) }
    LaunchedEffect(type, round) { now = identify.currentSize(item, type) }

    fun set(work: suspend () -> Unit) {
        if (busy) return
        busy = true; problem = null
        scope.launch {
            val ok = runCatching { work() }.isSuccess
            val fresh = if (ok) api.item(item.id) else null
            busy = false
            round++
            if (fresh != null) onDone(fresh) else problem = "The server didn't take that picture."
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (wide) "The wide picture behind the film's page and on Home. Use your own (a sharp one is at least 1920 wide), or choose " +
            "one the online databases have, sharpest first." else "Use your own poster, or choose one the online databases have.",
            fontSize = 14.sp, color = Jb.textDim, lineHeight = 20.sp)
        now?.let { Text("Now: $it", fontSize = 12.5.sp, color = Jb.textFaint) }
        if (platform.canPickPicture) GlassButton("Choose a file from this computer", JbIcons.folder, {
            scope.launch { platform.pickPicture()?.let { (bytes, mime) -> set { identify.uploadPicture(item, bytes, mime, type) } } }
        }, Modifier.fillMaxWidth())
        RailField(link, { link = it }, "…or paste a picture link (https://…)", onDone = { if (link.startsWith("http")) set { identify.usePicture(item, link.trim(), type) } })
        GlassButton("Use this link", JbIcons.download, { if (link.startsWith("http")) set { identify.usePicture(item, link.trim(), type) } }, Modifier.fillMaxWidth())
        problem?.let { Text(it, color = Jb.textDim, fontSize = 14.sp) }
        when {
            busy -> Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { Spinner(28.dp) }
            pictures == null -> Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { Spinner(28.dp) }
            pictures!!.isEmpty() -> Text("The databases have no other ${what}s for this one.", color = Jb.textDim, fontSize = 14.sp)
            else -> { val scroll = rememberScrollState(); Row(Modifier.wheelScroll(scroll).horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pictures!!.forEach { p ->
                    val w = if (wide) 178.dp else 100.dp
                    Column(Modifier.width(w).clickableQuiet { set { identify.usePicture(item, p.url, type) } }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        AsyncImage(p.thumb, null, Modifier.width(w).height(if (wide) 100.dp else 150.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.06f)),
                            contentScale = ContentScale.Crop)
                        Text(listOfNotNull(p.size.takeIf { wide && it.isNotEmpty() }, p.language?.uppercase(), p.provider.takeIf { it.isNotEmpty() }).joinToString("  ·  "),
                            fontSize = 11.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            } }
        }
    }
}

/** A row that scrolls sideways with the mouse wheel and by dragging it with the mouse, as a PC has no sideways wheel or touch. */
internal fun Modifier.wheelScroll(state: androidx.compose.foundation.ScrollState): Modifier = composed {
    val scope = rememberCoroutineScope()
    pointerInput(state) {
        awaitPointerEventScope {
            var dragging = false
            var pressedAt = 0f
            while (true) {
                val e = awaitPointerEvent()
                val c = e.changes.first()
                when {
                    e.type == androidx.compose.ui.input.pointer.PointerEventType.Scroll -> {
                        val d = c.scrollDelta
                        val by = if (d.x != 0f) d.x else d.y
                        // sideways only while there's room to go that way, so the sheet can still scroll up and down at the ends
                        if (by > 0 && state.value < state.maxValue || by < 0 && state.value > 0) {
                            scope.launch { state.scrollBy(by * 80f) }
                            e.changes.forEach { it.consume() }
                        }
                    }
                    // a mouse press held and moved drags the row; touch already scrolls it
                    c.type == androidx.compose.ui.input.pointer.PointerType.Mouse && c.pressed -> {
                        if (!c.previousPressed) { pressedAt = c.position.x; dragging = false }
                        else {
                            if (!dragging && kotlin.math.abs(c.position.x - pressedAt) > 8f) dragging = true
                            if (dragging) { scope.launch { state.scrollBy(pressedAt.let { c.previousPosition.x - c.position.x }) }; c.consume() }
                        }
                    }
                    !c.pressed -> dragging = false
                }
            }
        }
    }
}

@Composable
private fun DetailsTab(api: Jellyfin, item: Item, onDone: (Item) -> Unit) {
    val identify = remember { Identify(api) }
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(item.name) }
    var story by remember { mutableStateOf(item.overview ?: "") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Change the title or story. A refresh from the databases won't undo it.",
            fontSize = 14.sp, color = Jb.textDim, lineHeight = 20.sp)
        RailField(name, { name = it }, "Title")
        BasicTextField(story, { story = it }, textStyle = TextStyle(fontFamily = Jb.font, color = Jb.text, fontSize = 15.sp, lineHeight = 21.sp),
            cursorBrush = SolidColor(Jb.accent),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth().height(150.dp).background(Color.White.copy(alpha = 0.03f), RoundedCornerShape(12.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp)).padding(14.dp)) {
                    if (story.isEmpty()) Text("Story", color = Jb.textFaint, fontSize = 15.sp)
                    inner()
                }
            })
        problem?.let { Text(it, color = Jb.textDim, fontSize = 14.sp) }
        GradientButton("Save", {
            if (!busy && name.isNotBlank()) {
                busy = true; problem = null
                scope.launch {
                    val ok = runCatching { identify.saveDetails(item, name.trim(), story.trim()) }.isSuccess
                    val fresh = if (ok) api.item(item.id) else null
                    busy = false
                    if (fresh != null) onDone(fresh) else problem = "The server didn't take that."
                }
            }
        }, Modifier.fillMaxWidth(), busy = busy)
    }
}

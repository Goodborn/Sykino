// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.ArrClient
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Service
import app.sykino.client.data.SourceKind
import app.sykino.client.data.automationKeys
import app.sykino.client.data.objects
import app.sykino.client.data.reachFrom
import app.sykino.client.keepsFocus
import app.sykino.client.swallowsTaps
import kotlinx.coroutines.launch
import app.sykino.json.JSONObject

/** Free and legal (public-domain and openly licensed films), by its name in Prowlarr's catalogue: offered before anything is typed. */
private val FREE = listOf("Internet Archive")

/**
 * "Add a source", over the whole of Server admin: a free and legal one from Prowlarr's own catalogue ([FREE], when
 * it knows it), or a search through all of it for the site the person uses; then just the fields that source asks for, tried by Prowlarr
 * before it's added. [edit]: a source already in (its Prowlarr id) to change, switch off or remove instead.
 * [onClose] says whether anything changed.
 */
@Composable
internal fun AddSource(api: Jellyfin, tell: (String, Boolean) -> Unit, edit: Int? = null, onClose: (Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    var prowlarr by remember { mutableStateOf<ArrClient?>(null) }
    var all by remember { mutableStateOf<List<SourceKind>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<SourceKind?>(null) }
    var added by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(Unit) {
        val link = runCatching { api.automationKeys() }.getOrNull()?.get(Service.Prowlarr)?.reachFrom(api.session.serverUrl)
        if (link == null) { problem = "Prowlarr isn't connected."; return@LaunchedEffect }
        val p = ArrClient(link)
        prowlarr = p
        if (edit != null) { picked = runCatching { p.source(edit) }.onFailure { problem = it.message }.getOrNull(); return@LaunchedEffect }
        all = runCatching { p.catalogue() }.onFailure { problem = it.message }.getOrNull()
        added = runCatching { p.indexers().map { it.name.lowercase() }.toSet() }.getOrDefault(emptySet())
    }
    BackHandler { if (picked != null && edit == null) picked = null else onClose(false) }
    val appear by rememberAppear()
    Box(Modifier.fillMaxWidth().fillMaxHeight().background(Color.Black.copy(alpha = 0.6f * appear)).clickableQuiet { onClose(false) },
        contentAlignment = Alignment.Center) {
        Column(Modifier.padding(20.dp).widthIn(max = 600.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Jb.surface)
            .swallowsTaps().keepsFocus().verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val p = picked
            if (edit != null) {
                if (p == null) {
                    problem?.let { Text(it, fontSize = 13.sp, color = bad); GlassButton("Close", null, { onClose(false) }) } ?: Spinner(24.dp)
                } else EditSource(p, onClose = { onClose(false) }, onRemove = {
                    val c = prowlarr ?: return@EditSource "Prowlarr isn't connected."
                    runCatching { c.removeSource(edit) }.exceptionOrNull()?.let { return@EditSource it.message ?: "Prowlarr didn't remove it." }
                    tell("${p.name} removed. Radarr and Sonarr stop using it within a minute.", false)
                    onClose(true)
                    null
                }) { values, on ->
                    val c = prowlarr ?: return@EditSource "Prowlarr isn't connected."
                    c.saveSource(p, values, on)?.also { return@EditSource it }
                    if (on) app.sykino.client.data.SourceChecks.check(c, edit)
                    tell(if (on) "${p.name} saved. Sykino is trying it now; the list shows how it went." else "${p.name} saved.", false)
                    onClose(true)
                    null
                }
            } else if (p == null) {
                Text("Add a source", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("A source is a website that lists films and shows to download. When someone asks for a film, Sykino looks " +
                    "there for it. Type the name of one you use, or start with a free one. Only download what you have the right to.",
                    fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp)
                JbField(query, { query = it }, "Search ${all?.size ?: ""} sources", Modifier.fillMaxWidth())
                problem?.let { Text(it, fontSize = 13.sp, color = bad) }
                val list = all
                if (list == null && problem == null) Spinner(24.dp)
                else if (list != null) {
                    val typed = query.isNotBlank()
                    val shown = if (typed) list.filter { it.name.contains(query.trim(), true) }.take(30)
                        else FREE.mapNotNull { n -> list.firstOrNull { it.name.equals(n, true) } }
                    if (!typed && shown.isNotEmpty()) Eyebrow("Free and legal")
                    if (shown.isEmpty()) Text(if (typed) "None with that name." else "Type its name.", fontSize = 13.sp, color = Jb.textFaint)
                    else GroupCard {
                        shown.forEachIndexed { i, k ->
                            if (i > 0) RowLine()
                            val have = k.name.lowercase() in added
                            Hit({ if (!have) picked = k }, RoundedCornerShape(0.dp), Modifier.fillMaxWidth()) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(k.name, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                        Text(k.description, fontSize = 12.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (have) StatusChip("Added", Color(0xFF8FD2B0))
                                    else StatusChip(when (k.privacy) { "public" -> "Open"; else -> "Needs an account" } + " · " + k.protocol.replaceFirstChar { it.uppercase() },
                                        if (k.privacy == "public") Color(0xFF8FB5E6) else Color(0xFFE8C27E))
                                }
                            }
                        }
                    }
                }
                GlassButton("Close", null, { onClose(false) })
            } else SourceForm(p, onBack = { picked = null }) { values ->
                val c = prowlarr ?: return@SourceForm "Prowlarr isn't connected."
                val (id, refused) = c.addSource(p, values)
                if (refused != null) return@SourceForm refused
                if (id != null) app.sykino.client.data.SourceChecks.check(c, id)
                tell("${p.name} added. Sykino is trying it now; the list shows how it went.", false)
                onClose(true)
                null
            }
        }
    }
}

/** A source already in: its fields as they're set, On, Save (tried by Prowlarr afterwards) and Remove (asked first). */
@Composable
private fun EditSource(kind: SourceKind, onClose: () -> Unit, onRemove: suspend () -> String?, onSave: suspend (Map<String, Any?>, Boolean) -> String?) {
    val scope = rememberCoroutineScope()
    val values = rememberValues(kind)
    var on by remember(kind) { mutableStateOf(kind.schema.optBoolean("enable", true)) }
    var busy by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun run(work: suspend () -> String?) {
        if (busy) return
        busy = true
        scope.launch { problem = runCatching { work() }.getOrElse { it.message }; busy = false }
    }
    Text(kind.name, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("Where Radarr and Sonarr look for films and shows. Off: kept, but not searched.", fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp)
    ToggleRow("On", on) { on = it }
    // (what was typed for it, a name or a password, stays in sight; the site's own choices are folded away)
    val (asked, rest) = remember(kind) { kind.fields.partition { mustFill(it) || it.optString("type") == "password" || it.optString("name").contains("user", true) } }
    Fields(asked, values)
    MoreFields(rest, values)
    problem?.let { Text(it, fontSize = 13.sp, color = bad) }
    if (sure) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Remove ${kind.name}? Searches stop looking there. You can add it again any time.", fontSize = 13.5.sp, color = Jb.text, lineHeight = 19.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton("Keep it", null, { sure = false })
            GradientButton(if (busy) "Removing…" else "Remove", { run(onRemove) }, busy = busy)
        }
    } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
        GlassButton("Remove", JbIcons.trash, { sure = true }, tint = bad)
        Box(Modifier.weight(1f))
        GlassButton("Close", null, onClose)
        GradientButton(if (busy) "Saving…" else "Save", { run { onSave(values.toMap(), on) } }, busy = busy)
    }
}

/** What [kind]'s fields hold: its own values, or the first choice of a list with none. */
@Composable
private fun rememberValues(kind: SourceKind) = remember(kind) {
        mutableStateMapOf<String, Any?>().apply {
            for (f in kind.fields) {
                val name = f.optString("name")
                val options = f.optJSONArray("selectOptions").objects()
                put(name, if (f.isNull("value") && f.optString("type") == "select") options.firstOrNull()?.opt("value") else f.opt("value")?.takeIf { it != JSONObject.NULL })
            }
        }
    }

/** The fields [kind] asks for (its own labels), filled in with its defaults, and "Add". */
@Composable
private fun SourceForm(kind: SourceKind, onBack: () -> Unit, onAdd: suspend (Map<String, Any?>) -> String?) {
    val scope = rememberCoroutineScope()
    val values = rememberValues(kind)
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    Text(kind.name, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    if (kind.description.isNotBlank()) Text(kind.description, fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp)
    val (asked, rest) = remember(kind) { kind.fields.partition(::mustFill) }
    Fields(asked, values)
    if (asked.isEmpty()) Text("Nothing to fill in here: just press Add.", fontSize = 14.sp)
    MoreFields(rest, values)
    problem?.let { Text(it, fontSize = 13.sp, color = bad) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
        GlassButton("Back", JbIcons.back, onBack)
        GradientButton(if (busy) "Adding…" else "Add", {
            if (busy) return@GradientButton
            busy = true
            scope.launch { problem = runCatching { onAdd(values.toMap()) }.getOrElse { it.message }; busy = false }
        }, busy = busy)
    }
}

/** Whether a source can't work until someone fills [f] in (a user name, a key): a line to type in that comes empty. */
private fun mustFill(f: JSONObject) = f.optString("type") !in setOf("checkbox", "select") && (f.isNull("value") || f.optString("value").isBlank())

/** The fields that are fine as they come (how the site sorts, say), behind "More options". */
@Composable
private fun MoreFields(fields: List<JSONObject>, values: MutableMap<String, Any?>) {
    // (a list with one choice shows nothing, so it's no reason for the button)
    if (fields.none { it.optString("type") != "select" || it.optJSONArray("selectOptions").objects().size > 1 }) return
    var open by remember(fields) { mutableStateOf(false) }
    GlassButton(if (open) "Fewer options" else "More options", null, { open = !open }, small = true)
    if (open) Fields(fields, values)
}

/** [fields], each as its own kind of control, writing into [values]. */
@Composable
private fun Fields(fields: List<JSONObject>, values: MutableMap<String, Any?>) {
    for (f in fields) {
        val name = f.optString("name")
        val label = f.optString("label").ifBlank { name }
        when (f.optString("type")) {
            "checkbox" -> ToggleRow(label, values[name] == true) { values[name] = it }
            "select" -> {
                val options = f.optJSONArray("selectOptions").objects()
                if (options.size > 1) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Eyebrow(label)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        options.forEach { o -> RailPill(o.optString("name"), values[name]?.toString() == o.opt("value")?.toString()) { values[name] = o.opt("value") } }
                    }
                }
            }
            else -> JbField(values[name]?.toString().orEmpty(), { values[name] = it }, label, Modifier.fillMaxWidth(), password = f.optString("type") == "password")
        }
    }
}

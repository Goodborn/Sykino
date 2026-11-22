// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.ServiceLink
import app.sykino.client.data.SubtitleLanguages
import kotlinx.coroutines.launch

/**
 * The subtitle languages, first one first: the picked ones as pills (tap one to take it off), then every other
 * language to add, with a field to find one by name.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubtitlePicker(picked: List<String>, onChange: (List<String>) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    var find by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            picked.forEach { code ->
                // the last one stays: Bazarr needs a language to look for
                RailPill(SubtitleLanguages.name(code), true, icon = if (picked.size > 1) JbIcons.close else null) {
                    if (picked.size > 1) onChange(picked - code)
                }
            }
            RailPill(if (adding) "Done" else "Add a language", false, icon = if (adding) null else JbIcons.plus) { adding = !adding; find = "" }
        }
        if (adding) {
            JbField(find, { find = it }, "Find a language", Modifier.fillMaxWidth())
            val q = find.trim()
            val rest = SubtitleLanguages.all(picked).filter { it !in picked && (q.isEmpty() || SubtitleLanguages.name(it).contains(q, ignoreCase = true)) }
            if (rest.isEmpty()) Text("No language by that name", fontSize = 13.sp, color = Jb.textFaint)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                rest.forEach { code -> RailPill(SubtitleLanguages.name(code), false) { onChange(picked + code); find = "" } }
            }
        }
    }
}

/** Set-up's own question: which languages Bazarr fetches subtitles in (this device's and English until changed). */
@Composable
internal fun SubtitleQuestion(picked: List<String>, onChange: (List<String>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Subtitles", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text("Fetched by themselves for every film and show, in these languages, the first one first. You can change them later in Server admin.",
            fontSize = 13.5.sp, color = Jb.textDim, lineHeight = 19.sp)
        SubtitlePicker(picked, onChange)
    }
}

/**
 * Server admin's subtitle languages, under Download quality: what Bazarr fetches now, and Change to pick others
 * without opening Bazarr. Saved straight into Bazarr, for every film and show on the server.
 */
@Composable
internal fun SubtitlesCard(link: ServiceLink, tell: (String, Boolean) -> Unit) {
    val scope = rememberActionScope()
    var now by remember(link) { mutableStateOf<List<String>?>(null) }
    var looked by remember(link) { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(emptyList<String>()) }
    var busy by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(link) { now = SubtitleLanguages.read(link); looked = true }
    // Bazarr couldn't be asked: its own trouble shows on the Health tab
    if (looked && now == null) return
    GroupCard {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(JbIcons.subtitles, Jb.accent)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                val n = now
                Text(when { n == null -> "Subtitles"; n.isEmpty() -> "Subtitles: none yet"; else -> "Subtitles: ${SubtitleLanguages.words(n)}" },
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("Fetched by Bazarr for every film and show, the first language first", fontSize = 12.5.sp, color = Jb.textFaint)
            }
            Spacer(Modifier.width(10.dp))
            if (now != null) GlassButton(if (open) "Close" else "Change", if (open) JbIcons.close else JbIcons.gear, {
                if (!open) draft = now.orEmpty().ifEmpty { SubtitleLanguages.defaults() }
                open = !open
            }, small = true)
        }
        androidx.compose.animation.AnimatedVisibility(open, enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically()) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SubtitlePicker(draft) { draft = it }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton("Cancel", null, { open = false })
                    GradientButton(if (busy) "Saving…" else "Save", {
                        if (busy || draft.isEmpty()) return@GradientButton
                        if (draft == now) { open = false; return@GradientButton }
                        busy = true
                        scope.launch {
                            runCatching { SubtitleLanguages.save(link, draft) }
                                .onSuccess { now = draft; open = false; tell("Subtitles now in ${SubtitleLanguages.words(draft)}", false) }
                                .onFailure { tell("Couldn't change them: ${it.message}", true) }
                            busy = false
                        }
                    }, busy = busy)
                }
            }
        }
    }
}

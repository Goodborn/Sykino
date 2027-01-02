// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Board
import app.sykino.client.data.Copy
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A film's page opened to pick a copy at once (from Server admin's Requests): its TMDB id, once. */
internal object CopyPickerStart {
    var tmdbId: Int? = null
}

private val warm = Color(0xFFE6B36B)

/**
 * The owner picks a copy by hand: what every source has right now, good ones only (720p and up, never a cinema copy),
 * the automatic pick's choice first and marked Best pick. One tap downloads it, when it fits on the drive. Only when
 * there's no good copy at all are cinema copies offered, said plainly, and taken only after a second tap; a proper
 * copy replaces one by itself when it turns up. A show picks its season first (whole seasons only). With [instead], the
 * other copies of what that download is fetching (an episode, too), and the one taken replaces it.
 */
@Composable
internal fun CopyPicker(board: Board, tmdbId: Int, tv: Boolean, seasons: List<Int>, compact: Boolean, onDismiss: () -> Unit,
                        instead: app.sykino.client.data.Fetching? = null, onTaken: () -> Unit) {
    val inbox = app.sykino.client.LocalPlatform.current.prefs("inbox")
    val session = LocalApi.current?.session
    val scope = rememberCoroutineScope()
    var season by remember { mutableStateOf(seasons.firstOrNull() ?: 1) }
    var copies by remember { mutableStateOf<List<Copy>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf<String?>(null) }
    var armed by remember { mutableStateOf<String?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(season, tries) {
        copies = null; problem = null; armed = null
        runCatching { if (instead != null) board.otherCopies(instead) else board.copies(tmdbId, tv, if (tv) season else null) }
            .onSuccess { copies = it }
            .onFailure { problem = it.message?.takeIf { m -> m.endsWith(".") } ?: "Couldn't ask the sources right now. Try again in a moment." }
    }
    fun take(c: Copy) {
        if (busy != null || said != null) return
        // a cinema copy: a second tap, after the warning has been seen
        if (c.cinema && armed != c.guid) { armed = c.guid; return }
        busy = c.guid
        scope.launch {
            val p = board.take(c, tv, tmdbId, instead)
            busy = null
            if (p != null) { problem = p; return@launch }
            if (!tv && session != null) app.sykino.client.data.QualityChoice.chosen(inbox, app.sykino.client.data.Inbox.owner(session.serverId, session.userId), tmdbId)
            said = if (c.cinema) "Getting it now. A proper copy replaces it by itself when one turns up." else "Downloading now. It shows up by itself when it's here."
            delay(1800)
            onTaken()
        }
    }
    AboutPanel(compact, onDismiss = onDismiss, title = "Choose a copy") {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (tv && seasons.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                seasons.forEach { n -> RailPill("Season $n", n == season) { if (busy == null) season = n } }
            }
            said?.let { Text(it, fontSize = 15.sp, lineHeight = 21.sp, color = Jb.text); return@Column }
            problem?.let {
                Text(it, fontSize = 14.sp, lineHeight = 20.sp, color = Jb.textDim)
                JbButton("Try again", { problem = null; tries++ }, primary = true)
                return@Column
            }
            val all = copies
            if (all == null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Spinner(24.dp)
                    Text("Asking every source. This can take a minute.", fontSize = 14.sp, color = Jb.textDim)
                }
                return@Column
            }
            val good = all.filter { !it.cinema }.take(10)
            val cinema = all.filter { it.cinema }.take(3)
            when {
                good.isNotEmpty() -> {
                    Text(if (good[0].best) "Good quality only, never blurry cinema copies. The first one is what Sykino would pick."
                        else "None of these is your usual quality and size, so the choice is yours.", fontSize = 13.sp, lineHeight = 19.sp, color = Jb.textDim)
                    good.forEachIndexed { i, c -> CopyRow(c, best = i == 0 && c.best, busy = busy == c.guid, armed = false) { take(c) } }
                }
                cinema.isNotEmpty() -> {
                    Column(Modifier.fillMaxWidth().background(warm.copy(alpha = 0.1f), RoundedCornerShape(12.dp)).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Only cinema copies so far", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = warm)
                        Text("These were filmed in a cinema with a camera: blurry picture and poor sound. If you take one, a proper copy replaces it by itself when one turns up.",
                            fontSize = 13.sp, lineHeight = 19.sp, color = Jb.textDim)
                    }
                    cinema.forEach { c -> CopyRow(c, best = false, busy = busy == c.guid, armed = armed == c.guid) { take(c) } }
                }
                instead != null -> Text("No other copy anyone is sharing right now. This one keeps going.", fontSize = 14.sp, lineHeight = 20.sp, color = Jb.textDim)
                else -> Text("No copy anywhere yet. Sykino keeps checking every day, and it comes by itself.", fontSize = 14.sp, lineHeight = 20.sp, color = Jb.textDim)
            }
        }
    }
}

/** One copy: "1080p" big, its size and how many share it, a Best pick or Smaller file tag, and why it was skipped. */
@Composable
private fun CopyRow(c: Copy, best: Boolean, busy: Boolean, armed: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Hit(onClick, shape, Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.05f), shape)
        .border(1.dp, if (best) Jb.accent.copy(alpha = 0.6f) else if (armed) warm else Color.White.copy(alpha = 0.08f), shape)) { lit ->
        if (lit) Box(Modifier.matchParentSize().background(Color.White.copy(alpha = 0.06f)))
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (c.cinema) "Cinema copy" else c.quality, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = if (c.cinema) warm else Jb.text)
                    if (best) StatusChip("Best pick", Jb.accent)
                    else if (c.smaller && !c.cinema) StatusChip("Smaller file", Color(0xFF8FD2B0))
                }
                val facts = listOfNotNull(c.size.takeIf { it > 0 }?.let(::formatBytes),
                    if (c.torrent) (if (c.seeders == 1) "1 sharing" else "${c.seeders} sharing") else null).joinToString(" · ")
                if (facts.isNotEmpty()) Text(facts, fontSize = 13.sp, color = Jb.textDim)
                c.reason?.let { Text(it, fontSize = 12.sp, color = Jb.textFaint) }
            }
            if (busy) Spinner(22.dp)
            else Text(if (armed) "Tap again to get it" else "Get", fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                color = if (armed) warm else Jb.accent)
        }
    }
}

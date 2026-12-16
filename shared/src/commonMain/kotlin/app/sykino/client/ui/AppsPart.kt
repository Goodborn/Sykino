// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.fmt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Admin
import app.sykino.client.data.AutomationKeys
import app.sykino.client.data.Board
import app.sykino.client.data.Fetching
import app.sykino.client.data.FilmRequest
import app.sykino.client.data.Findable
import app.sykino.client.data.Indexer
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Service
import app.sykino.client.data.ServiceHealth
import app.sykino.client.data.TransferState
import app.sykino.client.data.automationKeys
import app.sykino.client.data.reachFrom
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch

/**
 * Server admin → Apps: every app behind the server at a glance, live (Jellyfin itself first). Each has a tile with
 * its light and how it's doing, where it answers, its version and, where Sykino can drive Docker, start/stop buttons;
 * tapping a tile opens it up with what it's busy with. [watching]: who's watching what, as Server admin already knows
 * it; [failed]: Jellyfin didn't answer.
 */
@Composable
internal fun AppsPart(api: Jellyfin, watching: List<Admin.Watching>?, failed: Boolean) {
    var keys by remember { mutableStateOf<AutomationKeys?>(null) }
    // where each app is reached from this device, worked out again every couple of minutes, when an app stops answering
    // and when Sykino comes back to the front: the device may have changed network meanwhile (home Wi-Fi, Tailscale, a
    // VPN back after sleep), and the addresses from before then kept every app "not answering" until a restart
    var recheck by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val pageTopKeys = LocalPageTop.current
    LaunchedEffect(recheck) {
        val fresh = runCatching { api.automationKeys()?.reachFrom(api.session.serverUrl) }.getOrNull()
        if (fresh != null) { if (fresh.links != keys?.links) keys = fresh } else if (keys == null) keys = AutomationKeys()
    }
    LaunchedEffect(Unit) {
        while (true) {
            // every 2 minutes, or as soon as Sykino comes back to the front after being away
            withTimeoutOrNull(120_000) {
                snapshotFlow { app.sykino.client.AppVisibility.visible }.first { !it }
                snapshotFlow { app.sykino.client.AppVisibility.visible }.first { it }
            }
            app.sykino.client.AppVisibility.awaitShown(pageTopKeys)
            recheck++
        }
    }
    val board = remember(keys) { keys?.takeIf { !it.empty }?.let { Board(it) } }
    var health by remember { mutableStateOf<List<ServiceHealth>?>(null) }
    var downloads by remember { mutableStateOf<List<Fetching>>(emptyList()) }
    var pending by remember { mutableStateOf<List<FilmRequest>>(emptyList()) }
    var sources by remember { mutableStateOf<List<Indexer>?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    val pageTop = LocalPageTop.current
    // looked at again at once after an app is started, stopped or restarted here
    var powered by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(board, powered) {
        val b = board ?: return@LaunchedEffect
        if (powered > 0) delay(4_000)
        while (true) {
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            health = runCatching { b.health() }.getOrDefault(health)
            // an app not answering: maybe its address from here changed, so it's worked out again
            if (health?.any { !it.ok && !it.onlyOnServer } == true) recheck++
            sources = runCatching { b.indexers() }.getOrNull() ?: sources
            delay(30_000)
        }
    }
    LaunchedEffect(board) {
        val b = board ?: return@LaunchedEffect
        while (true) {
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            downloads = runCatching { b.downloads() }.getOrDefault(downloads)
            delay(4_000)
        }
    }
    LaunchedEffect(board) {
        val s = board?.seerr ?: return@LaunchedEffect
        val known = mutableMapOf<String, Findable>()
        while (true) {
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            pending = runCatching { s.named(s.requests("pending"), known, api.onServer) }.getOrDefault(pending)
            delay(30_000)
        }
    }
    val k = keys
    if (k == null) { Waiting(); return }

    val films = watching.orEmpty().filter { it.film != null }
    val desks = remember(k, health, downloads, pending, sources, watching, failed) {
        buildList {
            add(jellyfinDesk(films, failed, watching == null))
            k.links.sortedBy { it.service.step }.forEach { l ->
                add(appDesk(l, health?.firstOrNull { it.link.service == l.service }, health != null, downloads, pending, sources))
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (k.empty) Text("Only Jellyfin works here so far. Connect your apps on Automation and each gets a tile.", fontSize = 13.sp, color = Jb.textFaint)
        StaffGrid(desks, selected, health, sources, downloads, shortAddress(api.session.serverUrl), onPowered = { powered++ }) { key, focused ->
            selected = if (focused) key else if (selected == key) null else key
        }
    }
}

/** The app behind a desk's tile: how it's doing, in one word for its light. */
private enum class AppState { Unknown, Idle, Working, Warning, Updating, Down, Away }

/**
 * One app's tile (null [tag]: Jellyfin itself). [rows]: what it's busy with (a title, how far along), [busy]: how
 * much it has on, [status]: in a few words; [tag]: the app as Sykino knows it (where it answers here).
 */
private class DeskInfo(
    val key: String, val label: String, val mood: AppState, val status: String,
    val rows: List<Pair<String, Float?>> = emptyList(), val busy: Int = 0, val warn: String? = null, val tag: Any? = null,
)

/** Every app at a glance, in a grid: how it's doing, where it answers, its version; [onPick] opens one up. */
@Composable
private fun StaffGrid(desks: List<DeskInfo>, selected: String?, health: List<ServiceHealth>?, sources: List<Indexer>?, downloads: List<Fetching>, jellyfinAddress: String,
                       onPowered: () -> Unit = {}, onPick: (key: String, focused: Boolean) -> Unit) {
    val tv = LocalIsTv.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = when { maxWidth < 560.dp -> 1; maxWidth < 900.dp -> 2; else -> 3 }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            desks.chunked(cols).forEach { row ->
                Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { d ->
                        StaffTile(d, d.key == selected, health, sources, downloadsOf(d, downloads), if (d.svc == null) jellyfinAddress else null,
                            Modifier.weight(1f).fillMaxHeight(), onFocus = if (tv) ({ onPick(d.key, true) }) else null, onPowered = onPowered) { onPick(d.key, false) }
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private val ACTIVE = setOf(TransferState.Downloading, TransferState.Checking, TransferState.Waiting, TransferState.Stuck)

private fun moodColour(m: AppState) = when (m) { AppState.Working, AppState.Idle -> good; AppState.Warning, AppState.Updating -> warn; AppState.Down -> bad; else -> Jb.textFaint }

private fun speedWords(b: Long) = when {
    b <= 0 -> null
    b > 1_000_000 -> "%.1f MB/s".fmt(b / 1e6)
    else -> "${b / 1000} kB/s"
}

private fun jellyfinDesk(films: List<Admin.Watching>, failed: Boolean, loading: Boolean): DeskInfo {
    val mood = when { failed -> AppState.Down; loading -> AppState.Unknown; films.isNotEmpty() -> AppState.Working; else -> AppState.Idle }
    val status = when {
        failed -> Words.tr("Not answering")
        films.isEmpty() -> Words.tr("Nobody's watching")
        films.size == 1 -> "${films[0].user} · ${films[0].film}"
        else -> "${films.size} " + Words.tr("films playing")
    }
    return DeskInfo("jellyfin", "Sykino", mood, status, rows = films.take(3).map { (it.film ?: "") to it.progress }, busy = films.size)
}

private fun appDesk(l: app.sykino.client.data.ServiceLink, h: ServiceHealth?, checked: Boolean, downloads: List<Fetching>, pending: List<FilmRequest>, sources: List<Indexer>?): DeskInfo {
    val s = l.service
    val mine = when {
        s == Service.Radarr || s == Service.Sonarr -> downloads.filter { it.queue?.service == s }
        s.downloads -> downloads.filter { it.transfer?.service == s }
        else -> emptyList()
    }
    val active = mine.filter { it.state in ACTIVE }
    val anythingMoving = downloads.any { it.state in ACTIVE }
    // Radarr and Sonarr are busy while they move what came in to the library; the download program while it downloads;
    val moved = mine.filter { it.state == TransferState.Done }
    val busy = when (s) {
        Service.Seerr -> pending.size
        Service.Radarr, Service.Sonarr -> moved.size
        Service.Prowlarr -> 0
        Service.Bazarr -> downloads.count { it.state == TransferState.Done }
        Service.Vpn, Service.FlareSolverr -> 1
        else -> if (s.downloads) active.count { it.state == TransferState.Downloading || it.state == TransferState.Checking } else 0
    }
    val warn = h?.notes?.filter { it.level.equals("warning", true) || it.level.equals("error", true) }
        ?.firstNotNullOfOrNull { plainNote(it.message, sources) }
    val mood = when {
        h == null -> if (checked) AppState.Down else AppState.Unknown
        h.onlyOnServer -> AppState.Away
        !h.ok -> AppState.Down
        h.updating -> AppState.Updating
        busy > 0 -> AppState.Working
        warn != null -> AppState.Warning
        else -> AppState.Idle
    }
    val speed = speedWords(active.sumOf { it.speed })
    val status = when (mood) {
        AppState.Unknown -> Words.tr("Checking…")
        AppState.Away -> Words.tr("Checked on the server")
        AppState.Down -> Words.tr("Not answering")
        AppState.Updating -> Words.tr("Updating")
        AppState.Warning -> warn ?: Words.tr("Needs a look")
        AppState.Idle -> Words.tr("All quiet")
        AppState.Working -> when (s) {
            Service.Seerr -> if (busy == 1) Words.tr("1 waiting for a yes") else "$busy " + Words.tr("waiting for a yes")
            Service.Radarr, Service.Sonarr -> if (busy == 1) Words.tr("Moving") + " ${moved[0].title} " + Words.tr("to the library") else Words.tr("Moving") + " $busy " + Words.tr("to the library")
            Service.Prowlarr -> sources?.count { it.enabled }?.let { "$it " + Words.tr("sources ready") } ?: Words.tr("Ready")
            Service.Bazarr -> Words.tr("Adding subtitles")
            Service.Vpn -> Words.tr("Keeping downloads private")
            Service.FlareSolverr -> Words.tr("On the door")
            else -> listOfNotNull("$busy " + Words.tr("downloading"), speed).joinToString(" · ")
        }
    }
    val rows = when (s) {
        Service.Seerr -> pending.take(3).map { it.title.ifBlank { "…" } to null }
        Service.Radarr, Service.Sonarr -> moved.take(3).map { it.title to null }
        else -> active.take(3).map { it.title to it.fraction }
    }
    return DeskInfo(s.name, s.label, mood, status, rows, busy, warn, l)
}

private fun moodWords(m: AppState) = when (m) {
    AppState.Working -> "Working"; AppState.Idle -> "On a break"; AppState.Warning -> "Needs a look"; AppState.Updating -> "Updating"
    AppState.Down -> "Not answering"; AppState.Away -> "On the server"; AppState.Unknown -> "Checking"
}

/**
 * One app in the grid: its light and name with how it's doing, what it's for, what it's busy with,
 * its warnings, where it answers (hidden until asked, with Copy, as on Automation's Health) and its version.
 */
@Composable
private fun StaffTile(d: DeskInfo, on: Boolean, health: List<ServiceHealth>?, sources: List<Indexer>?, dls: List<Fetching>, address: String?, modifier: Modifier,
                      onFocus: (() -> Unit)? = null, onPowered: () -> Unit = {}, onClick: () -> Unit) {
    val h = d.svc?.let { s -> health?.firstOrNull { it.link.service == s } }
    val shape = RoundedCornerShape(16.dp)
    val colour = moodColour(d.mood)
    Hit(onClick, shape, modifier.clip(shape).background(if (on) glass2 else panelFill)
        .border(1.dp, if (on) Jb.accent.copy(alpha = 0.6f) else hairline, shape), onFocus = onFocus) { lit ->
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(colour))
                Spacer(Modifier.width(9.dp))
                Text(d.label, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (on || lit) Jb.text else Jb.text.copy(alpha = 0.92f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                StatusChip(moodWords(d.mood), colour)
            }
            Text(d.svc?.does ?: "Plays your films and shows to every device", fontSize = 12.5.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (d.mood != AppState.Idle && d.status != moodWords(d.mood)) Text(d.status, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                color = if (d.mood == AppState.Working) Jb.textDim else colour, maxLines = 2, overflow = TextOverflow.Ellipsis)
            h?.problem?.takeIf { d.mood == AppState.Down }?.let { Text(it, fontSize = 12.sp, color = Jb.textFaint, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            (h?.notes?.mapNotNull { plainNote(it.message, sources) }?.distinct()?.takeIf { it.isNotEmpty() } ?: listOfNotNull(d.warn))
                .take(if (on) 4 else 1).forEach { Text("· $it", fontSize = 12.sp, color = warn, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            if (on && dls.isNotEmpty()) DownloadList(dls)
            else if (on) d.rows.forEach { (title, f) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontSize = 12.5.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    f?.let { Text("${(it * 100).toInt()}%", fontSize = 12.5.sp, color = Jb.textFaint, modifier = Modifier.padding(start = 8.dp)) }
                }
            }
            Spacer(Modifier.weight(1f))
            (d.tag as? app.sykino.client.data.ServiceLink)?.let { ServiceAddress(it); Power(it, d.mood, onPowered) }
            address?.let { Text(it, fontSize = 12.5.sp, color = Jb.textFaint, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1) }
            h?.version?.let { Text("Version $it", fontSize = 11.5.sp, color = Jb.textFaint) }
        }
    }
}

/** What a download program has going: everything still on its list (none for the other apps). */
private fun downloadsOf(d: DeskInfo, downloads: List<Fetching>): List<Fetching> {
    val s = d.svc?.takeIf { it.downloads } ?: return emptyList()
    return downloads.filter { it.transfer?.service == s && it.state in ACTIVE }
}

/**
 * A download program's list, short enough for many at once: one line each with its name, how far along and its
 * speed (or why it's not moving), a thin bar under it; the fastest first. Past [MAX_SHOWN] the rest are summed up.
 */
@Composable
private fun DownloadList(dls: List<Fetching>) {
    val moving = dls.filter { it.state == TransferState.Downloading || it.state == TransferState.Checking }
    val sorted = dls.sortedWith(compareByDescending<Fetching> { it in moving }.thenByDescending { it.speed }.thenByDescending { it.fraction })
    val shown = sorted.take(MAX_SHOWN)
    Column(Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.04f))
        .padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        shown.forEach { f ->
            val going = f in moving
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(listOfNotNull(f.title, f.detail?.takeIf { it.isNotBlank() }).joinToString(" · "), fontSize = 12.5.sp,
                        color = if (going) Jb.text else Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    val side = if (going) speedWords(f.speed) ?: Words.tr("Starting") else when (f.state) {
                        TransferState.Stuck -> Words.tr("Stuck"); TransferState.Waiting -> Words.tr("Waiting"); else -> Words.tr("Queued") }
                    Text("${(f.fraction * 100).toInt()}% · $side", fontSize = 11.5.sp, maxLines = 1, modifier = Modifier.padding(start = 10.dp),
                        color = when { f.state == TransferState.Stuck -> warn; going -> Jb.textDim; else -> Jb.textFaint })
                }
                Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.08f))) {
                    Box(Modifier.fillMaxWidth(f.fraction.coerceIn(0f, 1f)).height(3.dp).clip(CircleShape)
                        .background(when { f.state == TransferState.Stuck -> warn; going -> Jb.accent; else -> Jb.textFaint }))
                }
            }
        }
        if (sorted.size > shown.size) Text("+ ${sorted.size - shown.size} " + Words.tr("more, waiting or slower"), fontSize = 11.5.sp, color = Jb.textFaint)
    }
}

private const val MAX_SHOWN = 6

/**
 * Start, stop and restart an app, where Sykino can (the apps in Docker on this very computer, as on Automation's
 * Health tab); nothing shows where it can't. [onDone] looks at the apps again.
 */
@Composable
private fun Power(link: app.sykino.client.data.ServiceLink, mood: AppState, onDone: () -> Unit) {
    val installer = app.sykino.client.LocalPlatform.current.automationInstaller ?: return
    val can by androidx.compose.runtime.produceState(false, link.url) { value = runCatching { installer.canPower(link.service, link.url) }.getOrDefault(false) }
    if (!can) return
    var busy by remember { mutableStateOf<String?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    val scope = rememberActionScope()
    fun go(on: Boolean, again: Boolean, doing: String) {
        if (busy != null) return
        busy = doing; said = null
        scope.launch {
            val err = runCatching { installer.power(link.service, link.url, on, again) }.getOrElse { it.message ?: "It didn't work" }
            said = err ?: when { again -> "Restarted. It's back within a minute."; on -> "Started. It shows as working within a minute."; else -> "Stopped." }
            busy = null
            onDone()
        }
    }
    val running = mood != AppState.Down && mood != AppState.Unknown
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        if (running) {
            GlassButton(if (busy == "restart") "Restarting…" else "Restart", JbIcons.refresh, { go(true, true, "restart") }, small = true)
            GlassButton(if (busy == "stop") "Stopping…" else "Stop", JbIcons.stop, { go(false, false, "stop") }, small = true)
        } else GlassButton(if (busy == "start") "Starting…" else "Start", JbIcons.playLine, { go(true, false, "start") }, small = true)
    }
    said?.let { Text(it, fontSize = 12.sp, color = Jb.textFaint) }
}

/** The app behind a desk, as Sykino knows it (null: Jellyfin itself). */
private val DeskInfo.svc: Service? get() = (tag as? app.sykino.client.data.ServiceLink)?.service

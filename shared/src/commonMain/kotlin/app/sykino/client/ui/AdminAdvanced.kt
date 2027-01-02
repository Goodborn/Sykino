// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.Admin
import app.sykino.client.data.AutomationKeys
import app.sykino.client.data.Edition
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.QBittorrent
import app.sykino.client.data.Monitor
import app.sykino.client.data.Service
import app.sykino.client.data.automationKeys
import app.sykino.client.data.findMonitors
import app.sykino.client.data.monitorHosts
import app.sykino.client.data.reachFrom
import kotlinx.coroutines.launch

/**
 * "Advanced", shut until tapped: settings most people never need, at the bottom of a page or a set-up question.
 */
@Composable
internal fun AdvancedFold(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Hit({ open = !open }, RoundedCornerShape(50)) { _ ->
            Row(Modifier.padding(vertical = 6.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Advanced", fontSize = 13.5.sp, color = Jb.textDim, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(6.dp))
                Image(JbIcons.chevron, null, Modifier.size(14.dp).rotate(if (open) 270f else 90f), colorFilter = ColorFilter.tint(Jb.textFaint))
            }
        }
        AnimatedVisibility(open, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        }
    }
}

/** What "Hide unfinished downloads" does, said the same way at set-up and in the settings. */
internal const val UNFINISHED_ABOUT = "qBittorrent makes each file at its full size before the film arrives, so Jellyfin used to list films " +
    "that couldn't play yet. With this on, a file still downloading ends in .!qB, Jellyfin leaves it alone, and the film shows up " +
    "once it's whole."

/**
 * qBittorrent's "Append .!qB extension to incomplete files", for the qBittorrent the automation uses, wherever it runs:
 * the switch shows what qBittorrent says now and changes it there.
 */
@Composable
internal fun UnfinishedSwitch(keys: AutomationKeys) {
    val link = keys.downloader?.takeIf { it.service == Service.QBittorrent }
    val q = remember(link) { link?.let { QBittorrent(it) } }
    val scope = rememberActionScope()
    var on by remember(link) { mutableStateOf<Boolean?>(null) }
    var problem by remember(link) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(q, tries) {
        if (q == null) return@LaunchedEffect
        problem = null
        runCatching { q.unfinishedHidden() }.onSuccess { on = it }.onFailure { problem = "qBittorrent didn't answer: ${it.message ?: "no reply"}" }
    }
    GroupCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Hide films until they've downloaded", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (busy || (q != null && on == null && problem == null)) Spinner(18.dp)
            }
            Text(UNFINISHED_ABOUT, fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp)
            val now = on
            when {
                q == null -> Text(keys.downloader?.let { "Only qBittorrent can do this, and ${it.service.label} is the download program here." }
                    ?: "Connect qBittorrent first.", fontSize = 12.5.sp, color = Jb.textFaint, lineHeight = 18.sp)
                now != null -> ToggleRow("Hide unfinished downloads", now) { want ->
                    if (busy) return@ToggleRow
                    busy = true; problem = null
                    scope.launch {
                        runCatching { q.hideUnfinished(want) }
                            .onSuccess { kept -> if (kept) on = want else problem = "qBittorrent didn't keep the change." }
                            .onFailure { problem = "Couldn't change it: ${it.message ?: "qBittorrent didn't answer"}" }
                        busy = false
                    }
                }
            }
            problem?.let {
                Text(it, fontSize = 13.sp, color = bad, lineHeight = 18.sp)
                GlassButton("Try again", JbIcons.refresh, { tries++ }, small = true)
            }
        }
    }
}

/** Goodiecat and GoodieOffice, when the server has them: the address of each, to open it here or copy it for another device. */
@Composable
private fun MonitorAddresses(api: Jellyfin) {
    val platform = LocalPlatform.current
    val tv = LocalIsTv.current
    var found by remember { mutableStateOf<Map<Monitor, String>>(emptyMap()) }
    LaunchedEffect(platform.thisPc?.off) {
        val url = api.session.serverUrl
        // on the server's own PC, the ports they really have
        val pc = platform.thisPc?.takeIf { it.isHere(url) }
        val own = if (pc == null) emptyList() else runCatching { app.sykino.client.data.Discovery.homeAddresses().map { it.ip } }.getOrDefault(emptyList())
        // (Docker's own networks aren't an address to give to anyone)
        val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            api.session.addresses(api.session.serverId).filter { app.sykino.client.data.Discovery.whereIs(it) != "Docker" }
        }
        found = findMonitors(monitorHosts(url, saved, own), runCatching { pc?.ports() }.getOrNull().orEmpty())
    }
    if (found.isEmpty()) return
    Eyebrow("Dashboards", Modifier.padding(top = 6.dp))
    GroupCard {
        Monitor.entries.filter { it in found }.forEachIndexed { i, m ->
            val url = found.getValue(m)
            if (i > 0) RowLine()
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(m.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(m.about, fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp)
                val address = url.removePrefix("http://")
                // (a TV has no browser to open it in: there it's read off the screen)
                if (tv) Text(address, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Jb.accent)
                else Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                    var copied by remember { mutableStateOf(false) }
                    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1600); copied = false } }
                    GlassButton("Open $address", null, { platform.openUrl(url) }, small = true, tint = Jb.accent)
                    GlassButton(if (copied) "Copied" else "Copy", if (copied) JbIcons.check else JbIcons.copy, {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(url)); copied = true
                    }, small = true)
                }
            }
        }
    }
}

/** What each monitor is, in a line. */
internal val Monitor.about: String get() = if (this == Monitor.Goodiecat) "The dashboard that watches over your server" else "Your server's apps as people in a 3D office"

/**
 * Server admin → Advanced, last in the list: the settings most people never touch, out of the way of the everyday pages.
 */
@Composable
internal fun AdvancedPart(api: Jellyfin, admin: Admin, tell: (String, Boolean) -> Unit, onConnect: () -> Unit, askChapters: (onYes: () -> Unit) -> Unit) {
    val platform = LocalPlatform.current
    val scope = rememberActionScope()
    var keys by remember { mutableStateOf<AutomationKeys?>(null) }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(round) { keys = runCatching { api.automationKeys()?.reachFrom(api.session.serverUrl) }.getOrNull() ?: AutomationKeys() }
    // chapter pictures: off unless the admin turns them on (heavy for a small server); null until known
    var chapters by remember { mutableStateOf<Boolean?>(null) }
    var chapterProblem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { chapters = runCatching { admin.setup().chapterPictures }.getOrNull() }
    fun setChapters(on: Boolean) {
        chapters = on; chapterProblem = null
        scope.launch { if (runCatching { admin.setChapterPictures(on) }.isFailure) { chapters = !on; chapterProblem = "The server didn't take that. Nothing was changed." } }
    }

    Text("Settings most people never need. Everything works without touching them.", fontSize = 13.sp, color = Jb.textFaint, lineHeight = 18.sp)
    val k = keys
    if (k == null) { Waiting(); return }
    if (!k.empty) {
        if (Edition.downloadTools) {
            Eyebrow("Downloads", Modifier.padding(top = 6.dp))
            UnfinishedSwitch(k)
        }

        Eyebrow(if (Edition.downloadTools) "Automation" else "Requests", Modifier.padding(top = 6.dp))
        GroupCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Connections", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(if (!Edition.downloadTools) "Where Sykino finds Seerr, and its key." else "Where Sykino finds each app, and its key. \"Link them together\" tells Radarr and Sonarr about the download program " +
                    "and Prowlarr about Radarr and Sonarr again, if one of them was changed by hand.", fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp)
                var linking by remember { mutableStateOf(false) }
                var linked by remember { mutableStateOf(false) }
                LaunchedEffect(linked) { if (linked) { kotlinx.coroutines.delay(3000); linked = false } }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlassButton("Change connections", JbIcons.gear, onConnect, small = true)
                    if (k[Service.Radarr] != null || k[Service.Sonarr] != null) JbButton(if (linking) "Linking…" else if (linked) "Linked" else "Link them together", {
                        if (!linking) {
                            linking = true; linked = false
                            scope.launch {
                                val problems = runCatching { linkServices(k, api) }.getOrElse { listOf(it.message ?: "Couldn't connect them") }
                                if (problems.isEmpty()) tell("Connected to each other", false) else tell(problems.first(), true)
                                linked = problems.isEmpty(); linking = false
                            }
                        }
                    }, busy = linking, icon = if (linked) JbIcons.check else null, tint = if (linked) Color(0xFF8FD2B0) else null)
                }
            }
        }
        // direct downloads (experimental) on the PC that runs Sykino's own apps
        if (k.installed && platform.automationInstaller?.installed() == true) DownarrCard(api, tell) { round++ }
    }

    MonitorAddresses(api)

    chapters?.let { on ->
        Eyebrow("Server", Modifier.padding(top = 6.dp))
        GroupCard {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                ToggleRow("Chapter pictures", on) { if (it) askChapters { setChapters(true) } else setChapters(false) }
                Text("A small picture for each chapter, shown when you jump around a film. Making them takes the server hours " +
                    "and keeps it busy; leave it off on a NAS or an older computer.",
                    fontSize = 13.sp, color = Jb.textFaint, lineHeight = 18.sp, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
                chapterProblem?.let { Text(it, color = bad, fontSize = 14.sp, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)) }
            }
        }
    }
}

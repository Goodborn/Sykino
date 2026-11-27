// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.AutoCheck
import app.sykino.client.data.AutoFolders
import app.sykino.client.data.AutomationSetup
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.SetupStep
import kotlinx.coroutines.launch

private enum class AutoPhase { Ask, Firewall, Work, Restart, Done }

/**
 * "Set it up" on the PC that runs Jellyfin: what automation is, where new films go, the owner's password once
 * (Seerr signs in to Jellyfin with it), the firewall when there is one, then the same checklist as Jellyfin's
 * own setup. [onConnect]: the services are already on this PC, connect those instead of installing them again.
 */
@Composable
internal fun AutomationSetUp(api: Jellyfin, onDone: () -> Unit, onConnect: () -> Unit, onBack: () -> Unit,
                             /** Back after the computer restarted in the middle of it: said so, the rest as before. */
                             resumed: Boolean = false) {
    val platform = LocalPlatform.current
    val installer = platform.automationInstaller ?: return
    val scope = rememberCoroutineScope()
    val setup = remember { AutomationSetup(api, installer, platform.serverInstaller) }
    var folders by remember { mutableStateOf<AutoFolders?>(null) }
    var check by remember { mutableStateOf<AutoCheck?>(null) }
    var password by remember { mutableStateOf("") }
    var subtitles by remember { mutableStateOf(app.sykino.client.data.SubtitleLanguages.defaults()) }
    var phase by remember { mutableStateOf(AutoPhase.Ask) }
    var openFirewall by remember { mutableStateOf(false) }
    // under Advanced: qBittorrent keeps unfinished downloads out of Jellyfin (on unless they untick it)
    var hideUnfinished by remember { mutableStateOf(true) }
    val work = remember { SetupWork { f -> scope.launch { f() } } }
    LaunchedEffect(Unit) {
        val f = setup.folders()
        folders = f
        check = installer.check(f)
    }
    fun start() {
        val c = check ?: return
        work.reset(buildList { if (c.password || openFirewall) add(SetupStep.Prepare); add(SetupStep.Automation); add(SetupStep.Connect) })
        phase = AutoPhase.Work
        scope.launch {
            val problem = setup.run(api.session.userName, password, openFirewall, work, folders, subtitles, hideUnfinished)
            // Windows has to restart first: a screen of its own with Restart now (Sykino comes back here by itself)
            if (problem != null && installer.restartPending) { phase = AutoPhase.Restart; return@launch }
            if (problem != null) { work.fail(problem); return@launch }
            work.step(SetupStep.Connect); work.fraction(1f)
            kotlinx.coroutines.delay(600)
            phase = AutoPhase.Done
        }
    }
    BackHandler(enabled = phase != AutoPhase.Work || work.problem != null) {
        if (phase == AutoPhase.Ask || phase == AutoPhase.Done) onBack() else phase = AutoPhase.Ask
    }
    BoxWithConstraints(Modifier.fillMaxSize().railBackground().safeDrawingPadding()) {
        val compact = maxWidth < 640.dp
        AnimatedContent(phase, label = "auto", transitionSpec = { fadeIn(tween(360, 100)) togetherWith fadeOut(tween(160)) }) { p ->
            when (p) {
                AutoPhase.Ask -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Row(Modifier.padding(start = if (compact) 16.dp else 32.dp, top = if (compact) 16.dp else 28.dp)) {
                        RoundButton(JbIcons.back, "Back", size = if (compact) 42.dp else 46.dp, onClick = onBack)
                    }
                    Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 640.dp).fillMaxWidth()
                        .padding(horizontal = if (compact) 16.dp else 24.dp).padding(top = 4.dp, bottom = 48.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        Text("New films by themselves", fontSize = if (compact) 30.sp else 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
                        if (resumed) GroupCard {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Welcome back: Windows is ready", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text("Type your password once more and press Set it all up. It carries on where it stopped.", fontSize = 13.5.sp, color = Jb.textDim, lineHeight = 19.sp)
                            }
                        }
                        Summary()
                        val c = check
                        val f = folders
                        when {
                            c == null || f == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { Spinner(28.dp) }
                            c.missing != null -> Text(c.missing, fontSize = 15.sp, color = bad)
                            else -> {
                                if (c.found.isNotEmpty()) GroupCard {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Text("${c.found.joinToString(", ") { it.service.label }} already run on this PC",
                                            fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                        Text("Connect those instead, and nothing is installed twice.", fontSize = 13.5.sp, color = Jb.textDim)
                                        GlassButton("Use the ones I have", JbIcons.server, onConnect)
                                    }
                                }
                                Where(f, c.freeGb)
                                SubtitleQuestion(subtitles) { subtitles = it }
                                AdvancedFold {
                                    ToggleRow("Hide films until they've downloaded", hideUnfinished) { hideUnfinished = it }
                                    Text(UNFINISHED_ABOUT, fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp)
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Your password", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Seerr, which takes the requests, signs in to your Jellyfin with it once.", fontSize = 13.5.sp, color = Jb.textDim)
                                    JbField(password, { password = it }, "Your Sykino password", Modifier.fillMaxWidth(), password = true)
                                }
                                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                    GoButton("Set it all up", password.isNotEmpty()) {
                                        if (c.firewall.isNotEmpty()) phase = AutoPhase.Firewall else { openFirewall = false; start() }
                                    }
                                    Text(if (c.password) "A few minutes · ${c.asks}" else "A few minutes",
                                        fontSize = 13.sp, color = Jb.textFaint, modifier = Modifier.padding(top = 10.dp))
                                }
                            }
                        }
                    }
                }
                AutoPhase.Firewall -> FirewallStep(check?.firewall.orEmpty(), emptyList(), compact,
                    // Windows asks to allow it, a Linux PC for its password
                    asks = if (check?.asks?.startsWith("Windows") == true) "Windows asks you to allow it" else app.sykino.client.data.PcCheck(emptyList()).asks,
                    onOpen = { openFirewall = true; start() }, onSelf = { openFirewall = false; start() }, onBack = { phase = AutoPhase.Ask },
                    what = "requests", notNow = "Not now: only this PC can ask for films")
                AutoPhase.Work -> Working(work, compact, onRetry = ::start, onBack = { phase = AutoPhase.Ask })
                AutoPhase.Restart -> RestartStep(compact, onRestart = { installer.restartNow() }, onLater = onBack)
                AutoPhase.Done -> AutomationDone(compact, onDone)
            }
        }
    }
}

/** The short summary, a dot per line. */
@Composable
internal fun Summary() {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AUTOMATION_SUMMARY.forEach { line ->
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 8.dp).size(6.dp).clip(RoundedCornerShape(50)).background(Jb.accent))
                Spacer(Modifier.width(12.dp))
                Text(line, fontSize = 14.5.sp, color = Jb.textDim, lineHeight = 21.sp)
            }
        }
    }
}

/** Where new films, shows and downloads go, and the room left there. */
@Composable
private fun Where(f: AutoFolders, freeGb: Long?) {
    GroupCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Where they go", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            for ((what, path) in listOf("New films" to f.films, "New shows" to f.shows, "Downloads" to f.downloads)) Row {
                Text(what, fontSize = 13.5.sp, color = Jb.textFaint, modifier = Modifier.width(96.dp))
                Text(path, fontSize = 13.5.sp, color = Jb.textDim, maxLines = 2)
            }
            freeGb?.let { Text("$it GB free on that drive", fontSize = 12.5.sp, color = Jb.textFaint, modifier = Modifier.padding(top = 4.dp)) }
        }
    }
}

/**
 * Windows has to restart once before Docker can run (its Linux part was just put in): Restart now, and Sykino opens
 * again by itself afterwards, straight back at the set-up. Later leaves it; Set it up again carries on whenever.
 */
@Composable
private fun RestartStep(compact: Boolean, onRestart: () -> String?, onLater: () -> Unit) {
    var problem by remember { mutableStateOf<String?>(null) }
    var going by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp).heightIn(min = 400.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("One restart, then it carries on", fontSize = if (compact) 30.sp else 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
        Text("Windows' Linux part and Docker Desktop are in. Windows needs one restart before they work. " +
            "Sykino opens again by itself afterwards, right back here, so you only type your password once more.",
            fontSize = 16.sp, color = Jb.textDim, lineHeight = 23.sp, modifier = Modifier.padding(top = 12.dp).widthIn(max = 480.dp))
        problem?.let { Text(it, fontSize = 14.sp, color = bad, modifier = Modifier.padding(top = 12.dp).widthIn(max = 480.dp)) }
        Text("Save anything open in other apps first.", fontSize = 13.sp, color = Jb.textFaint, modifier = Modifier.padding(top = 12.dp))
        Box(Modifier.padding(top = 28.dp).widthIn(max = 360.dp)) {
            GoButton(if (going) "Restarting…" else "Restart now", !going) { going = true; problem = onRestart(); if (problem != null) going = false }
        }
        Box(Modifier.padding(top = 12.dp)) { GlassButton("Later", null, onLater) }
    }
}

/** Done: what's left to do (a source), and back to Server admin. */
@Composable
private fun AutomationDone(compact: Boolean, onDone: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp).heightIn(min = 400.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("Automation is on", fontSize = if (compact) 30.sp else 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
        Text("One thing left: add where downloads come from, on the Sources tab. Sykino comes with none. " +
            "Until then, requests wait.", fontSize = 16.sp, color = Jb.textDim, lineHeight = 23.sp,
            modifier = Modifier.padding(top = 12.dp).widthIn(max = 460.dp))
        Box(Modifier.padding(top = 32.dp).widthIn(max = 360.dp)) { GoButton("Done", true, onDone) }
    }
}

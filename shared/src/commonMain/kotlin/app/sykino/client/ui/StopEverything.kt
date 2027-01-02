// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.Admin
import app.sykino.client.data.AutomationKeys
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Monitor
import app.sykino.client.data.Offline
import app.sykino.client.data.PcState
import app.sykino.client.data.Service
import app.sykino.client.data.ServiceHealth
import app.sykino.client.data.ThisPc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The one switch for the server's programs on this PC, shared by Health and the "Can't reach your server" sign. */
internal object PcSwitch {
    enum class Doing { Stopping, Starting, Removing }
    var doing by mutableStateOf<Doing?>(null)
        private set
    var problem by mutableStateOf<String?>(null)

    fun run(scope: CoroutineScope, what: Doing, then: () -> Unit = {}, work: suspend () -> String?) {
        if (doing != null) return
        doing = what; problem = null
        // from the press on, so what was seen while they were off never shows as broken
        if (what == Doing.Starting) woke(null)
        scope.launch {
            problem = runCatching { work() }.getOrElse { it.message ?: "That didn't work. Try again in a moment." }
            if (what == Doing.Starting) woke(null)
            doing = null
            Offline.lookNow()
            then()
        }
    }
    /** When an app was started here (null: all of them). It needs a minute or two before it answers. */
    private val started = androidx.compose.runtime.mutableStateMapOf<Service?, kotlin.time.TimeMark>()
    /** Goes up with each start, so an open Health page looks again at once. */
    var starts by mutableIntStateOf(0)
        private set
    fun woke(service: Service?) { started[service] = kotlin.time.TimeSource.Monotonic.markNow(); starts++ }
    /** [list] with the ones that don't answer only because they were started moments ago said as just that. */
    fun settling(list: List<ServiceHealth>) = list.map { h ->
        val fresh = listOfNotNull(started[null], started[h.link.service]).any { it.elapsedNow() < WAKING }
        if (fresh && h.problem == ServiceHealth.NOT_ANSWERING) h.copy(starting = true) else h
    }
    /** A slow PC's apps, all starting at once, need this long at most. */
    private val WAKING = kotlin.time.Duration.parse("3m")

    fun start(scope: CoroutineScope, pc: ThisPc) = run(scope, Doing.Starting) { pc.start() }
}

/**
 * Health, on the server's own PC: "Stop everything" (Jellyfin, the apps, the monitors) when the PC is needed for
 * something else, "Start everything" afterwards, and Remove for the two monitors. [downloading]: something is on its
 * way right now, said before it stops. Its questions go in [popups], over the whole page.
 */
@Composable
internal fun StopEverythingCard(api: Jellyfin, keys: AutomationKeys, downloading: Boolean, popups: MutableState<(@Composable () -> Unit)?>, onChanged: () -> Unit) {
    val pc = LocalPlatform.current.thisPc ?: return
    val scope = rememberActionScope()
    // (kept while the server is off: its address then is still this PC's)
    val server = remember { api.session.serverUrl }
    var here by remember { mutableStateOf<PcState?>(null) }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(keys, round, pc.off) { here = if (pc.isHere(server)) runCatching { pc.look(server, keys.links) }.getOrNull() else null }
    // asked before it stops: whether someone is in the middle of a film
    var stopping by remember { mutableStateOf<Boolean?>(null) }
    var removing by remember { mutableStateOf<Monitor?>(null) }
    var settingsToo by remember { mutableStateOf(false) }
    // what this PC asks before its Jellyfin stops or starts, said before it does
    var asks by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pc) { asks = runCatching { pc.asks() }.getOrNull() }
    val now = here ?: return
    val doing = PcSwitch.doing
    // (something that wouldn't stop still runs: Stop is offered again)
    val off = pc.off && now.running == 0
    if (now.total == 0 && !off) return

    GroupCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (off) "Everything is off" else "Need this PC for something else?", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(if (off) "Nobody can watch until you start it again. It stays off after a restart too."
                else "Stop Jellyfin and all its apps on this PC, so they use none of its power or memory. Start them again here whenever you like.",
                fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp)
            GradientButton(if (off) "Start everything" else "Stop everything", {
                if (doing == null) {
                    if (off) PcSwitch.run(scope, PcSwitch.Doing.Starting, onChanged) { pc.start() }
                    else scope.launch { stopping = runCatching { Admin(api).connected().any { it.film != null } }.getOrDefault(false) }
                }
            }, busy = doing == PcSwitch.Doing.Stopping || doing == PcSwitch.Doing.Starting)
            if (off) asks?.let { Text(it, fontSize = 13.sp, color = Jb.textFaint) }
            PcSwitch.problem?.let { Text(it, fontSize = 13.sp, color = bad, lineHeight = 18.sp) }
        }
        if (!off) Monitor.entries.filter { it in now.monitors }.forEach { m ->
            RowLine()
            GroupRow(m.label, m.about, JbIcons.eye) {
                GlassButton("Remove", JbIcons.trash, { if (doing == null) { settingsToo = false; removing = m } }, small = true, tint = bad)
            }
        }
    }

    val dialogs: @Composable () -> Unit = {
        Leaving(stopping) { watching ->
            ConfirmDialog("Stop everything?", "Stop", detail = "Nobody can watch or ask for films until you start it again. Films, settings and downloads stay as they are.",
                extra = {
                    asks?.let { Text(it, fontSize = 14.sp, color = Jb.textDim, lineHeight = 20.sp) }
                    if (watching) Text("Someone is watching a film right now. It stops for them.", fontSize = 14.sp, color = bad, lineHeight = 20.sp)
                    if (downloading) Text("Something is downloading right now. It carries on once you start everything again.", fontSize = 14.sp, color = bad, lineHeight = 20.sp)
                },
                onDismiss = { stopping = null },
                onConfirm = {
                    stopping = null
                    PcSwitch.run(scope, PcSwitch.Doing.Stopping, { round++; onChanged() }) { pc.stop(server, keys.links) }
                })
        }
        Leaving(removing) { m ->
            ConfirmDialog("Remove ${m.label}?", "Remove", detail = "It leaves this PC. Your server, films and downloads aren't touched.",
                extra = { ToggleRow("Its settings too", settingsToo) { settingsToo = it } },
                onDismiss = { removing = null },
                onConfirm = {
                    removing = null
                    PcSwitch.run(scope, PcSwitch.Doing.Removing, { round++ }) { pc.remove(m, settingsToo) }
                })
        }
    }
    OverPage(popups, dialogs)
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.focusable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Updater
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * About Sykino, opened from the profile menu: this version and its latest changes (built into the app),
 * updates, links, servers and licences, under a calm night sky with a small logo at the top right.
 */
@Composable
fun AboutScreen(api: Jellyfin, updater: UpdateState, onChangeServer: () -> Unit, onBack: () -> Unit) {
    var credits by remember { mutableStateOf(false) }
    var device by remember { mutableStateOf(AboutStart.device.also { AboutStart.device = false }) }
    BoxWithConstraints(Modifier.fillMaxSize().background(railBg)) {
        BackHandler(onBack = { if (credits) credits = false else if (device) device = false else onBack() })
        if (credits) { CreditsScreen { credits = false }; return@BoxWithConstraints }
        if (device) { DeviceScreen { device = false }; return@BoxWithConstraints }
        val compact = maxWidth < 900.dp
        val tv = LocalIsTv.current
        CompositionLocalProvider(LocalApi provides api) {
            Box(Modifier.fillMaxSize()) { CalmGlow() }
            NightSky(still = LocalPerformance.current)
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = if (compact) 16.dp else 26.dp, vertical = if (compact) 16.dp else 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RoundButton(JbIcons.back, "Back", size = 38.dp, onClick = onBack)
                    HomeNextToBack()
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("About", fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp, maxLines = 1)
                        Text("Sykino on this device", fontSize = 12.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    // This device (what it plays) as a round button beside the logo; the small logo at the top right, as tall as the heading
                    RoundButton(JbIcons.devices, "This device: what it plays", size = 38.dp, onClick = { device = true })
                    Spacer(Modifier.width(12.dp))
                    LogoMark(30.dp)
                }
                // the cards in the middle of the page; they scroll when taller than the screen
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val room = maxHeight
                    Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = room), contentAlignment = Alignment.Center) {
                        Box(Modifier.widthIn(max = if (tv) 500.dp else 540.dp).padding(vertical = 12.dp)) {
                            AppInfo(api, updater, compact, onChangeServer) { credits = true }
                        }
                    }
                }
            }
        }
    }
}

/** Tests: About opens straight on This device. */
internal object AboutStart { var device = false }

/** The day a version was made, read from its name ("2026.10.16-1945" → "16 Oct 2026"). */
private fun releaseDay(versionName: String): String? {
    val m = Regex("""(\d{4})\.(\d{2})\.(\d{2})""").find(versionName) ?: return null
    val (y, mo, d) = m.destructured
    val month = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec").getOrNull(mo.toInt() - 1) ?: return null
    return "${d.toInt()} $month $y"
}

/** Version and updates, the latest changes, then links, servers and licences. */
@Composable
private fun AppInfo(api: Jellyfin, updater: UpdateState, compact: Boolean, onChangeServer: () -> Unit, onCredits: () -> Unit) {
    val platform = LocalPlatform.current
    val tv = LocalIsTv.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    // what this version and the one before it brought, built into the app (a new update brings new ones)
    val releases = remember { Updater.bundledReleases() }
    // a TV's remote starts on Check for updates
    val checkFocus = rememberStartFocus(LocalIsTv.current)
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        GroupCard {
            GroupRow(if (platform.beta) "Version ${platform.versionName} Beta" else "Version ${platform.versionName}", releaseDay(platform.versionName)?.let { "Updated $it" }) {
                if (platform.canUpdate) {
                    if (checking) Spinner(22.dp)
                    else GlassButton(if (compact) "Check" else "Check for updates", null, {
                        checking = true
                        scope.launch {
                            // shows what's new and waits for Install; already installed: offer the restart again
                            if (!updater.installed) {
                                var c = Updater.lookup(api, platform.updateChannel, platform.versionCode, beta = platform.beta)
                                // nothing answered: the connection may only just be coming back (a phone's VPN), ask once more
                                if (!c.reached) { delay(2000); c = Updater.lookup(api, platform.updateChannel, platform.versionCode, beta = platform.beta) }
                                updater.available = c.update
                                updater.unreachable = !c.reached
                            }
                            updater.dismissed = false
                            updater.checked = true
                            checking = false
                        }
                    }, Modifier.then(if (LocalIsTv.current) Modifier.startFocus(checkFocus) else Modifier), small = true)
                }
            }
            if (platform.canUpdate && updater.checked && updater.available == null) {
                RowLine()
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    val (dot, line) = if (updater.unreachable) warn to "Couldn't check for updates right now. Try again in a moment."
                        else good to "You have the newest version."
                    Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
                    Spacer(Modifier.width(10.dp))
                    Text(line, color = Jb.textDim, fontSize = 14.sp)
                }
            }
        }
        if (platform.canUpdate && updater.available != null) UpdateBanner(api, updater, compact = true)
        if (releases.isNotEmpty()) GroupCard {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Latest changes", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                releases.forEachIndexed { i, r ->
                    if (i > 0) RowLine()
                    // on a TV each version's notes are one stop for the remote (lit with a thin line), not every line of them
                    val source = remember { MutableInteractionSource() }
                    val lit by source.collectIsFocusedAsState()
                    Column(Modifier.clip(RoundedCornerShape(10.dp))
                        .then(if (tv) Modifier.focusable(interactionSource = source)
                            .border(2.dp, if (lit) Jb.focus else Color.Transparent, RoundedCornerShape(10.dp)).padding(8.dp) else Modifier),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(listOfNotNull(r.versionName, releaseDay(r.versionName)).joinToString("  ·  "), fontSize = 12.sp, color = Jb.textFaint)
                        WhatsNew(r.notes, 2000.dp, lineFocus = false)
                    }
                }
            }
        }
        GroupCard {
            GroupRow("Servers", "Switch, pin, or add your Tailscale address", onClick = onChangeServer) { Chevron() }
            // admins only: the server's own dashboard (users, libraries, logs) in the browser
            if (api.session.isAdmin) {
                RowLine()
                GroupRow("Jellyfin dashboard", "The server's own settings, in the browser",
                    onClick = if (tv) ({}) else ({ platform.openUrl(api.dashboardUrl) })) { if (!tv) Chevron() }
            }
        }
        GroupCard {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Something not working?", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("Tap below and Sykino sends what's going on to the Sykino team. No passwords or addresses.", color = Jb.textDim, fontSize = 13.sp)
                ReportProblem("About")
            }
        }
        GroupCard {
            // a TV has no browser to open them in: there the remote still stops on them (to read the address), OK does nothing
            GroupRow("Open source on GitHub", GITHUB_URL.removePrefix("https://"), onClick = if (tv) ({}) else ({ platform.openUrl(GITHUB_URL) })) { if (!tv) Chevron() }
            RowLine()
            GroupRow("Website", WEBSITE_URL.removePrefix("https://"), onClick = if (tv) ({}) else ({ platform.openUrl(WEBSITE_URL) })) { if (!tv) Chevron() }
            RowLine()
            GroupRow("Privacy", PRIVACY_URL.removePrefix("https://"), onClick = if (tv) ({}) else ({ platform.openUrl(PRIVACY_URL) })) { if (!tv) Chevron() }
            RowLine()
            GroupRow("Open-source licences", "Sykino's own, and the parts it's built with", onClick = onCredits) { Chevron() }
        }
    }
}


/**
 * "Send a problem report" with a progress bar: everything is gathered and sent by itself, the person only taps.
 * [where] says which screen it came from.
 */
@Composable
fun ReportProblem(where: String, modifier: Modifier = Modifier) {
    val platform = LocalPlatform.current
    val api = app.sykino.client.ui.LocalApi.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Float?>(null) }
    var result by remember { mutableStateOf<Boolean?>(null) }
    val shown by androidx.compose.animation.core.animateFloatAsState(progress ?: 0f, tween(500), label = "report")
    var details by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            result != null -> {
                // done: a round badge and two calm lines
                val ok = result == true
                val tint = if (ok) good else warn
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = 0.10f))
                    .border(1.dp, tint.copy(alpha = 0.25f), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(34.dp).clip(CircleShape).background(tint.copy(alpha = 0.20f)), contentAlignment = Alignment.Center) {
                        androidx.compose.foundation.Image(if (ok) JbIcons.check else JbIcons.info, null, Modifier.size(18.dp),
                            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tint))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(if (ok) "Report sent" else "Saved for later", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(if (ok) "Thank you! We'll look into it." else "No connection right now. It sends by itself next time Sykino opens.",
                            color = Jb.textDim, fontSize = 13.sp)
                    }
                }
            }
            progress != null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sending the report…", color = Jb.textDim, fontSize = 13.sp)
                Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Jb.text.copy(alpha = 0.12f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(shown).clip(CircleShape).background(Jb.focus))
                }
            }
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                GlassButton("Send a problem report", null, {
                    progress = 0f
                    scope.launch {
                        val ok = app.sykino.client.data.ProblemReport.send(api, platform, where) { progress = it }
                        kotlinx.coroutines.delay(400)
                        result = ok
                    }
                }, small = true)
                Spacer(Modifier.width(8.dp))
                GlassButton(if (details) "Hide" else "What's sent?", null, { details = !details }, small = true, tint = Jb.textDim)
            }
        }
        // for those who want to know: what goes, and what never does
        if (details && result == null) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Jb.text.copy(alpha = 0.05f))
            .padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                "Sykino's version, and this device's model and system",
                "A number that only shows which reports come from the same device",
                "Your Jellyfin server's version",
                "What Sykino did in the last few minutes",
                "The last crash, if there was one",
            ).forEach { Text("•  $it", color = Jb.textDim, fontSize = 13.sp) }
            Text("Reports are deleted after 180 days.", color = Jb.textDim, fontSize = 13.sp)
            Text("Never sent: passwords, keys, IP addresses or e-mails. They're taken out first.", color = Jb.textFaint, fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp))
        }
    }
}

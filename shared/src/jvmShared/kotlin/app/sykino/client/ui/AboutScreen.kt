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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Updater
import kotlinx.coroutines.launch

/**
 * About Sykino, opened from the profile menu: this version and its latest changes (built into the app),
 * updates, links, servers and licences, under a calm night sky with a small logo at the top right.
 */
@Composable
fun AboutScreen(api: Jellyfin, updater: UpdateState, onChangeServer: () -> Unit, onBack: () -> Unit) {
    var credits by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize().background(railBg)) {
        BackHandler(onBack = { if (credits) credits = false else onBack() })
        if (credits) { CreditsScreen { credits = false }; return@BoxWithConstraints }
        val compact = maxWidth < 900.dp
        val tv = LocalIsTv.current
        CompositionLocalProvider(LocalApi provides api) {
            Box(Modifier.fillMaxSize()) { CalmGlow() }
            NightSky(still = LocalPerformance.current)
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = if (compact) 16.dp else 26.dp, vertical = if (compact) 16.dp else 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RoundButton(JbIcons.back, "Back", size = 38.dp, onClick = onBack)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("About", fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp, maxLines = 1)
                        Text("Sykino on this device", fontSize = 12.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    // the small logo at the top right, as tall as the heading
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
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        GroupCard {
            GroupRow("Version ${platform.versionName}", releaseDay(platform.versionName)?.let { "Updated $it" }) {
                if (platform.canUpdate) {
                    if (checking) Spinner(22.dp)
                    else GlassButton(if (compact) "Check" else "Check for updates", null, {
                        checking = true
                        scope.launch {
                            // shows what's new and waits for Install; already installed: offer the restart again
                            if (!updater.installed) updater.available = Updater.check(api, platform.updateChannel, platform.versionCode)
                            updater.dismissed = false
                            updater.checked = true
                            checking = false
                        }
                    }, small = true)
                }
            }
            if (platform.canUpdate && updater.checked && updater.available == null) {
                RowLine()
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    val (dot, line) = if (Updater.unreachable) warn to "Couldn't check for updates right now. Try again in a moment."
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
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(listOfNotNull(r.versionName, releaseDay(r.versionName)).joinToString("  ·  "), fontSize = 12.sp, color = Jb.textFaint)
                        WhatsNew(r.notes, 2000.dp)
                    }
                }
            }
        }
        GroupCard {
            // a TV has no browser to open them in: there they're just the addresses
            GroupRow("Open source on GitHub", GITHUB_URL.removePrefix("https://"), onClick = if (tv) null else ({ platform.openUrl(GITHUB_URL) })) { if (!tv) Chevron() }
            RowLine()
            GroupRow("Website", WEBSITE_URL.removePrefix("https://"), onClick = if (tv) null else ({ platform.openUrl(WEBSITE_URL) })) { if (!tv) Chevron() }
        }
        GroupCard {
            GroupRow("Servers", "Switch, pin, or add your Tailscale address", onClick = onChangeServer) { Chevron() }
            RowLine()
            GroupRow("Open-source licences", "Sykino's own, and the parts it's built with", onClick = onCredits) { Chevron() }
        }
    }
}


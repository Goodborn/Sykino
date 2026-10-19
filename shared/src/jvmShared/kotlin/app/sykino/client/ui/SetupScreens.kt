// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The pages here: back, a title, and a centred column that scrolls. */
@Composable
private fun SetupPage(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().jbPage().safeDrawingPadding().imePadding()) {
        Row(Modifier.padding(start = 24.dp, top = 24.dp, bottom = 8.dp, end = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            JbButton(null, onBack, icon = JbIcons.back, round = true, description = "Back")
            Spacer(Modifier.width(10.dp))
            Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, bottom = 32.dp, top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) { content() }
        }
    }
}

/**
 * "Don't have Jellyfin yet?" on a phone or TV: what it is, and where to get it. The easy way is the PC
 * app, which sets Jellyfin up by itself; by hand, Jellyfin's Windows installer or the Flatpak.
 */
@Composable
fun GetJellyfinScreen(onBack: () -> Unit) {
    SetupPage("Don't have Jellyfin yet?", onBack) {
        Text("Jellyfin is the free server that keeps your films and shows; Sykino watches from it. It runs on a computer " +
            "at home that stays on, and every phone, TV and PC in the house watches from there.",
            color = Jb.textDim, fontSize = 15.sp, lineHeight = 21.sp)
        HelpCard("💻  The easy way") {
            Step("Install Sykino on the Windows or Linux PC that keeps your films and open it. It offers to set Jellyfin up for you: " +
                "three questions, no terminal, about five minutes.")
        }
        HelpCard("🪟  By hand, on Windows") {
            Step("Download Jellyfin Server for Windows from jellyfin.org/downloads and run it. The ready-made answers are fine.")
            Step("When Windows asks whether Jellyfin may use the network, tick Private networks and allow it.")
        }
        HelpCard("🐧  By hand, on any Linux (Flatpak)") {
            Step("No Flatpak yet? flatpak.org/setup shows how for each distribution.")
            Command("Install Jellyfin", "flatpak install --user -y flathub org.jellyfin.JellyfinServer")
            Command("Let it read your films (once per folder)", "flatpak override --user --filesystem=\$HOME/Videos:ro org.jellyfin.JellyfinServer")
            Command("Start it", "flatpak run org.jellyfin.JellyfinServer")
        }
        HelpCard("Then") {
            Step("Come back to Sykino: it finds Jellyfin on your network and sets it up with you here, no web browser needed.")
            JbButton("Look for it now", onBack, primary = true)
        }
    }
}

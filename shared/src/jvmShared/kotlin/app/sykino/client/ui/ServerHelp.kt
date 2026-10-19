// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** "Can't find your server?": what to check at home and over Tailscale, and firewall commands to copy. */
@Composable
fun ServerHelpScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().jbPage().safeDrawingPadding()) {
        Row(Modifier.padding(start = 24.dp, top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            JbButton(null, onBack, icon = JbIcons.back, round = true, description = "Back")
            Spacer(Modifier.width(10.dp))
            Text("Can't find your server?", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, bottom = 32.dp, top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                HelpCard("🏠  At home") {
                    Step("Jellyfin is running on your server (open it in a browser to check).")
                    Step("This device is on the same Wi-Fi or network as the server.")
                    Step("Jellyfin uses port 8096. Its address is under Dashboard → Networking, e.g. 192.168.1.20.")
                    Step("Still nothing? The server's firewall may be blocking it; see Firewall below.")
                }
                HelpCard("🌍  Away from home (Tailscale)") {
                    Step("Tailscale is installed and switched on (Connected) on both this device and the server, with the same account.")
                    Step("Phones with a strict battery saver (Xiaomi, POCO, Samsung…) can freeze Tailscale in the background: in its App info, set Battery to No restrictions and allow Autostart.")
                    Step("In Tailscale's split tunneling (excluded apps), Sykino must not be left out.")
                    Step("Open Sykino once at home: it learns the server's Tailscale address from the server. Sykino on the server's own PC puts it there by itself.")
                    Step("Server not on a PC with Sykino? An admin adds it once (Manage servers → Add address, the server's Tailscale name or IP and :8096) and every other device learns it from the server.")
                    Command("Example", "myserver.tailnet-name.ts.net:8096")
                    Step("Jellyfin in Docker: publish the port on every network, not only localhost.")
                    Command("Docker", "-p 8096:8096 -p 7359:7359/udp")
                }
                HelpCard("🧱  Firewall") {
                    Text("Run these on the server, once. Pick the one for its system.", fontSize = 14.sp, color = Jb.textDim)
                    Command("Linux (ufw) · everyone at home", "sudo ufw allow 8096/tcp && sudo ufw allow 7359/udp")
                    Command("Linux (ufw) · Tailscale only", "sudo ufw allow in on tailscale0 to any port 8096 proto tcp")
                    Command("Linux (firewalld)", "sudo firewall-cmd --permanent --add-port=8096/tcp --add-port=7359/udp && sudo firewall-cmd --reload")
                    Command("Linux (firewalld) · trust Tailscale", "sudo firewall-cmd --permanent --zone=trusted --add-interface=tailscale0 && sudo firewall-cmd --reload")
                    Command("Windows (PowerShell as admin) · everyone at home", "New-NetFirewallRule -DisplayName Jellyfin -Direction Inbound -Protocol TCP -LocalPort 8096 -RemoteAddress LocalSubnet -Action Allow; " +
                        "New-NetFirewallRule -DisplayName 'Jellyfin (finding it)' -Direction Inbound -Protocol UDP -LocalPort 7359 -RemoteAddress LocalSubnet -Action Allow")
                    Text("7359/udp lets the app find the server by itself at home. 8096 is Jellyfin itself.", fontSize = 13.sp, color = Jb.textDim)
                }
            }
        }
    }
}

@Composable
internal fun HelpCard(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Jb.cardFill)
            .border(1.dp, Jb.cardBorder, RoundedCornerShape(18.dp)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
internal fun Step(text: String) {
    Row {
        Text("•", fontSize = 15.sp, color = Jb.accent, modifier = Modifier.padding(end = 10.dp))
        Text(text, fontSize = 15.sp, color = Jb.text, lineHeight = 21.sp)
    }
}

/** A command in a code box with a Copy button. */
@Composable
internal fun Command(label: String, command: String) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1500); copied = false } }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 12.sp, color = Jb.textDim)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.35f))
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(command, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = Jb.text, modifier = Modifier.weight(1f).padding(vertical = 6.dp))
            JbButton(if (copied) "Copied" else "Copy", { clipboard.setText(AnnotatedString(command)); copied = true })
        }
    }
}

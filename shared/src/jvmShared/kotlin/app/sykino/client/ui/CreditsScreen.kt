// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.res.Res
import org.jetbrains.compose.resources.ExperimentalResourceApi

/** Sykino's own licence, then the open-source parts it's built with, as their licences ask. */
private data class Credit(val name: String, val by: String, val licence: String, val text: String?)

private val credits = listOf(
    // sykino.txt is NOTICE then LICENSE, word for word (LicenceTest)
    Credit("Sykino", "Goodborn, github.com/Goodborn/Sykino", "GNU GPL 3.0 or later", "sykino"),
    Credit("Kotlin and kotlinx.coroutines", "JetBrains", "Apache License 2.0", "apache-2.0"),
    Credit("Compose Multiplatform", "JetBrains and Google", "Apache License 2.0", "apache-2.0"),
    Credit("AndroidX (Activity, Core, Compose)", "Google", "Apache License 2.0", "apache-2.0"),
    Credit("Media3 / ExoPlayer", "Google", "Apache License 2.0", "apache-2.0"),
    Credit("OkHttp", "Square", "Apache License 2.0", "apache-2.0"),
    Credit("Coil", "Coil Contributors", "Apache License 2.0", "apache-2.0"),
    Credit("Java Native Access (JNA)", "JNA contributors", "Apache License 2.0", "apache-2.0"),
    Credit("JSON-java (org.json)", "Sean Leary", "Public domain", null),
    Credit("Inter typeface", "The Inter Project Authors", "SIL Open Font License 1.1", "ofl-1.1"),
    Credit("Big Buck Bunny (pictures in Settings)", "Blender Foundation, peach.blender.org", "Creative Commons Attribution 3.0", null),
    Credit("mpv (PC app, installed separately)", "mpv contributors", "GPL / LGPL, not included in Sykino", null),
)

@OptIn(ExperimentalResourceApi::class)
@Composable
fun CreditsScreen(onBack: () -> Unit) {
    LocalPlatform.current.BackHandler(true, onBack)
    var open by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    LaunchedEffect(open) {
        text = open?.let { runCatching { Res.readBytes("files/licenses/$it.txt").decodeToString() }.getOrDefault("") }.orEmpty()
    }
    Column(Modifier.fillMaxSize().jbPage().safeDrawingPadding()) {
        Row(Modifier.padding(start = 24.dp, top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            JbButton(null, { if (open != null) open = null else onBack() }, icon = JbIcons.back, round = true, description = "Back")
            HomeNextToBack()
            Spacer(Modifier.width(10.dp))
            Text(if (open == null) "Open-source licences" else credits.first { it.text == open }.licence, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (open != null) Text(text, fontSize = 12.sp, color = Jb.textDim, fontFamily = FontFamily.Monospace, lineHeight = 17.sp)
                else {
                    Text("Sykino is open source: anyone can read, change and share its code under the GNU GPL, as long as " +
                        "they keep it open and credit Sykino. It's built with these open-source parts too. Thank you to everyone who makes them.",
                        color = Jb.textDim, fontSize = 14.sp)
                    credits.forEach { c ->
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Jb.cardFill)
                                .clickable(enabled = c.text != null) { open = c.text }.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(c.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text("${c.by} · ${c.licence}" + if (c.text != null) " · read" else "", fontSize = 12.sp, color = Jb.textFaint)
                        }
                    }
                }
            }
        }
    }
}

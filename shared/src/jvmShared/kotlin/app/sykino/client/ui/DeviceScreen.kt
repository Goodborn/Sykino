// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.DeviceAbilities
import app.sykino.client.data.DeviceAbilities.Level

/** How each level looks: its colour and its word in the key. */
private fun Level.tint(): Color = when (this) {
    Level.Full -> good
    Level.Software -> Color(0xFF9CC7E8)
    Level.Helped -> warn
    Level.No -> Color.White.copy(alpha = 0.35f)
}
private val Level.word get() = when (this) {
    Level.Full -> "Plays it"; Level.Software -> "Processor"; Level.Helped -> "With help"; Level.No -> "Server converts"
}

/**
 * This device, opened from About: what it plays itself, at a glance. The device and its screen at the top with the
 * best it does ("4K · Dolby Vision · Dolby Atmos"), then Picture, HDR and Sound as tiles, each lit in the colour of
 * how it plays: as it is, by the processor, with help (the server converts, or HDR in plain colour), or not.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceScreen(onBack: () -> Unit) {
    val platform = LocalPlatform.current
    val tv = LocalIsTv.current
    // asking the decoders takes a moment on a slow TV: off the screen's thread
    val abilities by produceState<DeviceAbilities?>(null) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { platform.deviceAbilities() }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(railBg)) {
        BackHandler(onBack = onBack)
        val compact = maxWidth < 600.dp
        val pageWidth = maxWidth
        Box(Modifier.fillMaxSize()) { CalmGlow() }
        NightSky(still = LocalPerformance.current)
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = if (compact) 16.dp else 26.dp, vertical = if (compact) 16.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundButton(JbIcons.back, "Back", size = 38.dp, onClick = onBack)
                HomeNextToBack()
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("This device", fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp, maxLines = 1)
                    Text("What it plays by itself, and what the server helps with", fontSize = 12.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                LogoMark(30.dp)
            }
            val a = abilities
            if (a == null) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Spinner() }
            else Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    // the device card takes the remote, so a TV starts at the top of the page (and Down goes on to the tiles)
                    val first = rememberStartFocus(tv)
                    DeviceCard(a, if (platform.isTv) JbIcons.tv else JbIcons.devices, compact, Modifier.startFocus(first))
                    Legend()
                    val tile = if (compact) (pageWidth - 32.dp - 10.dp) / 2 else 176.dp
                    a.groups.forEachIndexed { gi, g ->
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(g.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.width(10.dp))
                                // how many of the group play as they are
                                val ok = g.abilities.count { it.level == Level.Full || it.level == Level.Software }
                                Text("$ok of ${g.abilities.size} as they are", fontSize = 12.sp, color = Jb.textFaint)
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                g.abilities.forEachIndexed { i, ab ->
                                    AbilityTile(ab, tile, Modifier)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.heightIn(min = 8.dp))
                }
            }
        }
    }
}

/** The device, its screen and the best it plays, as gold pills. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceCard(a: DeviceAbilities, icon: androidx.compose.ui.graphics.vector.ImageVector, compact: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(20.dp)
    val tv = LocalIsTv.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Row(modifier.fillMaxWidth().clip(shape).background(panelFill).border(if (focused && tv) 2.dp else 1.dp, if (focused && tv) Jb.focus else hairline2, shape)
        .then(if (tv) Modifier.focusable(interactionSource = source) else Modifier).padding(if (compact) 16.dp else 20.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(if (compact) 52.dp else 64.dp).clip(RoundedCornerShape(16.dp)).background(Jb.accent.copy(alpha = 0.14f))
            .border(1.dp, Jb.accent.copy(alpha = 0.35f), RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
            Image(icon, null, Modifier.size(if (compact) 26.dp else 32.dp), colorFilter = ColorFilter.tint(Jb.accent))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(a.device, fontSize = if (compact) 16.sp else 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val screen = listOfNotNull(a.screen?.let { "Screen $it" }, a.rates?.let { "switches to $it" }).joinToString(" · ")
            if (screen.isNotEmpty()) Text(screen, fontSize = 13.sp, color = Jb.textDim, maxLines = 2)
            val heads = a.headline
            if (heads.isNotEmpty()) FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                heads.forEach { h ->
                    Text(h, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Jb.onAccent, maxLines = 1,
                        modifier = Modifier.clip(CircleShape).background(Color(0xFFF6E4BD)).padding(horizontal = 11.dp, vertical = 5.dp))
                }
            }
        }
    }
}

/** The four colours and what they mean. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend() = FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Level.entries.forEach { l ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(l.tint()))
            Spacer(Modifier.width(7.dp))
            Text(l.word, fontSize = 12.sp, color = Jb.textDim)
        }
    }
}

/** One format: lit in its level's colour, a dot and its name, how it plays under it. On a TV the remote stops on each. */
@Composable
private fun AbilityTile(a: DeviceAbilities.Ability, width: Dp, modifier: Modifier) {
    val tv = LocalIsTv.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val tint = a.level.tint()
    val shape = RoundedCornerShape(14.dp)
    val off = a.level == Level.No
    Column(modifier.width(width).heightIn(min = 74.dp).clip(shape)
        .background(if (off) Color.White.copy(alpha = 0.03f) else tint.copy(alpha = 0.09f))
        .border(if (focused && tv) 2.dp else 1.dp, if (focused && tv) Jb.focus else tint.copy(alpha = if (off) 0.12f else 0.30f), shape)
        .then(if (tv) Modifier.focusable(interactionSource = source) else Modifier)
        .padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(tint))
            Spacer(Modifier.width(8.dp))
            Text(a.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (off) Jb.textDim else Jb.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(a.detail ?: a.level.word, fontSize = 12.sp, lineHeight = 15.sp, color = Jb.textFaint, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

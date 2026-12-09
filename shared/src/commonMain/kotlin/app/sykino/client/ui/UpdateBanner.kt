// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.nowMs
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import coil3.compose.LocalPlatformContext
import app.sykino.client.LocalPlatform
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Updater
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import app.sykino.client.keepsFocus

class UpdateState {
    var available by mutableStateOf<Updater.Update?>(null)
    var checked by mutableStateOf(false)
    /** About's last check reached no update source. */
    var unreachable by mutableStateOf(false)
    var progress by mutableStateOf<Float?>(null)
    var error by mutableStateOf<String?>(null)
    var dismissed by mutableStateOf(false)
    /** Installed: the new version starts next time the app does (they choose when). */
    var installed by mutableStateOf(false)
    /** Just restarted into a new version: its name and what's new, shown until "Got it". */
    var justUpdated by mutableStateOf<Pair<String, String>?>(null)
    /** When "Updated to …" came on screen (0: not yet): a click elsewhere only closes it once it's been seen a moment. */
    var updatedShownAt = 0L
    /** Keeps the notes for after the restart; set by the app. */
    var remember: (Updater.Update) -> Unit = {}
}

/**
 * The only way updates happen: this card, when the app opens or from Settings → Check for updates.
 * Nothing installs until Install is tapped, and the app never restarts by itself: once installed it
 * says so and offers Restart now. (Android closes an app the moment its update installs; the card
 * says that before they tap Install.)
 */
@Composable
fun UpdateBanner(api: Jellyfin, state: UpdateState, modifier: Modifier = Modifier, compact: Boolean = false) {
    val update = state.available ?: return
    if (state.dismissed) return
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    val main = remember { FocusRequester() }
    Column(
        // on a TV the remote stays on the card until it's answered (it's let go while an update downloads)
        modifier.holdsRemote(main, state.progress == null)
            .widthIn(max = if (compact) 300.dp else 460.dp).clip(RoundedCornerShape(16.dp))
            .background(Jb.surface.copy(alpha = 0.97f)).border(1.dp, Jb.cardBorder, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.installed) {
            Text("Update installed ✓", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            // Windows puts the update in as Sykino closes: it says to quit and open it again. Linux starts itself again
            // (that used to fail, which is why every PC said Quit: the new Sykino was handed the old one's launcher
            // marks and quit at once; fixed and tried on a fresh Linux)
            val quits = platform.updateChannel == "windows"
            if (quits) Text("Quit Sykino, then open it again to start using ${update.versionName}.", color = Jb.textDim, fontSize = 14.sp)
            else Text("Restart Sykino to start using ${update.versionName}.", color = Jb.textDim, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                JbButton("Later", { state.dismissed = true })
                if (quits) JbButton("Quit now", { platform.quit() }, primary = true, modifier = Modifier.focusRequester(main))
                else JbButton("Restart now", { platform.restart() }, primary = true, modifier = Modifier.focusRequester(main))
            }
            return@Column
        }
        Text("New Sykino", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text("${platform.versionName}  →  ${update.versionName}", color = Jb.textFaint, fontSize = 12.sp)
        if (update.notes.isNotBlank()) Text("What's new", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
        if (update.notes.isNotBlank()) WhatsNew(update.notes, if (compact) 200.dp else 280.dp)
        if (platform.updateChannel == "android")
            Text("Sykino closes for a moment to finish installing; open it again afterwards.", color = Jb.textFaint, fontSize = 12.sp)
        state.error?.let { Text(it, color = Jb.danger, fontSize = 13.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val p = state.progress
            JbButton("Later", { state.dismissed = true }, enabled = p == null)
            // a TV remote starts on Install, so both buttons are one press away
            val installFocus = rememberStartFocus(LocalIsTv.current)
            // an iPhone app can't install itself: the release page opens, where the new version is
            val pageOnly = platform.updateChannel == "ios"
            JbButton(when { pageOnly -> "Open the download page"; p == null -> if (state.error != null) "Try again" else "Install"; p >= 1f -> "Installing…"; else -> "Downloading ${(p * 100).toInt()}%" }, {
                if (pageOnly) {
                    scope.launch { platform.installUpdate(api, update) {} }
                    state.dismissed = true
                    return@JbButton
                }
                if (!platform.canInstallUpdates()) {
                    platform.requestInstallPermission()
                    return@JbButton
                }
                state.error = null
                state.progress = 0f
                scope.launch {
                    state.remember(update)
                    state.error = platform.installUpdate(api, update) { state.progress = it }
                    state.installed = state.error == null
                    state.progress = null
                }
            }, primary = true, enabled = p == null, modifier = Modifier.startFocus(installFocus).focusRequester(main))
        }
    }
}

/**
 * On a TV, keeps the remote inside this card while [active]: it can't be moved out, and if anything else takes it
 * (a page loading behind and putting the remote on its first row), it comes straight back to [main].
 */
@Composable
internal fun Modifier.holdsRemote(main: FocusRequester, active: Boolean = true): Modifier {
    if (!LocalIsTv.current || !active) return this
    var inside by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            if (!inside) runCatching { main.requestFocus() }
            kotlinx.coroutines.delay(300)
        }
    }
    return onFocusChanged { inside = it.hasFocus }.keepsFocus()
}

/** The update's notes under "New:", "Changed:", "Removed:" and "Tweaks:", a bullet per line. */
@Composable
internal fun WhatsNew(notes: String, maxHeight: androidx.compose.ui.unit.Dp, lineFocus: Boolean = true) {
    val tags = listOf("New:" to "New:", "Changed:" to "Changed:", "Removed:" to "Removed:", "Tweak:" to "Tweaks:")
    // admin-only lines ("Admin New: …") only for admins
    val admin = LocalApi.current?.session?.isAdmin == true
    val lines = Updater.forAudience(notes, admin).lines()
    // a line without a heading counts as a tweak
    fun tagOf(line: String) = tags.firstOrNull { line.startsWith(it.first) }?.first ?: "Tweak:"
    val groups = tags.map { (tag, title) -> title to lines.filter { tagOf(it) == tag }.map { it.removePrefix(tag).trim() } }
        .filter { it.second.isNotEmpty() }
    // every note, in a box that scrolls; on a TV each line takes focus in turn, so the remote scrolls it
    // (unless [lineFocus] is off: the page around it takes the remote, as About does)
    val isTv = LocalIsTv.current && lineFocus
    Column(
        Modifier.padding(top = 2.dp).heightIn(max = maxHeight).verticalScroll(androidx.compose.foundation.rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        groups.forEach { (title, items) ->
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(title, color = Jb.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                items.forEach { item ->
                    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                    val focused by source.collectIsFocusedAsState()
                    Row(
                        Modifier.clip(RoundedCornerShape(6.dp)).background(if (focused) Jb.focus.copy(alpha = 0.10f) else Color.Transparent)
                            .then(if (isTv) Modifier.focusable(interactionSource = source) else Modifier).padding(start = 4.dp, end = 4.dp, top = 1.dp, bottom = 1.dp),
                    ) {
                        Box(Modifier.padding(top = 7.dp, end = 10.dp).size(5.dp).clip(CircleShape).background(Jb.textDim))
                        Text(item.replaceFirstChar { it.uppercase() }, color = Jb.text, fontSize = 14.sp, lineHeight = 19.sp)
                    }
                }
            }
        }
    }
}


/** "Updated to …" with what's new, after an update; stays until "Got it" or a click anywhere in the app. */
@Composable
fun UpdatedCard(state: UpdateState, modifier: Modifier = Modifier) {
    val (version, notes) = state.justUpdated ?: return
    androidx.compose.runtime.LaunchedEffect(version) { state.updatedShownAt = nowMs() }
    val main = remember { FocusRequester() }
    // clicks on the card itself do nothing (and don't reach what's behind it); elsewhere they close it (SykinoApp)
    Column(
        modifier.holdsRemote(main).widthIn(max = 380.dp).clip(RoundedCornerShape(16.dp))
            .background(Jb.surface.copy(alpha = 0.97f)).border(1.dp, Jb.cardBorder, RoundedCornerShape(16.dp))
            .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {}
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Updated to $version", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (notes.isNotBlank()) WhatsNew(notes, 240.dp)
        // a real button, so the TV remote can close it too
        val gotIt = rememberStartFocus(LocalIsTv.current, version)
        JbButton("Got it", { state.justUpdated = null }, primary = true,
            modifier = Modifier.align(Alignment.End).padding(top = 4.dp).startFocus(gotIt).focusRequester(main))
    }
}

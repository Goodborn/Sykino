// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.PublicUser
import app.sykino.client.data.TvAsk
import app.sykino.client.data.TvAsks
import app.sykino.client.data.letTvIn
import app.sykino.client.data.quickConnectDone
import app.sykino.client.data.quickConnectOn
import app.sykino.client.data.startQuickConnect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** [text] as a QR code, black on white with its quiet edge. */
@Composable
fun QrCode(text: String, size: Dp, modifier: Modifier = Modifier) {
    val matrix = remember(text) {
        runCatching { com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0) }.getOrNull()
    } ?: return
    Box(modifier.size(size).clip(RoundedCornerShape(10.dp)).background(Color.White).padding(size * 0.06f)) {
        Canvas(Modifier.size(size * 0.88f)) {
            val cell = this.size.width / matrix.width
            for (y in 0 until matrix.height) for (x in 0 until matrix.width)
                if (matrix.get(x, y)) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

/**
 * A TV's or PC's sign-in screen, under the password box: sign in with the phone. Shows a code and its QR code, says it
 * on the Wi-Fi (so [user]'s own phones pop up "Let it in?"), and goes in once that phone says yes. Someone else's
 * phone saying yes isn't kept. Nothing shows while Quick Connect is off on the server.
 */
@Composable
internal fun PhoneSignIn(api: Jellyfin, user: PublicUser, onSignedIn: () -> Unit) {
    val platform = LocalPlatform.current
    var ask by remember { mutableStateOf<TvAsk?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(user.id) {
        if (!api.quickConnectOn()) return@LaunchedEffect
        while (true) {
            val (code, secret) = api.startQuickConnect() ?: return@LaunchedEffect
            val a = TvAsk(api.session.serverId, user.id, user.name, code, platform.deviceName)
            ask = a
            val said = platform.announceSignIn(a)
            try {
                // a code lasts ten minutes: a new one a little before that
                var tries = 0
                while (tries++ < 180) {
                    delay(3000)
                    if (api.quickConnectDone(secret) != true) continue
                    val err = api.signInWithQuickConnect(secret, user.id)
                    if (err == null) { onSignedIn(); return@LaunchedEffect }
                    problem = err
                    break
                }
            } finally { said?.close() }
        }
    }
    val a = ask ?: return
    Column(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("or sign in with your phone", fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            QrCode(a.link, 112.dp)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(a.code.chunked(3).joinToString(" "), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White, letterSpacing = 2.sp)
                Text("${user.name}'s phone with Sykino open asks to let this ${if (platform.isTv) "TV" else "computer"} in. " +
                    "Or scan this, or type the code under Sign in a TV.", fontSize = 12.sp, color = Color.White.copy(alpha = 0.6f), lineHeight = 16.sp)
            }
        }
        problem?.let { Text(it, color = Jb.danger, fontSize = 13.sp, textAlign = TextAlign.Center) }
    }
}

/**
 * The phone's pop-up when a TV asks: "Living Room TV wants to sign in. Check it shows 482917. Let it in as you?" Only
 * the profile the TV asked for can say yes; another one is told so. A code typed in by hand asks for no one.
 */
@Composable
fun LetTvIn(api: Jellyfin, ask: TvAsk, onDone: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val me = api.session
    val wrong = ask.userId.isNotEmpty() && (ask.userId != me.userId || (ask.serverId.isNotEmpty() && ask.serverId != me.serverId))
    val code = ask.code.chunked(3).joinToString(" ")
    if (wrong) RailDialog("This TV wants ${ask.userName.ifBlank { "another profile" }}", null, {}, onDismiss = { onDone(null) },
        detail = if (ask.serverId.isNotEmpty() && ask.serverId != me.serverId) "It's on another server than this phone."
            else "You're signed in as ${me.userName}. ${ask.userName}'s own phone can let it in.", showCancel = true)
    // the name is whatever the asking device says about itself (anyone on the Wi-Fi could pick one): the code on the
    // screen in front of you is what proves it's yours
    else RailDialog("A TV wants to sign in", "Let it in", busy = busy,
        detail = (if (ask.device != "A TV" && ask.device.isNotBlank()) "It calls itself “${ask.device}”. " else "") +
            "Only let it in if the screen in front of you shows $code. It signs in as you${if (me.userName.isNotBlank()) " (${me.userName})" else ""}.",
        onConfirm = {
            if (busy) return@RailDialog
            busy = true
            scope.launch {
                val err = api.letTvIn(ask.code)
                busy = false
                onDone(err ?: if (ask.userId.isEmpty()) "Said yes. If the TV asked for ${me.userName}, it signs in now"
                    else "${ask.device} is signing in as ${me.userName}")
            }
        }, onDismiss = { onDone(null) })
}

/** Profile menu → Sign in a TV: Scan a TV with Sykino's own scanner, or type the code the TV shows. */
@Composable
fun SignInTv(onScanned: (TvAsk) -> Unit, onDismiss: () -> Unit) {
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    RailDialog("Sign in a TV", if (code.filter { it.isDigit() }.length >= 6) "Next" else null,
        onConfirm = { TvAsk.of(mapOf("c" to code))?.let(onScanned) },
        onDismiss = onDismiss,
        detail = "On the TV, pick your profile: it shows a code and a QR code. With Sykino open, your phone usually asks by itself.") {
        if (platform.canScan) GlassButton("Scan a TV", JbIcons.search, {
            scope.launch {
                val text = platform.scanQr() ?: return@launch
                TvAsk.parse(text)?.let(onScanned) ?: run { problem = "That isn't a Sykino sign-in code." }
            }
        })
        RailField(code, { code = it.filter { c -> c.isDigit() }.take(8); problem = null }, "Or type the TV's code", digits = true)
        problem?.let { Text(it, color = Jb.danger, fontSize = 13.sp) }
    }
}

/** The ask a phone is answering now, from the Wi-Fi, a scan, a link or a typed code. */
@Composable
fun TvAskPopup(api: Jellyfin, onSaid: (String) -> Unit) {
    val ask = TvAsks.shown ?: return
    LetTvIn(api, ask) { said -> TvAsks.done(ask); said?.let(onSaid) }
}

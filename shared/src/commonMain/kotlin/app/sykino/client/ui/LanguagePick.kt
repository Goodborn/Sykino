// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Settings → Language's picture: the six languages by their own names, the picked one lit. */
@Composable
internal fun LanguagePicture(modifier: Modifier) = Box(modifier.background(Jb.surface), contentAlignment = Alignment.Center) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AppLanguage.entries.forEach { l ->
            val on = l == Words.language
            androidx.compose.material3.Text(asIs(l.native), fontSize = if (on) 26.sp else 18.sp, color = if (on) Jb.accent else Jb.textDim,
                fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
        }
    }
}

/**
 * The very first screen: the six languages by their own names, the device's own one picked already. A tap (or OK)
 * on one picks it and goes on; Settings → Language changes it later.
 */
@Composable
fun LanguageFirst(current: AppLanguage, onPick: (AppLanguage) -> Unit) {
    val first = rememberStartFocus(LocalIsTv.current)
    Box(Modifier.fillMaxSize().background(Jb.bg).safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 380.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            androidx.compose.material3.Text("Sykino", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Jb.text)
            androidx.compose.material3.Text(asIs("Language · Sprache · Gjuha · Язык · भाषा · 语言"), fontSize = 13.sp, color = Jb.textFaint,
                modifier = Modifier.padding(bottom = 10.dp))
            AppLanguage.entries.forEach { l ->
                val source = remember { MutableInteractionSource() }
                val focused by source.collectIsFocusedAsState()
                val on = l == current
                val shape = RoundedCornerShape(16.dp)
                Box(Modifier.fillMaxWidth().then(if (on) Modifier.startFocus(first) else Modifier).clip(shape)
                    .background(if (on) Color(0xFFF6E4BD) else Color.White.copy(alpha = if (focused) 0.16f else 0.07f))
                    .focusRing(focused && LocalIsTv.current, shape)
                    .clickable(interactionSource = source, indication = null) { onPick(l) }
                    .padding(horizontal = 20.dp, vertical = 15.dp)) {
                    androidx.compose.material3.Text(asIs(l.native), fontSize = 18.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        color = if (on) Jb.onAccent else Jb.text)
                }
            }
        }
    }
}

/** A language's own name, never translated. */
private fun asIs(name: String) = withScriptFonts(name) ?: androidx.compose.ui.text.AnnotatedString(name)

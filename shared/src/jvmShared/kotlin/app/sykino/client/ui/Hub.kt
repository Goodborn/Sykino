// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The pieces User settings and Server admin share: a page's head, and the big tiles of their first page.

/** Back, the page's name and a small line under it, and (wide screens) [middle] in the centre. */
@Composable
internal fun Head(title: String, line: String, compact: Boolean, middle: @Composable () -> Unit = {},
                  actions: @Composable RowScope.() -> Unit = {}, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = if (compact) 16.dp else 60.dp, end = if (compact) 16.dp else 60.dp, top = if (compact) 16.dp else 28.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RoundButton(JbIcons.back, "Back", size = if (compact) 42.dp else 48.dp, onClick = onBack)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f, fill = compact)) {
            Text(title, fontSize = if (compact) 22.sp else 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp, maxLines = 1)
            Text(line, fontSize = 14.sp, color = Jb.textFaint, maxLines = 1)
        }
        if (!compact) { Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { middle() }; Spacer(Modifier.width(24.dp)) }
        actions()
    }
}

/**
 * A big tile on a first page: a coloured icon, its name and a line about it; [count] a big number in
 * its corner (Server admin). On a phone it's a wide row with a › instead.
 */
@Composable
internal fun HubTile(name: String, line: String, icon: ImageVector, tint: Color, compact: Boolean, modifier: Modifier,
                     count: String? = null, detail: String? = null, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val focused by source.collectIsFocusedAsState()
    val ring = focused && LocalIsTv.current
    val shape = RoundedCornerShape(22.dp)
    val badge: @Composable (Dp) -> Unit = { s ->
        Box(Modifier.size(s).clip(RoundedCornerShape(s * 0.3f)).background(tint.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Image(icon, null, Modifier.size(s * 0.48f), colorFilter = ColorFilter.tint(tint))
        }
    }
    val base = modifier.clip(shape).background(if (lit) Jb.focus.copy(alpha = 0.07f) else panelFill)
        .border(if (ring) 3.dp else 1.dp, if (ring) Jb.focus else if (lit) hairlineLit else hairline, shape)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
    if (compact) Row(base.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
        badge(54.dp); Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(line, fontSize = 14.sp, color = Jb.textDim)
            detail?.let { Text(it, fontSize = 13.sp, color = lavender, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp)) }
        }
        count?.let { Text(it, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = tint, modifier = Modifier.padding(end = 10.dp)) }
        Chevron()
    } else Column(base.height(if (detail != null) 240.dp else 210.dp).padding(24.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            badge(58.dp); Spacer(Modifier.weight(1f))
            // always one line ("3 on"): a narrow tile on a TV mustn't stack it letter by letter
            count?.let { Text(it, fontSize = 38.sp, fontWeight = FontWeight.Bold, color = tint, letterSpacing = (-1).sp, maxLines = 1, softWrap = false) }
        }
        Spacer(Modifier.weight(1f))
        Text(name, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp)
        Text(line, fontSize = 15.sp, color = Jb.textDim, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp))
        detail?.let { Text(it, fontSize = 13.5.sp, color = lavender, minLines = 2, maxLines = 2, lineHeight = 18.sp,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp)) }
    }
}

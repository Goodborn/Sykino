// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import app.sykino.client.swallowsTaps
import app.sykino.client.tapToClose

/**
 * A film's page as a popup over Home (its ⓘ): the page dims behind it, a click outside or Back closes it, and the
 * remote stays inside it. [content] is the film's own page, laid out for the popup's size.
 */
@Composable
fun InfoPopup(onClose: () -> Unit, content: @Composable () -> Unit) {
    val appear by rememberAppear()
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = appear }.background(Color.Black.copy(alpha = 0.72f)).tapToClose(onClose),
        contentAlignment = Alignment.Center) {
        val compact = maxWidth < 600.dp
        val w = if (compact) maxWidth else min(maxWidth - 64.dp, 1180.dp)
        val h = if (compact) maxHeight else maxHeight * 0.9f
        val shape = RoundedCornerShape(if (compact) 0.dp else 20.dp)
        Box(
            Modifier.size(w, h)
                .graphicsLayer { val k = 0.94f + 0.06f * appear; scaleX = k; scaleY = k; translationY = (1f - appear) * 24.dp.toPx() }
                .shadow(40.dp, shape).clip(shape).background(Jb.bg)
                .then(if (compact) Modifier else Modifier.border(1.dp, Jb.cardBorder, shape))
                .swallowsTaps()
                // the remote can't leave the popup for Home underneath
                .focusProperties { onExit = { cancelFocusChange() } }
                .focusGroup(),
        ) {
            CompositionLocalProvider(LocalPageOnTop provides true) { content() }
            // a close button in the corner (Back and a click outside close it too)
            Box(Modifier.align(Alignment.TopEnd).then(if (compact) Modifier.safeDrawingPadding() else Modifier).padding(14.dp)) {
                JbButton(null, onClose, icon = JbIcons.close, round = true, description = "Close")
            }
        }
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.sykino.client.ui.GlassButton
import app.sykino.client.ui.GradientButton
import app.sykino.client.ui.JbButton
import app.sykino.client.ui.JbIcons
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.RailPill
import app.sykino.client.ui.RoundButton
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.ToggleRow
import app.sykino.client.ui.railBackground
import java.io.File
import kotlin.test.Test

/**
 * Paints the everyday buttons, pills and rows as the TV remote sees them: each one plain and then with the
 * remote on it, so the highlight colour can be checked by eye. Only with JB_RENDER_DIR.
 */
class HighlightsRenderTest {
    private val controls: List<Pair<String, @Composable (Modifier) -> Unit>> = listOf(
        "button" to { m -> JbButton("Play", {}, m) },
        "primary" to { m -> JbButton("Resume", {}, m, primary = true) },
        "glass" to { m -> GlassButton("Sign out", JbIcons.check, {}, m) },
        "gradient" to { m -> GradientButton("Save", {}, m) },
        "round" to { m -> RoundButton(JbIcons.check, "Done", modifier = m) {} },
        "pill" to { m -> Box(m) { RailPill("Phones", false) {} } },
        "toggle" to { m -> Box(m.width(220.dp)) { ToggleRow("Show names", true) {} } },
    )

    @Test
    fun paintHighlights() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        for ((name, control) in controls) {
            val scene = ImageComposeScene(800, 160, Density(2f)) {
                val focus = remember { FocusRequester() }
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true) {
                    SykinoTheme {
                        Box(Modifier.fillMaxSize().railBackground()) {
                            Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                                Column { control(Modifier) }
                                Column { control(Modifier.focusRequester(focus)) }
                            }
                        }
                    }
                }
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
            var t = 0L
            repeat(10) { scene.render(t); t += 100_000_000L }
            scene.render(t).encodeToData()?.bytes?.let { File(dir, "highlight_$name.png").writeBytes(it) }
            runCatching { scene.close() }
        }
    }
}

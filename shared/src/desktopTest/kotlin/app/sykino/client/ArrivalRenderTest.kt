// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.sykino.client.data.FilmRequest
import app.sykino.client.data.Wanted
import app.sykino.client.ui.Arrival
import app.sykino.client.ui.ArrivalCard
import app.sykino.client.ui.SykinoTheme
import java.io.File
import kotlin.test.Test

/** Paints the approved and ready cards; only when JB_RENDER_DIR is set. */
class ArrivalRenderTest {
    @Test fun cards() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File)?.apply { mkdirs() } ?: return
        fun r(title: String) = FilmRequest(1, 2, 1, false, "Mia", null, Wanted.Here, emptyList(), title)
        val scene = ImageComposeScene(460, 360, Density(1f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                SykinoTheme {
                    Column(Modifier.fillMaxSize().background(Color(0xFF0B0B0D)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        ArrivalCard(Arrival(r("Spider-Man: Brand New Day"), true), {}, {})
                        ArrivalCard(Arrival(r("Elephants Dream"), false), {}, {})
                    }
                }
            }
        }
        var t = 0L
        repeat(6) { scene.render(t); t += 250_000_000L }
        scene.render(t).encodeToData()?.bytes?.let { File(dir, "arrival-cards.png").writeBytes(it) }
        scene.close()
    }
}

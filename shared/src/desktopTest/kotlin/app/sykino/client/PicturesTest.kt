// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import app.sykino.client.ui.Look
import app.sykino.client.ui.Scene
import app.sykino.client.ui.SettingPicture
import java.io.File
import kotlin.test.Test

/** Paints every settings picture to PNGs for a look over; only when JB_RENDER_DIR is set. */
class PicturesTest {
    @Test
    fun paintSettingPictures() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        for (look in Look.entries) for (option in 0 until 5) for ((w, name) in listOf(600 to "big", 180 to "small")) {
            val scene = ImageComposeScene(w, w * 9 / 16, Density(1f)) {
                SettingPicture(look, option, Scene(null, "The Fellowship of the Ring"), Modifier.fillMaxSize())
            }
            val png = scene.render().encodeToData()?.bytes ?: continue
            File(dir, "${look}_${option}_$name.png").writeBytes(png)
            scene.close()
        }
    }
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.ui.FaceCircle
import app.sykino.client.ui.GenericAvatars
import app.sykino.client.ui.SykinoTheme
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Profiles without a picture: each gets its own smiley, the same one on every screen. */
class FacesRenderTest {
    private val family = listOf("Jordan", "Mia", "Alex", "Sam", "Grandma", "TV", "Noah", "Lena", "Kids").mapIndexed { i, n -> "id$i" to n }

    @Test
    fun everyoneHasTheirOwnFace() {
        GenericAvatars.learn(family)
        val faces = family.filterNot { GenericAvatars.isKids(it.second) }.map { GenericAvatars.slotFor(it.first, it.second) }
        assertEquals(faces.size, faces.toSet().size)
        // found by name too (watch parties only know names), and the same as by id
        assertEquals(GenericAvatars.slotFor("id1", "Mia"), GenericAvatars.slotFor(null, "mia"))
    }

    /** The faces as Server admin draws them (only with JB_RENDER_DIR). */
    @Test
    fun paintFaces() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        GenericAvatars.learn(family)
        val scene = ImageComposeScene(1100, 220, Density(1f)) {
            androidx.compose.runtime.CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) { SykinoTheme {
                Row(Modifier.fillMaxSize().background(Color(0xFF0B0B0D)).padding(20.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    for ((id, name) in family) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        FaceCircle(name, 96.dp, id = id)
                        Text(name, color = Color.White, fontSize = 16.sp, modifier = Modifier.padding(top = 10.dp))
                    }
                }
            } }
        }
        scene.render().encodeToData()?.bytes?.let { File(dir, "faces.png").writeBytes(it) }
        runCatching { scene.close() }
    }
}

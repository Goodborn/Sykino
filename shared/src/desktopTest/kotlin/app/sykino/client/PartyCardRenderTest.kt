// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.data.SyncPlay
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.RoomCards
import app.sykino.client.ui.SykinoTheme
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test

/**
 * The watch party cards alone, over a bright banner-like backdrop, as a phone, a PC and a TV show them, with one party
 * and with three; no party needs to be running (the posters are looked up by title). Only with JB_RENDER_DIR and
 * JB_TEST_SERVER/JB_TEST_USER/JB_TEST_PASS (a server with the Blender films, e.g. sykino-shots).
 */
class PartyCardRenderTest {
    @Test
    fun paintPartyCards() = runBlocking {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return@runBlocking
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        dir.mkdirs()
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        api.login(System.getenv("JB_TEST_USER").orEmpty(), System.getenv("JB_TEST_PASS").orEmpty())
        val settings = Settings(ScreensTestPrefs())
        val parties = listOf(
            SyncPlay.Room("1", "Mia's room · Big Buck Bunny", "Playing", listOf("Mia"), 0.42f),
            SyncPlay.Room("2", "Grandma's room · Sintel", "Paused", listOf("Grandma"), 0.1f),
            SyncPlay.Room("3", "Alex's room · Tears of Steel", "Playing", listOf("Alex"), null),
        )
        for ((size, dims) in listOf("phone" to Triple(1080, 700, 2.75f), "pc" to Triple(1600, 420, 1f), "tv" to Triple(1920, 520, 2f))) {
            val (w, h, density) = dims
            for (count in listOf(1, 3)) {
                val scene = ImageComposeScene(w, h, Density(density)) {
                    CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(size == "tv")) {
                        SykinoTheme {
                            CompositionLocalProvider(LocalApi provides api, LocalSettings provides settings) {
                                Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFFE8A040), Color(0xFF3050A0), Color(0xFF101018))))) {
                                    val compact = size == "phone"
                                    RoomCards(parties.take(count), if (compact) 16.dp else 48.dp, (w / density).dp, compact,
                                        room = if (size == "tv") 150.dp else androidx.compose.ui.unit.Dp.Infinity,
                                        modifier = Modifier.align(if (compact) Alignment.Center else Alignment.BottomEnd))
                                }
                            }
                        }
                    }
                }
                val t0 = System.nanoTime()
                repeat(40) { scene.render(System.nanoTime() - t0); Thread.sleep(100) }
                scene.render(System.nanoTime() - t0).encodeToData()?.bytes?.let { File(dir, "partycard_${size}_$count.png").writeBytes(it) }
                runCatching { scene.close() }
            }
        }
    }
}

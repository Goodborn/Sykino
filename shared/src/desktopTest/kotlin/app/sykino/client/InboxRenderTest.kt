// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.sykino.client.data.HealthLight
import app.sykino.client.data.Inbox
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.NavBar
import app.sykino.client.ui.Section
import app.sykino.client.ui.SykinoTheme
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test

/**
 * The top bar with the notifications bell (something wrong with the automation), as a phone and a PC show it, and the
 * bell's list with a request and a problem, one of them read. Only with JB_RENDER_DIR; no server needed.
 */
class InboxRenderTest {
    @Test
    fun paintInbox() = runBlocking {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return@runBlocking
        dir.mkdirs()
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer("http://127.0.0.1:9", "test") }, "test")
        val settings = Settings(ScreensTestPrefs())
        HealthLight.checked(HealthLight.Light(HealthLight.Level.Red, "Downloads stopped: the VPN isn't connected", HealthLight.Fix.Health))
        val notes = listOf(
            Inbox.Note(Inbox.Kind.Health, "Downloads stopped: the VPN isn't connected", true, true, "a"),
            Inbox.Note(Inbox.Kind.Requests, "3 requests waiting", false, false, "3"),
        )
        for ((size, dims) in listOf("phone" to Triple(1080, 900, 2.75f), "pc" to Triple(1600, 500, 1f))) {
            val (w, h, density) = dims
            val scene = ImageComposeScene(w, h, Density(density)) {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                    SykinoTheme {
                        CompositionLocalProvider(LocalApi provides api, LocalSettings provides settings) {
                            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF6A4A30), Color(0xFF101018))))) {
                                Column {
                                    NavBar(Section.Home, { 0f }, size == "phone", if (size == "phone") 16.dp else 48.dp, {}, {}, {})
                                    Box(Modifier.padding(start = 24.dp).width(340.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xF21C1C21)).padding(vertical = 8.dp)) {
                                        app.sykino.client.ui.Inbox(notes, {}, {}, {}, {})
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val t0 = System.nanoTime()
            repeat(10) { scene.render(System.nanoTime() - t0); Thread.sleep(50) }
            scene.render(System.nanoTime() - t0).encodeToData()?.bytes?.let { File(dir, "inbox_$size.png").writeBytes(it) }
            runCatching { scene.close() }
        }
    }
}

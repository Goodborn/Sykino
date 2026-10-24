// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.sykino.client.data.ServerInfo
import app.sykino.client.ui.Entrance
import app.sykino.client.ui.KindLegend
import app.sykino.client.ui.PinCard
import app.sykino.client.ui.SearchStatus
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.jbPage
import java.io.File
import kotlin.test.Test

/** The server picker's search line and cards (only with JB_RENDER_DIR). */
class ServerPickerRenderTest {
    private val servers = listOf(
        ServerInfo("a", "Living room", "http://172.17.0.3:8096"),
        ServerInfo("b", "Home server", "http://172.18.0.11:8096"),
        ServerInfo("c", "0123456789abcdef", "http://192.168.1.50:8096"),
    )

    @Test
    fun paintPicker() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        for ((name, searching) in listOf("picker-searching" to true, "picker-found" to false)) {
            val scene = ImageComposeScene(560, 760, Density(1f)) {
                androidx.compose.runtime.CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) { SykinoTheme {
                    Column(Modifier.fillMaxSize().jbPage().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Entrance(0) { SearchStatus(searching, servers.size, {}) }
                        servers.forEachIndexed { i, s -> Entrance(i + 1) { PinCard(s, servers, up = true, current = i == 1, busy = false, onClick = {}, onPin = {}) } }
                        KindLegend(servers.map { it.address })
                    }
                } }
            }
            for (t in 0..40) scene.render(t * 50_000_000L)
            scene.render().encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
            runCatching { scene.close() }
        }
    }

    @Test
    fun paintServersPage() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        val session = app.sykino.client.data.Session(ScreensTest.MemoryPrefs())
        val api = app.sykino.client.data.Jellyfin(session, "Test")
        session.setServer("http://172.18.0.11:8096", "Home server", "gid")
        session.addAddress("gid", "http://192.168.1.50:8096")
        session.addAddress("gid", "http://100.64.12.34:8096")
        session.pin(ServerInfo("gid", "Home server", "http://192.168.1.50:8096"))
        session.setServer("http://172.17.0.3:8096", "Dev-Server", "did")
        session.setServer("http://172.18.0.11:8096", "Home server", "gid")
        val scene = ImageComposeScene(560, 900, Density(1f)) {
            androidx.compose.runtime.CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) { SykinoTheme {
                app.sykino.client.ui.ManageServersScreen(api, {}, {}, {})
            } }
        }
        for (t in 0..40) scene.render(t * 50_000_000L)
        scene.render().encodeToData()?.bytes?.let { File(dir, "servers-page.png").writeBytes(it) }
        runCatching { scene.close() }
    }
}

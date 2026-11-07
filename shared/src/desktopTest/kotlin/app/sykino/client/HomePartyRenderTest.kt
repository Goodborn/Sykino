// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.data.SyncPlay
import app.sykino.client.ui.HomeScreen
import app.sykino.client.ui.HomeState
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.UpdateState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test

/**
 * Home with watch parties open, on a TV, a PC and a phone, for a profile with Continue watching and one without,
 * to check the party panel sits clear of the top bar and the rows. Start the parties on the server first (as other
 * profiles); only with JB_RENDER_DIR, JB_TEST_SERVER and JB_PARTY_USERS ("Mia:,Grandma:" as name:password).
 */
class HomePartyRenderTest {
    @Test
    fun paintHomeWithParties() = runBlocking {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return@runBlocking
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        val users = System.getenv("JB_PARTY_USERS")?.split(",") ?: return@runBlocking
        dir.mkdirs()
        for (user in users) {
            val (name, pw) = user.split(":", limit = 2)
            val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
            api.login(name, pw)
            val settings = Settings(ScreensTestPrefs())
            val sp = SyncPlay(api, CoroutineScope(Dispatchers.Default))
            for ((size, dims) in listOf("tv" to Triple(1920, 1080, 2f), "pc" to Triple(1600, 900, 1f), "phone" to Triple(1080, 2340, 2.75f))) {
                val (w, h, density) = dims
                val scene = ImageComposeScene(w, h, Density(density)) {
                    CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(size == "tv"), LocalSyncPlay provides sp) {
                        SykinoTheme {
                            CompositionLocalProvider(LocalApi provides api, LocalSettings provides settings) {
                                HomeScreen(api, HomeState(), UpdateState(), {}, {}, {}, {}, {}, {}, {})
                            }
                        }
                    }
                }
                val t0 = System.nanoTime()
                repeat(50) { scene.render(System.nanoTime() - t0); Thread.sleep(100) }
                scene.render(System.nanoTime() - t0).encodeToData()?.bytes?.let { File(dir, "party_${name}_$size.png").writeBytes(it) }
                runCatching { scene.close() }
            }
        }
    }
}

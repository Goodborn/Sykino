// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.data.SyncPlay
import app.sykino.client.ui.DetailScreen
import app.sykino.client.ui.HomeScreen
import app.sykino.client.ui.HomeState
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.LoginScreen
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.UpdateState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test

/** Website pictures of the watch party: a film's page with its button, and a party card on Home. */
class SiteShotsTest {
    private fun paint(dir: File, name: String, api: Jellyfin, sp: SyncPlay?, seconds: Int = 7, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(1920, 1080, Density(System.getenv("JB_SHOT_TV_DENSITY")?.toFloatOrNull() ?: 2f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true) {
                SykinoTheme {
                    CompositionLocalProvider(LocalApi provides api, LocalSettings provides Settings(ScreensTestPrefs()), LocalSyncPlay provides sp, content = content)
                }
            }
        }
        var t = 0L
        repeat(seconds * 10) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
        scene.render(t).encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
        runCatching { scene.close() }
    }

    @Test
    fun paintParty(): Unit = runBlocking {
        val root = System.getenv("JB_RENDER_DIR") ?: return@runBlocking
        val url = System.getenv("JB_SHOT_SERVER") ?: return@runBlocking
        val dir = File(root, "site").apply { mkdirs() }
        fun fresh() = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(url, "Living room") }, "Test")
        val api = fresh().apply { login(System.getenv("JB_SHOT_USER"), System.getenv("JB_SHOT_PW")) }
        val films = api.itemsOf("/Items?userId=${api.session.userId}&Recursive=true&IncludeItemTypes=Movie&Fields=${Jellyfin.FIELDS}")
        val bunny = films.first { it.name == "Big Buck Bunny" }.let { api.item(it.id) ?: it }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        if (System.getenv("JB_TEST_TOGETHER") != null) {
            paint(dir, "party-start", api, null) { DetailScreen(api, bunny, { _, _, _ -> }, {}, {}, {}, onWatchTogether = { _, _ -> }) }
            return@runBlocking
        }
        paint(dir, "whos-watching", api, null) { LoginScreen(fresh(), onSignedIn = {}, onChangeServer = {}) }
        paint(dir, "party-button", api, null) { DetailScreen(api, bunny, { _, _, _ -> }, {}, {}, {}, onWatchTogether = { _, _ -> }) }

        // someone else's party, open on the server; Home shows it without joining anything
        val host = fresh().apply { login(System.getenv("JB_SHOT_USER"), System.getenv("JB_SHOT_PW")) }
        val hostSp = SyncPlay(host, scope)
        // the party is on another film than the banner usually shows, so the two don't look alike
        val shared = films.firstOrNull { it.name == "Sintel" } ?: films.firstOrNull { it.name == "Tears of Steel" } ?: bunny
        check(hostSp.startRoom("Grandma's room · ${shared.name}", shared, 0)) { "couldn't open the party" }
        try {
            val sp = SyncPlay(api, scope)
            // the banner on a film of its own (a random one could be a test clip), not the party's
            val banner = films.firstOrNull { it.name == "Tears of Steel" }?.takeIf { it.id != shared.id } ?: films.first { it.name == "Big Buck Bunny" }
            paint(dir, "party-home", api, sp, seconds = 9) { HomeScreen(api, HomeState().apply { featured = banner }, UpdateState(), {}, {}, {}, {}, {}, {}, {}) }
        } finally {
            hostSp.leave(); hostSp.disconnect()
        }
    }
}

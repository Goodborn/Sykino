// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.LoginScreen
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test

/** "Who's watching?" as its poster wall appears, frame by frame (JB_RENDER_DIR, JB_TEST_SERVER with films). */
class WallRenderTest {
    @Test
    fun paintWallAppearing(): Unit = runBlocking {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return@runBlocking
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        dir.mkdirs()
        val signedIn = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        signedIn.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
        // every film's poster on the wall (the test films aren't family-rated, so they're put there by hand)
        val urls = signedIn.getObj("/Items?userId=${signedIn.session.userId}&Recursive=true&IncludeItemTypes=Movie&ImageTypes=Primary")
            .getJSONArray("Items").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .mapNotNull { o -> signedIn.image(o.getString("Id"), "Primary", 200, o.getJSONObject("ImageTags").optString("Primary")) }
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test"); saveWallPosters(urls) }, "test")
        val scene = ImageComposeScene(1600, 900, Density(1f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) { SykinoTheme { LoginScreen(api, {}, {}) } }
        }
        var t = 0L
        for (frame in 0 until 40) {
            scene.render(t)
            if (frame % 4 == 3) scene.render(t).encodeToData()?.bytes?.let { File(dir, "wall_%02d.png".format(frame)).writeBytes(it) }
            t += 100_000_000L; Thread.sleep(100)
        }
        runCatching { scene.close() }
    }
}

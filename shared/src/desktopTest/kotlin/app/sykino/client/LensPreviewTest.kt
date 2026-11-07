// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.HomeScreen
import app.sykino.client.ui.HomeState
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.Splash
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.UpdateState
import app.sykino.client.ui.lensGlass
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test

/**
 * The logo's lens in other colours, on a phone: the start screen once it has settled, and Home (with a
 * test server). Only with JB_LENS_DIR; JB_LENS="name:light,mid,deep;…" picks the colours.
 */
class LensPreviewTest {
    @Test
    fun paintLenses() {
        val dir = System.getenv("JB_LENS_DIR")?.let(::File) ?: return
        dir.mkdirs()
        val lenses = System.getenv("JB_LENS")!!.split(";").map { e ->
            val (name, hex) = e.split(":")
            name to hex.split(",").map { Color(0xFF000000 or it.toLong(16)) }
        }
        val server = System.getenv("JB_TEST_SERVER")
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { if (server != null) setServer(server, "test") }, "test")
        if (server != null) runBlocking { api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS")) }
        val default = lensGlass
        try {
            for ((name, c) in lenses) {
                lensGlass = Triple(c[0], c[1], c[2])
                // the start screen, settled: logo, name, stars and tagline
                var done = false
                val splash = ImageComposeScene(1080, 2340, Density(2.75f)) {
                    CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                        SykinoTheme { if (!done) Splash(quick = false, holdMs = 4000) { done = true } }
                    }
                }
                var t = 0L
                // real time passes too: the start waits for a calm moment measured on the wall clock
                repeat(190) { n ->
                    val frame = splash.render(t); t += 33_333_333L; Thread.sleep(25)
                    if (n % 10 == 0 && System.getenv("JB_LENS_FRAMES") != null) frame.encodeToData()?.bytes?.let { File(dir, "splash_${name}_$n.png").writeBytes(it) }
                    if (n == (System.getenv("JB_LENS_AT") ?: "120").toInt()) frame.encodeToData()?.bytes?.let { File(dir, "splash_$name.png").writeBytes(it) }
                }
                runCatching { splash.close() }
                if (server == null) continue
                val home = ImageComposeScene(1080, 2340, Density(2.75f)) {
                    CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                        SykinoTheme {
                            CompositionLocalProvider(LocalApi provides api, LocalSettings provides Settings(ScreensTestPrefs())) {
                                HomeScreen(api, HomeState(), UpdateState(), {}, {}, {}, {}, {}, {}, {})
                            }
                        }
                    }
                }
                t = 0L
                repeat(30) { home.render(t); t += 100_000_000L; Thread.sleep(100) }
                home.render(t).encodeToData()?.bytes?.let { File(dir, "home_$name.png").writeBytes(it) }
                runCatching { home.close() }
            }
        } finally { lensGlass = default }
    }
}
